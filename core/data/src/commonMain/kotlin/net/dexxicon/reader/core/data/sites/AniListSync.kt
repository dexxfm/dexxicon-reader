package net.dexxicon.reader.core.data.sites

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import net.dexxicon.reader.core.common.Logger
import net.dexxicon.reader.core.common.Outcome
import net.dexxicon.reader.core.data.CatalogRepository
import net.dexxicon.reader.core.data.ReadingProgressRepository
import net.dexxicon.reader.core.data.ServerRepository
import net.dexxicon.reader.core.data.hardcover.HardcoverRules
import net.dexxicon.reader.core.data.hardcover.HardcoverSyncRun
import net.dexxicon.reader.core.data.hardcover.SyncRunText
import net.dexxicon.reader.core.data.hardcover.SyncServerProblem
import net.dexxicon.reader.core.data.hardcover.SyncServerTrouble
import net.dexxicon.reader.core.datastore.SiteStore
import net.dexxicon.reader.core.model.BookDetail
import net.dexxicon.reader.core.model.ReadingProgress
import net.dexxicon.reader.core.model.ReadingStatus
import net.dexxicon.reader.core.security.CredentialStore
import net.dexxicon.reader.core.serverapi.anilist.AniListAuthException
import net.dexxicon.reader.core.serverapi.anilist.AniListEntry
import net.dexxicon.reader.core.serverapi.anilist.AniListEntryUpdate
import net.dexxicon.reader.core.serverapi.anilist.AniListManga
import net.dexxicon.reader.core.serverapi.anilist.AniListOAuth
import net.dexxicon.reader.core.serverapi.anilist.AniListStatus
import net.dexxicon.reader.core.serverapi.anilist.AniListUserApi
import net.dexxicon.reader.core.serverapi.anilist.AniListViewer
import net.dexxicon.reader.core.serverapi.mal.MalListStatus
import net.dexxicon.reader.core.serverapi.mal.MalStatus

@Serializable
internal data class StoredAniListToken(val access: String, val expiresAt: Long = 0)

/**
 * issue #603 — the AniList sign-in. AniList hands phone apps the token itself (implicit grant):
 * it lasts a year and can't be refreshed, so when it runs out, or AniList turns it down,
 * [expired] goes on and Settings asks to sign in again. The token is kept in the credential
 * store under [CREDENTIAL_ID]; the profile, score format and own lists in the site's [SiteStore].
 * Calls share [caller] with the reviews, so the whole app keeps under AniList's one limit.
 */
class AniListAccount(
    private val api: AniListUserApi,
    private val credentials: CredentialStore,
    val store: SiteStore,
    val caller: SiteCaller,
    scope: CoroutineScope,
    private val now: () -> Long,
) {
    private val json = Json { ignoreUnknownKeys = true }

    val profile: StateFlow<SiteProfile?> = store.account
        .map { raw -> raw?.let { runCatching { json.decodeFromString<SiteProfile>(it) }.getOrNull() } }
        .stateIn(scope, SharingStarted.Eagerly, null)

    private val _expired = MutableStateFlow(false)
    val expired: StateFlow<Boolean> = _expired.asStateFlow()

    suspend fun isConnected(): Boolean = credentials.getSession(CREDENTIAL_ID) != null

    /** Signed in and not turned down: what sync and the screens check before asking AniList. */
    suspend fun usable(): Boolean = isConnected() && !expired.value

    /** Finishes "Sign in with AniList": checks the token by asking who it belongs to. */
    suspend fun connect(token: String, expiresInSeconds: Long?): Result<SiteProfile> = runCatching {
        caller.retryNow()
        val viewer = caller.call { api.viewer(token) }
        val stored = StoredAniListToken(token, expiresInSeconds?.let { now() + it * 1000 } ?: 0L)
        credentials.putSession(CREDENTIAL_ID, json.encodeToString(StoredAniListToken.serializer(), stored))
        val profile = SiteProfile(viewer.id, viewer.name, viewer.avatarUrl)
        store.setAccount(json.encodeToString(SiteProfile.serializer(), profile))
        keep(viewer)
        _expired.value = false
        profile
    }

    /** Forgets the sign-in and everything kept about AniList. Your lists on AniList stay as they are. */
    suspend fun disconnect() {
        credentials.removeSession(CREDENTIAL_ID)
        store.clear()
        _expired.value = false
    }

    suspend fun <T> call(block: suspend (token: String) -> T): T {
        val saved = load() ?: throw SiteSignedOutException(ReadingSite.ANILIST.label)
        if (saved.expiresAt in 1..now()) {
            _expired.value = true
            throw AniListAuthException()
        }
        return try {
            caller.call { block(saved.access) }
        } catch (e: AniListAuthException) {
            _expired.value = true
            throw e
        }
    }

    /** "POINT_10", "POINT_5"…, as last read from AniList; null until known. */
    suspend fun scoreFormat(): String? = store.record(OPTION, SCORE_FORMAT)

    /** Your own manga lists on AniList, as last read. */
    suspend fun customLists(): List<String> =
        store.record(OPTION, CUSTOM_LISTS)?.let { runCatching { json.decodeFromString<List<String>>(it) }.getOrNull() }.orEmpty()

    /** Asks AniList again for the score format and own lists (they change on anilist.co). */
    suspend fun refreshViewer(): AniListViewer = call { api.viewer(it) }.also { keep(it) }

    internal suspend fun keepCustomLists(names: List<String>) =
        store.setRecord(OPTION, CUSTOM_LISTS, json.encodeToString(names))

    private suspend fun keep(viewer: AniListViewer) {
        store.setRecord(OPTION, SCORE_FORMAT, viewer.scoreFormat)
        keepCustomLists(viewer.customLists)
    }

    private suspend fun load(): StoredAniListToken? =
        credentials.getSession(CREDENTIAL_ID)?.let { runCatching { json.decodeFromString<StoredAniListToken>(it) }.getOrNull() }

    companion object {
        const val CREDENTIAL_ID = "anilist"
        private const val OPTION = "option"
        private const val SCORE_FORMAT = "score_format"
        private const val CUSTOM_LISTS = "custom_lists"
    }
}

/**
 * issue #603 — the pure part of an AniList push. AniList keeps one entry per series like
 * MyAnimeList, so the same rules decide what a volume may change ([MalPlan]): this turns
 * AniList's entry into MyAnimeList's terms, asks [MalPlan.update], and turns the answer back.
 * Scores go as `scoreRaw` out of 100 (MyAnimeList's 1–10 times ten), which AniList shows in
 * the reader's own format.
 */
object AniListPlan {

    fun statusFor(status: MalStatus?): AniListStatus? = when (status) {
        MalStatus.READING -> AniListStatus.CURRENT
        MalStatus.COMPLETED -> AniListStatus.COMPLETED
        MalStatus.ON_HOLD -> AniListStatus.PAUSED
        MalStatus.DROPPED -> AniListStatus.DROPPED
        MalStatus.PLAN_TO_READ -> AniListStatus.PLANNING
        null -> null
    }

    fun malStatusOf(status: AniListStatus?): MalStatus? = when (status) {
        AniListStatus.CURRENT, AniListStatus.REPEATING -> MalStatus.READING
        AniListStatus.COMPLETED -> MalStatus.COMPLETED
        AniListStatus.PAUSED -> MalStatus.ON_HOLD
        AniListStatus.DROPPED -> MalStatus.DROPPED
        AniListStatus.PLANNING -> MalStatus.PLAN_TO_READ
        null -> null
    }

    /** AniList's entry as MyAnimeList would have it; a score out of 100 rounds to 1–10. */
    fun asMal(entry: AniListEntry?): MalListStatus? = entry?.let {
        MalListStatus(
            status = malStatusOf(it.status),
            score = if (it.score <= 0) 0 else ((it.score + 5) / 10).coerceIn(1, 10),
            volumesRead = it.progressVolumes,
            chaptersRead = it.progress,
            rereading = it.status == AniListStatus.REPEATING,
            tags = emptyList(),
            updatedAt = null,
        )
    }

    /** What to send so AniList says at least [target]; null when it already does. */
    fun update(target: MalPushed, current: AniListEntry?): AniListEntryUpdate? {
        val change = MalPlan.update(target, asMal(current)) ?: return null
        return AniListEntryUpdate(
            status = statusFor(change.status),
            scoreRaw = change.score?.let { it * 10 },
            progress = change.chaptersRead,
            progressVolumes = change.volumesRead,
        )
    }

    /** AniList's word for a status, as the app shows it. */
    fun label(status: AniListStatus?): String? = when (status) {
        AniListStatus.CURRENT -> "Reading"
        AniListStatus.REPEATING -> "Rereading"
        AniListStatus.PLANNING -> "Planning"
        AniListStatus.COMPLETED -> "Completed"
        AniListStatus.PAUSED -> "Paused"
        AniListStatus.DROPPED -> "Dropped"
        null -> null
    }

    /** A score out of 100 in the reader's format: "90", "9", "8.5", "4★", "Liked"; null for none. */
    fun scoreText(score: Int, format: String?): String? {
        if (score <= 0) return null
        return when (format) {
            "POINT_100" -> score.toString()
            "POINT_10_DECIMAL" -> if (score % 10 == 0) "${score / 10}" else "${score / 10}.${score % 10}"
            "POINT_5" -> "${((score + 10) / 20).coerceIn(1, 5)}★"
            "POINT_3" -> when {
                score >= 70 -> "Liked"
                score >= 40 -> "Okay"
                else -> "Disliked"
            }
            else -> ((score + 5) / 10).coerceIn(1, 10).toString()
        }
    }

    /** The end-of-book card's line: "Reading · 6 of 12 volumes · 48 chapters · score 9". */
    fun endLine(target: MalPushed, totalVolumes: Int?, format: String?): String = listOfNotNull(
        label(statusFor(target.status)),
        target.volumes?.let { v ->
            val of = totalVolumes?.takeIf { it > 0 }?.let { " of $it" }.orEmpty()
            if (v == 1 && of.isEmpty()) "1 volume" else "$v$of volumes"
        },
        target.chapters?.let { if (it == 1) "1 chapter" else "$it chapters" },
        target.score?.let { s -> scoreText(s * 10, format)?.let { "score $it" } },
    ).joinToString(" · ").ifEmpty { "Nothing new to send" }

    /**
     * Matching: AniList's manga for a series. AniList's search is sorted by match already, so
     * the first with the same title (and an author in common, when both know them) wins.
     */
    fun best(series: String, authors: List<String>, hits: List<AniListManga>): AniListManga? {
        val wanted = HardcoverRules.normalizeTitle(series)
        if (wanted.isBlank()) return null
        val names = HardcoverRules.surnames(authors)
        val byAuthor = hits.filter { hit -> names.isEmpty() || hit.authors.isEmpty() || HardcoverRules.surnames(hit.authors).any { it in names } }
        fun titles(hit: AniListManga) = listOfNotNull(hit.title, hit.englishTitle) + hit.synonyms
        // The whole title first, so a spin-off ("Berserk: The Prototype") never beats the series.
        val whole = plain(series)
        return byAuthor.firstOrNull { hit -> titles(hit).any { plain(it) == whole } }
            ?: byAuthor.firstOrNull { hit -> titles(hit).any { HardcoverRules.normalizeTitle(it) == wanted } }
    }

    private fun plain(title: String) =
        title.lowercase().filter { it.isLetterOrDigit() || it.isWhitespace() }.split(Regex("\\s+")).filter { it.isNotBlank() }.joinToString(" ")
}

/**
 * issue #603 — one-way sync from your servers to AniList, beside MyAnimeList's (decision 8: a
 * volume goes to both when both are connected). It hears the same things [MalSync] does and
 * keeps its own matches and what was last sent. A series finds its AniList entry from its
 * MyAnimeList match first (AniList knows every manga's MyAnimeList id), else by title.
 */
class AniListSync(
    private val api: AniListUserApi,
    private val account: AniListAccount,
    private val matches: SiteMatches,
    /** The series' MyAnimeList id, when MyAnimeList has matched it. */
    private val malMatch: suspend (seriesKey: String) -> Int?,
    private val serverRepository: ServerRepository,
    private val catalogRepository: CatalogRepository,
    private val progressRepository: ReadingProgressRepository,
    private val scope: CoroutineScope,
    private val now: () -> Long,
    private val progressQuietMillis: Long = 60_000,
) : SiteListener {
    private val json = Json { ignoreUnknownKeys = true }
    private val perSeries = mutableMapOf<String, Mutex>()
    private val lockLock = Mutex()
    private val progressJobs = mutableMapOf<String, Job>()

    private val _run = MutableStateFlow<HardcoverSyncRun>(HardcoverSyncRun.Idle)
    val run: StateFlow<HardcoverSyncRun> = _run.asStateFlow()

    fun start() {
        scope.launch {
            var previous: Map<String, ReadingProgress>? = null
            progressRepository.observeAll().collect { rows ->
                val before = previous
                previous = rows
                if (before == null || !account.isConnected()) return@collect
                rows.values.filter { row ->
                    row.percent != null && row.percent != before[row.key]?.percent && now() - row.updatedAt < RECENT_MILLIS
                }.forEach { row ->
                    val key = SiteMatches.key(row.serverId, row.bookId)
                    progressJobs.remove(key)?.cancel()
                    progressJobs[key] = scope.launch(SiteBackground) {
                        delay(progressQuietMillis)
                        push(row.serverId, row.bookId) { it }
                    }
                }
            }
        }
    }

    override fun onStatus(copies: List<Pair<String, String>>, status: ReadingStatus) = copies.distinct().forEach { (s, b) ->
        scope.launch(SiteBackground) { push(s, b) { it.copy(status = status) } }
    }

    override fun onRating(copies: List<Pair<String, String>>, rating: Int) = copies.distinct().forEach { (s, b) ->
        scope.launch(SiteBackground) { push(s, b) { it.copy(stars = rating.toDouble()) } }
    }

    override suspend fun endPreview(serverId: String, detail: BookDetail): SiteEndPreview? {
        if (!account.usable()) return null
        val switches = switches()
        if (!switches.status && !switches.progress && !switches.ratings) return null
        val server = serverRepository.get(serverId)?.takeIf { it.enabled } ?: return null
        if (!SiteRules.isMangaCandidate(server.type, detail.summary)) return null
        val series = SiteRules.seriesName(detail.summary)
        val match = try {
            matchFor(MalSync.seriesKey(serverId, series), series, server.displayName, serverId, detail)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            return null
        }
        val id = match.id ?: return SiteEndPreview(ReadingSite.ANILIST, found = false)
        val title = detail.summary.title
        val volume = SiteRules.volumeOf(title, detail.summary.seriesIndex)
        val chapter = SiteRules.chapterOf(title)
        val format = account.scoreFormat()
        fun target(stars: Int?) = MalPlan.target(ReadingStatus.READ, (stars ?: detail.rating)?.toDouble(), volume, chapter, match.volumes, switches)
        return SiteEndPreview(
            site = ReadingSite.ANILIST,
            found = true,
            line = { stars -> AniListPlan.endLine(target(stars), match.volumes, format) },
            webUrl = AniListOAuth.mangaUrl(id),
        )
    }

    override fun onEnd(serverId: String, detail: BookDetail, rating: Int?) {
        scope.launch(SiteBackground) {
            push(serverId, detail.summary.id, known = detail) { MalSync.Desired(ReadingStatus.READ, rating?.toDouble() ?: it.stars) }
        }
    }

    suspend fun onDetails(serverId: String, detail: BookDetail): Boolean =
        push(serverId, detail.summary.id, known = detail) { it } == MalSync.PushResult.SENT

    fun pushNow(serverId: String, bookId: String) {
        scope.launch(SiteBackground) { push(serverId, bookId) { it } }
    }

    /** Sync now: every manga volume the app has progress for. */
    suspend fun syncNow() = withContext(SiteBackground) {
        if (_run.value is HardcoverSyncRun.Running) return@withContext
        account.caller.retryNow()
        runCatching { account.refreshViewer() }
        val rows = progressRepository.observeAll().first().values.toList()
        val seen = mutableMapOf<Int, AniListEntry?>()
        var sent = 0
        var notFound = 0
        var failed = 0
        var problem: String? = null
        val servers = linkedMapOf<String, SyncServerTrouble>()
        _run.value = HardcoverSyncRun.Running(0, rows.size)
        rows.forEachIndexed { index, row ->
            var error: Throwable? = null
            var unread: SyncServerProblem? = null
            when (push(row.serverId, row.bookId, seen = seen, onError = { error = it }, onServer = { unread = it }) { it }) {
                MalSync.PushResult.SENT -> sent++
                MalSync.PushResult.NOT_FOUND -> notFound++
                MalSync.PushResult.SKIPPED -> {}
                MalSync.PushResult.SERVER -> unread?.let { p ->
                    SyncRunText.count(servers, row.serverId, serverRepository.get(row.serverId)?.displayName ?: "A server", p)
                }
                MalSync.PushResult.FAILED -> {
                    failed++
                    error?.let { e ->
                        problem = problem ?: SiteErrors.describe(e)
                        if (SiteErrors.isUnreachable(e) || SiteErrors.isSignedOut(e)) {
                            _run.value = HardcoverSyncRun.Finished(
                                sent, notFound, failed + rows.size - index - 1, problem, stopped = true, servers = servers.values.toList(),
                            )
                            return@withContext
                        }
                    }
                }
            }
            _run.value = HardcoverSyncRun.Running(index + 1, rows.size)
        }
        account.store.setLastSyncAt(now())
        _run.value = HardcoverSyncRun.Finished(sent, notFound, failed, problem, servers = servers.values.toList())
    }

    internal suspend fun push(
        serverId: String,
        bookId: String,
        known: BookDetail? = null,
        seen: MutableMap<Int, AniListEntry?>? = null,
        onError: (Throwable) -> Unit = {},
        onServer: (SyncServerProblem) -> Unit = {},
        change: (MalSync.Desired) -> MalSync.Desired,
    ): MalSync.PushResult = try {
        pushOne(serverId, bookId, known, seen, onServer, change)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Logger.w("AniListSync", "push failed: ${e.message}")
        onError(e)
        MalSync.PushResult.FAILED
    }

    private suspend fun pushOne(
        serverId: String,
        bookId: String,
        known: BookDetail?,
        seen: MutableMap<Int, AniListEntry?>?,
        onServer: (SyncServerProblem) -> Unit,
        change: (MalSync.Desired) -> MalSync.Desired,
    ): MalSync.PushResult {
        if (!account.usable()) return MalSync.PushResult.SKIPPED
        val switches = switches()
        if (!switches.status && !switches.progress && !switches.ratings) return MalSync.PushResult.SKIPPED
        val server = serverRepository.get(serverId)?.takeIf { it.enabled } ?: return MalSync.PushResult.SKIPPED
        val detail = known ?: when (val outcome = catalogRepository.detail(serverId, bookId)) {
            is Outcome.Success -> outcome.value
            is Outcome.Failure -> return SyncRunText.problemOf(outcome.error)
                ?.let { onServer(it); MalSync.PushResult.SERVER } ?: MalSync.PushResult.SKIPPED
        }
        if (!SiteRules.isMangaCandidate(server.type, detail.summary)) return MalSync.PushResult.SKIPPED
        val desired = change(MalSync.Desired(detail.readingStatus, detail.rating?.toDouble()))
        if (desired.status == null && desired.stars == null) return MalSync.PushResult.SKIPPED
        val series = SiteRules.seriesName(detail.summary)
        val seriesKey = MalSync.seriesKey(serverId, series)
        return lockFor(seriesKey).withLock {
            val match = matchFor(seriesKey, series, server.displayName, serverId, detail)
            val id = match.id ?: return@withLock MalSync.PushResult.NOT_FOUND
            val title = detail.summary.title
            val target = MalPlan.target(
                desired.status, desired.stars,
                SiteRules.volumeOf(title, detail.summary.seriesIndex), SiteRules.chapterOf(title),
                match.volumes, switches,
            )
            val bookKey = SiteMatches.key(serverId, bookId)
            val pushed = matches.pushed(bookKey)?.let { runCatching { json.decodeFromString<MalPushed>(it) }.getOrNull() }
            if (pushed == target) return@withLock MalSync.PushResult.SKIPPED
            val current = if (seen != null && id in seen) seen[id] else account.call { api.manga(it, id) }?.entry
            val update = AniListPlan.update(target, current)
            if (update == null) {
                seen?.put(id, current)
                matches.setPushed(bookKey, json.encodeToString(MalPushed.serializer(), target))
                return@withLock MalSync.PushResult.SKIPPED
            }
            val after = account.call { api.save(it, id, update) }
            seen?.put(id, after)
            matches.setPushed(bookKey, json.encodeToString(MalPushed.serializer(), target))
            MalSync.PushResult.SENT
        }
    }

    /**
     * The series' AniList match: kept, or found now — from its MyAnimeList match when there is
     * one, else by searching AniList for its name (decision 5).
     */
    suspend fun matchFor(seriesKey: String, series: String, serverName: String?, serverId: String, detail: BookDetail): SiteMatch {
        matches.fresh(seriesKey)?.let { return it }
        val hit: AniListManga? = malMatch(seriesKey)?.let { malId -> account.call { api.mangaByMalId(it, malId) } }
            ?: if (series.length < 3) null else {
                AniListPlan.best(series, detail.summary.authors, account.call { api.search(it, series.take(64), 10) })
            }
        val match = SiteMatch(
            id = hit?.id, siteTitle = hit?.title, volumes = hit?.volumes,
            title = series, author = detail.summary.authors.firstOrNull(), serverName = serverName,
            serverId = serverId, bookId = detail.summary.id, coverUrl = detail.summary.coverUrl,
        )
        matches.save(seriesKey, match)
        return match
    }

    private suspend fun switches() = MalSwitches(
        status = account.store.switch(SiteSwitch.STATUS).first(),
        progress = account.store.switch(SiteSwitch.PROGRESS).first(),
        ratings = account.store.switch(SiteSwitch.RATINGS).first(),
    )

    private suspend fun lockFor(key: String): Mutex = lockLock.withLock { perSeries.getOrPut(key) { Mutex() } }

    private companion object {
        const val RECENT_MILLIS = 10 * 60 * 1000L
    }
}

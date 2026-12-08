package net.dexxicon.reader.core.data.sites

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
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
import net.dexxicon.reader.core.data.hardcover.SyncServerTrouble
import net.dexxicon.reader.core.data.hardcover.SyncServerProblem
import net.dexxicon.reader.core.data.hardcover.SyncRunText
import net.dexxicon.reader.core.model.BookDetail
import net.dexxicon.reader.core.model.ReadingProgress
import net.dexxicon.reader.core.model.ReadingStatus
import net.dexxicon.reader.core.serverapi.mal.MalApi
import net.dexxicon.reader.core.serverapi.mal.MalListStatus
import net.dexxicon.reader.core.serverapi.mal.MalManga
import net.dexxicon.reader.core.serverapi.mal.MalOAuth
import net.dexxicon.reader.core.serverapi.mal.MalStatus
import net.dexxicon.reader.core.serverapi.mal.MalStatusUpdate

/** Which switches on Settings › MyAnimeList are on. */
data class MalSwitches(val status: Boolean = true, val progress: Boolean = true, val ratings: Boolean = true)

/** What one server volume says about its series, as MyAnimeList keeps it. */
@Serializable
data class MalPushed(
    val status: MalStatus? = null,
    val score: Int? = null,
    val volumes: Int? = null,
    val chapters: Int? = null,
)

/**
 * issue #585 — the pure part of a MyAnimeList push. MAL keeps one entry per SERIES, so each
 * server volume can only move its series forward: volumes and chapters read never go down, a
 * Completed series isn't put back to Reading by rereading an early volume, and a series you're
 * reading isn't put back to Plan to read.
 */
internal object MalPlan {

    fun target(
        status: ReadingStatus?,
        stars: Double?,
        volume: Int?,
        chapter: Int?,
        totalVolumes: Int?,
        switches: MalSwitches,
    ): MalPushed {
        val last = volume != null && totalVolumes != null && totalVolumes > 0 && volume >= totalVolumes
        val finished = status == ReadingStatus.READ
        val reading = status == ReadingStatus.READING || status == ReadingStatus.REREADING
        fun upTo(n: Int?) = when {
            n == null -> null
            finished -> n
            reading -> (n - 1).takeIf { it > 0 }
            else -> null
        }
        return MalPushed(
            status = if (switches.status) SiteRules.malStatusFor(status, last) else null,
            score = if (switches.ratings) SiteRules.malScore(stars) else null,
            volumes = if (switches.progress) upTo(volume) else null,
            chapters = if (switches.progress) upTo(chapter) else null,
        )
    }

    /** The end-of-book card's line: "Reading · 6 of 12 volumes · 48 chapters · score 8". */
    fun endLine(target: MalPushed, totalVolumes: Int?): String = listOfNotNull(
        SiteRules.malStatusLabel(target.status),
        target.volumes?.let { v ->
            val of = totalVolumes?.takeIf { it > 0 }?.let { " of $it" }.orEmpty()
            if (v == 1 && of.isEmpty()) "1 volume" else "$v$of volumes"
        },
        target.chapters?.let { if (it == 1) "1 chapter" else "$it chapters" },
        target.score?.let { "score $it" },
    ).joinToString(" · ").ifEmpty { "Nothing new to send" }

    /** The fields to send so MAL says at least [target]; null when it already does. */
    fun update(target: MalPushed, current: MalListStatus?): MalStatusUpdate? {
        val status = target.status?.takeIf { wanted ->
            val now = current?.status
            when {
                now == null -> true
                now == wanted -> false
                now == MalStatus.COMPLETED && (wanted == MalStatus.READING || wanted == MalStatus.PLAN_TO_READ) -> false
                wanted == MalStatus.PLAN_TO_READ -> false
                else -> true
            }
        }
        // Nothing puts a series on the list but a status.
        if (current?.status == null && status == null) return null
        val volumes = target.volumes?.takeIf { it > (current?.volumesRead ?: 0) }
        val chapters = target.chapters?.takeIf { it > (current?.chaptersRead ?: 0) }
        val score = target.score?.takeIf { it != current?.score }
        if (status == null && volumes == null && chapters == null && score == null) return null
        return MalStatusUpdate(status = status, score = score, volumesRead = volumes, chaptersRead = chapters)
    }
}

/**
 * issue #585 — one-way sync from your servers to MyAnimeList, like Hardcover's (the server
 * wins). A manga volume is sent when you change its status or stars in the app, when you read
 * it (a minute after you stop), when you open its details, and on Sync now. MAL keeps one
 * entry per series; [MalPlan] decides what a volume may change on it.
 */
class MalSync(
    private val api: MalApi,
    private val account: MalAccount,
    private val matches: SiteMatches,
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
        if (!account.isConnected() || account.expired.value) return null
        val switches = switches()
        if (!switches.status && !switches.progress && !switches.ratings) return null
        val server = serverRepository.get(serverId)?.takeIf { it.enabled } ?: return null
        if (!SiteRules.isMangaCandidate(server.type, detail.summary)) return null
        val series = SiteRules.seriesName(detail.summary)
        val match = try {
            matchFor(seriesKey(serverId, series), series, server.displayName, serverId, detail)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            return null
        }
        val malId = match.id ?: return SiteEndPreview(ReadingSite.MYANIMELIST, found = false)
        val title = detail.summary.title
        val volume = SiteRules.volumeOf(title, detail.summary.seriesIndex)
        val chapter = SiteRules.chapterOf(title)
        fun target(stars: Int?) = MalPlan.target(ReadingStatus.READ, (stars ?: detail.rating)?.toDouble(), volume, chapter, match.volumes, switches)
        return SiteEndPreview(
            site = ReadingSite.MYANIMELIST,
            found = true,
            line = { stars -> MalPlan.endLine(target(stars), match.volumes) },
            score = { stars -> target(stars).score },
            webUrl = MalOAuth.mangaUrl(malId),
        )
    }

    override fun onEnd(serverId: String, detail: BookDetail, rating: Int?) {
        scope.launch(SiteBackground) {
            push(serverId, detail.summary.id, known = detail) { Desired(ReadingStatus.READ, rating?.toDouble() ?: it.stars) }
        }
    }

    suspend fun onDetails(serverId: String, detail: BookDetail): Boolean =
        push(serverId, detail.summary.id, known = detail) { it } == PushResult.SENT

    fun pushNow(serverId: String, bookId: String) {
        scope.launch(SiteBackground) { push(serverId, bookId) { it } }
    }

    /** Sync now: every manga volume the app has progress for. */
    suspend fun syncNow() = withContext(SiteBackground) {
        if (_run.value is HardcoverSyncRun.Running) return@withContext
        account.caller.retryNow()
        val rows = progressRepository.observeAll().first().values.toList()
        val seen = mutableMapOf<Int, MalListStatus?>()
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
                PushResult.SENT -> sent++
                PushResult.NOT_FOUND -> notFound++
                PushResult.SKIPPED -> {}
                // issue #600 — your server, not MyAnimeList: say which one, and don't count it as a failed send.
                PushResult.SERVER -> unread?.let { p ->
                    SyncRunText.count(servers, row.serverId, serverRepository.get(row.serverId)?.displayName ?: "A server", p)
                }
                PushResult.FAILED -> {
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

    /** What the server says about a volume, before [MalPlan] turns it into MAL's terms. */
    data class Desired(val status: ReadingStatus?, val stars: Double?)

    /** [SERVER]: the book couldn't be read from your own server (issue #600). */
    internal enum class PushResult { SENT, SKIPPED, NOT_FOUND, FAILED, SERVER }

    internal suspend fun push(
        serverId: String,
        bookId: String,
        known: BookDetail? = null,
        seen: MutableMap<Int, MalListStatus?>? = null,
        onError: (Throwable) -> Unit = {},
        onServer: (SyncServerProblem) -> Unit = {},
        change: (Desired) -> Desired,
    ): PushResult = try {
        pushOne(serverId, bookId, known, seen, onServer, change)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Logger.w("MalSync", "push failed: ${e.message}")
        onError(e)
        PushResult.FAILED
    }

    private suspend fun pushOne(
        serverId: String,
        bookId: String,
        known: BookDetail?,
        seen: MutableMap<Int, MalListStatus?>?,
        onServer: (SyncServerProblem) -> Unit,
        change: (Desired) -> Desired,
    ): PushResult {
        if (!account.isConnected() || account.expired.value) return PushResult.SKIPPED
        val switches = switches()
        if (!switches.status && !switches.progress && !switches.ratings) return PushResult.SKIPPED
        val server = serverRepository.get(serverId)?.takeIf { it.enabled } ?: return PushResult.SKIPPED
        val detail = known ?: when (val outcome = catalogRepository.detail(serverId, bookId)) {
            is Outcome.Success -> outcome.value
            is Outcome.Failure -> return SyncRunText.problemOf(outcome.error)
                ?.let { onServer(it); PushResult.SERVER } ?: PushResult.SKIPPED
        }
        if (!SiteRules.isMangaCandidate(server.type, detail.summary)) return PushResult.SKIPPED
        val desired = change(Desired(detail.readingStatus, detail.rating?.toDouble()))
        if (desired.status == null && desired.stars == null) return PushResult.SKIPPED
        val series = SiteRules.seriesName(detail.summary)
        val seriesKey = seriesKey(serverId, series)
        return lockFor(seriesKey).withLock {
            val match = matchFor(seriesKey, series, server.displayName, serverId, detail)
            val malId = match.id ?: return@withLock PushResult.NOT_FOUND
            val title = detail.summary.title
            val target = MalPlan.target(
                desired.status, desired.stars,
                SiteRules.volumeOf(title, detail.summary.seriesIndex), SiteRules.chapterOf(title),
                match.volumes, switches,
            )
            val bookKey = SiteMatches.key(serverId, bookId)
            val pushed = matches.pushed(bookKey)?.let { runCatching { json.decodeFromString<MalPushed>(it) }.getOrNull() }
            if (pushed == target) return@withLock PushResult.SKIPPED
            val current = if (seen != null && malId in seen) seen[malId] else account.call { api.manga(it, malId) }.myStatus
            val update = MalPlan.update(target, current)
            if (update == null) {
                seen?.put(malId, current)
                matches.setPushed(bookKey, json.encodeToString(MalPushed.serializer(), target))
                return@withLock PushResult.SKIPPED
            }
            val after = account.call { api.updateMyStatus(it, malId, update) }
            seen?.put(malId, after)
            matches.setPushed(bookKey, json.encodeToString(MalPushed.serializer(), target))
            PushResult.SENT
        }
    }

    /** The series' match, from the cache or found now by searching its name. */
    suspend fun matchFor(seriesKey: String, series: String, serverName: String?, serverId: String, detail: BookDetail): SiteMatch {
        matches.fresh(seriesKey)?.let { return it }
        val hit: MalManga? = if (series.length < 3) null else {
            SiteRules.bestManga(series, detail.summary.authors, account.call { api.search(it, series.take(64), 10) })
        }
        val match = SiteMatch(
            id = hit?.id, siteTitle = hit?.title, volumes = hit?.volumes?.takeIf { it > 0 },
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

    companion object {
        private const val RECENT_MILLIS = 10 * 60 * 1000L

        /** MyAnimeList matches are per series: the server plus the series' name, reduced. */
        fun seriesKey(serverId: String, series: String) = SiteMatches.key(serverId, "series:" + HardcoverRules.normalizeTitle(series))
    }
}

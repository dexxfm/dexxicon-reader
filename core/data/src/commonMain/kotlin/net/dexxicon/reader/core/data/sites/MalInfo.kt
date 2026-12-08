package net.dexxicon.reader.core.data.sites

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import net.dexxicon.reader.core.data.ServerRepository
import net.dexxicon.reader.core.data.hardcover.HardcoverLoad
import net.dexxicon.reader.core.data.social.SocialEntry
import net.dexxicon.reader.core.data.social.SocialKind
import net.dexxicon.reader.core.data.social.SocialLibraryLink
import net.dexxicon.reader.core.data.social.SocialPerson
import net.dexxicon.reader.core.data.social.SocialSource
import net.dexxicon.reader.core.data.social.SocialVerb
import net.dexxicon.reader.core.model.BookDetail
import net.dexxicon.reader.core.model.BookSummary
import net.dexxicon.reader.core.serverapi.mal.JikanApi
import net.dexxicon.reader.core.serverapi.mal.JikanReview
import net.dexxicon.reader.core.serverapi.mal.MalApi
import net.dexxicon.reader.core.serverapi.mal.MalListEntry
import net.dexxicon.reader.core.serverapi.mal.MalOAuth
import net.dexxicon.reader.core.serverapi.mal.MalRankingType
import net.dexxicon.reader.core.serverapi.mal.MalStatus
import net.dexxicon.reader.core.serverapi.mal.MalStatusUpdate

/** The MyAnimeList part of a manga's details. */
data class MalSeriesPanel(
    /** "Reading, vol. 6, ch. 48"; null when the series isn't on your list. */
    val yourStatus: String?,
    /** Your score out of 10; null without one. */
    val yourScore: Int?,
    /** "8.71 mean · #142 · 312k readers". */
    val stats: String?,
    /** The most helpful reviews, or empty when Reviews and friends is off. */
    val reviews: List<JikanReview>,
    val url: String,
    val reviewsUrl: String,
    /** issue #597 — why the reviews couldn't be read (Jikan down); the rest still shows. */
    val reviewsProblem: String? = null,
)

/** One of your MyAnimeList status lists, as Collections shows it. */
data class MalListSummary(val status: MalStatus, val count: Int, val onServers: Int)

/** A series in a MyAnimeList list or ranking: on one of your servers, or only on MAL. */
data class SiteItem(
    val id: Int,
    val title: String,
    val coverUrl: String?,
    /** "#3", "Out Wed 10 Dec", "Score 9"; shown under the title. */
    val note: String? = null,
    /** Where it is on your servers; null when only on the site. */
    val library: SocialLibraryLink? = null,
    val webUrl: String,
    val read: Boolean = false,
)

/** A collection copied to MyAnimeList as a tag (issue #585, board 9). */
@Serializable
data class MalTagCopy(
    val tag: String,
    val serverId: String,
    val groupId: String,
    val groupName: String,
    /** The group's [net.dexxicon.reader.core.model.BookGroupKind] name, to read it again. */
    val groupKind: String = "COLLECTION",
    val keepInStep: Boolean = true,
    /** The MAL ids that got the tag, so series that leave lose it. */
    val malIds: List<Int> = emptyList(),
)

/** What copying a collection found, before anything is sent. */
data class MalCopyPreview(val tag: String, val found: List<Pair<String, Int>>, val notFound: List<String>)

/**
 * issue #585 — what the app shows from MyAnimeList: a manga's panel on its details, your five
 * status lists for Collections, Top manga and friends' updates for Social, and copying a
 * collection to MAL as a tag. Reviews and friends come from Jikan, a community service that
 * reads MAL's public pages, since MAL's own API has neither.
 */
class MalInfo(
    private val api: MalApi,
    private val jikan: JikanApi,
    private val jikanCaller: SiteCaller,
    private val account: MalAccount,
    private val sync: MalSync,
    private val matches: SiteMatches,
    private val serverRepository: ServerRepository,
    private val now: () -> Long,
    private val keepMillis: Long = 5 * 60 * 1000L,
) {
    private val json = Json { ignoreUnknownKeys = true }
    private val lock = Mutex()
    private val panels = mutableMapOf<String, Pair<Long, MalSeriesPanel?>>()
    private val lists = mutableMapOf<MalStatus?, Pair<Long, List<MalListEntry>>>()

    private suspend fun connected() = account.isConnected() && !account.expired.value

    suspend fun seriesPanel(serverId: String, detail: BookDetail): HardcoverLoad<MalSeriesPanel?> {
        if (!connected()) return HardcoverLoad.Ready(null)
        val server = serverRepository.get(serverId) ?: return HardcoverLoad.Ready(null)
        if (!SiteRules.isMangaCandidate(server.type, detail.summary)) return HardcoverLoad.Ready(null)
        val series = SiteRules.seriesName(detail.summary)
        val key = MalSync.seriesKey(serverId, series)
        lock.withLock { panels[key]?.takeIf { now() - it.first < keepMillis }?.let { return HardcoverLoad.Ready(it.second) } }
        return attempt {
            val malId = sync.matchFor(key, series, server.displayName, serverId, detail).id
            val panel = if (malId == null) null else coroutineScope {
                val manga = async { account.call { api.manga(it, malId) } }
                val showReviews = account.store.switch(SiteSwitch.REVIEWS_AND_FRIENDS).first()
                // issue #597 — Jikan is a separate community service: when it's down, only the
                // reviews go missing, not your MyAnimeList entry.
                val reviews = async {
                    if (!showReviews) Result.success(emptyList())
                    else try {
                        Result.success(jikanCaller.call { jikan.reviews(malId) })
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        Result.failure(e)
                    }
                }
                val m = manga.await()
                val read = reviews.await()
                MalSeriesPanel(
                    yourStatus = m.myStatus?.let { s ->
                        val label = SiteRules.malStatusLabel(s.status) ?: return@let null
                        listOfNotNull(
                            label,
                            s.volumesRead.takeIf { it > 0 }?.let { "vol. $it" },
                            s.chaptersRead.takeIf { it > 0 }?.let { "ch. $it" },
                        ).joinToString(", ")
                    },
                    yourScore = m.myStatus?.score?.takeIf { it > 0 },
                    stats = listOfNotNull(
                        m.mean?.let { "${(it * 100).toInt() / 100.0} mean" },
                        m.rank?.let { "#$it" },
                        m.members?.let { "${compact(it)} readers" },
                    ).joinToString(" · ").ifBlank { null },
                    reviews = read.getOrDefault(emptyList()).sortedByDescending { it.reactions }.take(3),
                    url = MalOAuth.mangaUrl(malId),
                    reviewsUrl = MalOAuth.reviewsUrl(malId),
                    reviewsProblem = read.exceptionOrNull()?.let { JIKAN_DOWN },
                )
            }
            // A panel missing its reviews isn't kept, so the next visit asks Jikan again.
            if (panel?.reviewsProblem == null) lock.withLock { panels[key] = now() to panel }
            panel
        }
    }

    suspend fun forget(serverId: String, detail: BookDetail) = lock.withLock {
        panels.remove(MalSync.seriesKey(serverId, SiteRules.seriesName(detail.summary)))
    }

    /** Your five status lists, for Library › Collections; empty when off or not connected. */
    suspend fun listSummaries(): HardcoverLoad<List<MalListSummary>> {
        if (!connected() || !account.store.switch(SiteSwitch.IN_COLLECTIONS).first()) return HardcoverLoad.Ready(emptyList())
        return attempt {
            val all = list(null)
            val mine = matches.byId()
            MalStatus.entries.map { status ->
                val entries = all.filter { it.status.status == status }
                MalListSummary(status, entries.size, entries.count { it.manga.id in mine })
            }
        }
    }

    /** One status list as a grid, recently updated first. */
    suspend fun listItems(status: MalStatus): HardcoverLoad<List<SiteItem>> = attempt {
        val links = links()
        list(null).filter { it.status.status == status }.map { entry ->
            SiteItem(
                id = entry.manga.id,
                title = entry.manga.title,
                coverUrl = entry.manga.coverUrl,
                note = entry.status.score.takeIf { it > 0 }?.let { "Score $it" },
                library = links[entry.manga.id],
                webUrl = MalOAuth.mangaUrl(entry.manga.id),
                read = entry.status.status == MalStatus.COMPLETED,
            )
        }
    }

    /** Social › MyAnimeList: MAL's rankings, like Hardcover's Trending. */
    suspend fun ranking(type: MalRankingType): HardcoverLoad<List<SiteItem>> = attempt {
        val links = links()
        account.call { api.ranking(it, type, limit = 30) }.map { r ->
            SiteItem(r.manga.id, r.manga.title, r.manga.coverUrl, "#${r.rank}", links[r.manga.id], MalOAuth.mangaUrl(r.manga.id))
        }
    }

    /**
     * issue #585 — friends' latest manga, for Social. MAL's API has no friends, so they're read
     * from your public profile through Jikan, a few friends at a time to keep to its limits.
     */
    suspend fun friendsFeed(): List<SocialEntry> {
        if (!connected() || !account.store.switch(SiteSwitch.REVIEWS_AND_FRIENDS).first()) return emptyList()
        val me = account.profile.value?.name ?: return emptyList()
        val links = links()
        val source = SocialSource.MyAnimeList
        val friends = jikanCaller.call { jikan.friends(me) }.take(MAX_FRIENDS)
        return friends.flatMap { friend ->
            val updates = runCatching { jikanCaller.call { jikan.mangaUpdates(friend.username) } }.getOrDefault(emptyList())
            val person = SocialPerson(SocialKind.MYANIMELIST, friend.username, friend.username, handle = friend.username, avatarUrl = friend.avatarUrl)
            updates.take(3).mapNotNull { u ->
                val verb = when (MalStatus.fromApi(u.status?.lowercase()?.replace(' ', '_')) ?: statusFromLabel(u.status)) {
                    MalStatus.READING -> SocialVerb.READING
                    MalStatus.COMPLETED -> SocialVerb.FINISHED
                    MalStatus.PLAN_TO_READ -> SocialVerb.WANTS
                    MalStatus.ON_HOLD -> SocialVerb.ON_HOLD
                    MalStatus.DROPPED -> SocialVerb.DROPPED
                    null -> return@mapNotNull null
                }
                SocialEntry(
                    key = "mal:${friend.username}:${u.mangaId}",
                    person = person,
                    verb = verb,
                    title = u.title,
                    author = null,
                    coverUrl = u.coverUrl,
                    rating = u.score?.takeIf { it > 0 }?.let { it / 2.0 },
                    text = null,
                    spoilers = false,
                    at = u.date,
                    progress = null,
                    bookKey = "mal:${u.mangaId}",
                    webUrl = MalOAuth.mangaUrl(u.mangaId),
                    library = links[u.mangaId],
                    source = source,
                    detail = listOfNotNull(
                        u.chaptersRead?.takeIf { it > 0 }?.let { "Chapter $it" },
                        u.score?.takeIf { it > 0 }?.let { "Scored $it" },
                    ).firstOrNull(),
                )
            }
        }.sortedByDescending { it.sortKey }
    }

    private fun statusFromLabel(label: String?): MalStatus? = when (label?.lowercase()?.trim()) {
        "reading" -> MalStatus.READING
        "completed" -> MalStatus.COMPLETED
        "on-hold", "on hold" -> MalStatus.ON_HOLD
        "dropped" -> MalStatus.DROPPED
        "plan to read" -> MalStatus.PLAN_TO_READ
        else -> null
    }

    /** Find on Not found on MyAnimeList. */
    suspend fun search(text: String): HardcoverLoad<List<SiteCandidate>> = attempt {
        account.caller.retryNow()
        account.call { api.search(it, text.trim().take(64), 10) }.map { m ->
            SiteCandidate(
                m.id, m.title,
                listOfNotNull(m.authors.firstOrNull(), m.volumes?.let { "$it volumes" }, m.members?.let { "${compact(it)} readers" }).joinToString(" · "),
                m.coverUrl, m.volumes,
            )
        }
    }

    /** "This one" from Find; the series' volumes sync from then on. */
    suspend fun pick(key: String, candidate: SiteCandidate) {
        matches.pick(key, candidate.id, candidate.title, volumes = candidate.volumes)
        lock.withLock { panels.remove(key) }
        matches.cached(key)?.let { m -> if (m.serverId != null && m.bookId != null) sync.pushNow(m.serverId, m.bookId) }
    }

    // ---- copying a collection as a tag

    /** Copies made, by "serverId::groupId". */
    suspend fun copies(): Map<String, MalTagCopy> = account.store.records(COPY).first()
        .mapNotNull { (k, v) -> runCatching { json.decodeFromString<MalTagCopy>(v) }.getOrNull()?.let { k to it } }.toMap()

    /** Board 9: what copying [books] (a collection's) would tag, found by series. */
    suspend fun previewCopy(serverId: String, groupName: String, books: List<BookSummary>): HardcoverLoad<MalCopyPreview> = attempt {
        val server = serverRepository.get(serverId)
        val bySeries = books.groupBy { SiteRules.seriesName(it) }
        val found = mutableListOf<Pair<String, Int>>()
        val notFound = mutableListOf<String>()
        bySeries.forEach { (series, seriesBooks) ->
            val book = seriesBooks.first()
            val key = MalSync.seriesKey(serverId, series)
            val id = sync.matchFor(key, series, server?.displayName, serverId, BookDetail(summary = book)).id
            if (id != null) found += series to id else notFound += series
        }
        MalCopyPreview(tagFor(groupName), found, notFound)
    }

    /**
     * Tags every found series with the collection's tag, adding any not on your list as Plan
     * to read. Their status and score are left alone. With [keepInStep], series that join or
     * leave the collection later get or lose the tag on Sync now.
     */
    suspend fun copy(
        serverId: String,
        groupId: String,
        groupName: String,
        preview: MalCopyPreview,
        keepInStep: Boolean,
        groupKind: String = "COLLECTION",
    ): Result<Int> = runCatching {
        val current = list(null).associateBy { it.manga.id }
        val ids = preview.found.map { it.second }.distinct()
        ids.forEach { id -> tag(id, preview.tag, current[id], add = true) }
        val record = MalTagCopy(preview.tag, serverId, groupId, groupName, groupKind, keepInStep, ids)
        account.store.setRecord(COPY, SiteMatches.key(serverId, groupId), json.encodeToString(MalTagCopy.serializer(), record))
        lock.withLock { lists.clear() }
        ids.size
    }

    /** Keeps a copied collection's tag in step with [ids], the series it holds now. */
    suspend fun keepInStep(copy: MalTagCopy, ids: List<Int>) {
        if (!copy.keepInStep) return
        val current = list(null).associateBy { it.manga.id }
        val added = ids - copy.malIds.toSet()
        val gone = copy.malIds - ids.toSet()
        added.forEach { tag(it, copy.tag, current[it], add = true) }
        gone.forEach { tag(it, copy.tag, current[it], add = false) }
        if (added.isNotEmpty() || gone.isNotEmpty()) {
            account.store.setRecord(
                COPY, SiteMatches.key(copy.serverId, copy.groupId),
                json.encodeToString(MalTagCopy.serializer(), copy.copy(malIds = ids)),
            )
        }
    }

    /**
     * Sync now's second half: each collection copied with Keep it in step is read again
     * ([books]; null when it can't be) and its series get or lose the tag. A collection that
     * fails is left as it was until the next Sync now.
     */
    suspend fun keepCopiesInStep(books: suspend (MalTagCopy) -> List<BookSummary>?) {
        copies().values.filter { it.keepInStep }.forEach { copy ->
            try {
                val held = books(copy) ?: return@forEach
                val serverName = serverRepository.get(copy.serverId)?.displayName
                val ids = held.filter { it.opensGroup == null }.groupBy { SiteRules.seriesName(it) }.mapNotNull { (series, seriesBooks) ->
                    sync.matchFor(MalSync.seriesKey(copy.serverId, series), series, serverName, copy.serverId, BookDetail(summary = seriesBooks.first())).id
                }.distinct()
                keepInStep(copy, ids)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
            }
        }
    }

    suspend fun stopCopy(serverId: String, groupId: String) = account.store.setRecord(COPY, SiteMatches.key(serverId, groupId), null)

    private suspend fun tag(id: Int, tag: String, entry: MalListEntry?, add: Boolean) {
        val tags = entry?.status?.tags.orEmpty()
        val next = if (add) (tags + tag).distinct() else tags - tag
        if (next == tags && entry != null) return
        if (entry == null && !add) return
        val update = MalStatusUpdate(status = if (entry == null) MalStatus.PLAN_TO_READ else null, tags = next)
        account.call { api.updateMyStatus(it, id, update) }
    }

    // ---- helpers

    private suspend fun list(status: MalStatus?): List<MalListEntry> {
        lock.withLock { lists[status]?.takeIf { now() - it.first < keepMillis }?.let { return it.second } }
        val fetched = account.call { api.myList(it, status) }
        lock.withLock { lists[status] = now() to fetched }
        return fetched
    }

    /** MAL id → the server series matched to it. */
    private suspend fun links(): Map<Int, SocialLibraryLink> {
        val names = serverRepository.servers.first().associate { it.id to it.displayName }
        return matches.byId().mapNotNull { (id, m) ->
            val serverId = m.serverId?.takeIf { it in names } ?: return@mapNotNull null
            id to SocialLibraryLink(serverId, names[serverId], bookId = m.bookId, seriesName = m.title)
        }.toMap()
    }

    private suspend fun <T> attempt(block: suspend () -> T): HardcoverLoad<T> = try {
        HardcoverLoad.Ready(block())
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        HardcoverLoad.Failed(SiteErrors.describe(e))
    }

    fun retryNow() {
        account.caller.retryNow()
        jikanCaller.retryNow()
    }

    companion object {
        /** issue #597 — the reviews line when Jikan doesn't answer. */
        const val JIKAN_DOWN = "Reviews come through Jikan, a community service for MyAnimeList, and it isn't answering right now."
        const val COPY = "copy"
        private const val MAX_FRIENDS = 8

        /** A collection's name as a MAL tag: lower case, words joined by hyphens ("sunday-manga"). */
        fun tagFor(name: String): String =
            name.lowercase().map { if (it.isLetterOrDigit()) it else ' ' }.joinToString("")
                .split(' ').filter { it.isNotBlank() }.joinToString("-").ifBlank { "dexxicon" }

        fun compact(n: Int): String = when {
            n >= 1_000_000 -> "${(n / 100_000) / 10.0}m".replace(".0m", "m")
            n >= 1_000 -> "${n / 1000}k"
            else -> n.toString()
        }
    }
}

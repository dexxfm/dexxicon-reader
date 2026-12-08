package net.dexxicon.reader.core.data.sites

import kotlin.time.Instant
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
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
import net.dexxicon.reader.core.serverapi.anilist.AniListActivity
import net.dexxicon.reader.core.serverapi.anilist.AniListEntry
import net.dexxicon.reader.core.serverapi.anilist.AniListEntryUpdate
import net.dexxicon.reader.core.serverapi.anilist.AniListFriendEntry
import net.dexxicon.reader.core.serverapi.anilist.AniListListGroup
import net.dexxicon.reader.core.serverapi.anilist.AniListOAuth
import net.dexxicon.reader.core.serverapi.anilist.AniListStatus
import net.dexxicon.reader.core.serverapi.anilist.AniListUserApi

/** One of your AniList lists, as Collections shows it: a status list, or one of your own ([status] null). */
data class AniListListSummary(
    val name: String,
    val status: AniListStatus?,
    val count: Int,
    val onServers: Int,
    /** A collection copied here (issue #603, board "copy"); null for lists made on AniList. */
    val copy: AniListCopy? = null,
)

/** A collection, smart shelf, library or series copied to AniList as one of your own lists. */
@Serializable
data class AniListCopy(
    val listName: String,
    val serverId: String,
    val groupId: String,
    val groupName: String,
    /** The group's [net.dexxicon.reader.core.model.BookGroupKind] name, to read it again. */
    val groupKind: String = "COLLECTION",
    val serverName: String? = null,
    val keepInStep: Boolean = true,
    /** Series not on your AniList yet go on as Planning; else they're left out. */
    val addMissing: Boolean = true,
    /** The AniList ids put in the list, so series that leave come out. */
    val mediaIds: List<Int> = emptyList(),
)

/** What copying a group found, before anything is sent. [missing]: found, but not on your AniList yet. */
data class AniListCopyPreview(val found: List<Pair<String, Int>>, val notFound: List<String>, val missing: Int)

/** AniList's friends, for Social › Friends. */
data class AniListFriends(val username: String, val people: List<SocialPerson>, val more: Boolean)

/** People you follow with one manga, for its page: "2 reading · 1 finished" and a line each. */
data class AniListMangaFriends(val summary: String, val people: List<Pair<SocialPerson, String>>)

/**
 * issue #603 — the pure part of AniList's friends: what someone you follow is doing with a
 * manga, said the app's way.
 */
object AniListFriendRules {

    /** "is reading it · chapter 112", "finished it", "plans to read it". */
    fun what(entry: AniListFriendEntry): String = when (entry.status) {
        AniListStatus.CURRENT, AniListStatus.REPEATING -> "is reading it" + where(entry)
        AniListStatus.COMPLETED -> "finished it"
        AniListStatus.PLANNING -> "plans to read it"
        AniListStatus.PAUSED -> "put it on hold" + where(entry)
        AniListStatus.DROPPED -> "dropped it" + where(entry)
        null -> "has it on their list"
    }

    private fun where(entry: AniListFriendEntry) = when {
        entry.progress > 0 -> " · chapter ${entry.progress}"
        entry.progressVolumes > 0 -> " · volume ${entry.progressVolumes}"
        else -> ""
    }

    /** "2 reading · 1 finished". */
    fun summary(entries: List<AniListFriendEntry>): String {
        fun count(vararg s: AniListStatus) = entries.count { it.status in s }
        return listOfNotNull(
            count(AniListStatus.CURRENT, AniListStatus.REPEATING).takeIf { it > 0 }?.let { "$it reading" },
            count(AniListStatus.COMPLETED).takeIf { it > 0 }?.let { "$it finished" },
            count(AniListStatus.PLANNING).takeIf { it > 0 }?.let { "$it planning" },
            count(AniListStatus.PAUSED).takeIf { it > 0 }?.let { "$it paused" },
            count(AniListStatus.DROPPED).takeIf { it > 0 }?.let { "$it dropped" },
        ).joinToString(" · ")
    }

    /**
     * One line for a Trending row: "Kenji and Mira are reading it", "Kenji plans to read it".
     * The busiest kind wins in this order: reading, finished, planning, paused, dropped.
     */
    fun line(entries: List<AniListFriendEntry>): String? {
        val order = listOf(
            setOf(AniListStatus.CURRENT, AniListStatus.REPEATING) to ("is reading it" to "are reading it"),
            setOf(AniListStatus.COMPLETED) to ("finished it" to "finished it"),
            setOf(AniListStatus.PLANNING) to ("plans to read it" to "plan to read it"),
            setOf(AniListStatus.PAUSED) to ("put it on hold" to "put it on hold"),
            setOf(AniListStatus.DROPPED) to ("dropped it" to "dropped it"),
        )
        for ((statuses, verbs) in order) {
            val names = entries.filter { it.status in statuses }.map { it.user.name }.distinct()
            if (names.isEmpty()) continue
            return "${names(names)} ${if (names.size == 1) verbs.first else verbs.second}"
        }
        return null
    }

    /** "Kenji", "Kenji and Mira", "Kenji, Mira and 2 others". */
    fun names(names: List<String>): String = when (names.size) {
        0 -> ""
        1 -> names[0]
        2 -> "${names[0]} and ${names[1]}"
        3 -> "${names[0]}, ${names[1]} and ${names[2]}"
        else -> "${names[0]}, ${names[1]} and ${names.size - 2} others"
    }

    /** A list update in the feed: the verb, and the words after the name ("read chapters 110–112"). */
    fun verb(activity: AniListActivity): Pair<SocialVerb, String> {
        val status = activity.status.trim().lowercase()
        val progress = activity.progress?.replace(" - ", "–")?.trim()?.takeIf { it.isNotEmpty() }
        val range = progress != null && "–" in progress
        return when {
            status.startsWith("plans") -> SocialVerb.WANTS to "plans to read"
            status == "completed" -> SocialVerb.FINISHED to "completed"
            status.startsWith("paused") -> SocialVerb.ON_HOLD to "paused"
            status == "dropped" -> SocialVerb.DROPPED to "dropped"
            status.startsWith("reread") || status.startsWith("read") -> {
                val what = when {
                    progress == null -> status
                    range -> "${status}s $progress"
                    else -> "$status $progress"
                }
                SocialVerb.READING to what
            }
            else -> SocialVerb.READING to status.ifEmpty { "updated" }
        }
    }

    /** AniList's seconds as the ISO date-time the feed sorts by. */
    fun at(createdAt: Long): String? = createdAt.takeIf { it > 0 }?.let { Instant.fromEpochSeconds(it).toString() }

    /** The same manga across the feed: by MyAnimeList id when it has one. */
    fun bookKey(aniListId: Int, malId: Int?): String = malId?.let { "mal:$it" } ?: "al:$aniListId"
}

/**
 * issue #603 — what the app shows from AniList: your status lists and your own lists for
 * Collections, copying a group to AniList as one of your own lists (kept in step), Not found,
 * and the people you follow — in My feed, on Friends, and on a manga's page and Trending.
 */
class AniListInfo(
    private val api: AniListUserApi,
    private val account: AniListAccount,
    private val sync: AniListSync,
    private val matches: SiteMatches,
    /** AniList matches come first; a series MyAnimeList matched links a manga too. */
    private val malLinks: suspend () -> Map<Int, SocialLibraryLink>,
    private val serverRepository: ServerRepository,
    private val now: () -> Long,
    private val keepMillis: Long = 5 * 60 * 1000L,
) {
    private val json = Json { ignoreUnknownKeys = true }
    private val lock = Mutex()
    private var lists: Pair<Long, List<AniListListGroup>>? = null

    /** Whether AniList is part of My feed: signed in, not turned down, Friends in Social on. */
    val inFeed: Flow<Boolean> = combine(account.profile, account.expired, account.store.switch(SiteSwitch.FRIENDS_IN_SOCIAL)) { p, expired, on ->
        p != null && !expired && on
    }

    // ---- Collections

    /** Your status lists and own lists, for Library › Collections; empty when off or not connected. */
    suspend fun listSummaries(): HardcoverLoad<List<AniListListSummary>> {
        if (!account.usable() || !account.store.switch(SiteSwitch.IN_COLLECTIONS).first()) return HardcoverLoad.Ready(emptyList())
        return attempt {
            val groups = groups()
            val mine = linkIds()
            val copies = copies().values.associateBy { it.listName }
            val statuses = STATUS_ORDER.map { status ->
                val entries = groups.filter { !it.isCustom && it.status in statusesOf(status) }.flatMap { it.entries }.distinctBy { it.entry.mediaId }
                AniListListSummary(AniListPlan.label(status) ?: status.name, status, entries.size, entries.count { it.manga.id in mine })
            }
            val own = groups.filter { it.isCustom }.map { g ->
                AniListListSummary(g.name, null, g.entries.size, g.entries.count { it.manga.id in mine }, copies[g.name])
            }
            statuses + own
        }
    }

    /** One status list ([status]) or own list ([listName]) as a grid, recently updated first. */
    suspend fun listItems(status: AniListStatus?, listName: String?): HardcoverLoad<List<SiteItem>> = attempt {
        val links = links()
        val format = account.scoreFormat()
        val groups = groups()
        val items = if (status != null) {
            groups.filter { !it.isCustom && it.status in statusesOf(status) }.flatMap { it.entries }
        } else {
            groups.firstOrNull { it.isCustom && it.name == listName }?.entries.orEmpty()
        }
        items.distinctBy { it.entry.mediaId }.sortedByDescending { it.entry.updatedAt ?: 0 }.map { item ->
            SiteItem(
                id = item.manga.id,
                title = item.manga.title,
                coverUrl = item.manga.coverUrl,
                note = AniListPlan.scoreText(item.entry.score, format)?.let { "Score $it" },
                library = links[item.manga.id],
                webUrl = item.manga.siteUrl,
                read = item.entry.status == AniListStatus.COMPLETED,
            )
        }
    }

    // ---- Not found

    suspend fun search(text: String): HardcoverLoad<List<SiteCandidate>> = attempt {
        account.caller.retryNow()
        account.call { api.search(it, text.trim().take(64), 10) }.map { m ->
            SiteCandidate(
                m.id, m.title,
                listOfNotNull(m.authors.firstOrNull(), m.volumes?.let { "$it volumes" }, m.format?.let(::formatLabel)).joinToString(" · "),
                m.coverUrl, m.volumes,
            )
        }
    }

    /** "This one" from Find; the series' volumes sync from then on. */
    suspend fun pick(key: String, candidate: SiteCandidate) {
        matches.pick(key, candidate.id, candidate.title, volumes = candidate.volumes)
        matches.cached(key)?.let { m -> if (m.serverId != null && m.bookId != null) sync.pushNow(m.serverId, m.bookId) }
    }

    // ---- Copy to AniList

    /** Copies made, by "serverId::groupId". */
    suspend fun copies(): Map<String, AniListCopy> = account.store.records(COPY).first()
        .mapNotNull { (k, v) -> runCatching { json.decodeFromString<AniListCopy>(v) }.getOrNull()?.let { k to it } }.toMap()

    /** What copying [books] (a group's) would put in the list, found by series. */
    suspend fun previewCopy(serverId: String, books: List<BookSummary>): HardcoverLoad<AniListCopyPreview> = attempt {
        val server = serverRepository.get(serverId)
        val found = mutableListOf<Pair<String, Int>>()
        val notFound = mutableListOf<String>()
        books.filter { it.opensGroup == null }.groupBy { SiteRules.seriesName(it) }.forEach { (series, seriesBooks) ->
            val key = MalSync.seriesKey(serverId, series)
            val id = sync.matchFor(key, series, server?.displayName, serverId, BookDetail(summary = seriesBooks.first())).id
            if (id != null) found += series to id else notFound += series
        }
        val onList = entries().keys
        AniListCopyPreview(found, notFound, found.map { it.second }.distinct().count { it !in onList })
    }

    /**
     * Makes [listName] one of your own lists on AniList (when it isn't already) and puts every
     * found series in it. Series not on your AniList go on as Planning with [addMissing], else
     * they're left out. Their status and score are left alone. Returns how many went in.
     */
    suspend fun copy(
        serverId: String,
        groupId: String,
        groupName: String,
        groupKind: String,
        listName: String,
        preview: AniListCopyPreview,
        keepInStep: Boolean,
        addMissing: Boolean,
    ): Result<Int> = runCatching {
        val name = listName.trim().ifEmpty { groupName }
        ensureList(name)
        val current = entries(fresh = true)
        val ids = preview.found.map { it.second }.distinct()
        val inList = ids.filter { id -> put(id, name, current[id], addMissing) }
        val record = AniListCopy(
            name, serverId, groupId, groupName, groupKind, serverRepository.get(serverId)?.displayName, keepInStep, addMissing, inList,
        )
        account.store.setRecord(COPY, SiteMatches.key(serverId, groupId), json.encodeToString(AniListCopy.serializer(), record))
        lock.withLock { lists = null }
        inList.size
    }

    /** Keeps a copied group's list in step with [ids], the series it holds now. */
    suspend fun keepInStep(copy: AniListCopy, ids: List<Int>) {
        if (!copy.keepInStep) return
        val added = ids - copy.mediaIds.toSet()
        val gone = copy.mediaIds - ids.toSet()
        if (added.isEmpty() && gone.isEmpty()) return
        ensureList(copy.listName)
        val current = entries(fresh = true)
        val putIn = added.filter { put(it, copy.listName, current[it], copy.addMissing) }
        gone.forEach { id ->
            val entry = current[id] ?: return@forEach
            if (copy.listName !in entry.customLists) return@forEach
            account.call { api.save(it, id, AniListEntryUpdate(customLists = entry.customLists - copy.listName)) }
        }
        val kept = copy.mediaIds.filter { it !in gone } + putIn
        account.store.setRecord(
            COPY, SiteMatches.key(copy.serverId, copy.groupId),
            json.encodeToString(AniListCopy.serializer(), copy.copy(mediaIds = kept.distinct())),
        )
        lock.withLock { lists = null }
    }

    /**
     * Sync now's second half: each group copied with Keep it in step is read again ([books];
     * null when it can't be) and its series join or leave the list. A group that fails is left
     * as it was until the next Sync now.
     */
    suspend fun keepCopiesInStep(books: suspend (serverId: String, groupId: String, groupName: String, groupKind: String) -> List<BookSummary>?) {
        copies().values.filter { it.keepInStep }.forEach { copy ->
            try {
                val held = books(copy.serverId, copy.groupId, copy.groupName, copy.groupKind) ?: return@forEach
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

    /** Stops keeping a copy in step; the list stays on AniList. */
    suspend fun stopCopy(serverId: String, groupId: String) = account.store.setRecord(COPY, SiteMatches.key(serverId, groupId), null)

    /** Puts manga [id] in [list]; false when it isn't on your AniList and isn't added. */
    private suspend fun put(id: Int, list: String, entry: AniListEntry?, addMissing: Boolean): Boolean {
        if (entry == null) {
            if (!addMissing) return false
            account.call { api.save(it, id, AniListEntryUpdate(status = AniListStatus.PLANNING, customLists = listOf(list))) }
            return true
        }
        if (list !in entry.customLists) {
            account.call { api.save(it, id, AniListEntryUpdate(customLists = entry.customLists + list)) }
        }
        return true
    }

    /** Adds [name] to your own manga lists on AniList, keeping the ones there. */
    private suspend fun ensureList(name: String) {
        val have = account.refreshViewer().customLists
        if (have.any { it == name }) return
        val now = account.call { api.setCustomLists(it, have + name) }
        account.keepCustomLists(now)
    }

    // ---- Friends

    /** Social › Friends: the people you follow on AniList (changed on anilist.co). */
    suspend fun friends(): AniListFriends? {
        val me = account.profile.value ?: return null
        if (account.expired.value) return null
        val myId = me.id ?: return null
        val people = mutableListOf<SocialPerson>()
        var page = 1
        var more = true
        while (more && page <= FRIEND_PAGES) {
            val got = account.call { api.following(it, myId, page) }
            people += got.items.map { person(it.id, it.name, it.avatarUrl) }
            more = got.hasMore
            page++
        }
        return AniListFriends(me.name, people, more)
    }

    /** My feed: manga list updates by the people you follow, newest first. */
    suspend fun feed(): List<SocialEntry> {
        if (!account.usable()) return emptyList()
        val me = account.profile.value?.id
        val links = links()
        val malLinks = runCatching { malLinks() }.getOrDefault(emptyMap())
        val rows = account.call { api.followingActivity(it, 1, FEED_SIZE) }.items
        return rows.filter { it.user.id != me }.map { a ->
            val (verb, words) = AniListFriendRules.verb(a)
            SocialEntry(
                key = "al:${a.id}",
                person = person(a.user.id, a.user.name, a.user.avatarUrl),
                verb = verb,
                verbText = words,
                title = a.manga.title,
                author = a.manga.authors.takeIf { it.isNotEmpty() }?.joinToString(", "),
                coverUrl = a.manga.coverUrl,
                rating = null,
                text = null,
                spoilers = false,
                at = AniListFriendRules.at(a.createdAt),
                bookKey = AniListFriendRules.bookKey(a.manga.id, a.manga.idMal),
                webUrl = a.manga.siteUrl,
                library = links[a.manga.id] ?: a.manga.idMal?.let { malLinks[it] },
                source = SocialSource.AniList,
            )
        }
    }

    /** A manga's page (MyAnimeList id): the people you follow who have it; null when off. */
    suspend fun friendsOnMal(malId: Int): HardcoverLoad<AniListMangaFriends?> {
        if (!friendsOnManga()) return HardcoverLoad.Ready(null)
        return attempt {
            val id = account.call { api.mangaByMalId(it, malId) }?.id
            id?.let { friendsOn(it) }
        }
    }

    /** A manga on your server: the people you follow who have its series; null when off or not found. */
    suspend fun friendsOnSeries(serverId: String, detail: BookDetail): HardcoverLoad<AniListMangaFriends?> {
        if (!friendsOnManga()) return HardcoverLoad.Ready(null)
        val server = serverRepository.get(serverId) ?: return HardcoverLoad.Ready(null)
        if (!SiteRules.isMangaCandidate(server.type, detail.summary)) return HardcoverLoad.Ready(null)
        return attempt {
            val series = SiteRules.seriesName(detail.summary)
            val id = sync.matchFor(MalSync.seriesKey(serverId, series), series, server.displayName, serverId, detail).id
            id?.let { friendsOn(it) }
        }
    }

    /** Trending: MyAnimeList id → "Kenji and Mira are reading it", for a page of manga. */
    suspend fun trendingLines(malIds: List<Int>): Map<Int, String> {
        if (!friendsOnManga() || malIds.isEmpty()) return emptyMap()
        return try {
            val byMal = malIds.distinct().chunked(50).flatMap { chunk -> account.call { api.mangaByMalIds(it, chunk) }.entries }
                .associate { it.key to it.value.id }
            val toMal = byMal.entries.associate { it.value to it.key }
            byMal.values.chunked(50).flatMap { chunk -> account.call { api.followingOn(it, chunk) } }
                .filter { it.user.id != account.profile.value?.id }
                .groupBy { it.mediaId }
                .mapNotNull { (id, entries) -> toMal[id]?.let { mal -> AniListFriendRules.line(entries)?.let { mal to it } } }
                .toMap()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            emptyMap()
        }
    }

    private suspend fun friendsOn(aniListId: Int): AniListMangaFriends? {
        val me = account.profile.value?.id
        val entries = account.call { api.followingOn(it, listOf(aniListId)) }.filter { it.user.id != me }
        if (entries.isEmpty()) return null
        return AniListMangaFriends(
            AniListFriendRules.summary(entries),
            entries.map { person(it.user.id, it.user.name, it.user.avatarUrl) to AniListFriendRules.what(it) },
        )
    }

    private suspend fun friendsOnManga() = account.usable() && account.store.switch(SiteSwitch.FRIENDS_ON_MANGA).first()

    private fun person(id: Int, name: String, avatar: String?) =
        SocialPerson(SocialKind.ANILIST, id.toString(), name, handle = name, avatarUrl = avatar)

    // ---- helpers

    private suspend fun groups(fresh: Boolean = false): List<AniListListGroup> {
        if (!fresh) lock.withLock { lists?.takeIf { now() - it.first < keepMillis }?.let { return it.second } }
        val me = account.profile.value?.id ?: throw SiteSignedOutException(ReadingSite.ANILIST.label)
        val fetched = account.call { api.lists(it, me) }
        lock.withLock { lists = now() to fetched }
        return fetched
    }

    /** AniList id → your entry, across every list. */
    private suspend fun entries(fresh: Boolean = false): Map<Int, AniListEntry> =
        groups(fresh).flatMap { it.entries }.associate { it.entry.mediaId to it.entry }

    private suspend fun linkIds(): Set<Int> = links().keys

    /** AniList id → the server series matched to it. */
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

    fun retryNow() = account.caller.retryNow()

    companion object {
        const val COPY = "copy"
        private const val FEED_SIZE = 40
        private const val FRIEND_PAGES = 4

        /** Collections' order: Reading, Planning, Completed, Paused, Dropped. */
        val STATUS_ORDER = listOf(AniListStatus.CURRENT, AniListStatus.PLANNING, AniListStatus.COMPLETED, AniListStatus.PAUSED, AniListStatus.DROPPED)

        /** Rereading counts as Reading in Collections. */
        fun statusesOf(status: AniListStatus): Set<AniListStatus> =
            if (status == AniListStatus.CURRENT) setOf(AniListStatus.CURRENT, AniListStatus.REPEATING) else setOf(status)

        fun formatLabel(format: String): String = when (format) {
            "MANGA" -> "Manga"
            "NOVEL" -> "Light novel"
            "ONE_SHOT" -> "One-shot"
            else -> format.lowercase().replaceFirstChar { it.uppercase() }
        }

        fun webUrl(id: Int) = AniListOAuth.mangaUrl(id)
    }
}

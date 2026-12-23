package net.dexxicon.reader.core.data.social

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeout
import kotlinx.io.IOException
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import net.dexxicon.reader.core.common.alphabeticalOrder
import net.dexxicon.reader.core.data.ServerRepository
import net.dexxicon.reader.core.data.hardcover.HardcoverAccount
import net.dexxicon.reader.core.data.hardcover.HardcoverErrors
import net.dexxicon.reader.core.data.hardcover.HardcoverMatcher
import net.dexxicon.reader.core.data.hardcover.HardcoverTimeoutException
import net.dexxicon.reader.core.datastore.HardcoverStore
import net.dexxicon.reader.core.datastore.HardcoverSwitch
import net.dexxicon.reader.core.datastore.SocialStore
import net.dexxicon.reader.core.model.Server
import net.dexxicon.reader.core.model.ServerType
import net.dexxicon.reader.core.network.ApiResponse
import net.dexxicon.reader.core.network.ServerUnreachableException
import net.dexxicon.reader.core.serverapi.hardcover.HardcoverApi
import net.dexxicon.reader.core.serverapi.hardcover.HardcoverFriendBook
import net.dexxicon.reader.core.serverapi.review.KavitaMe
import net.dexxicon.reader.core.serverapi.review.KavitaSocialApi
import net.dexxicon.reader.core.data.sites.AniListFriends
import net.dexxicon.reader.core.data.sites.AniListInfo
import net.dexxicon.reader.core.data.sites.SiteErrors
import net.dexxicon.reader.core.data.sites.SiteTimeoutException

/**
 * issue #569 — Social: what the people you follow read and review, from Hardcover (people you
 * follow there) and Kavita (readers on your server you follow here, kept by [SocialStore]).
 *
 * Every source loads on its own and has [timeoutMillis] in all, so one slow server never holds
 * up the others or the screen; failures come back as [SocialLoad.Failed] with a reason a reader
 * understands. Nothing here writes to a server except [setShareReviews], which only runs when
 * the reader flips that switch.
 */
class SocialRepository(
    private val hardcoverApi: HardcoverApi,
    private val account: HardcoverAccount,
    private val hardcoverStore: HardcoverStore,
    private val matcher: HardcoverMatcher,
    private val kavita: KavitaSocialApi,
    private val store: SocialStore,
    private val serverRepository: ServerRepository,
    private val now: () -> Long,
    /** issue #603 — people you follow on AniList. */
    private val aniList: AniListInfo,
    private val timeoutMillis: Long = 15_000,
) {
    private val lock = Mutex()
    private val kavitaMe = mutableMapOf<String, Pair<Long, KavitaMe>>()
    private val libraryTypes = mutableMapOf<String, Pair<Long, Map<Int, Int>>>()

    /** The feed entries loaded so far, by key: a friend's review screen opens from these. */
    private val loaded = MutableStateFlow<Map<String, SocialEntry>>(emptyMap())

    /**
     * Where Social reads from: Hardcover when signed in and its Friends switch is on, AniList the
     * same (issue #603), then each Kavita server.
     */
    val sources: Flow<List<SocialSource>> = combine(
        serverRepository.servers,
        account.profile,
        account.expired,
        hardcoverStore.switch(HardcoverSwitch.FRIENDS_IN_SOCIAL),
        aniList.inFeed,
    ) { servers, profile, expired, friendsOn, aniListOn ->
        buildList {
            if (profile != null && !expired && friendsOn) add(SocialSource.Hardcover)
            if (aniListOn) add(SocialSource.AniList)
            servers.filter { it.type == ServerType.KAVITA }.forEach { add(SocialSource(it.id, SocialKind.KAVITA, it.displayName)) }
        }
    }

    /** Every Kavita reader you follow, "serverId::readerId" → name. */
    val following: Flow<Map<String, String>> get() = store.following

    /** One source's part of the feed, newest first. */
    suspend fun load(source: SocialSource): SocialLoad<List<SocialEntry>> = attempt(source) {
        val entries = when (source.kind) {
            SocialKind.HARDCOVER -> hardcoverFeed()
            SocialKind.KAVITA -> kavitaFeed(source)
            SocialKind.ANILIST -> aniList.feed()
        }
        loaded.update { all -> all + entries.associateBy { it.key } }
        entries
    }

    /** A feed entry loaded earlier, for its review screen. */
    fun entry(key: String): SocialEntry? = loaded.value[key]

    /** The other loaded entries about the same book as [entry]. */
    fun othersAbout(entry: SocialEntry): List<SocialEntry> =
        loaded.value.values.filter { it.bookKey == entry.bookKey && it.key != entry.key }.sortedByDescending { it.sortKey }

    /** issue #576 — the loaded entries about one book ("hc:<id>"), newest first. */
    fun loadedAbout(bookKey: String): List<SocialEntry> =
        loaded.value.values.filter { it.bookKey == bookKey }.sortedByDescending { it.sortKey }

    private suspend fun hardcoverFeed(): List<SocialEntry> {
        if (account.profile.value == null) return emptyList()
        val rows = account.call { hardcoverApi.friendsBooks(it) }
        return hardcoverEntries(rows)
    }

    /** issue #569 — book details: your Hardcover friends with this Hardcover book. */
    suspend fun hardcoverFriendsOf(hardcoverBookId: Int, here: SocialLibraryLink?): List<SocialEntry> {
        if (account.profile.value == null) return emptyList()
        if (!hardcoverStore.switch(HardcoverSwitch.FRIENDS_IN_SOCIAL).first()) return emptyList()
        val rows = account.call { hardcoverApi.friendsBooks(it, bookId = hardcoverBookId, perPerson = 1, limit = 20) }
        return rows.mapNotNull { row -> SocialRules.fromHardcover(row) { here } }
            .also { entries -> loaded.update { all -> all + entries.associateBy { it.key } } }
    }

    private suspend fun hardcoverEntries(rows: List<HardcoverFriendBook>): List<SocialEntry> {
        val index = matcher.libraryIndex()
        val names = serverRepository.servers.first().associate { it.id to it.displayName }
        return rows.mapNotNull { row ->
            SocialRules.fromHardcover(row) { hcBookId ->
                index[hcBookId]?.takeIf { it.first in names }?.let { (serverId, bookId) ->
                    SocialLibraryLink(serverId, names[serverId], bookId = bookId)
                }
            }
        }
    }

    private suspend fun kavitaFeed(source: SocialSource): List<SocialEntry> {
        val server = server(source.id)
        val readers = followedOn(source.id)
        if (readers.isEmpty()) return emptyList()
        return coroutineScope {
            readers.keys.map { readerId ->
                async {
                    val reviews = body(kavita.reviewsBy(server.resolve("/api/Review/all?userId=$readerId")), source)
                    reviews.mapNotNull { review ->
                        val seriesId = review.series?.id?.takeIf { it > 0 } ?: review.seriesId
                        SocialRules.fromKavita(source, readerId, review, server.resolve("/api/Image/series-cover?seriesId=$seriesId"))
                    }
                }
            }.awaitAll().flatten()
        }
    }

    /** Readers you follow on [serverId]: id → name. */
    private suspend fun followedOn(serverId: String): Map<Int, String> =
        store.following.first().mapNotNull { (key, name) ->
            val (server, reader) = HardcoverMatcher.splitKey(key) ?: return@mapNotNull null
            if (server != serverId) null else reader.toIntOrNull()?.let { it to name }
        }.toMap()

    /** Friends › Hardcover: who you follow there; null inside when not signed in. */
    suspend fun hardcoverFriends(): SocialLoad<HardcoverFriends?> = attempt(SocialSource.Hardcover) {
        val profile = account.profile.value
        if (profile == null || account.expired.value) {
            null
        } else {
            val following = account.call { hardcoverApi.following(it) }
            HardcoverFriends(
                username = profile.username,
                count = following.count,
                people = following.users.map { user ->
                    SocialPerson(
                        SocialKind.HARDCOVER,
                        user.id.toString(),
                        user.name?.takeIf { it.isNotBlank() } ?: user.username,
                        handle = user.username,
                        avatarUrl = user.image?.url,
                    )
                },
            )
        }
    }

    /** issue #603 — Friends › AniList: who you follow there; null inside when not signed in. */
    suspend fun aniListFriends(): SocialLoad<AniListFriends?> = attempt(SocialSource.AniList) { aniList.friends() }

    /**
     * Friends › one Kavita server: its readers you can follow (every reader for an admin, else
     * the ones seen in reviews), how many series reviews each shares, and your Share reviews.
     */
    suspend fun kavitaFriends(source: SocialSource): SocialLoad<KavitaFriends> = attempt(source) {
        val server = server(source.id)
        val me = me(server, source)
        val followed = followedOn(source.id)
        val listed: Map<Int, String> = if (me.isAdmin) {
            body(kavita.members(server.resolve("/api/Users")), source)
                .filter { !it.isPending }
                .associate { it.id to (it.username ?: "Reader ${it.id}") }
        } else {
            store.seen.first().mapNotNull { (key, name) ->
                val (serverId, reader) = HardcoverMatcher.splitKey(key) ?: return@mapNotNull null
                if (serverId != source.id) null else reader.toIntOrNull()?.let { it to name }
            }.toMap()
        }
        val everyone = (followed + listed).filterKeys { it != me.id }
        coroutineScope {
            val counts = everyone.keys.take(MAX_COUNTED).map { id ->
                async {
                    id to runCatching {
                        kavita.reviewsBy(server.resolve("/api/Review/all?userId=$id")).takeIf { it.isSuccessful }
                            ?.body()?.count { it.chapterId == null && !it.body.isNullOrBlank() }
                    }.getOrNull()
                }
            }
            val share = async { if (me.readOnly) null else shareReviewsOf(server, source) }
            val known = counts.awaitAll().toMap()
            KavitaFriends(
                source = source,
                admin = me.isAdmin,
                readers = everyone.map { (id, name) -> SocialReader(source.id, id, name, id in followed, known[id]) }
                    .sortedWith(compareByDescending<SocialReader> { it.following }.thenBy(alphabeticalOrder()) { it.name }),
                shareReviews = share.await(),
            )
        }
    }

    suspend fun follow(reader: SocialReader, on: Boolean) =
        store.setFollowing(HardcoverMatcher.key(reader.serverId, reader.id.toString()), reader.name.takeIf { on })

    /**
     * Turns your Kavita Share reviews on or off — only ever because you flipped the switch.
     * Kavita saves preferences whole, so this sends back what it read with that one value changed.
     */
    suspend fun setShareReviews(source: SocialSource, on: Boolean): Result<Unit> =
        when (
            val done = attempt(source) {
                val server = server(source.id)
                val prefs = body(kavita.preferences(server.resolve("/api/Users/get-preferences")), source)
                val social = (prefs["socialPreferences"] as? JsonObject) ?: JsonObject(emptyMap())
                val updated = JsonObject(prefs + ("socialPreferences" to JsonObject(social + ("shareReviews" to JsonPrimitive(on)))))
                body(kavita.savePreferences(server.resolve("/api/Users/update-preferences"), updated), source)
                Unit
            }
        ) {
            is SocialLoad.Failed -> Result.failure(IllegalStateException(done.message))
            else -> Result.success(Unit)
        }

    private suspend fun shareReviewsOf(server: Server, source: SocialSource): Boolean? {
        val prefs = body(kavita.preferences(server.resolve("/api/Users/get-preferences")), source)
        val social = prefs["socialPreferences"] as? JsonObject ?: return false
        return (social["shareReviews"] as? JsonPrimitive)?.booleanOrNull ?: false
    }

    /**
     * issue #569 — a Kavita series' Friends section: reviews of it by readers you follow on that
     * server. Everyone else who shares a review here joins the readers Friends offers to follow.
     */
    suspend fun seriesFriends(serverId: String, seriesId: String, seriesName: String, coverUrl: String?): SocialLoad<List<SocialEntry>> {
        val server = serverRepository.get(serverId) ?: return SocialLoad.Ready(emptyList())
        val source = SocialSource(server.id, SocialKind.KAVITA, server.displayName)
        return attempt(source) {
            val me = me(server, source)
            val libraryId = body(kavita.series(server.resolve("/api/Series/$seriesId")), source).libraryId
            val type = libraryTypes(server, source)[libraryId] ?: 0
            val reviews = body(
                kavita.seriesDetailPlus(server.resolve("/api/Metadata/series-detail-plus?seriesId=$seriesId&libraryType=$type")),
                source,
            ).reviews.filter { !it.isExternal && it.userId != 0 && it.userId != me.id }
            store.addSeen(
                reviews.associate { HardcoverMatcher.key(source.id, it.userId.toString()) to (it.username ?: "Reader ${it.userId}") },
            )
            val followed = followedOn(source.id)
            reviews.filter { it.userId in followed }
                .mapNotNull { SocialRules.fromKavitaSeries(source, seriesId, seriesName, coverUrl, it) }
                .also { entries -> loaded.update { all -> all + entries.associateBy { it.key } } }
        }
    }

    /** A Retry the reader asked for: try Hardcover now even if it failed a moment ago. */
    fun retryNow() {
        account.retryNow()
        aniList.retryNow()
    }

    private suspend fun me(server: Server, source: SocialSource): KavitaMe {
        lock.withLock { kavitaMe[server.id]?.takeIf { now() - it.first < KEEP_MILLIS }?.let { return it.second } }
        val me = body(kavita.me(server.resolve("/api/Account/refresh-account")), source)
        lock.withLock { kavitaMe[server.id] = now() to me }
        return me
    }

    private suspend fun libraryTypes(server: Server, source: SocialSource): Map<Int, Int> {
        lock.withLock { libraryTypes[server.id]?.takeIf { now() - it.first < KEEP_MILLIS }?.let { return it.second } }
        val types = body(kavita.libraries(server.resolve("/api/Library/libraries")), source).associate { it.id to it.type }
        lock.withLock { libraryTypes[server.id] = now() to types }
        return types
    }

    private suspend fun server(id: String): Server =
        serverRepository.get(id) ?: throw IllegalStateException("That server is no longer in the app.")

    private fun <T> body(response: ApiResponse<T>, source: SocialSource): T {
        if (!response.isSuccessful) throw SocialHttpException(response.code())
        return response.body() ?: throw SocialHttpException(response.code(), unreadable = true)
    }

    /** Runs [block] for [source] under the time limit, turning failures into a reason. */
    private suspend fun <T> attempt(source: SocialSource, block: suspend () -> T): SocialLoad<T> = try {
        SocialLoad.Ready(
            try {
                withTimeout(timeoutMillis) { block() }
            } catch (e: TimeoutCancellationException) {
                throw SocialTimeoutException()
            },
        )
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        SocialLoad.Failed(describe(source, e))
    }

    private fun describe(source: SocialSource, e: Throwable): String = when (source.kind) {
        SocialKind.HARDCOVER ->
            HardcoverErrors.describe(if (e is SocialTimeoutException) HardcoverTimeoutException((timeoutMillis / 1000).toInt()) else e)
        SocialKind.KAVITA -> SocialErrors.kavita(source.serverName ?: "The server", e)
        SocialKind.ANILIST -> SiteErrors.describe(if (e is SocialTimeoutException) SiteTimeoutException("AniList", (timeoutMillis / 1000).toInt()) else e)
    }

    private companion object {
        const val KEEP_MILLIS = 10 * 60 * 1000L
        /** Friends counts each reader's shared reviews; past this many it leaves the count out. */
        const val MAX_COUNTED = 25
    }
}

/** A Read Only Kavita account can't change its preferences. */
private val KavitaMe.readOnly: Boolean get() = roles.any { it.equals("Read Only", ignoreCase = true) }

/** A source's whole load ran past its time limit. */
class SocialTimeoutException : Exception("Took too long")

/** A Kavita server answered [status] (or sent something the app couldn't read). */
class SocialHttpException(val status: Int, val unreadable: Boolean = false) : Exception("HTTP $status")

/** issue #569 — what went wrong with a Kavita server, said so a reader knows what to do. */
object SocialErrors {
    /** The server's port turned the connection away, or dropped it before answering. */
    private fun looksRefused(e: Throwable): Boolean {
        val text = "${e::class.simpleName} ${e.message}".lowercase()
        return listOf("connection refused", "failed to connect", "end of stream", "connection reset", "econnrefused", "-1004")
            .any { it in text }
    }

    fun kavita(server: String, e: Throwable): String = when (e) {
        is SocialTimeoutException -> "$server took too long to answer. Check your connection, or try again in a moment."
        is SocialHttpException -> when {
            e.unreadable -> "$server sent something the app couldn't read."
            e.status == 401 -> "$server turned the sign-in down. Sign in again in Settings › Servers."
            e.status == 403 -> "$server doesn't let this account see that."
            e.status == 404 -> "$server doesn't have that. It may need a newer Kavita (0.8.7 or later)."
            e.status in 500..599 -> "$server is having trouble right now (HTTP ${e.status}). Try again later."
            else -> "$server answered with an error (HTTP ${e.status})."
        }
        is ServerUnreachableException -> "$server isn't answering right now. Check your connection, or try again in a minute."
        is IOException -> when {
            HardcoverErrors.looksLikeTimeout(e) -> kavita(server, SocialTimeoutException())
            looksRefused(e) -> "$server isn't answering. Check that it's running, or try again in a minute."
            HardcoverErrors.looksOffline(e) -> "You're offline, so $server can't be reached. Connect to the internet and try again."
            else -> "Couldn't reach $server: ${HardcoverErrors.firstLine(e)}."
        }
        else -> if (HardcoverErrors.looksLikeTimeout(e)) {
            kavita(server, SocialTimeoutException())
        } else {
            e.message?.takeIf { e is IllegalStateException } ?: "Something went wrong with $server: ${HardcoverErrors.firstLine(e)}."
        }
    }
}

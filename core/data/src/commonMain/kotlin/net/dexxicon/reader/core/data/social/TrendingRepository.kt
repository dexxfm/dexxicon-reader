package net.dexxicon.reader.core.data.social

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import net.dexxicon.reader.core.common.Outcome
import net.dexxicon.reader.core.data.CatalogRepository
import net.dexxicon.reader.core.data.ServerRepository
import net.dexxicon.reader.core.data.hardcover.HardcoverAccount
import net.dexxicon.reader.core.data.hardcover.HardcoverErrors
import net.dexxicon.reader.core.data.hardcover.HardcoverMatcher
import net.dexxicon.reader.core.data.hardcover.HardcoverRules
import net.dexxicon.reader.core.data.hardcover.HardcoverTimeoutException
import net.dexxicon.reader.core.datastore.HardcoverStore
import net.dexxicon.reader.core.datastore.HardcoverSwitch
import net.dexxicon.reader.core.datastore.SocialStore
import net.dexxicon.reader.core.model.BookSort
import net.dexxicon.reader.core.serverapi.hardcover.HardcoverApi
import net.dexxicon.reader.core.serverapi.hardcover.HardcoverTrendingPeriod

/**
 * issue #576 — Trending on Hardcover, in Social: the books Hardcover readers added most over a
 * period, a page at a time. Pages are kept for [keepMillis], so going back and forth doesn't
 * spend Hardcover's request allowance; which of them are in your library is worked out each
 * time from the books matched so far. The only write is [wantToRead], when the reader taps it.
 */
class TrendingRepository(
    private val api: HardcoverApi,
    private val account: HardcoverAccount,
    private val matcher: HardcoverMatcher,
    private val social: SocialRepository,
    private val catalog: CatalogRepository,
    private val serverRepository: ServerRepository,
    private val hardcoverStore: HardcoverStore,
    private val store: SocialStore,
    private val now: () -> Long,
    private val timeoutMillis: Long = 15_000,
    private val keepMillis: Long = 3 * 60 * 60 * 1000L,
) {
    private val lock = Mutex()
    private val pages = mutableMapOf<Pair<HardcoverTrendingPeriod, Int>, Pair<Long, TrendingPage>>()
    private val books = mutableMapOf<Int, TrendingBook>()

    /** Signed in to Hardcover, and the sign-in still works. */
    val connected: Flow<Boolean> = combine(account.profile, account.expired) { profile, expired -> profile != null && !expired }

    /** The period last picked, or This month. */
    val period: Flow<HardcoverTrendingPeriod> = store.trendingPeriod.map(TrendingRules::period)

    suspend fun setPeriod(period: HardcoverTrendingPeriod) = store.setTrendingPeriod(period.name)

    /** issue #595 — the service last picked on Trending, by name; null before any was. */
    val savedService: Flow<String?> = store.trendingService

    suspend fun setService(name: String) = store.setTrendingService(name)

    /** [size] books from [offset] for [period], with In your library marked. */
    suspend fun page(period: HardcoverTrendingPeriod, offset: Int, size: Int = PAGE_SIZE): SocialLoad<TrendingPage> = attempt {
        val key = period to offset
        val kept = lock.withLock { pages[key]?.takeIf { now() - it.first < keepMillis }?.second }
        val page = kept ?: run {
            val ids = account.call { api.trending(it, period, size, offset) }
            val found = account.call { api.booksByIds(it, ids) }
            TrendingRules.page(ids, found, offset, size).also { fresh ->
                lock.withLock {
                    pages[key] = now() to fresh
                    fresh.books.forEach { books[it.id] = it }
                }
            }
        }
        val marks = libraryMarks()
        page.copy(books = page.books.map { it.copy(library = marks[it.id]) })
    }

    /** "Maya read it · Theo is reading it", from the feed already loaded. */
    fun friendsLine(bookId: Int): String? = TrendingRules.friendsLine(social.loadedAbout("hc:$bookId"))

    /** A book shown on the list, for its screen to show straight away. */
    suspend fun shown(bookId: Int): TrendingBook? = lock.withLock { books[bookId] }

    /** A trending book's screen: the book, your shelf, friends with it and the most liked reviews. */
    suspend fun details(bookId: Int): SocialLoad<TrendingDetails> = attempt {
        coroutineScope {
            val book = async { shown(bookId) ?: account.call { api.booksByIds(it, listOf(bookId)) }.firstOrNull()?.let { TrendingRules.book(0, it) } }
            val mine = async { account.call { api.myUserBook(it, bookId) } }
            val friends = async { social.hardcoverFriendsOf(bookId, null) }
            val showReviews = hardcoverStore.switch(HardcoverSwitch.REVIEWS_ON_DETAILS).first()
            val reviews = async { if (showReviews) account.call { api.topReviews(it, bookId, 5 + FRIENDS_ROOM) } else emptyList() }
            val found = book.await() ?: throw TrendingGoneException()
            val people = friends.await()
            val handles = people.mapNotNull { it.person.handle }.toSet()
            TrendingDetails(
                book = found.copy(library = libraryMarks()[bookId]),
                yourStatus = HardcoverRules.statusLabel(mine.await()?.statusId),
                friends = people.sortedWith(compareByDescending<SocialEntry> { it.hasReview }.thenByDescending { it.sortKey }),
                reviews = reviews.await().filter { it.user?.username !in handles }.take(5),
            )
        }
    }

    /**
     * Where [book] is in your library: a book already matched to it, or else each server
     * searched for its title and a result with the same title and author kept as a match
     * (so the list and book details know it from then on). Ready(null) when none has it; a
     * server that doesn't answer in time is skipped.
     */
    suspend fun findInLibrary(book: TrendingBook): SocialLoad<SocialLibraryLink?> = attempt {
        libraryMarks()[book.id] ?: coroutineScope {
            serverRepository.servers.first().map { server ->
                async {
                    val found = withTimeoutOrNull(SEARCH_MILLIS) {
                        val result = try {
                            catalog.books(server.id, null, book.title.substringBefore(':').trim(), BookSort.TITLE, page = 0)
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            null
                        }
                        (result as? Outcome.Success)?.value?.books?.let { TrendingRules.pick(book.title, book.author, it) }
                    } ?: return@async null
                    matcher.remember(server.id, server.displayName, found, book.id, book.slug, book.pages)
                    SocialLibraryLink(server.id, server.displayName, bookId = found.id)
                }
            }.awaitAll().firstOrNull { it != null }
        }
    }

    /**
     * Puts [bookId] on your Want to Read shelf on Hardcover, unless it's already on a shelf
     * there. Ready with the shelf it's on now.
     */
    suspend fun wantToRead(bookId: Int): SocialLoad<String> = attempt {
        val current = account.call { api.myUserBook(it, bookId) }
        if (current == null) {
            account.call { api.insertUserBook(it, bookId, JsonObject(mapOf("status_id" to JsonPrimitive(HardcoverRules.WANT_TO_READ)))) }
        }
        HardcoverRules.statusLabel(current?.statusId ?: HardcoverRules.WANT_TO_READ) ?: "Want to read"
    }

    /** A Retry the user asked for: ask Hardcover now even if it failed a moment ago. */
    fun retryNow() = account.retryNow()

    /** Pull to refresh: forget the kept pages. */
    suspend fun forget() = lock.withLock { pages.clear() }

    /** Hardcover book id → where it is in your (turned-on) servers. */
    suspend fun libraryMarks(): Map<Int, SocialLibraryLink> {
        val names = serverRepository.servers.first().associate { it.id to it.displayName }
        return matcher.libraryIndex().mapNotNull { (hcId, place) ->
            val (serverId, bookId) = place
            if (serverId !in names) null else hcId to SocialLibraryLink(serverId, names[serverId], bookId = bookId)
        }.toMap()
    }

    private suspend fun <T> attempt(block: suspend () -> T): SocialLoad<T> = try {
        SocialLoad.Ready(
            try {
                withTimeout(timeoutMillis) { block() }
            } catch (e: TimeoutCancellationException) {
                throw HardcoverTimeoutException((timeoutMillis / 1000).toInt())
            },
        )
    } catch (e: CancellationException) {
        throw e
    } catch (e: TrendingGoneException) {
        SocialLoad.Failed("Hardcover doesn't have this book any more.")
    } catch (e: Exception) {
        SocialLoad.Failed(HardcoverErrors.describe(e))
    }

    private class TrendingGoneException : Exception("No such book")

    companion object {
        const val PAGE_SIZE = 20
        /** One server's search, inside the whole [timeoutMillis]. */
        private const val SEARCH_MILLIS = 8_000L
        /** Extra most-liked reviews asked for, in case friends wrote some of them. */
        private const val FRIENDS_ROOM = 3
    }
}

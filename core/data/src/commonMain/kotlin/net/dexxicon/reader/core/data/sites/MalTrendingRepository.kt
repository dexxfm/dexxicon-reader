package net.dexxicon.reader.core.data.sites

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
import net.dexxicon.reader.core.common.Outcome
import net.dexxicon.reader.core.data.CatalogRepository
import net.dexxicon.reader.core.data.ServerRepository
import net.dexxicon.reader.core.data.social.SocialLibraryLink
import net.dexxicon.reader.core.data.social.SocialLoad
import net.dexxicon.reader.core.datastore.SocialStore
import net.dexxicon.reader.core.model.BookSort
import net.dexxicon.reader.core.serverapi.anilist.AniListApi
import net.dexxicon.reader.core.serverapi.mal.MalApi
import net.dexxicon.reader.core.serverapi.mal.MalRankingType
import net.dexxicon.reader.core.serverapi.mal.MalStatus
import net.dexxicon.reader.core.serverapi.mal.MalStatusUpdate

/**
 * issues #595, #596 — MyAnimeList on Social › Trending: its rankings a page at a time, and a
 * manga's own screen (your servers searched by title, Plan to read, the most helpful reviews
 * from AniList). Pages are kept for [keepMillis]; which manga are in your library is worked
 * out each time from the series matched so far. The only write is [planToRead], when tapped.
 */
class MalTrendingRepository(
    private val api: MalApi,
    private val account: MalAccount,
    private val aniList: AniListApi,
    private val aniListCaller: SiteCaller,
    private val matches: SiteMatches,
    private val catalog: CatalogRepository,
    private val serverRepository: ServerRepository,
    private val store: SocialStore,
    private val now: () -> Long,
    private val timeoutMillis: Long = 15_000,
    private val keepMillis: Long = 3 * 60 * 60 * 1000L,
) {
    private val lock = Mutex()
    private val pages = mutableMapOf<Pair<MalRankingType, Int>, Pair<Long, MalTrendingPage>>()
    private val books = mutableMapOf<Int, MalTrendingBook>()
    private val volumes = mutableMapOf<String, Int?>()

    /** Signed in to MyAnimeList, and the sign-in still works. */
    val connected: Flow<Boolean> = combine(account.profile, account.expired) { profile, expired -> profile != null && !expired }

    /** The ranking last picked, or Top manga. */
    val ranking: Flow<MalRankingType> = store.malRanking.map(MalTrendingRules::ranking)

    suspend fun setRanking(type: MalRankingType) = store.setMalRanking(type.name)

    /** [size] manga from [offset] on [type], with In your library marked. */
    suspend fun page(type: MalRankingType, offset: Int, size: Int = PAGE_SIZE): SocialLoad<MalTrendingPage> = attempt {
        val key = type to offset
        val kept = lock.withLock { pages[key]?.takeIf { now() - it.first < keepMillis }?.second }
        val page = kept ?: run {
            val ranked = account.call { api.ranking(it, type, limit = size, offset = offset) }
            MalTrendingPage(ranked.map { MalTrendingRules.book(it.rank, it.manga) }, hasMore = ranked.size >= size).also { fresh ->
                lock.withLock {
                    pages[key] = now() to fresh
                    fresh.books.forEach { b -> if (b.id !in books) books[b.id] = b }
                }
            }
        }
        val marks = libraryMarks()
        page.copy(books = page.books.map { it.copy(library = marks[it.id]) })
    }

    /**
     * How many books the series [link] points at has on its server, for "41 volumes"; null when
     * it can't be told. Kept for the app's life: asked once per series, not once per row.
     */
    suspend fun libraryVolumes(link: SocialLibraryLink): Int? {
        val name = link.seriesName?.takeIf { it.isNotBlank() } ?: return null
        val key = "${link.serverId}::$name"
        lock.withLock { if (key in volumes) return volumes[key] }
        val count = withTimeoutOrNull(SEARCH_MILLIS) {
            try {
                catalog.seriesNamed(name).firstOrNull { it.serverId == link.serverId }?.bookCount
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }
        }
        lock.withLock { volumes[key] = count }
        return count
    }

    /** A manga shown on the list, for its screen to show straight away. */
    suspend fun shown(id: Int): MalTrendingBook? = lock.withLock { books[id] }

    /** A manga's screen: MyAnimeList's details with the synopsis, your list status and AniList's reviews. */
    suspend fun details(id: Int): SocialLoad<MalBookDetails> = attempt {
        coroutineScope {
            val manga = async { account.call { api.manga(it, id) } }
            val showReviews = account.store.switch(SiteSwitch.REVIEWS).first()
            val reviews = async {
                if (!showReviews) Result.success(null)
                else try {
                    Result.success(aniListCaller.call { aniList.reviewsByMalId(id, REVIEWS_SHOWN) })
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Result.failure(e)
                }
            }
            val m = manga.await()
            val listed = shown(id)
            val book = MalTrendingRules.book(listed?.rank ?: 0, m).copy(library = libraryMarks()[id])
            lock.withLock { books[id] = book.copy(rank = listed?.rank ?: 0) }
            val read = reviews.await()
            MalBookDetails(
                book = book,
                yourStatus = MalTrendingRules.yourStatus(m.myStatus),
                reviews = read.getOrNull()?.reviews.orEmpty().take(REVIEWS_SHOWN),
                aniListUrl = read.getOrNull()?.mediaUrl,
                reviewsProblem = read.exceptionOrNull()?.let { MalInfo.ANILIST_DOWN },
            )
        }
    }

    /**
     * Where [book] is in your library: a series already matched to it, or else each server
     * searched by title and a result whose series matches it kept as the series' MyAnimeList
     * match (so it syncs, and the list knows it from then on). Ready(null) when none has it;
     * a server that doesn't answer in time is skipped.
     */
    suspend fun findInLibrary(book: MalTrendingBook): SocialLoad<SocialLibraryLink?> = attempt {
        libraryMarks()[book.id] ?: coroutineScope {
            val titles = MalTrendingRules.searchTitles(book)
            serverRepository.servers.first().map { server ->
                async {
                    val found = withTimeoutOrNull(SEARCH_MILLIS) {
                        titles.firstNotNullOfOrNull { title ->
                            val result = try {
                                catalog.books(server.id, null, title, BookSort.TITLE, page = 0)
                            } catch (e: CancellationException) {
                                throw e
                            } catch (_: Exception) {
                                null
                            }
                            (result as? Outcome.Success)?.value?.books?.let { MalTrendingRules.pick(book, it) }
                        }
                    } ?: return@async null
                    val series = SiteRules.seriesName(found)
                    val key = MalSync.seriesKey(server.id, series)
                    val kept = matches.cached(key)
                    // A series matched to another manga (or set by hand) isn't this one.
                    if (kept?.id != null && kept.id != book.id) return@async null
                    if (kept?.manual == true && kept.id == null) return@async null
                    if (kept?.id == null) {
                        matches.save(
                            key,
                            SiteMatch(
                                id = book.id, siteTitle = book.title, volumes = book.volumes?.takeIf { it > 0 },
                                title = series, author = found.authors.firstOrNull(), serverName = server.displayName,
                                serverId = server.id, bookId = found.id, coverUrl = found.coverUrl,
                            ),
                        )
                    }
                    SocialLibraryLink(server.id, server.displayName, bookId = found.id, seriesName = series)
                }
            }.awaitAll().firstOrNull { it != null }
        }
    }

    /**
     * Puts [id] on your MyAnimeList list as Plan to read, unless it's on the list already.
     * Ready with the status it has now ("Plan to read", "Reading, vol. 6").
     */
    suspend fun planToRead(id: Int): SocialLoad<String> = attempt {
        val current = account.call { api.manga(it, id) }.myStatus
        MalTrendingRules.yourStatus(current) ?: run {
            account.call { api.updateMyStatus(it, id, MalStatusUpdate(status = MalStatus.PLAN_TO_READ)) }
            SiteRules.malStatusLabel(MalStatus.PLAN_TO_READ)!!
        }
    }

    /** A Retry the user asked for: ask now even if it failed a moment ago. */
    fun retryNow() {
        account.caller.retryNow()
        aniListCaller.retryNow()
    }

    /** Pull to refresh: forget the kept pages. */
    suspend fun forget() = lock.withLock {
        pages.clear()
        volumes.clear()
    }

    /** MyAnimeList id → the server series matched to it, on a turned-on server. */
    suspend fun libraryMarks(): Map<Int, SocialLibraryLink> {
        val names = serverRepository.servers.first().associate { it.id to it.displayName }
        return matches.byId().mapNotNull { (id, m) ->
            val serverId = m.serverId?.takeIf { it in names } ?: return@mapNotNull null
            id to SocialLibraryLink(serverId, names[serverId], bookId = m.bookId, seriesName = m.title)
        }.toMap()
    }

    private suspend fun <T> attempt(block: suspend () -> T): SocialLoad<T> = try {
        SocialLoad.Ready(
            try {
                withTimeout(timeoutMillis) { block() }
            } catch (e: TimeoutCancellationException) {
                throw SiteTimeoutException("MyAnimeList", (timeoutMillis / 1000).toInt())
            },
        )
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        SocialLoad.Failed(SiteErrors.describe(e))
    }

    companion object {
        const val PAGE_SIZE = 20
        /** One server's search, inside the whole [timeoutMillis]. */
        private const val SEARCH_MILLIS = 8_000L
        private const val REVIEWS_SHOWN = 3
    }
}

package net.dexxicon.reader.core.data.whatsnext

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import net.dexxicon.reader.core.common.Outcome
import net.dexxicon.reader.core.data.CatalogRepository
import net.dexxicon.reader.core.data.ReadingProgressRepository
import net.dexxicon.reader.core.data.ServerRepository
import net.dexxicon.reader.core.data.hardcover.HardcoverAccount
import net.dexxicon.reader.core.data.hardcover.HardcoverErrors
import net.dexxicon.reader.core.data.hardcover.HardcoverMatcher
import net.dexxicon.reader.core.data.hardcover.HardcoverRules
import net.dexxicon.reader.core.data.social.SocialLibraryLink
import net.dexxicon.reader.core.datastore.WhatsNextSetup
import net.dexxicon.reader.core.datastore.WhatsNextShelf
import net.dexxicon.reader.core.model.AggregatedBook
import net.dexxicon.reader.core.model.BookDetail
import net.dexxicon.reader.core.model.BookSort
import net.dexxicon.reader.core.model.ContentFormat
import net.dexxicon.reader.core.serverapi.hardcover.HardcoverApi
import net.dexxicon.reader.core.serverapi.hardcover.HardcoverBook
import net.dexxicon.reader.core.serverapi.hardcover.HardcoverNextAbout

/**
 * issue #583 — What's next, after the review page (or straight after the last page): the next
 * books in the series (your servers first, then Hardcover), books like it and more in its genre
 * from Hardcover, and more by the author from your servers, as set up in Customize. Each shelf
 * is worked out on its own, so a server or Hardcover that doesn't answer in [timeoutMillis]
 * leaves just its shelf out. The only write is [wantToRead], when the reader taps it.
 */
class WhatsNextRepository(
    private val api: HardcoverApi,
    private val account: HardcoverAccount,
    private val matcher: HardcoverMatcher,
    private val catalog: CatalogRepository,
    private val serverRepository: ServerRepository,
    private val progress: ReadingProgressRepository,
    private val timeoutMillis: Long = 15_000,
) {
    /** Signed in to Hardcover, and the sign-in still works. */
    val connected: Flow<Boolean> = combine(account.profile, account.expired) { profile, expired -> profile != null && !expired }

    suspend fun load(detail: BookDetail, setup: WhatsNextSetup): WhatsNextPage = coroutineScope {
        val book = detail.summary
        val shown = setup.visible
        val hardcoverOn = connected.first()
        val afterAudiobook = book.format == ContentFormat.AUDIOBOOK
        val serverName = serverRepository.get(book.serverId)?.displayName
        var hardcoverError: String? = null

        // Hardcover's view of the finished book, once, for every Hardcover shelf.
        val needsHardcover = hardcoverOn && shown.any { it != WhatsNextShelf.AUTHOR }
        val about = async {
            if (!needsHardcover) return@async null
            hardcover(onError = { hardcoverError = it }) {
                val id = matcher.matchFor(book.serverId, serverName, detail).bookId ?: return@hardcover null
                id to account.call { api.nextAbout(it, id) }
            }
        }

        val series = async {
            if (WhatsNextShelf.SERIES !in shown) return@async null
            val mine = withTimeoutOrNull(timeoutMillis) { serverSeries(detail) }.orEmpty()
            val (selfId, known) = about.await() ?: (null to null)
            val theirs = if (known != null && selfId != null) {
                hardcover(onError = { hardcoverError = it }) { hardcoverSeries(known, book.seriesIndex, setup.perShelf) }.orEmpty()
            } else {
                emptyList()
            }
            WhatsNextRules.mergeSeries(mine, theirs)
        }
        val similar = async {
            if (WhatsNextShelf.SIMILAR !in shown) return@async null
            val (selfId, known) = about.await() ?: return@async null
            if (known == null || selfId == null) return@async null
            hardcover(onError = { hardcoverError = it }) {
                val genres = WhatsNextRules.genres(known.genres)
                val candidates = WhatsNextRules.overlap(known.lists, selfId, want = setup.perShelf * 2).take(CANDIDATES)
                val kept = if (genres.isEmpty()) candidates.toSet() else account.call { api.inGenres(it, candidates, genres) }
                hardcoverBooks(candidates.filter { it in kept }.take(setup.perShelf * 2), "similar")
            }
        }
        val genre = async {
            if (WhatsNextShelf.GENRE !in shown) return@async null
            val (selfId, known) = about.await() ?: return@async null
            val name = known?.let { WhatsNextRules.genres(it.genres).firstOrNull() } ?: return@async null
            name to hardcover(onError = { hardcoverError = it }) {
                val ids = account.call { api.genreBooks(it, name, setup.perShelf * 2 + 5) }.filter { it != selfId }
                hardcoverBooks(ids, "genre")
            }
        }
        val author = async {
            if (WhatsNextShelf.AUTHOR !in shown) return@async null
            val name = book.authors.firstOrNull() ?: return@async null
            name to withTimeoutOrNull(timeoutMillis) { serverAuthor(detail, name) }
        }

        val raw = mapOf(
            WhatsNextShelf.SERIES to series.await(),
            WhatsNextShelf.SIMILAR to similar.await(),
            WhatsNextShelf.GENRE to genre.await()?.second,
            WhatsNextShelf.AUTHOR to author.await()?.second,
        )
        val marked = mark(raw, hardcoverOn, selfHardcover = about.await()?.first, detail = detail)
        val genreName = genre.await()?.first
        val shelves = shown.mapNotNull { kind ->
            val books = WhatsNextRules.arrange(marked[kind].orEmpty(), setup, afterAudiobook)
            if (books.isEmpty()) return@mapNotNull null
            NextShelf(
                kind = kind,
                title = WhatsNextRules.title(kind, book.title, book.series, genreName, author.await()?.first),
                source = when {
                    books.all { it.library != null } -> "Your servers"
                    books.none { it.library != null } -> "Hardcover"
                    else -> "Your servers and Hardcover"
                },
                books = books,
            )
        }
        WhatsNextPage(shelves, hardcoverConnected = hardcoverOn, hardcoverError = hardcoverError)
    }

    /**
     * Puts [bookId] on your Want to Read shelf on Hardcover, unless it's already on a shelf
     * there. Returns the shelf it's on now, or null with [onError] told why.
     */
    suspend fun wantToRead(bookId: Int, onError: (String) -> Unit): String? = hardcover(onError) {
        val current = account.call { api.myUserBook(it, bookId) }
        if (current == null) {
            account.call { api.insertUserBook(it, bookId, JsonObject(mapOf("status_id" to JsonPrimitive(HardcoverRules.WANT_TO_READ)))) }
        }
        HardcoverRules.statusLabel(current?.statusId ?: HardcoverRules.WANT_TO_READ) ?: "Want to read"
    }

    /** The books of the finished book's series on your servers that come after it. */
    private suspend fun serverSeries(detail: BookDetail): List<NextBook> {
        val book = detail.summary
        val name = book.series ?: return emptyList()
        val groups = catalog.seriesNamed(name)
        val page = (catalog.groupBooks(groups, null, BookSort.SERIES, 0, SERIES_PAGE) as? Outcome.Success)?.value ?: return emptyList()
        val after = book.seriesIndex
        val all = page.books.filter { it.opensGroup == null && !it.isCopyOf(book.serverId, book.id) }
        val later = if (after != null) {
            all.filter { (it.seriesIndex ?: Double.MAX_VALUE) > after }
        } else {
            // No number: what follows it in the series' own order.
            val at = page.books.indexOfFirst { it.isCopyOf(book.serverId, book.id) }
            if (at < 0) all else page.books.drop(at + 1).filter { it.opensGroup == null }
        }
        return later.map { it.toNext("series", position = it.seriesIndex) }
    }

    /** More books by [name] on your servers, found by searching for the name. */
    private suspend fun serverAuthor(detail: BookDetail, name: String): List<NextBook> {
        val book = detail.summary
        val found = (catalog.allBooks(name, BookSort.TITLE, 0, AUTHOR_PAGE) as? Outcome.Success)?.value ?: return emptyList()
        return found.books
            .filter { it.opensGroup == null && WhatsNextRules.byAuthor(it.authors, name) && !it.isCopyOf(book.serverId, book.id) }
            .filterNot { it.title.equals(book.title, ignoreCase = true) }
            .map { it.toNext("author") }
    }

    /** The Hardcover books of the finished book's series after it, one per number. */
    private suspend fun hardcoverSeries(about: HardcoverNextAbout, serverIndex: Double?, perShelf: Int): List<NextBook> {
        val place = about.series.firstOrNull() ?: return emptyList()
        val entries = account.call { api.seriesEntries(it, place.seriesId) }
        val picks = WhatsNextRules.seriesPicks(entries, place.position ?: serverIndex).take(perShelf * 2)
        val positions = picks.associate { it.bookId to it.position }
        return hardcoverBooks(picks.map { it.bookId }, "series").map { it.copy(position = positions[it.hardcoverId]) }
    }

    private suspend fun hardcoverBooks(ids: List<Int>, shelf: String): List<NextBook> {
        if (ids.isEmpty()) return emptyList()
        return account.call { api.booksByIds(it, ids) }.map { it.toNext(shelf) }
    }

    /**
     * Marks every book: which Hardcover books are on your servers (from the books matched so
     * far), which are read (your progress here, your Hardcover shelves) and which are on a
     * Hardcover shelf. The finished book itself is left out.
     */
    private suspend fun mark(
        shelves: Map<WhatsNextShelf, List<NextBook>?>,
        hardcoverOn: Boolean,
        selfHardcover: Int?,
        detail: BookDetail,
    ): Map<WhatsNextShelf, List<NextBook>> {
        val names = serverRepository.servers.first().associate { it.id to it.displayName }
        val index = if (hardcoverOn) runCatching { matcher.libraryIndex() }.getOrDefault(emptyMap()) else emptyMap()
        val ids = shelves.values.flatMap { it.orEmpty() }.mapNotNull { it.hardcoverId }.distinct()
        val statuses = if (hardcoverOn && ids.isNotEmpty()) {
            hardcover(onError = {}) { account.call { api.myStatuses(it, ids) } }.orEmpty()
        } else {
            emptyMap()
        }
        val percents = progress.observeAll().first()
        val self = detail.summary
        return shelves.mapValues { (_, books) ->
            books.orEmpty().mapNotNull { b ->
                if (b.hardcoverId != null && b.hardcoverId == selfHardcover) return@mapNotNull null
                val link = b.library ?: b.hardcoverId?.let { index[it] }?.takeIf { it.first in names }
                    ?.let { (serverId, bookId) -> SocialLibraryLink(serverId, names[serverId], bookId = bookId) }
                if (link != null && link.serverId == self.serverId && link.bookId == self.id) return@mapNotNull null
                val status = b.hardcoverId?.let { statuses[it] }
                val readHere = link?.bookId?.let { WhatsNextRules.readFromPercent(percents["${link.serverId}::$it"]?.percent) } ?: false
                b.copy(
                    library = link,
                    read = b.read || readHere || status == HardcoverRules.READ,
                    hardcoverShelf = status?.takeIf { it != HardcoverRules.READ }?.let(HardcoverRules::statusLabel),
                )
            }
        }
    }

    /** Runs a Hardcover part within [timeoutMillis]; null with [onError] told why when it fails. */
    private suspend fun <T> hardcover(onError: (String) -> Unit, block: suspend () -> T): T? = try {
        val done = withTimeoutOrNull(timeoutMillis) { Result.success(block()) }
        if (done == null) onError("Hardcover didn't answer in ${timeoutMillis / 1000} seconds")
        done?.getOrNull()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        onError(HardcoverErrors.describe(e))
        null
    }

    private fun AggregatedBook.isCopyOf(serverId: String, bookId: String) =
        copies.any { it.serverId == serverId && it.bookId == bookId }

    private fun AggregatedBook.toNext(shelf: String, position: Double? = null): NextBook {
        val copy = primary
        return NextBook(
            key = "$shelf:${copy.serverId}:${copy.bookId}",
            title = title,
            author = authors.firstOrNull(),
            coverUrl = coverUrl,
            position = position,
            audiobook = format == ContentFormat.AUDIOBOOK,
            library = SocialLibraryLink(copy.serverId, copy.serverName, bookId = copy.bookId),
        )
    }

    private fun HardcoverBook.toNext(shelf: String) = NextBook(
        key = "$shelf:hc:$id",
        title = title.orEmpty(),
        author = author,
        coverUrl = image?.url,
        hardcoverId = id,
    )

    private companion object {
        /** Books asked of each server's series, enough for any series worth the name. */
        const val SERIES_PAGE = 100
        const val AUTHOR_PAGE = 40
        /** Books sharing lists with it that are checked for a shared genre. */
        const val CANDIDATES = 40
    }
}

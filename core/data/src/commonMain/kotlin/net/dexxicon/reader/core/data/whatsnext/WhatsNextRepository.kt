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
import net.dexxicon.reader.core.data.sites.SiteErrors
import net.dexxicon.reader.core.data.sites.SiteRules
import net.dexxicon.reader.core.data.social.SocialLibraryLink
import net.dexxicon.reader.core.datastore.WhatsNextSetup
import net.dexxicon.reader.core.datastore.WhatsNextShelf
import net.dexxicon.reader.core.model.AggregatedBook
import net.dexxicon.reader.core.model.BookDetail
import net.dexxicon.reader.core.model.BookSort
import net.dexxicon.reader.core.model.ContentFormat
import net.dexxicon.reader.core.model.FormatCopy
import net.dexxicon.reader.core.serverapi.hardcover.HardcoverApi
import net.dexxicon.reader.core.serverapi.hardcover.HardcoverBook
import net.dexxicon.reader.core.serverapi.hardcover.HardcoverNextAbout

/**
 * issue #583 — What's next, after the review page (or straight after the last page): the next
 * books in the series (your servers first, then Hardcover), books like it and more in its genre
 * from Hardcover, and more by the author from your servers, as set up in Customize. Each shelf
 * is worked out on its own, so a server or Hardcover that doesn't answer in [timeoutMillis]
 * leaves just its shelf out. The only write is [wantToRead], when the reader taps it.
 *
 * issue #608 — a manga (its series found on MyAnimeList or AniList) gets its suggestions from
 * those two sites instead ([MangaNext]); a comic gets Hardcover's, kept to comics, with more by
 * its writer and artist; and with Same kind only, books get no comics or manga.
 */
class WhatsNextRepository(
    private val api: HardcoverApi,
    private val account: HardcoverAccount,
    private val matcher: HardcoverMatcher,
    private val catalog: CatalogRepository,
    private val serverRepository: ServerRepository,
    private val progress: ReadingProgressRepository,
    private val manga: MangaNext? = null,
    private val timeoutMillis: Long = 15_000,
) {
    /** Signed in to Hardcover, and the sign-in still works. */
    val connected: Flow<Boolean> = combine(account.profile, account.expired) { profile, expired -> profile != null && !expired }

    suspend fun load(detail: BookDetail, setup: WhatsNextSetup): WhatsNextPage {
        val book = detail.summary
        val server = serverRepository.get(book.serverId)
        var siteError: String? = null
        val found = manga?.let { m ->
            site(onError = { siteError = it }) { m.find(book.serverId, server?.displayName, server?.type, detail) }
        }
        if (found != null) return loadManga(manga, found, detail, setup)
        val kind = if (SiteRules.isComicCandidate(book)) NextKind.COMIC else NextKind.BOOK
        return loadBooks(detail, setup, kind, server?.displayName).copy(siteError = siteError)
    }

    /** issue #608 — after a manga: MyAnimeList and AniList, with your servers' volumes and books by its author first. */
    private suspend fun loadManga(manga: MangaNext, found: MangaFound, detail: BookDetail, setup: WhatsNextSetup): WhatsNextPage = coroutineScope {
        val book = detail.summary
        val shown = setup.visible
        val names = serverRepository.servers.first().associate { it.id to it.displayName }
        val series = async {
            if (WhatsNextShelf.SERIES !in shown) null else withTimeoutOrNull(timeoutMillis) { serverSeries(detail) }.orEmpty()
        }
        val author = async {
            if (WhatsNextShelf.AUTHOR !in shown) return@async null
            val name = book.authors.firstOrNull() ?: return@async emptyList()
            withTimeoutOrNull(timeoutMillis) { serverAuthor(detail, name) }.orEmpty()
        }
        val mine = series.await()
        val lastOnServers = mine?.mapNotNull { SiteRules.volumeOf(it.title, it.position) }?.maxOrNull()
        var siteError: String? = null
        val sites = site(onError = { siteError = it }) {
            manga.load(found, detail, shown.toSet(), setup.mangaSource, setup.sameKindOnly, setup.perShelf, lastOnServers, names)
        }
        val serverAuthors = author.await()
        val raw = mapOf(
            WhatsNextShelf.SERIES to mine?.let { it + listOfNotNull(sites?.rest) },
            WhatsNextShelf.SIMILAR to sites?.books?.get(WhatsNextShelf.SIMILAR),
            WhatsNextShelf.GENRE to sites?.books?.get(WhatsNextShelf.GENRE),
            WhatsNextShelf.AUTHOR to serverAuthors?.let { here -> here + sites?.books?.get(WhatsNextShelf.AUTHOR).orEmpty().notIn(here) },
            WhatsNextShelf.ARTIST to sites?.books?.get(WhatsNextShelf.ARTIST),
        )
        val marked = mark(raw, hardcoverOn = false, selfHardcover = null, detail = detail)
        val shelves = shown.mapNotNull { kind ->
            val books = WhatsNextRules.arrange(marked[kind].orEmpty(), setup, afterAudiobook = false)
            if (books.isEmpty()) return@mapNotNull null
            NextShelf(
                kind = kind,
                title = WhatsNextRules.title(
                    kind, SiteRules.seriesName(book), book.series, sites?.genreTitle,
                    sites?.writer ?: book.authors.firstOrNull(), sites?.artist,
                ),
                source = when (kind) {
                    WhatsNextShelf.SIMILAR -> sites?.similarSource ?: "AniList"
                    WhatsNextShelf.SERIES -> WhatsNextRules.source(books, if (found.aniListId != null) "AniList" else "MyAnimeList")
                    else -> WhatsNextRules.source(books, "AniList")
                },
                books = books,
            )
        }
        WhatsNextPage(
            shelves = shelves,
            hardcoverConnected = connected.first(),
            kind = NextKind.MANGA,
            siteError = siteError ?: sites?.error,
        )
    }

    /** Books and comics: Hardcover, as #583 built it, with comics kept to comics (issue #608). */
    private suspend fun loadBooks(detail: BookDetail, setup: WhatsNextSetup, kind: NextKind, serverName: String?): WhatsNextPage = coroutineScope {
        val book = detail.summary
        val shown = setup.visible
        val hardcoverOn = connected.first()
        val afterAudiobook = book.format == ContentFormat.AUDIOBOOK
        val comic = kind == NextKind.COMIC
        val sameKind = setup.sameKindOnly
        val seriesName = SiteRules.seriesName(book)
        var hardcoverError: String? = null

        // Hardcover's view of the finished book, once, for every Hardcover shelf. A comic issue
        // Hardcover doesn't have is looked up by its series (a collected volume stands in); that
        // stand-in is never saved as the issue's match, so it's never synced.
        val needsHardcover = hardcoverOn && (comic || shown.any { it != WhatsNextShelf.AUTHOR })
        val about = async {
            if (!needsHardcover) return@async null
            hardcover(onError = { hardcoverError = it }) {
                val matched = matcher.matchFor(book.serverId, serverName, detail).bookId
                val id = matched ?: if (comic) standIn(seriesName, book.authors) else null
                if (id == null) return@hardcover null
                Known(id, account.call { api.nextAbout(it, id) }, standIn = matched == null)
            }
        }

        val series = async {
            if (WhatsNextShelf.SERIES !in shown) return@async null
            val mine = withTimeoutOrNull(timeoutMillis) { serverSeries(detail) }.orEmpty()
            val known = about.await()
            // A stand-in's series is of collected volumes, not of this run's issues.
            val theirs = if (known?.about != null && !known.standIn) {
                hardcover(onError = { hardcoverError = it }) { hardcoverSeries(known.about, book.seriesIndex, setup.perShelf) }.orEmpty()
            } else {
                emptyList()
            }
            WhatsNextRules.mergeSeries(mine, theirs)
        }
        val similar = async {
            if (WhatsNextShelf.SIMILAR !in shown) return@async null
            val known = about.await() ?: return@async null
            val facts = known.about ?: return@async null
            hardcover(onError = { hardcoverError = it }) {
                val genres = WhatsNextRules.genres(facts.genres).let { if (comic) WhatsNextRules.storyGenres(it) else it }
                val candidates = WhatsNextRules.overlap(facts.lists, known.id, want = setup.perShelf * 2).take(CANDIDATES)
                val kept = if (genres.isEmpty()) candidates.toSet() else account.call { api.inGenres(it, candidates, genres) }
                val ids = keepKind(candidates.filter { it in kept }, kind, sameKind)
                hardcoverBooks(ids.take(setup.perShelf * 2), "similar")
            }
        }
        val genre = async {
            if (WhatsNextShelf.GENRE !in shown) return@async null
            val known = about.await() ?: return@async null
            val facts = known.about ?: return@async null
            val name = WhatsNextRules.genres(facts.genres).let { if (comic) WhatsNextRules.storyGenres(it) else it }.firstOrNull() ?: return@async null
            name to hardcover(onError = { hardcoverError = it }) {
                // Comics are a small part of any genre: ask for more, so enough are left.
                val asked = if (comic && sameKind) setup.perShelf * 6 + 10 else setup.perShelf * 2 + 5
                val ids = account.call { api.genreBooks(it, name, asked) }.filter { it != known.id }
                hardcoverBooks(keepKind(ids, kind, sameKind).take(setup.perShelf * 2), "genre")
            }
        }
        val author = async {
            if (WhatsNextShelf.AUTHOR !in shown) return@async null
            val name = book.authors.firstOrNull() ?: about.await()?.about?.credits?.firstOrNull { WhatsNextRules.isWriterRole(it.role) }?.name
                ?: return@async null
            val here = withTimeoutOrNull(timeoutMillis) { serverAuthor(detail, name) }.orEmpty()
            // issue #608 — comics also get Hardcover's books by the writer.
            val theirs = if (comic && hardcoverOn) {
                hardcover(onError = { hardcoverError = it }) { hardcoverBy(name, kind, sameKind, about.await(), seriesName, "author") }.orEmpty()
            } else {
                emptyList()
            }
            name to (here + theirs)
        }
        val artist = async {
            if (WhatsNextShelf.ARTIST !in shown || !comic || !hardcoverOn) return@async null
            val known = about.await() ?: return@async null
            val writer = book.authors.firstOrNull()
            val name = known.about?.credits?.firstOrNull { WhatsNextRules.isArtistRole(it.role) && it.name != writer }?.name ?: return@async null
            name to hardcover(onError = { hardcoverError = it }) { hardcoverBy(name, kind, sameKind, known, seriesName, "artist") }
        }

        val raw = mapOf(
            WhatsNextShelf.SERIES to series.await(),
            WhatsNextShelf.SIMILAR to similar.await(),
            WhatsNextShelf.GENRE to genre.await()?.second,
            WhatsNextShelf.AUTHOR to author.await()?.second,
            WhatsNextShelf.ARTIST to artist.await()?.second,
        )
        val marked = mark(raw, hardcoverOn, selfHardcover = about.await()?.takeUnless { it.standIn }?.id, detail = detail)
        val genreName = genre.await()?.first
        val shelves = shown.mapNotNull { shelf ->
            val books = WhatsNextRules.arrange(marked[shelf].orEmpty(), setup, afterAudiobook)
            if (books.isEmpty()) return@mapNotNull null
            NextShelf(
                kind = shelf,
                title = WhatsNextRules.title(
                    shelf, if (comic) seriesName else book.title, book.series, genreName, author.await()?.first, artist.await()?.first,
                ),
                source = WhatsNextRules.source(books, "Hardcover"),
                books = books,
            )
        }
        WhatsNextPage(shelves, hardcoverConnected = hardcoverOn, hardcoverError = hardcoverError, kind = kind)
    }

    /** The finished book on Hardcover: [standIn] when it's a collected volume found for a comic's series. */
    private class Known(val id: Int, val about: HardcoverNextAbout?, val standIn: Boolean)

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

    /** issue #608 — a collected volume of [series] on Hardcover, standing in for an issue it doesn't have. */
    private suspend fun standIn(series: String, authors: List<String>): Int? {
        if (series.length < 2) return null
        val hits = account.call { api.searchBooks(it, series, 15) }
        return WhatsNextRules.seriesStandIn(series, authors, hits)?.bookId
    }

    /**
     * issue #608 — [ids] kept to the finished book's kind when Same kind only is on: comics
     * after a comic, and no comics or manga after a book.
     */
    private suspend fun keepKind(ids: List<Int>, kind: NextKind, sameKind: Boolean): List<Int> {
        if (!sameKind || ids.isEmpty()) return ids
        return when (kind) {
            NextKind.COMIC -> account.call { api.inGenres(it, ids, WhatsNextRules.COMIC_GENRES) }.let { c -> ids.filter { it in c } }
            NextKind.BOOK -> account.call { api.inGenres(it, ids, WhatsNextRules.NOT_BOOK_GENRES) }.let { c -> ids.filterNot { it in c } }
            NextKind.MANGA -> ids
        }
    }

    /** issue #608 — Hardcover's books by [name], kept to the kind, one per series, without the finished one's series. */
    private suspend fun hardcoverBy(name: String, kind: NextKind, sameKind: Boolean, known: Known?, seriesName: String, shelf: String): List<NextBook> {
        val books = account.call { api.authorBooks(it, name, AUTHOR_BOOKS) }
        val kept = keepKind(books.map { it.id }, kind, sameKind).toSet()
        val left = books.filter { it.id in kept }
        val skipSeries = known?.about?.series?.map { it.seriesId }.orEmpty().toSet()
        val order = WhatsNextRules.onePerSeries(
            left.map { it.id to it.bookSeries.firstOrNull()?.seriesId },
            left.associate { it.id to it.title.orEmpty() },
            skipSeries,
            seriesName,
        )
        val byId = left.associateBy { it.id }
        return order.mapNotNull { id -> byId[id]?.toNext(shelf) }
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
                if (link != null && link.serverId == self.serverId && link.bookId == FormatCopy.wholeId(self.id)) return@mapNotNull null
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

    /** issue #608 — the same for MyAnimeList and AniList. */
    private suspend fun <T> site(onError: (String) -> Unit, block: suspend () -> T): T? = try {
        val done = withTimeoutOrNull(timeoutMillis) { Result.success(block()) }
        if (done == null) onError("MyAnimeList and AniList didn't answer in ${timeoutMillis / 1000} seconds")
        done?.getOrNull()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        onError(SiteErrors.describe(e))
        null
    }

    /** Site books not already in [here] (the same book on your servers). */
    private fun List<NextBook>.notIn(here: List<NextBook>): List<NextBook> {
        val have = here.mapNotNull { it.library?.let { l -> l.serverId to l.bookId } }.toSet()
        return filterNot { b -> b.library?.let { it.serverId to it.bookId } in have }
    }

    private fun AggregatedBook.isCopyOf(serverId: String, bookId: String) =
        FormatCopy.wholeId(bookId).let { own -> copies.any { it.serverId == serverId && it.bookId == own } }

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
        /** issue #608 — an author's books asked of Hardcover; each series' volumes come separately, so enough for several series. */
        const val AUTHOR_BOOKS = 80
    }
}

package net.dexxicon.reader.core.data.catalog

import io.ktor.client.plugins.ResponseException
import io.ktor.http.URLBuilder
import io.ktor.http.appendPathSegments
import kotlinx.io.IOException
import net.dexxicon.reader.core.common.DexxiconError
import net.dexxicon.reader.core.common.Outcome
import net.dexxicon.reader.core.common.alphabeticalOrder
import net.dexxicon.reader.core.common.alphabetically
import net.dexxicon.reader.core.common.htmlToPlainText
import net.dexxicon.reader.core.model.Acquisition
import net.dexxicon.reader.core.model.AcquisitionRelation
import net.dexxicon.reader.core.model.BookDetail
import net.dexxicon.reader.core.model.BookGroup
import net.dexxicon.reader.core.model.BookGroupKind
import net.dexxicon.reader.core.model.BookGroupPage
import net.dexxicon.reader.core.model.BookPage
import net.dexxicon.reader.core.model.BookSort
import net.dexxicon.reader.core.model.BookSummary
import net.dexxicon.reader.core.model.CalibreBookRef
import net.dexxicon.reader.core.model.ContentFormat
import net.dexxicon.reader.core.model.Server
import net.dexxicon.reader.core.serverapi.browse.CalibreBook
import net.dexxicon.reader.core.serverapi.browse.CalibreBrowseApi

/**
 * issue #329 — browses a Calibre content server through its own API (see [CalibreBrowseApi]).
 * Each of the server's libraries is a library here; series are grouped by name, as Calibre
 * does. A book can hold several formats: the best one the app reads is the book, and the other
 * readable ones are further acquisitions. Calibre keeps no reading status.
 */
class CalibreCatalogSource(
    private val api: CalibreBrowseApi,
) : CatalogSource {

    override suspend fun books(
        server: Server,
        shelfId: String?,
        query: String?,
        sort: BookSort,
        page: Int,
        pageSize: Int,
        formats: Set<ContentFormat>?,
        facetHref: String?,
        unreadOnly: Boolean,
    ): Outcome<BookPage> = call {
        listBooks(server, shelfId, searchTerms(query), sort, page, pageSize, formats)
    }

    override suspend fun detail(server: Server, bookId: String): Outcome<BookDetail> {
        val ref = CalibreBookRef.parse(bookId) ?: return Outcome.Failure(DexxiconError.NotFound("Not a Calibre book"))
        return call {
            val book = api.book(url(server, "ajax", "book", ref.id.toString(), ref.libraryId) { it("category_urls", "false") })
            val readable = readableFormats(book.formats)
            val primary = readable.firstOrNull() ?: book.formats.minByOrNull { formatOf(it).priority }
            BookDetail(
                summary = book.toSummary(server, ref),
                description = book.comments?.htmlToPlainText()?.takeIf { it.isNotBlank() },
                publisher = book.publisher?.takeIf { it.isNotBlank() },
                publishedDate = book.pubdate?.takeUnless { it == "None" || it.startsWith("0101") }?.substringBefore('T'),
                language = book.languages.firstOrNull(),
                isbn = book.identifiers["isbn"],
                pageCount = book.pages?.takeIf { it > 0 && primary?.let(::formatOf) != ContentFormat.EPUB },
                categories = book.tags,
                fileExtension = primary?.lowercase(),
                fileSizeBytes = primary?.let { book.formatMetadata[it]?.size },
                acquisitions = readable.map { format ->
                    Acquisition(
                        href = server.resolve("/get/${format.uppercase()}/${ref.id}/${ref.libraryId}"),
                        mediaType = mediaType(format),
                        format = formatOf(format),
                        // Fetched whole, then opened: a ranged reader signs every request anew,
                        // which the iOS readers (given one header) can't do.
                        relation = AcquisitionRelation.OPEN_ACCESS,
                        sizeBytes = book.formatMetadata[format]?.size,
                    )
                },
            )
        }
    }

    override suspend fun groups(server: Server, kind: BookGroupKind): Outcome<List<BookGroup>> = call {
        when (kind) {
            BookGroupKind.LIBRARY -> libraries(server).map { (id, name) ->
                BookGroup(server.id, kind, id, name, serverName = server.displayName)
            }
            BookGroupKind.COLLECTION, BookGroupKind.SMART, BookGroupKind.SERIES -> emptyList()
        }
    }

    override suspend fun series(server: Server, query: String?, page: Int, pageSize: Int): Outcome<BookGroupPage> = call {
        // The server can't search or page one series list across libraries, so it's all fetched.
        val counts = LinkedHashMap<String, Int>()
        for ((library, _) in libraries(server)) {
            val category = api.category(
                url(server, "ajax", "category", SERIES_CATEGORY, library) { it("num", ALL_SERIES.toString()) },
            )
            category.items.forEach { counts[it.name] = (counts[it.name] ?: 0) + it.count }
        }
        val wanted = query?.trim().orEmpty()
        val names = counts.keys.filter { it.contains(wanted, ignoreCase = true) }.sortedWith(alphabeticalOrder())
        val from = page * pageSize
        BookGroupPage(
            groups = names.drop(from).take(pageSize).map { name ->
                BookGroup(
                    serverId = server.id,
                    kind = BookGroupKind.SERIES,
                    id = name,
                    name = name,
                    bookCount = counts[name],
                    serverName = server.displayName,
                )
            },
            hasMore = from + pageSize < names.size,
        )
    }

    override suspend fun groupBooks(
        server: Server,
        group: BookGroup,
        query: String?,
        sort: BookSort,
        page: Int,
        pageSize: Int,
        formats: Set<ContentFormat>?,
        facetHref: String?,
        unreadOnly: Boolean,
    ): Outcome<BookPage> = call {
        when (group.kind) {
            BookGroupKind.LIBRARY -> listBooks(server, group.id, searchTerms(query), sort, page, pageSize, formats)
            // A series always reads in its own order.
            BookGroupKind.SERIES -> listBooks(
                server, null, listOf("series:\"=${escaped(group.id)}\"") + searchTerms(query),
                BookSort.SERIES, page, pageSize, formats = null,
            )
            BookGroupKind.COLLECTION, BookGroupKind.SMART -> BookPage(emptyList(), page, hasMore = false, total = 0)
        }
    }

    /** The libraries, the default one first. */
    private suspend fun libraries(server: Server): List<Pair<String, String>> {
        val info = api.libraries(server.resolve("/ajax/library-info"))
        return info.libraries.toList().sortedByDescending { it.first == info.defaultLibrary }
    }

    /**
     * A page of books matching every one of [terms], from one library or, with none named, from
     * each of them (a page apiece, merged into one order).
     */
    private suspend fun listBooks(
        server: Server,
        libraryId: String?,
        terms: List<String>,
        sort: BookSort,
        page: Int,
        pageSize: Int,
        formats: Set<ContentFormat>?,
    ): BookPage {
        val formatTerm = formats?.let { wanted ->
            val names = wanted.flatMap { calibreNames(it) }
            if (names.isEmpty()) return BookPage(emptyList(), page, hasMore = false, total = 0)
            names.joinToString(" or ", "(", ")") { "formats:\"=${it.uppercase()}\"" }
        }
        val search = (terms + listOfNotNull(formatTerm)).joinToString(" ")
        val ids = libraryId?.let { listOf(it) } ?: libraries(server).map { it.first }
        var total = 0
        var hasMore = false
        val found = mutableListOf<Pair<CalibreBookRef, CalibreBook>>()
        for (library in ids) {
            val result = api.search(
                url(server, "ajax", "search", library) {
                    it("num", pageSize.toString())
                    it("offset", (page * pageSize).toString())
                    it("sort", sortField(sort))
                    it("sort_order", if (sort == BookSort.RECENT) "desc" else "asc")
                    if (search.isNotEmpty()) it("query", search)
                },
            )
            total += result.total
            hasMore = hasMore || (page + 1) * pageSize < result.total
            // Asked for no ids, the server sends the whole library.
            if (result.bookIds.isEmpty()) continue
            val books = api.books(
                url(server, "ajax", "books", library) {
                    it("ids", result.bookIds.joinToString(","))
                    it("category_urls", "false")
                },
            )
            result.bookIds.forEach { id -> books[id.toString()]?.let { found += CalibreBookRef(id, library) to it } }
        }
        val ordered = if (ids.size > 1) merged(found, sort) else found
        return BookPage(
            books = ordered.map { (ref, book) -> book.toSummary(server, ref) },
            page = page,
            hasMore = hasMore,
            total = total,
        )
    }

    private fun merged(books: List<Pair<CalibreBookRef, CalibreBook>>, sort: BookSort) = when (sort) {
        BookSort.RECENT -> books.sortedByDescending { it.second.timestamp.orEmpty() }
        BookSort.TITLE -> books.sortedWith(alphabetically { it.second.titleSort ?: it.second.title })
        BookSort.SERIES -> books.sortedWith(
            alphabetically<Pair<CalibreBookRef, CalibreBook>> { it.second.series.orEmpty() }.thenBy { it.second.seriesIndex ?: 0.0 },
        )
    }

    private fun CalibreBook.toSummary(server: Server, ref: CalibreBookRef) = BookSummary(
        id = ref.bookId,
        serverId = server.id,
        title = title,
        authors = authors,
        series = series?.takeIf { it.isNotBlank() },
        // Calibre numbers every book, 1 where there's no series.
        seriesIndex = seriesIndex?.takeIf { !series.isNullOrBlank() },
        coverUrl = url(server, "get", "thumb", ref.id.toString(), ref.libraryId) { it("sz", COVER_SIZE) },
        format = (readableFormats(formats).firstOrNull() ?: formats.minByOrNull { formatOf(it).priority })
            ?.let(::formatOf) ?: ContentFormat.UNKNOWN,
        shelfId = ref.libraryId,
    )

    private fun url(
        server: Server,
        vararg segments: String,
        parameters: ((String, String) -> Unit) -> Unit = {},
    ): String = URLBuilder(server.normalizedBaseUrl).apply {
        appendPathSegments(segments.toList())
        parameters { name, value -> this.parameters.append(name, value) }
    }.buildString()

    private suspend inline fun <T> call(block: () -> T): Outcome<T> = try {
        Outcome.Success(block())
    } catch (e: ResponseException) {
        when (val status = e.response.status.value) {
            401, 403 -> Outcome.Failure(
                DexxiconError.Unauthorized("Calibre refused the sign-in — check the username and password in Settings"),
            )
            // issue #251 — "gone" has to be told apart from "unreachable" for Home to prune.
            404 -> Outcome.Failure(DexxiconError.NotFound("That's no longer on the server"))
            else -> Outcome.Failure(DexxiconError.Network("Server returned HTTP $status"))
        }
    } catch (e: IOException) {
        Outcome.Failure(DexxiconError.Network(e.message ?: "Network error", cause = e))
    } catch (e: Exception) {
        Outcome.Failure(DexxiconError.Unknown(e.message, e))
    }

    companion object {
        /** "series", as Calibre writes a category's name in a URL. */
        private const val SERIES_CATEGORY = "736572696573"
        private const val ALL_SERIES = 100_000
        private const val COVER_SIZE = "400x600"

        /**
         * The formats the app reads, best first. A KEPUB is an EPUB. issue #620 — MOBI, AZW3
         * and FB2 open converted to an EPUB, so a book's own EPUB comes before them.
         */
        private val READABLE = listOf("epub", "kepub", "cbz", "cbr", "pdf", "azw3", "azw", "mobi", "fb2")

        /** Of a book's [formats] (lower-case, as Calibre names them), the readable ones, best first. */
        fun readableFormats(formats: List<String>): List<String> = READABLE.filter { it in formats }

        fun formatOf(format: String): ContentFormat = when (format.lowercase()) {
            "epub", "kepub" -> ContentFormat.EPUB
            "cbz", "cbr" -> ContentFormat.COMIC
            "pdf" -> ContentFormat.PDF
            "azw3", "azw" -> ContentFormat.AZW3
            "mobi" -> ContentFormat.MOBI
            "fb2" -> ContentFormat.FB2
            else -> ContentFormat.UNKNOWN
        }

        private fun calibreNames(format: ContentFormat): List<String> = when (format) {
            ContentFormat.EPUB -> listOf("epub", "kepub")
            ContentFormat.COMIC -> listOf("cbz", "cbr")
            ContentFormat.PDF -> listOf("pdf")
            ContentFormat.AZW3 -> listOf("azw3", "azw")
            ContentFormat.MOBI -> listOf("mobi")
            ContentFormat.FB2 -> listOf("fb2")
            ContentFormat.AUDIOBOOK, ContentFormat.UNKNOWN -> emptyList()
        }

        private fun mediaType(format: String): String = when (format) {
            "cbz" -> "application/vnd.comicbook+zip"
            "cbr" -> "application/vnd.comicbook-rar"
            "pdf" -> "application/pdf"
            "azw3", "azw" -> "application/vnd.amazon.ebook"
            "mobi" -> "application/x-mobipocket-ebook"
            "fb2" -> "application/x-fictionbook+xml"
            else -> "application/epub+zip"
        }

        private fun sortField(sort: BookSort): String = when (sort) {
            BookSort.RECENT -> "timestamp"
            BookSort.TITLE -> "title"
            BookSort.SERIES -> "series"
        }

        private fun escaped(text: String): String = text.replace("\\", "\\\\").replace("\"", "\\\"")

        /**
         * What the user typed as Calibre search terms: each word quoted, so a colon or a bracket
         * is text to find rather than part of its search language.
         */
        fun searchTerms(query: String?): List<String> = query.orEmpty().split(Regex("\\s+")).filter { it.isNotEmpty() }
            .map { word ->
                // Inside quotes a leading =, ~ or ^ still asks for a kind of match.
                val prefix = if (word.first() in "=~^") "\\" else ""
                "\"$prefix${escaped(word)}\""
            }
    }
}

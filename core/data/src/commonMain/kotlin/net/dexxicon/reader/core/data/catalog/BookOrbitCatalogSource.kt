package net.dexxicon.reader.core.data.catalog

import net.dexxicon.reader.core.data.bookOrbitCawpile
import net.dexxicon.reader.core.data.bookOrbitReview
import net.dexxicon.reader.core.data.pairing.AudiobookHalf
import net.dexxicon.reader.core.common.DexxiconError
import net.dexxicon.reader.core.common.Outcome
import net.dexxicon.reader.core.common.htmlToPlainText
import net.dexxicon.reader.core.model.Acquisition
import net.dexxicon.reader.core.model.AcquisitionRelation
import net.dexxicon.reader.core.model.AudiobookInfo
import net.dexxicon.reader.core.model.ReadAlongInfo
import net.dexxicon.reader.core.model.BookDetail
import net.dexxicon.reader.core.model.BookGroup
import net.dexxicon.reader.core.model.BookGroupKind
import net.dexxicon.reader.core.model.BookGroupPage
import net.dexxicon.reader.core.model.Chapter
import net.dexxicon.reader.core.model.BookPage
import net.dexxicon.reader.core.model.BookSort
import net.dexxicon.reader.core.model.BookSummary
import net.dexxicon.reader.core.model.ContentFormat
import net.dexxicon.reader.core.model.Server
import net.dexxicon.reader.core.serverapi.browse.BookOrbitBook
import net.dexxicon.reader.core.serverapi.browse.BookOrbitBrowseApi
import net.dexxicon.reader.core.serverapi.browse.BookOrbitFile
import net.dexxicon.reader.core.serverapi.browse.BookOrbitPagination
import net.dexxicon.reader.core.serverapi.browse.BookOrbitQuery
import net.dexxicon.reader.core.serverapi.browse.BookOrbitFilterRule
import net.dexxicon.reader.core.serverapi.browse.BookOrbitFilterGroup
import net.dexxicon.reader.core.serverapi.browse.BookOrbitSort
import io.ktor.client.plugins.ResponseException
import io.ktor.http.URLBuilder
import kotlinx.io.IOException

/**
 * Browses BookOrbit via its native REST API (JWT bearer) — no OPDS user required.
 * The book list comes from `POST /api/v1/books/query` (whole catalogue) or
 * `POST /api/v1/libraries/{id}/books` (one library); both share the request/response shape.
 *
 * issue #755 — BookOrbit can merge a book and its audiobook into one book with both files. Such
 * a book is listed twice, as Storyteller's are (issue #617): its text under the book's own id,
 * and its audiobook as an [AudiobookHalf] that pairs with it. Unlike Storyteller's, the half's
 * place syncs: BookOrbit keeps the audiobook's place (`playback-state`) apart from the text's.
 */
class BookOrbitCatalogSource(
    private val api: BookOrbitBrowseApi,
    /**
     * issue #784 — whether a server has magazines (BookOrbit 3.13.0): its Series then lists book
     * series only, as magazines have their own view.
     */
    private val hasMagazines: suspend (Server) -> Boolean = { false },
    /**
     * issue #755 — merged books (on [serverId]) whose primary file is the audiobook. The app
     * listed them as audiobooks under the book's own id before, which is now the text's; what it
     * kept for them as audiobooks moves to the [AudiobookHalf].
     */
    private val onMergedAudiobooks: suspend (serverId: String, bookIds: List<String>) -> Unit = { _, _ -> },
) : CatalogSource {

    override val collectionEditor: CollectionEditor = BookOrbitCollections(api)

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
        val url = when (shelfId) {
            null -> server.resolve("/api/v1/books/query")
            else -> server.resolve("/api/v1/libraries/$shelfId/books")
        }
        val response = api.booksQuery(
            url = url,
            body = BookOrbitQuery(
                sort = sortModel(sort),
                q = query?.trim()?.takeIf { it.isNotEmpty() },
                pagination = BookOrbitPagination(page = page, size = pageSize),
                filter = formatFilter(formats),
            ),
        )
        pageOf(server, response.items, response.page, response.total, pageSize, formats)
    }

    /** One page of [items], each merged book as its text and its audiobook (issue #755). */
    private suspend fun pageOf(
        server: Server,
        items: List<BookOrbitBook>,
        page: Int,
        total: Int,
        pageSize: Int,
        formats: Set<ContentFormat>?,
    ): BookPage {
        noteMergedAudiobooks(server, items)
        return BookPage(
            books = items.flatMap { it.summaries(server, formats) },
            page = page,
            hasMore = (page + 1) * pageSize < total,
            total = total,
        )
    }

    private suspend fun noteMergedAudiobooks(server: Server, books: List<BookOrbitBook>) {
        val ids = books.filter { it.isMerged() && it.primaryFile?.isAudio() == true }.map { it.id.toString() }
        if (ids.isNotEmpty()) runCatching { onMergedAudiobooks(server.id, ids) }
    }

    override suspend fun groups(server: Server, kind: BookGroupKind): Outcome<List<BookGroup>> = call {
        fun group(id: Long, name: String, count: Int?) =
            BookGroup(server.id, kind, id.toString(), name, count, serverName = server.displayName)
        when (kind) {
            BookGroupKind.LIBRARY -> api.libraries(server.resolve("/api/v1/libraries"))
                .map { group(it.id, it.name, it.bookCount) }
            // Podcast collections/scopes share these endpoints; only book ones belong here.
            BookGroupKind.COLLECTION -> api.collections(server.resolve("/api/v1/collections"))
                .filter { it.isBooks }
                .map { group(it.id, it.name, it.bookCount) }
            BookGroupKind.SMART -> api.smartScopes(server.resolve("/api/v1/smart-scopes"))
                .filter { it.isBooks }
                .map { group(it.id, it.name, it.bookCount) }
            BookGroupKind.SERIES -> emptyList()
        }
    }

    override suspend fun series(
        server: Server,
        query: String?,
        page: Int,
        pageSize: Int,
    ): Outcome<BookGroupPage> = call {
        val url = URLBuilder(server.resolve("/api/v1/series")).apply {
            parameters.append("page", page.toString())
            parameters.append("size", pageSize.coerceAtMost(MAX_SERIES_PAGE).toString())
            parameters.append("sort", "name")
            parameters.append("order", "asc")
            query?.trim()?.takeIf { it.isNotEmpty() }?.let { parameters.append("q", it) }
            if (hasMagazines(server)) parameters.append("kind", "books")
        }.buildString()
        val response = api.series(url)
        BookGroupPage(
            groups = response.items.map { s ->
                BookGroup(
                    serverId = server.id,
                    kind = BookGroupKind.SERIES,
                    id = s.id.toString(),
                    name = s.name,
                    bookCount = s.bookCount,
                    coverUrl = s.coverBookIds.firstOrNull()?.let { server.resolve("/api/v1/books/$it/cover") },
                    serverName = server.displayName,
                    authors = s.authors,
                )
            },
            hasMore = (response.page + 1) * response.size.coerceAtLeast(1) < response.total,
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
    ): Outcome<BookPage> {
        val queryPath = when (group.kind) {
            BookGroupKind.LIBRARY -> return books(server, group.id, query, sort, page, pageSize, formats, facetHref, unreadOnly)
            BookGroupKind.COLLECTION -> "/api/v1/collections/${group.id}/books/query"
            BookGroupKind.SMART -> "/api/v1/smart-scopes/${group.id}/books/query"
            BookGroupKind.SERIES -> null
        }
        return call {
            val response = if (queryPath != null) {
                // Same BookQuery body/BooksPage response as /books/query — the server runs all
                // of them through one BookQueryPipe.
                api.booksQuery(
                    url = server.resolve(queryPath),
                    body = BookOrbitQuery(
                        sort = sortModel(sort),
                        q = query?.trim()?.takeIf { it.isNotEmpty() },
                        pagination = BookOrbitPagination(page = page, size = pageSize),
                        filter = formatFilter(formats),
                    ),
                )
            } else {
                api.booksPage(
                    URLBuilder(server.resolve("/api/v1/series/${group.id}/books")).apply {
                        parameters.append("page", page.toString())
                        parameters.append("size", pageSize.coerceAtMost(MAX_SERIES_PAGE).toString())
                        parameters.append("sort", "seriesIndex")
                        parameters.append("order", "asc")
                    }.buildString(),
                )
            }
            pageOf(server, response.items, response.page, response.total, pageSize, formats)
        }
    }

    override suspend fun wantToRead(server: Server): Outcome<List<BookSummary>> = call {
        api.dashboardScroller(
            server.resolve("/api/v1/dashboard/scrollers/want-to-read?limit=50"),
        ).map { it.toSummary(server) }
    }

    override suspend fun detail(server: Server, bookId: String): Outcome<BookDetail> = call {
        // issue #755 — a merged book's audiobook: the book, as its audio file.
        val half = AudiobookHalf.bookIdOf(bookId)
        val serverBookId = half ?: bookId
        val book = api.book(server.resolve("/api/v1/books/$serverBookId"))
        val merged = book.isMerged()
        if (half != null && !merged) throw MissingHalfException()
        if (half == null) noteMergedAudiobooks(server, listOf(book))
        val summary = if (half != null) book.audiobookHalfSummary(server) else book.toSummary(server)
        val file = when {
            half != null -> book.audioFile()
            merged -> book.textFile()
            else -> book.readerFile
        }
        // issue #192 — server 2.10.0 404s `files/{id}/serve` for audio formats; audiobooks
        // stream from a dedicated per-asset route instead, discovered via the manifest. Null
        // on a pre-2.10 server (no manifest at all) — falls through to the old `file`-based
        // acquisition below, which still works there since only 2.10+ 404s it for audio.
        val manifest = if (summary.format == ContentFormat.AUDIOBOOK) {
            api.audiobookManifestOrNull(server.resolve("/api/v1/audiobooks/$serverBookId/manifest"))
        } else {
            null
        }
        val audiobookAsset = manifest?.orderedAssets?.firstOrNull()
        val metadataChapters = book.audioMetadata?.chapters.orEmpty().mapNotNull { c ->
            c.title?.let { Chapter(it, c.startMs ?: 0L) }
        }
        // issue #640 — every file of a book made of several, not just the first.
        val multiFile = manifest?.let {
            bookOrbitMultiFileAudio(server::resolve, serverBookId, it, book.files, metadataChapters)
        }
        val firstAssetFile = audiobookAsset?.fileId?.let { id -> book.files.firstOrNull { it.id == id } }
        BookDetail(
            summary = summary,
            description = book.description?.htmlToPlainText()?.takeIf { it.isNotBlank() },
            publisher = book.publisher,
            publishedDate = book.publishedDate ?: book.publishedYear?.toString(),
            language = book.language,
            isbn = book.isbn13 ?: book.isbn10,
            pageCount = book.pageCount,
            narrators = book.narrators,
            categories = book.genres,
            readingStatus = net.dexxicon.reader.core.model.ReadingStatus.fromServer(book.readStatus?.status),
            rating = book.rating,
            review = bookOrbitReview(book.personalNote, book.personalNoteUpdatedAt),
            cawpile = bookOrbitCawpile(book.cawpile),
            fileExtension = if (multiFile != null) {
                multiFile.tracks.first().fileExtension
            } else {
                fileExtensionOf(file?.format, file?.filename)
            },
            fileSizeBytes = if (multiFile != null) {
                manifest.assets?.let { all -> all.mapNotNull { it.sizeBytes }.takeIf { it.size == all.size }?.sum() }
            } else {
                file?.sizeBytes
            },
            audio = multiFile ?: book.audioMetadata?.takeIf { summary.format == ContentFormat.AUDIOBOOK }?.let { am ->
                AudiobookInfo(
                    durationMs = (am.durationSeconds ?: file?.durationSeconds ?: 0L) * 1000L,
                    chapters = metadataChapters,
                )
            },
            acquisitions = listOfNotNull(
                when {
                    audiobookAsset != null -> Acquisition(
                        href = server.resolve("/api/v1/audiobooks/$serverBookId/assets/${audiobookAsset.assetId}/content"),
                        mediaType = summary.format.name,
                        format = summary.format,
                        relation = AcquisitionRelation.ACQUIRE,
                        sizeBytes = audiobookAsset.sizeBytes ?: (firstAssetFile ?: file)?.sizeBytes,
                    )
                    file != null -> Acquisition(
                        href = server.resolve("/api/v1/books/files/${file.id}/serve"),
                        mediaType = summary.format.name,
                        format = summary.format,
                        relation = AcquisitionRelation.ACQUIRE,
                        sizeBytes = file.sizeBytes,
                    )
                    else -> null
                },
            ),
            formats = if (summary.format == ContentFormat.AUDIOBOOK) emptyList() else book.textFormats(server, file),
            readAlong = book.takeIf { half == null }?.readAlongFile()?.let { f ->
                ReadAlongInfo(
                    fileId = f.id,
                    durationSeconds = f.mediaOverlay?.durationSeconds,
                    href = server.resolve("/api/v1/books/files/${f.id}/serve"),
                    sizeBytes = f.sizeBytes,
                    textOnlyHref = server.resolve("/api/v1/books/files/${f.id}/audioless-epub/download"),
                )
            },
        )
    }

    /**
     * issue #495 — the EPUB with narration: the primary file when it has some, else another
     * EPUB of the book that does (BookOrbit keeps a read-along as its own file).
     */
    private fun BookOrbitBook.readAlongFile(): BookOrbitFile? {
        fun BookOrbitFile.readsAlong() = format.equals("epub", ignoreCase = true) && mediaOverlay?.available == true
        return primaryFile?.takeIf { it.readsAlong() } ?: files.firstOrNull { it.readsAlong() }
    }

    private fun BookOrbitBook.toSummary(server: Server) = BookSummary(
        id = id.toString(),
        serverId = server.id,
        title = title ?: "Untitled",
        authors = authors,
        series = seriesName,
        seriesIndex = seriesIndex?.toDoubleOrNull(),
        // Detail responses omit `hasCover`; the endpoint 404s cleanly when there is none.
        coverUrl = coverUrl(server),
        format = format(),
        shelfId = libraryId?.toString(),
        seriesId = seriesId?.toString(),
        // The server's frame follows the primary file, which may be a merged book's audiobook.
        coverAspect = when {
            isMerged() -> BOOK_COVER_ASPECT
            coverAspectRatio == "1/1" -> 1f
            coverAspectRatio != null -> BOOK_COVER_ASPECT
            else -> null
        },
        issue = magazineIssue(),
        readingStatus = net.dexxicon.reader.core.model.ReadingStatus.fromServer(readStatus?.status),
    )

    /** issue #755 — a merged book's audiobook, listed beside its text. */
    private fun BookOrbitBook.audiobookHalfSummary(server: Server) = toSummary(server).copy(
        id = AudiobookHalf.idOf(id.toString()),
        coverUrl = audiobookCoverUrl(server),
        format = ContentFormat.AUDIOBOOK,
        coverAspect = 1f,
    )

    /**
     * The titles [this] book is listed as: itself, or a merged book's text and audiobook. Asked
     * for [formats], a merged book (which the server returns for either) lists only those.
     */
    private fun BookOrbitBook.summaries(server: Server, formats: Set<ContentFormat>?): List<BookSummary> {
        if (!isMerged()) return listOf(toSummary(server))
        return listOf(toSummary(server), audiobookHalfSummary(server)).filter { formats == null || it.format in formats }
    }

    // BookOrbit's sort fields (packages/types SortField): author, title, series, seriesIndex,
    // addedAt, … — NOT `seriesName`, which the query pipe rejects with a 400.
    private fun sortModel(sort: BookSort): List<BookOrbitSort> = when (sort) {
        BookSort.RECENT -> listOf(BookOrbitSort("addedAt", "desc"))
        BookSort.TITLE -> listOf(BookOrbitSort("title", "asc"))
        BookSort.SERIES -> listOf(BookOrbitSort("series", "asc"), BookOrbitSort("seriesIndex", "asc"))
    }

    /** Best-effort file extension: the server's `format` field, else the filename's suffix. */
    private fun fileExtensionOf(format: String?, filename: String?): String? {
        format?.trim()?.lowercase()?.takeIf { it.isNotBlank() }?.let { return it }
        return filename?.substringAfterLast('.', "")?.lowercase()?.takeIf { it.isNotBlank() }
    }

    /**
     * issue #287 — [formats] as a server-side `format includesAny [...]` rule: the file formats
     * [bookOrbitFormatOf] maps to each. Filtering only the returned page left "All libraries" + Comics
     * paging through a large library's other books (thousands, on a big server) before any
     * comic turned up. Null (no filter) for all formats, or none BookOrbit can name.
     */
    private fun formatFilter(formats: Set<ContentFormat>?): BookOrbitFilterGroup? {
        val names = formats?.flatMap { FILE_FORMATS[it].orEmpty() }?.takeIf { it.isNotEmpty() } ?: return null
        return BookOrbitFilterGroup(
            type = "group",
            join = "AND",
            rules = listOf(BookOrbitFilterRule(type = "rule", field = "format", operator = "includesAny", value = names)),
        )
    }

    private companion object {
        /** The series endpoints' own `@Max(100)` page-size cap. */
        const val MAX_SERIES_PAGE = 100

        /** The frame of a book's cover, as the app draws a BookOrbit `2/3` one. */
        const val BOOK_COVER_ASPECT = 0.66f

        /** The server's file format names per content format — [bookOrbitFormatOf] in reverse. */
        val FILE_FORMATS: Map<ContentFormat, List<String>> = mapOf(
            ContentFormat.EPUB to listOf("epub", "kepub"),
            ContentFormat.PDF to listOf("pdf"),
            ContentFormat.COMIC to listOf("cbz", "cbr"),
            ContentFormat.AUDIOBOOK to listOf("m4b", "mp3", "m4a", "opus", "ogg", "flac", "aac"),
            ContentFormat.MOBI to listOf("mobi", "prc"),
            ContentFormat.AZW3 to listOf("azw3", "azw"),
            ContentFormat.FB2 to listOf("fb2"),
        )
    }

    /** An audiobook half asked for, of a book that no longer holds both a text and an audiobook. */
    private class MissingHalfException : RuntimeException()

    private suspend inline fun <T> call(block: () -> T): Outcome<T> = try {
        Outcome.Success(block())
    } catch (e: MissingHalfException) {
        Outcome.Failure(DexxiconError.NotFound("That book has no audiobook on the server any more"))
    } catch (e: ResponseException) {
        val status = e.response.status.value
        if (status == 401 || status == 403) {
            Outcome.Failure(DexxiconError.Unauthorized("Session expired — reopen the server"))
        } else if (status == 404) {
            // issue #251 — "this book no longer exists" has to be told apart from "couldn't
            // reach the server", or a stale Continue entry can never safely be cleaned up.
            Outcome.Failure(DexxiconError.NotFound("That's no longer on the server"))
        } else {
            Outcome.Failure(DexxiconError.Network("Server returned HTTP $status"))
        }
    } catch (e: IOException) {
        Outcome.Failure(DexxiconError.Network(e.message ?: "Network error", cause = e))
    } catch (e: Exception) {
        Outcome.Failure(DexxiconError.Unknown(e.message, e))
    }
}

package net.dexxicon.reader.core.data.catalog

import io.ktor.client.plugins.ResponseException
import kotlinx.io.IOException
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import net.dexxicon.reader.core.common.DexxiconError
import net.dexxicon.reader.core.common.Outcome
import net.dexxicon.reader.core.common.htmlToPlainText
import net.dexxicon.reader.core.data.pagePercent
import net.dexxicon.reader.core.model.Acquisition
import net.dexxicon.reader.core.model.AcquisitionRelation
import net.dexxicon.reader.core.model.BookDetail
import net.dexxicon.reader.core.model.BookGroup
import net.dexxicon.reader.core.model.BookGroupKind
import net.dexxicon.reader.core.model.BookGroupPage
import net.dexxicon.reader.core.model.BookPage
import net.dexxicon.reader.core.model.BookSort
import net.dexxicon.reader.core.model.BookSummary
import net.dexxicon.reader.core.model.CatalogShelf
import net.dexxicon.reader.core.model.ContentFormat
import net.dexxicon.reader.core.model.PageStreamInfo
import net.dexxicon.reader.core.model.ReadingStatus
import net.dexxicon.reader.core.model.Server
import net.dexxicon.reader.core.serverapi.browse.StumpApi
import net.dexxicon.reader.core.serverapi.browse.StumpGraphqlException
import net.dexxicon.reader.core.serverapi.browse.StumpMedia
import net.dexxicon.reader.core.serverapi.browse.StumpMediaPage
import net.dexxicon.reader.core.serverapi.browse.StumpSeries

/**
 * issue #353 — browses Stump through its GraphQL API (see [StumpApi]). A Stump book ("media") is
 * one file; its libraries and series become the app's groups. Stump's reading lists and smart
 * lists aren't browsable yet.
 *
 * A book downloads (`/api/v2/media/{id}/file`) when the account has Stump's "download files"
 * permission. Without it a comic is still read page by page, as Stump's own reader does, and an
 * EPUB or PDF can't be opened in the app.
 */
class StumpCatalogSource(
    private val api: StumpApi,
) : CatalogSource {

    override suspend fun shelves(server: Server): Outcome<List<CatalogShelf>> = call {
        api.libraries(server.graphql).map { CatalogShelf(id = it.id, title = it.name) }
    }

    override suspend fun books(
        server: Server,
        shelfId: String?,
        query: String?,
        sort: BookSort,
        page: Int,
        pageSize: Int,
        formats: Set<ContentFormat>?,
        facetHref: String?,
    ): Outcome<BookPage> = call {
        listBooks(server, mediaFilter(shelfId, null, query, formats), orderBy(sort), page, pageSize)
    }

    override suspend fun detail(server: Server, bookId: String): Outcome<BookDetail> = call {
        val data = api.book(server.graphql, bookId)
        val book = data.mediaById ?: throw NotFoundException()
        val format = formatOf(book.extension)
        val canDownload = data.me?.canDownload ?: true
        val metadata = book.metadata
        val seriesMetadata = book.series?.metadata
        BookDetail(
            summary = book.toSummary(server),
            description = (metadata?.summary?.takeIf { it.isNotBlank() } ?: seriesMetadata?.summary)
                ?.htmlToPlainText()?.takeIf { it.isNotBlank() },
            publisher = (metadata?.publisher ?: seriesMetadata?.publisher)?.takeIf { it.isNotBlank() },
            publishedDate = metadata?.year?.let { year ->
                listOfNotNull(year.toString(), metadata.month?.pad(), metadata.month?.let { metadata.day?.pad() }).joinToString("-")
            },
            language = metadata?.language?.takeIf { it.isNotBlank() },
            isbn = metadata?.identifierIsbn?.takeIf { it.isNotBlank() },
            // An EPUB's "pages" in Stump are its spine items, not pages.
            pageCount = book.pages.takeIf { it > 0 && format != ContentFormat.EPUB },
            categories = (metadata?.genres.orEmpty() + seriesMetadata?.genres.orEmpty() + book.tags.map { it.name })
                .filter { it.isNotBlank() }.distinct(),
            readingStatus = book.readingStatus(),
            fileExtension = book.extension.lowercase().takeIf { it.isNotBlank() },
            fileSizeBytes = book.size?.takeIf { it > 0 },
            pageStream = if (!canDownload && format == ContentFormat.COMIC && book.pages > 0) {
                PageStreamInfo(
                    hrefTemplate = server.resolve("/api/v2/media/${book.id}/page/${PageStreamInfo.PAGE_NUMBER}"),
                    count = book.pages,
                    mediaType = "image/jpeg",
                    lastRead = book.readProgress?.page?.minus(1)?.coerceAtLeast(0),
                    firstPage = 1,
                )
            } else {
                null
            },
            // Always the file: the reader starts from it. Without the download permission a
            // comic is read from [pageStream] instead, and an EPUB or PDF is refused by Stump.
            acquisitions = listOf(
                Acquisition(
                    href = server.resolve("/api/v2/media/${book.id}/file"),
                    mediaType = mediaTypeOf(book.extension),
                    format = format,
                    // Stump answers range requests, so a book can be streamed as it's read.
                    relation = AcquisitionRelation.ACQUIRE,
                    sizeBytes = book.size?.takeIf { it > 0 },
                ),
            ),
        )
    }

    /** Stump's "On Deck": the next unread book of each series the user is part-way through. */
    override suspend fun wantToRead(server: Server): Outcome<List<BookSummary>> = call {
        api.onDeck(server.graphql, ON_DECK_SIZE).map { it.toSummary(server) }
    }

    /**
     * Stump's "Keep reading": books with an open read-through, most recently read first, each
     * with how far through it is (null when Stump hasn't said). Throws on failure, for the seeder.
     */
    suspend fun inProgress(server: Server): List<Pair<BookSummary, Double?>> =
        api.keepReading(server.graphql, KEEP_READING_SIZE).map { it.toSummary(server) to it.percentRead() }

    override suspend fun groups(server: Server, kind: BookGroupKind): Outcome<List<BookGroup>> = call {
        when (kind) {
            BookGroupKind.LIBRARY -> api.libraries(server.graphql).map {
                BookGroup(server.id, kind, it.id, it.name, serverName = server.displayName)
            }
            BookGroupKind.COLLECTION, BookGroupKind.SMART, BookGroupKind.SERIES -> emptyList()
        }
    }

    override suspend fun series(server: Server, query: String?, page: Int, pageSize: Int): Outcome<BookGroupPage> = call {
        val filter = buildJsonObject {
            query?.trim()?.takeIf { it.isNotEmpty() }?.let { text ->
                putJsonArray("_or") {
                    add(buildJsonObject { putJsonObject("name") { put("contains", text) } })
                    add(buildJsonObject { putJsonObject("metadata") { putJsonObject("title") { put("contains", text) } } })
                }
            }
        }
        val response = api.series(server.graphql, filter, page + 1, pageSize)
        BookGroupPage(
            groups = response.nodes.map { it.toGroup(server) },
            hasMore = hasMore(response.pageInfo.totalPages, page),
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
    ): Outcome<BookPage> = call {
        when (group.kind) {
            BookGroupKind.LIBRARY ->
                listBooks(server, mediaFilter(group.id, null, query, formats), orderBy(sort), page, pageSize)
            // A series always reads in its own order.
            BookGroupKind.SERIES ->
                listBooks(server, mediaFilter(null, group.id, query, null), SERIES_ORDER, page, pageSize)
            BookGroupKind.COLLECTION, BookGroupKind.SMART -> BookPage(emptyList(), page, hasMore = false, total = 0)
        }
    }

    private suspend fun listBooks(
        server: Server,
        filter: JsonObject,
        orderBy: List<JsonObject>,
        page: Int,
        pageSize: Int,
    ): BookPage = api.media(server.graphql, filter, orderBy, page + 1, pageSize).toBookPage(server, page)

    private fun StumpMediaPage.toBookPage(server: Server, page: Int) = BookPage(
        books = nodes.map { it.toSummary(server) },
        page = page,
        hasMore = hasMore(pageInfo.totalPages, page),
        total = pageInfo.totalItems,
    )

    private fun StumpMedia.toSummary(server: Server) = BookSummary(
        id = id,
        serverId = server.id,
        title = title,
        authors = metadata?.writers.orEmpty().filter { it.isNotBlank() }.distinct(),
        // The metadata's series name, else the series (named after its folder).
        series = (metadata?.series?.takeIf { it.isNotBlank() } ?: series?.name)?.takeIf { it.isNotBlank() },
        seriesIndex = metadata?.number ?: seriesPosition?.toDouble(),
        // Built from the server's address: Stump's own thumbnail URLs can come back as http://.
        coverUrl = server.resolve("/api/v2/media/$id/thumbnail"),
        format = formatOf(extension),
        shelfId = libraryId,
        seriesId = seriesId,
    )

    private fun StumpSeries.toGroup(server: Server) = BookGroup(
        serverId = server.id,
        kind = BookGroupKind.SERIES,
        id = id,
        name = title,
        bookCount = mediaCount,
        coverUrl = server.resolve("/api/v2/series/$id/thumbnail"),
        serverName = server.displayName,
        authors = metadata?.writers.orEmpty().filter { it.isNotBlank() }.distinct(),
    )

    private class NotFoundException : RuntimeException()

    private suspend inline fun <T> call(block: () -> T): Outcome<T> = try {
        Outcome.Success(block())
    } catch (e: ResponseException) {
        val status = e.response.status.value
        when (status) {
            401, 403 -> Outcome.Failure(DexxiconError.Unauthorized("Stump refused the sign-in — check the password in Settings"))
            // issue #251 — "gone" has to be told apart from "unreachable" for Home to prune.
            404 -> Outcome.Failure(DexxiconError.NotFound("That's no longer on the server"))
            else -> Outcome.Failure(DexxiconError.Network("Server returned HTTP $status"))
        }
    } catch (e: NotFoundException) {
        Outcome.Failure(DexxiconError.NotFound("That's no longer on the server"))
    } catch (e: StumpGraphqlException) {
        Outcome.Failure(DexxiconError.Network(e.message ?: "Stump couldn't answer"))
    } catch (e: IOException) {
        Outcome.Failure(DexxiconError.Network(e.message ?: "Network error", cause = e))
    } catch (e: Exception) {
        Outcome.Failure(DexxiconError.Unknown(e.message, e))
    }

    internal companion object {
        private const val ON_DECK_SIZE = 50
        private const val KEEP_READING_SIZE = 100

        private val Server.graphql: String get() = resolve(StumpApi.GRAPHQL_PATH)

        private val COMIC_EXTENSIONS = listOf("cbz", "cbr", "zip", "rar", "cb7", "7z")

        /** A series' own order: its number, then the file name. */
        val SERIES_ORDER: List<JsonObject> = listOf(
            orderField("metadata", "NUMBER", "ASC"),
            orderField("media", "NAME", "ASC"),
        )

        fun orderBy(sort: BookSort): List<JsonObject> = when (sort) {
            BookSort.RECENT -> listOf(orderField("media", "CREATED_AT", "DESC"))
            BookSort.TITLE -> listOf(orderField("media", "NAME", "ASC"))
            BookSort.SERIES -> listOf(orderField("metadata", "SERIES", "ASC"), orderField("media", "NAME", "ASC"))
        }

        private fun orderField(kind: String, field: String, direction: String) = buildJsonObject {
            putJsonObject(kind) {
                put("field", field)
                put("direction", direction)
            }
        }

        /** A `MediaFilterInput`: every given part must match. */
        fun mediaFilter(libraryId: String?, seriesId: String?, query: String?, formats: Set<ContentFormat>?): JsonObject {
            val parts = buildList {
                libraryId?.let { id ->
                    add(buildJsonObject { putJsonObject("series") { putJsonObject("libraryId") { put("eq", id) } } })
                }
                seriesId?.let { id -> add(buildJsonObject { putJsonObject("seriesId") { put("eq", id) } }) }
                query?.trim()?.takeIf { it.isNotEmpty() }?.let { text ->
                    add(
                        buildJsonObject {
                            putJsonArray("_or") {
                                add(buildJsonObject { putJsonObject("name") { put("contains", text) } })
                                add(buildJsonObject { putJsonObject("metadata") { putJsonObject("title") { put("contains", text) } } })
                                add(buildJsonObject { putJsonObject("metadata") { putJsonObject("writers") { put("contains", text) } } })
                                add(buildJsonObject { putJsonObject("metadata") { putJsonObject("series") { put("contains", text) } } })
                            }
                        },
                    )
                }
                extensionsOf(formats)?.let { extensions ->
                    add(
                        buildJsonObject {
                            putJsonObject("extension") { put("anyOf", buildJsonArray { extensions.forEach { add(JsonPrimitive(it)) } }) }
                        },
                    )
                }
            }
            return when (parts.size) {
                0 -> JsonObject(emptyMap())
                1 -> parts.single()
                else -> buildJsonObject { put("_and", buildJsonArray { parts.forEach { add(it) } }) }
            }
        }

        /** The app's formats as file extensions; null when nothing narrows the list. */
        fun extensionsOf(formats: Set<ContentFormat>?): List<String>? {
            if (formats == null) return null
            val extensions = formats.flatMap {
                when (it) {
                    ContentFormat.EPUB -> listOf("epub")
                    ContentFormat.PDF -> listOf("pdf")
                    ContentFormat.COMIC -> COMIC_EXTENSIONS
                    else -> emptyList()
                }
            }.distinct()
            return extensions.ifEmpty { null }
        }

        fun formatOf(extension: String): ContentFormat = when (extension.lowercase()) {
            "epub" -> ContentFormat.EPUB
            "pdf" -> ContentFormat.PDF
            in COMIC_EXTENSIONS -> ContentFormat.COMIC
            else -> ContentFormat.UNKNOWN
        }

        fun mediaTypeOf(extension: String): String = when (extension.lowercase()) {
            "epub" -> "application/epub+zip"
            "pdf" -> "application/pdf"
            "cbr", "rar" -> "application/vnd.comicbook-rar"
            "cb7", "7z" -> "application/x-cb7"
            "cbz", "zip" -> "application/vnd.comicbook+zip"
            else -> "application/octet-stream"
        }

        /**
         * Read if the latest finished read-through wasn't given up, abandoned if it was;
         * otherwise reading while a read-through is open.
         */
        fun StumpMedia.readingStatus(): ReadingStatus = when {
            readProgress != null -> ReadingStatus.READING
            readHistory.isEmpty() -> ReadingStatus.UNREAD
            readHistory.maxBy { it.completedAt.orEmpty() }.dnf -> ReadingStatus.ABANDONED
            else -> ReadingStatus.READ
        }

        /** How far through the open read-through is: an EPUB's locator, else its page of the pages. */
        fun StumpMedia.percentRead(): Double? {
            val progress = readProgress ?: return null
            val percent = if (formatOf(extension) == ContentFormat.EPUB) {
                progress.locator?.locations?.totalProgression ?: progress.percentageCompleted
            } else {
                progress.page?.let { page -> if (pages > 0) pagePercent(page, pages) else null }
                    ?: progress.percentageCompleted
            }
            return percent?.coerceIn(0.0, 1.0)
        }

        private fun hasMore(totalPages: Int?, page: Int): Boolean = totalPages != null && page + 1 < totalPages

        private fun Int.pad() = toString().padStart(2, '0')
    }
}

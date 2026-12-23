package net.dexxicon.reader.core.data.catalog

import io.ktor.client.plugins.ResponseException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.io.IOException
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlin.time.Duration.Companion.minutes
import kotlin.time.TimeMark
import kotlin.time.TimeSource
import net.dexxicon.reader.core.common.DexxiconError
import net.dexxicon.reader.core.common.Outcome
import net.dexxicon.reader.core.common.alphabeticalOrder
import net.dexxicon.reader.core.common.alphabetically
import net.dexxicon.reader.core.common.alphabeticallyNullsLast
import net.dexxicon.reader.core.common.htmlToPlainText
import net.dexxicon.reader.core.data.pairing.AudiobookHalf
import net.dexxicon.reader.core.model.Acquisition
import net.dexxicon.reader.core.model.AcquisitionRelation
import net.dexxicon.reader.core.model.BookDetail
import net.dexxicon.reader.core.model.BookGroup
import net.dexxicon.reader.core.model.BookGroupKind
import net.dexxicon.reader.core.model.BookGroupPage
import net.dexxicon.reader.core.model.BookPage
import net.dexxicon.reader.core.model.BookSort
import net.dexxicon.reader.core.model.BookSummary
import net.dexxicon.reader.core.model.ContentFormat
import net.dexxicon.reader.core.model.ReadAlongInfo
import net.dexxicon.reader.core.model.ReadingStatus
import net.dexxicon.reader.core.model.Server
import net.dexxicon.reader.core.serverapi.browse.StorytellerApi
import net.dexxicon.reader.core.serverapi.browse.StorytellerBook
import net.dexxicon.reader.core.serverapi.browse.StorytellerFile

/**
 * issue #354 — browses Storyteller through its REST API (see [StorytellerApi]). A Storyteller
 * book can hold an ebook, an audiobook and the read-along EPUB made from the two; the app opens
 * the text: the ebook, else the read-along EPUB, whose narration plays on the device (issue #529).
 * A book with only an audiobook is listed as one and plays in the audiobook player (issue #529);
 * a book with both its text and an audiobook is listed twice, the audiobook as an
 * [AudiobookHalf] that pairs with its book (issue #617).
 *
 * Storyteller has no libraries, and its book list comes whole, with no paging or search, so the
 * list is fetched once a minute at most and searched, sorted and paged here. Its collections
 * and series are the app's groups.
 */
class StorytellerCatalogSource(
    private val api: StorytellerApi,
) : CatalogSource {

    private class Cached(val books: List<StorytellerBook>, val at: TimeMark)

    private val cacheMutex = Mutex()
    private val cache = mutableMapOf<String, Cached>()

    override val collectionEditor: CollectionEditor =
        StorytellerCollections(api) { server -> cacheMutex.withLock { cache.remove(cacheKey(server)) } }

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
        pageOf(server, sorted(readable(server).filter { it.matches(query) && it.isIn(formats) && (!unreadOnly || it.isUnread()) }, sort), page, pageSize)
    }

    override suspend fun detail(server: Server, bookId: String): Outcome<BookDetail> = call {
        val half = AudiobookHalf.bookIdOf(bookId)
        val book = api.book(server.resolve(StorytellerApi.bookPath(half ?: bookId)))
        // issue #617 — a book's audiobook, listed beside its text.
        if (half != null) {
            if (textFileOf(book) == null) throw NotFoundException()
            return@call audiobookDetail(server, book).let { audio ->
                audio.copy(summary = audio.summary.copy(id = bookId, format = ContentFormat.AUDIOBOOK))
            }
        }
        val (format, file) = textFileOf(book) ?: return@call audiobookDetail(server, book)
        BookDetail(
            summary = book.toSummary(server),
            description = book.description?.htmlToPlainText()?.takeIf { it.isNotBlank() },
            publishedDate = book.publicationDate?.take(10)?.takeIf { it.isNotBlank() },
            language = book.language?.takeIf { it.isNotBlank() },
            narrators = book.narrators.map { it.name }.filter { it.isNotBlank() }.distinct(),
            categories = book.tags.map { it.name }.filter { it.isNotBlank() }.distinct(),
            readingStatus = readingStatusOf(book.status?.name),
            fileExtension = "epub",
            fileSizeBytes = file.fileSize?.takeIf { it > 0 },
            acquisitions = listOf(
                Acquisition(
                    href = server.resolve(StorytellerApi.filePath(book.uuid, format)),
                    mediaType = EPUB_MEDIA_TYPE,
                    format = ContentFormat.EPUB,
                    // Storyteller answers range requests, so a book can be streamed as it's read.
                    relation = AcquisitionRelation.ACQUIRE,
                    sizeBytes = file.fileSize?.takeIf { it > 0 },
                ),
            ),
            readAlong = readAlongOf(server, book),
        )
    }

    /**
     * issue #529 — an audiobook alone: its tracks and chapters from the web player's manifest,
     * streamed one by one (`listen/`). A single track is also what "Make available offline" keeps.
     */
    private suspend fun audiobookDetail(server: Server, book: StorytellerBook): BookDetail {
        if (book.audiobook?.usable != true) throw NotFoundException()
        val audiobook = StorytellerAudiobook(api.audiobookManifest(server.resolve(StorytellerApi.listenManifestPath(book.uuid))))
        if (audiobook.isEmpty) throw NotFoundException()
        val trackUrl = { href: String -> server.resolve(StorytellerApi.listenTrackPath(book.uuid, href)) }
        val first = audiobook.tracks.first()
        val single = audiobook.tracks.size == 1
        return BookDetail(
            summary = book.toSummary(server),
            description = book.description?.htmlToPlainText()?.takeIf { it.isNotBlank() },
            publishedDate = book.publicationDate?.take(10)?.takeIf { it.isNotBlank() },
            language = book.language?.takeIf { it.isNotBlank() },
            narrators = book.narrators.map { it.name }.filter { it.isNotBlank() }.distinct(),
            categories = book.tags.map { it.name }.filter { it.isNotBlank() }.distinct(),
            readingStatus = readingStatusOf(book.status?.name),
            fileExtension = first.href.substringAfterLast('.', "").lowercase().takeIf { it.isNotEmpty() },
            fileSizeBytes = book.audiobook?.fileSize?.takeIf { it > 0 && single },
            audio = audiobook.info(trackUrl),
            acquisitions = listOf(
                Acquisition(
                    href = trackUrl(first.href),
                    mediaType = first.type ?: ContentFormat.AUDIOBOOK.name,
                    format = ContentFormat.AUDIOBOOK,
                    relation = AcquisitionRelation.ACQUIRE,
                    sizeBytes = book.audiobook?.fileSize?.takeIf { it > 0 && single },
                ),
            ),
        )
    }

    /**
     * Books part-way through ("Reading", with a position), most recently read first, each with
     * how far through it is. Always asked fresh. Throws on failure, for the seeder.
     */
    suspend fun inProgress(server: Server): List<Pair<BookSummary, Double?>> =
        fetch(server).asSequence()
            .filter { formatOf(it) != null && readingStatusOf(it.status?.name) == ReadingStatus.READING && it.position != null }
            .sortedByDescending { it.position?.timestamp ?: 0.0 }
            .map { it.toSummary(server) to it.percentRead() }
            .toList()

    override suspend fun groups(server: Server, kind: BookGroupKind): Outcome<List<BookGroup>> = call {
        when (kind) {
            BookGroupKind.COLLECTION -> {
                val books = readable(server)
                api.collections(server.resolve(StorytellerApi.COLLECTIONS_PATH)).map { collection ->
                    val members = books.filter { book -> book.collections.any { it.uuid == collection.uuid } }
                    BookGroup(
                        serverId = server.id,
                        kind = kind,
                        id = collection.uuid,
                        name = collection.name,
                        bookCount = members.size,
                        coverUrl = members.firstOrNull()?.let { coverUrl(server, it.uuid) },
                        serverName = server.displayName,
                    )
                }
            }
            // Storyteller holds one library; offering it lets the Library tab narrow to this server.
            BookGroupKind.LIBRARY -> listOf(
                BookGroup(
                    serverId = server.id,
                    kind = kind,
                    id = LIBRARY_ID,
                    name = LIBRARY_NAME,
                    bookCount = readable(server).size,
                    serverName = server.displayName,
                ),
            )
            BookGroupKind.SMART, BookGroupKind.SERIES -> emptyList()
        }
    }

    override suspend fun series(server: Server, query: String?, page: Int, pageSize: Int): Outcome<BookGroupPage> = call {
        val needle = query?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }
        val all = seriesGroups(server, readable(server))
            .filter { needle == null || needle in it.name.lowercase() }
            .sortedWith(alphabetically { it.name })
        val from = (page * pageSize).coerceAtMost(all.size)
        val to = (from + pageSize).coerceAtMost(all.size)
        BookGroupPage(groups = all.subList(from, to), hasMore = to < all.size)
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
        val books = readable(server).filter { it.matches(query) && it.isIn(formats) && (!unreadOnly || it.isUnread()) }
        when (group.kind) {
            BookGroupKind.COLLECTION ->
                pageOf(server, sorted(books.filter { book -> book.collections.any { it.uuid == group.id } }, sort), page, pageSize)
            // A series always reads in its own order.
            BookGroupKind.SERIES -> {
                val members = books.filter { book -> book.series.any { it.uuid == group.id } }
                    .sortedWith(compareBy<StorytellerBook> { it.seriesPosition(group.id) ?: Double.MAX_VALUE }.thenBy(alphabeticalOrder()) { it.title })
                pageOf(server, members, page, pageSize)
            }
            BookGroupKind.LIBRARY -> pageOf(server, sorted(books, sort), page, pageSize)
            BookGroupKind.SMART -> BookPage(emptyList(), page, hasMore = false, total = 0)
        }
    }

    private fun cacheKey(server: Server) = "${server.id}::${server.normalizedBaseUrl}"

    /** The books the app can open, from the list fetched within the last minute. */
    private suspend fun readable(server: Server): List<StorytellerBook> {
        val key = cacheKey(server)
        cacheMutex.withLock { cache[key] }?.takeIf { it.at.elapsedNow() < CACHE_FOR }?.let { return it.books }
        val books = fetch(server).filter { formatOf(it) != null }.flatMap { listOfNotNull(it, it.audiobookHalf()) }
        cacheMutex.withLock { cache[key] = Cached(books, TimeSource.Monotonic.markNow()) }
        return books
    }

    private suspend fun fetch(server: Server): List<StorytellerBook> = api.books(server.resolve(StorytellerApi.BOOKS_PATH))

    private fun pageOf(server: Server, books: List<StorytellerBook>, page: Int, pageSize: Int): BookPage {
        val from = (page * pageSize).coerceAtMost(books.size)
        val to = (from + pageSize).coerceAtMost(books.size)
        return BookPage(
            books = books.subList(from, to).map { it.toSummary(server) },
            page = page,
            hasMore = to < books.size,
            total = books.size,
        )
    }

    private class NotFoundException : RuntimeException()

    private suspend inline fun <T> call(block: () -> T): Outcome<T> = try {
        Outcome.Success(block())
    } catch (e: ResponseException) {
        val status = e.response.status.value
        when (status) {
            401, 403 -> Outcome.Failure(DexxiconError.Unauthorized("Storyteller refused the sign-in — check the password in Settings"))
            // issue #251 — "gone" has to be told apart from "unreachable" for Home to prune.
            404 -> Outcome.Failure(DexxiconError.NotFound("That's no longer on the server"))
            else -> Outcome.Failure(DexxiconError.Network("Server returned HTTP $status"))
        }
    } catch (e: NotFoundException) {
        Outcome.Failure(DexxiconError.NotFound("That book has no ebook on the server"))
    } catch (e: IOException) {
        Outcome.Failure(DexxiconError.Network(e.message ?: "Network error", cause = e))
    } catch (e: Exception) {
        Outcome.Failure(DexxiconError.Unknown(e.message, e))
    }

    internal companion object {
        private val CACHE_FOR = 1.minutes
        private const val EPUB_MEDIA_TYPE = "application/epub+zip"
        const val LIBRARY_ID = "books"
        const val LIBRARY_NAME = "Books"

        /**
         * The file the app opens and its `format` name in Storyteller's file route: the ebook,
         * else the read-along EPUB. Null when the book has neither (an audiobook alone).
         */
        fun textFileOf(book: StorytellerBook): Pair<String, StorytellerFile>? = when {
            book.ebook?.usable == true -> "ebook" to book.ebook!!
            book.readaloud?.usable == true -> "readaloud" to book.readaloud!!
            else -> null
        }

        /** What the app opens a book as: its text when it has some, else (issue #529) its audiobook. */
        fun formatOf(book: StorytellerBook): ContentFormat? = when {
            textFileOf(book) != null -> ContentFormat.EPUB
            book.audiobook?.usable == true -> ContentFormat.AUDIOBOOK
            else -> null
        }

        private fun StorytellerBook.isIn(formats: Set<ContentFormat>?): Boolean = formats == null || formatOf(this) in formats

        /** issue #832 — filtered before paging, as the whole list is here anyway. */
        private fun StorytellerBook.isUnread(): Boolean = readingStatusOf(status?.name)?.countsAsFinished != true

        /**
         * issue #617 — a book with its text and an audiobook also lists the audiobook, under an
         * [AudiobookHalf] id with the text taken away; null for any other book.
         */
        fun StorytellerBook.audiobookHalf(): StorytellerBook? =
            if (textFileOf(this) != null && audiobook?.usable == true) {
                copy(uuid = AudiobookHalf.idOf(uuid), ebook = null, readaloud = null)
            } else {
                null
            }

        /**
         * issue #529 — a book's read-along EPUB, whose narration is inside it. "Book only" is the
         * plain ebook when the book has one.
         */
        fun readAlongOf(server: Server, book: StorytellerBook): ReadAlongInfo? {
            val readaloud = book.readaloud?.takeIf { it.usable } ?: return null
            val href = server.resolve(StorytellerApi.filePath(book.uuid, "readaloud"))
            val ebook = book.ebook?.takeIf { it.usable }
            return ReadAlongInfo(
                fileId = 0,
                durationSeconds = readaloud.duration?.takeIf { it > 0 },
                href = href,
                sizeBytes = readaloud.fileSize?.takeIf { it > 0 },
                textOnlyHref = if (ebook != null) server.resolve(StorytellerApi.filePath(book.uuid, "ebook")) else href,
                embedded = true,
                textOnlyBytes = ebook?.fileSize?.takeIf { it > 0 },
            )
        }

        /** Storyteller's three default statuses by name; a status an admin added maps by its name if it can. */
        fun readingStatusOf(name: String?): ReadingStatus? = when (name?.trim()?.lowercase()) {
            null, "" -> null
            "to read" -> ReadingStatus.UNREAD
            else -> ReadingStatus.fromServer(name.trim().replace(" ", ""))
        }

        /** The status names the app's statuses are stored under, in the order to look for them. */
        fun statusNamesFor(status: ReadingStatus): List<String> = when (status) {
            ReadingStatus.UNREAD, ReadingStatus.WANT_TO_READ -> listOf("To read")
            ReadingStatus.READING, ReadingStatus.REREADING, ReadingStatus.ON_HOLD -> listOf("Reading")
            ReadingStatus.READ -> listOf("Read")
            ReadingStatus.ABANDONED -> emptyList()
        }

        fun coverUrl(server: Server, uuid: String): String =
            server.resolve(StorytellerApi.coverPath(AudiobookHalf.bookIdOf(uuid) ?: uuid))

        fun StorytellerBook.toSummary(server: Server): BookSummary {
            val series = mainSeries()
            return BookSummary(
                id = uuid,
                serverId = server.id,
                title = title,
                authors = authors.map { it.name }.filter { it.isNotBlank() }.distinct(),
                series = series?.name?.takeIf { it.isNotBlank() },
                seriesIndex = series?.position,
                coverUrl = coverUrl(server, uuid),
                format = formatOf(this) ?: ContentFormat.EPUB,
                seriesId = series?.uuid,
                readingStatus = readingStatusOf(status?.name),
            )
        }

        /** The featured series if one is marked, else the first. */
        private fun StorytellerBook.mainSeries() =
            series.firstOrNull { StorytellerApi.flag(it.featured) } ?: series.firstOrNull()

        private fun StorytellerBook.seriesPosition(seriesUuid: String): Double? =
            series.firstOrNull { it.uuid == seriesUuid }?.position

        /** How far through the stored position is: its locator's whole-book progression. */
        fun StorytellerBook.percentRead(): Double? =
            StorytellerApi.locatorObject(position?.locator)?.totalProgression()?.coerceIn(0.0, 1.0)

        fun kotlinx.serialization.json.JsonObject.totalProgression(): Double? =
            (this["locations"] as? kotlinx.serialization.json.JsonObject)
                ?.get("totalProgression")?.jsonPrimitive?.doubleOrNull

        fun StorytellerBook.matches(query: String?): Boolean {
            val needle = query?.trim()?.lowercase()?.takeIf { it.isNotEmpty() } ?: return true
            return sequenceOf(title, subtitle.orEmpty()).plus(authors.map { it.name }).plus(series.map { it.name })
                .plus(narrators.map { it.name }).plus(tags.map { it.name })
                .any { needle in it.lowercase() }
        }

        fun sorted(books: List<StorytellerBook>, sort: BookSort): List<StorytellerBook> = when (sort) {
            // Storyteller's timestamps are ISO or SQLite (`2026-10-01 12:00:00`) text; either sorts as text.
            BookSort.RECENT -> books.sortedByDescending { it.createdAt.orEmpty() }
            BookSort.TITLE -> books.sortedWith(alphabetically { it.title })
            BookSort.SERIES -> books.sortedWith(
                alphabeticallyNullsLast<StorytellerBook> { it.mainSeries()?.name }
                    .thenBy { it.mainSeries()?.position ?: Double.MAX_VALUE }
                    .thenBy(alphabeticalOrder()) { it.title },
            )
        }

        /** Every series among [books], with its size, a cover (its first volume's) and its authors. */
        fun seriesGroups(server: Server, books: List<StorytellerBook>): List<BookGroup> =
            books.flatMap { book -> book.series.map { it to book } }
                .groupBy { (series, _) -> series.uuid }
                .map { (uuid, members) ->
                    val first = members.minByOrNull { (series, _) -> series.position ?: Double.MAX_VALUE }!!.second
                    BookGroup(
                        serverId = server.id,
                        kind = BookGroupKind.SERIES,
                        id = uuid,
                        name = members.first().first.name,
                        bookCount = members.map { it.second.uuid }.distinct().size,
                        coverUrl = coverUrl(server, first.uuid),
                        serverName = server.displayName,
                        authors = members.flatMap { (_, book) -> book.authors.map { it.name } }.filter { it.isNotBlank() }.distinct(),
                    )
                }
    }
}

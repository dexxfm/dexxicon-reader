package net.dexxicon.reader.core.data.catalog

import io.ktor.client.plugins.ResponseException
import io.ktor.http.URLBuilder
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.io.IOException
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import net.dexxicon.reader.core.common.DexxiconError
import net.dexxicon.reader.core.common.Outcome
import net.dexxicon.reader.core.common.alphabetically
import net.dexxicon.reader.core.common.htmlToPlainText
import net.dexxicon.reader.core.data.pairing.AudiobookHalf
import net.dexxicon.reader.core.model.Acquisition
import net.dexxicon.reader.core.model.AcquisitionRelation
import net.dexxicon.reader.core.model.AudioTrack
import net.dexxicon.reader.core.model.AudiobookInfo
import net.dexxicon.reader.core.model.BookDetail
import net.dexxicon.reader.core.model.BookGroup
import net.dexxicon.reader.core.model.BookGroupKind
import net.dexxicon.reader.core.model.BookGroupPage
import net.dexxicon.reader.core.model.BookPage
import net.dexxicon.reader.core.model.BookSort
import net.dexxicon.reader.core.model.BookSummary
import net.dexxicon.reader.core.model.Chapter
import net.dexxicon.reader.core.model.ContentFormat
import net.dexxicon.reader.core.model.ReadingStatus
import net.dexxicon.reader.core.model.Server
import net.dexxicon.reader.core.serverapi.browse.AbsItem
import net.dexxicon.reader.core.serverapi.browse.AbsLibrary
import net.dexxicon.reader.core.serverapi.browse.AbsMediaProgress
import net.dexxicon.reader.core.serverapi.browse.AbsMetadata
import net.dexxicon.reader.core.serverapi.browse.AbsTrack
import net.dexxicon.reader.core.serverapi.browse.AudiobookshelfBrowseApi
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi
import kotlin.math.roundToLong

/**
 * issue #352 — browses Audiobookshelf through its own REST API (see [AudiobookshelfBrowseApi]).
 * A library item is one book: an audiobook when it has audio files, otherwise the ebook it holds.
 * Libraries, collections and series become the app's groups; their ids carry the library they
 * belong to ([groupId]). Podcast libraries are left out. The server lists one library at a time,
 * so a list across libraries merges a page of each.
 *
 * issue #873 — an item can hold an audiobook and an ebook together. Such an item is listed twice,
 * as a merged BookOrbit book is (issue #755): its ebook under the item's own id, and its audiobook
 * as an [AudiobookHalf] that pairs with it, so the book page offers Read and Listen. The server
 * keeps both places in the item's one progress record (`currentTime` and `ebookLocation`), so
 * each half's place syncs there.
 */
class AudiobookshelfCatalogSource(
    private val api: AudiobookshelfBrowseApi,
    /**
     * issue #873 — items (on [serverId]) that hold both an audiobook and an ebook. The app listed
     * them as audiobooks under the item's own id before, which is now the ebook's; what it kept
     * for them as audiobooks moves to the [AudiobookHalf].
     */
    private val onMergedAudiobooks: suspend (serverId: String, bookIds: List<String>) -> Unit = { _, _ -> },
) : CatalogSource {

    override val collectionEditor: CollectionEditor = AudiobookshelfCollections(api)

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
        val libraries = shelfId?.let { listOf(it) } ?: bookLibraries(server).map { it.id }
        val text = query?.trim().orEmpty()
        if (text.isNotEmpty()) {
            // The search answers once, with no further pages.
            if (page > 0) return@call BookPage(emptyList(), page, hasMore = false)
            val items = libraries.eachConcurrently { library ->
                search(server, library, text, pageSize).book.map { it.libraryItem }
            }.flatten()
            noteMerged(server, items)
            val found = items.flatMap { it.summaries(server) }.withStatuses(progressFor(server, unreadOnly))
            return@call BookPage(found.sortedFor(sort), page, hasMore = false, total = found.size)
        }
        val filter = itemsFilter(formats, unreadOnly)
        val pages = libraries.eachConcurrently { library ->
            val response = api.items(itemsUrl(server, library, page, pageSize, sort, filter))
            response.results.map { it to response.total }
        }
        val items = pages.flatten().map { it.first }
        val total = pages.sumOf { it.firstOrNull()?.second ?: 0 }
        noteMerged(server, items)
        val summaries = items.flatMap { it.summaries(server) }.withStatuses(progressFor(server, unreadOnly))
        BookPage(
            books = if (libraries.size > 1) summaries.sortedFor(sort, items.associate { it.id to (it.addedAt ?: 0L) }) else summaries,
            page = page,
            hasMore = pages.any { list -> list.isNotEmpty() && (page + 1) * pageSize < list.first().second },
            total = total,
        )
    }

    override suspend fun detail(server: Server, bookId: String): Outcome<BookDetail> = call {
        // issue #873 — an item's audiobook half: the item, as its audiobook.
        val half = AudiobookHalf.bookIdOf(bookId)
        val item = api.item(server.resolve("/api/items/${half ?: bookId}?expanded=1&include=progress"))
        val merged = isMerged(item)
        if (half != null && !merged) throw MissingHalfException()
        if (half == null) noteMerged(server, listOf(item))
        val summary = if (half != null) item.audiobookHalfSummary(server) else item.toSummary(server)
        val metadata = item.media.metadata
        val tracks = item.media.tracks.filter { it.contentUrl != null }.sortedBy { it.startOffset }
        val isAudio = summary.format == ContentFormat.AUDIOBOOK && tracks.isNotEmpty()
        val ebook = item.media.ebookFile
        val acquisition = when {
            isAudio -> Acquisition(
                href = server.resolve(tracks.first().contentUrl!!),
                mediaType = tracks.first().mimeType ?: summary.format.name,
                format = ContentFormat.AUDIOBOOK,
                relation = AcquisitionRelation.ACQUIRE,
                sizeBytes = tracks.first().metadata?.size,
            )
            ebook != null -> Acquisition(
                href = server.resolve("/api/items/${item.id}/ebook"),
                mediaType = summary.format.name,
                format = summary.format,
                relation = AcquisitionRelation.ACQUIRE,
                sizeBytes = ebook.metadata?.size,
            )
            else -> null
        }
        BookDetail(
            summary = summary,
            description = (metadata.descriptionPlain ?: metadata.description?.htmlToPlainText())?.takeIf { it.isNotBlank() },
            publisher = metadata.publisher?.takeIf { it.isNotBlank() },
            publishedDate = (metadata.publishedDate ?: metadata.publishedYear)?.takeIf { it.isNotBlank() },
            language = metadata.language?.takeIf { it.isNotBlank() },
            isbn = metadata.isbn?.takeIf { it.isNotBlank() },
            narrators = metadata.narrators.ifEmpty { metadata.narratorName.names() },
            categories = metadata.genres,
            readingStatus = item.userMediaProgress.readingStatus(summary.format),
            fileExtension = if (isAudio) {
                tracks.first().extension()
            } else {
                ebook?.ebookFormat?.lowercase()?.takeIf { it.isNotBlank() }
            },
            fileSizeBytes = if (isAudio) {
                tracks.mapNotNull { it.metadata?.size }.takeIf { it.isNotEmpty() }?.sum()
            } else {
                ebook?.metadata?.size
            },
            audio = if (isAudio) audioInfo(server, item, tracks) else null,
            acquisitions = listOfNotNull(acquisition),
        )
    }

    private fun audioInfo(server: Server, item: AbsItem, tracks: List<AbsTrack>): AudiobookInfo {
        val several = tracks.size > 1
        val chapters = item.media.chapters.mapIndexed { index, chapter ->
            Chapter(chapter.title?.takeIf { it.isNotBlank() } ?: "Chapter ${index + 1}", chapter.start.toMillis())
        }
        return AudiobookInfo(
            durationMs = (item.media.duration ?: tracks.sumOf { it.duration }).toMillis(),
            // A book split into files without chapters of its own: the files are the chapters.
            chapters = chapters.ifEmpty {
                if (!several) emptyList() else tracks.mapIndexed { index, track ->
                    val name = track.metadata?.filename?.substringBeforeLast('.')?.takeIf { it.isNotBlank() }
                    Chapter(name ?: "Part ${index + 1}", track.startOffset.toMillis())
                }
            },
            tracks = if (!several) emptyList() else tracks.map { track ->
                AudioTrack(
                    url = server.resolve(track.contentUrl!!),
                    startMs = track.startOffset.toMillis(),
                    durationMs = track.duration.toMillis(),
                    fileExtension = track.extension(),
                    sizeBytes = track.metadata?.size,
                )
            },
        )
    }

    override suspend fun groups(server: Server, kind: BookGroupKind): Outcome<List<BookGroup>> = call {
        when (kind) {
            BookGroupKind.LIBRARY -> bookLibraries(server).map {
                BookGroup(server.id, kind, it.id, it.name, serverName = server.displayName)
            }
            BookGroupKind.COLLECTION -> bookLibraries(server).eachConcurrently { library ->
                api.collections(server.resolve("/api/libraries/${library.id}/collections")).results.map { collection ->
                    BookGroup(
                        server.id, kind, groupId(library.id, collection.id), collection.name,
                        bookCount = collection.books.size,
                        coverUrl = collection.books.firstOrNull()?.let { coverUrl(server, it.id) },
                        serverName = server.displayName,
                    )
                }
            }.flatten()
            BookGroupKind.SMART, BookGroupKind.SERIES -> emptyList()
        }
    }

    override suspend fun series(server: Server, query: String?, page: Int, pageSize: Int): Outcome<BookGroupPage> = call {
        val libraries = bookLibraries(server)
        val text = query?.trim().orEmpty()
        if (text.isNotEmpty()) {
            if (page > 0) return@call BookGroupPage(emptyList(), hasMore = false)
            val found = libraries.eachConcurrently { library ->
                search(server, library.id, text, pageSize).series.map {
                    seriesGroup(server, library.id, it.series.id.orEmpty(), it.series.name, it.books)
                }
            }.flatten()
            return@call BookGroupPage(found.sortedWith(alphabetically { it.name }), hasMore = false)
        }
        val pages = libraries.eachConcurrently { library ->
            val url = server.resolve("/api/libraries/${library.id}/series?limit=$pageSize&page=$page&sort=name&minified=1")
            val response = api.seriesPage(url)
            response.results.map { seriesGroup(server, library.id, it.id, it.name, it.books) } to response.total
        }
        BookGroupPage(
            groups = pages.flatMap { it.first }.sortedWith(alphabetically { it.name }),
            hasMore = pages.any { (page + 1) * pageSize < it.second },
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
    ): Outcome<BookPage> = when (group.kind) {
        BookGroupKind.LIBRARY -> books(server, group.id, query, sort, page, pageSize, formats, facetHref, unreadOnly)
        BookGroupKind.SERIES -> call {
            val (library, series) = splitGroupId(group.id)
            // A series always reads in its own order.
            val url = itemsUrl(server, library, page, pageSize, sortKey = "sequence", descending = false, filter = filterValue("series", series))
            val response = api.items(url)
            noteMerged(server, response.results)
            BookPage(
                books = response.results.flatMap { it.summaries(server) }.withStatuses(progressFor(server, unreadOnly)),
                page = page,
                hasMore = (page + 1) * pageSize < response.total,
                total = response.total,
            )
        }
        BookGroupKind.COLLECTION -> call {
            val books = if (page > 0) {
                emptyList()
            } else {
                val items = api.collection(server.resolve("/api/collections/${splitGroupId(group.id).second}")).books
                noteMerged(server, items)
                items.flatMap { it.summaries(server) }.withStatuses(progressFor(server, unreadOnly))
            }
            BookPage(books, page, hasMore = false, total = books.size)
        }
        BookGroupKind.SMART -> Outcome.Success(BookPage(emptyList(), page, hasMore = false, total = 0))
    }

    /**
     * The books this user is part-way through, most recently used first, each with its place.
     * issue #873 — an item with both an audiobook and an ebook gives each half that has a place
     * of its own (the audiobook half when listened to, the ebook when read).
     */
    suspend fun inProgress(server: Server): List<Pair<BookSummary, AbsMediaProgress>> {
        val items = api.itemsInProgress(server.resolve("/api/me/items-in-progress?limit=$IN_PROGRESS_SIZE")).libraryItems
        if (items.isEmpty()) return emptyList()
        // That list says which books; the account's own record says how far into each.
        val progress = api.me(server.resolve("/api/me")).mediaProgress
            .filter { it.episodeId == null }
            .associateBy { it.libraryItemId }
        return items.filter { it.mediaType != "podcast" }.flatMap { item ->
            val place = progress[item.id] ?: return@flatMap emptyList()
            val books = item.summaries(server)
            if (books.size == 1) return@flatMap listOf(books.single() to place)
            books.filter { place.hasPlaceFor(it.format) }.map { it to place }
        }
    }

    /** issue #873 — tells the app which of [items] hold both an audiobook and an ebook. */
    private suspend fun noteMerged(server: Server, items: List<AbsItem>) {
        val ids = items.filter { isMerged(it) }.map { it.id }
        if (ids.isNotEmpty()) runCatching { onMergedAudiobooks(server.id, ids) }
    }

    /**
     * issue #832 — how far this account is into each book, for "Unread only": the items lists leave
     * it out, so it's read from the account once per page. Null when not asked.
     */
    private suspend fun progressFor(server: Server, unreadOnly: Boolean): Map<String, AbsMediaProgress>? =
        if (!unreadOnly) null else progressByItem(api.me(server.resolve("/api/me")).mediaProgress)

    private suspend fun bookLibraries(server: Server): List<AbsLibrary> =
        api.libraries(server.resolve("/api/libraries")).libraries.filter { it.mediaType != "podcast" }

    private suspend fun search(server: Server, library: String, text: String, limit: Int) =
        api.search(
            URLBuilder(server.resolve("/api/libraries/$library/search")).apply {
                parameters.append("q", text)
                parameters.append("limit", limit.toString())
            }.buildString(),
        )

    private fun itemsUrl(server: Server, library: String, page: Int, pageSize: Int, sort: BookSort, filter: String?) =
        itemsUrl(
            server, library, page, pageSize,
            // Across a whole library the server has no series order, so that sorts by title.
            sortKey = if (sort == BookSort.RECENT) "addedAt" else "media.metadata.title",
            descending = sort == BookSort.RECENT,
            filter = filter,
        )

    private fun itemsUrl(
        server: Server,
        library: String,
        page: Int,
        pageSize: Int,
        sortKey: String,
        descending: Boolean,
        filter: String?,
    ): String = URLBuilder(server.resolve("/api/libraries/$library/items")).apply {
        parameters.append("limit", pageSize.toString())
        parameters.append("page", page.toString())
        parameters.append("sort", sortKey)
        parameters.append("desc", if (descending) "1" else "0")
        parameters.append("minified", "1")
        filter?.let { parameters.append("filter", it) }
    }.buildString()

    private fun List<BookSummary>.sortedFor(sort: BookSort, addedAt: Map<String, Long> = emptyMap()): List<BookSummary> =
        when (sort) {
            BookSort.RECENT -> sortedByDescending { addedAt[AudiobookHalf.serverBookId(it.id)] ?: 0L }
            BookSort.TITLE, BookSort.SERIES -> sortedWith(alphabetically { it.title })
        }

    private fun seriesGroup(server: Server, library: String, id: String, name: String, books: List<AbsItem>) = BookGroup(
        serverId = server.id,
        kind = BookGroupKind.SERIES,
        id = groupId(library, id),
        name = name,
        bookCount = books.size.takeIf { it > 0 },
        coverUrl = books.firstOrNull()?.let { coverUrl(server, it.id) },
        serverName = server.displayName,
        authors = books.flatMap { it.media.metadata.authorList() }.distinct(),
    )

    /** The item under its own id: its ebook when it holds an audiobook too (issue #873). */
    private fun AbsItem.toSummary(server: Server): BookSummary {
        val metadata = media.metadata
        val series = metadata.firstSeries()
        val format = formatOf(this)
        return BookSummary(
            id = id,
            serverId = server.id,
            title = metadata.title?.takeIf { it.isNotBlank() } ?: "Untitled",
            authors = metadata.authorList(),
            series = series?.name,
            seriesIndex = series?.sequence,
            coverUrl = coverUrl(server, id),
            format = format,
            shelfId = libraryId,
            seriesId = series?.id?.let { seriesId -> libraryId?.let { groupId(it, seriesId) } },
            // Only an item asked for on its own (or in progress) carries its progress.
            readingStatus = userMediaProgress?.readingStatus(format),
        )
    }

    /** issue #873 — the audiobook of an item that holds an ebook too, listed beside the ebook. */
    private fun AbsItem.audiobookHalfSummary(server: Server): BookSummary = toSummary(server).copy(
        id = AudiobookHalf.idOf(id),
        format = ContentFormat.AUDIOBOOK,
        readingStatus = userMediaProgress?.readingStatus(ContentFormat.AUDIOBOOK),
    )

    /** The titles this item is listed as: itself, or its ebook and its audiobook (issue #873). */
    private fun AbsItem.summaries(server: Server): List<BookSummary> =
        if (isMerged(this)) listOf(toSummary(server), audiobookHalfSummary(server)) else listOf(toSummary(server))

    private suspend fun <T, R> List<T>.eachConcurrently(block: suspend (T) -> R): List<R> =
        coroutineScope { map { async { block(it) } }.awaitAll() }

    private suspend inline fun <T> call(block: () -> T): Outcome<T> = try {
        Outcome.Success(block())
    } catch (e: ResponseException) {
        when (val status = e.response.status.value) {
            401, 403 -> Outcome.Failure(
                DexxiconError.Unauthorized("Audiobookshelf refused the sign-in — check the password in Settings"),
            )
            // issue #251 — "gone" has to be told apart from "unreachable" for Home to prune.
            404 -> Outcome.Failure(DexxiconError.NotFound("That's no longer on the server"))
            else -> Outcome.Failure(DexxiconError.Network("Server returned HTTP $status"))
        }
    } catch (e: IOException) {
        Outcome.Failure(DexxiconError.Network(e.message ?: "Network error", cause = e))
    } catch (e: MissingHalfException) {
        // issue #873 — the item no longer holds both: its audiobook half is gone.
        Outcome.Failure(DexxiconError.NotFound("That's no longer on the server"))
    } catch (e: Exception) {
        Outcome.Failure(DexxiconError.Unknown(e.message, e))
    }

    private class MissingHalfException : RuntimeException()

    /** A book's place in a series. */
    internal data class SeriesPlace(val id: String?, val name: String, val sequence: Double?)

    internal companion object {
        private const val IN_PROGRESS_SIZE = 50

        fun groupId(library: String, id: String) = "$library:$id"

        /** (library id, the series' or collection's own id). */
        fun splitGroupId(id: String): Pair<String, String> = id.substringBefore(':') to id.substringAfter(':')

        /** Audiobookshelf's list filter: `<group>.<base64 of the value>`. */
        @OptIn(ExperimentalEncodingApi::class)
        fun filterValue(group: String, value: String): String =
            "$group." + Base64.Default.encode(value.encodeToByteArray())

        /**
         * The one `filter` the items list takes: only ebooks when audiobooks aren't wanted, else
         * (issue #832) only books not finished. With both, the server leaves out the audio-only items
         * and the finished ones go on the device.
         */
        fun itemsFilter(formats: Set<ContentFormat>?, unreadOnly: Boolean): String? = when {
            formats != null && ContentFormat.AUDIOBOOK !in formats -> filterValue("ebooks", "ebook")
            unreadOnly -> filterValue("progress", "not-finished")
            else -> null
        }

        /** issue #832 — the account's progress by book (not podcast episodes). */
        fun progressByItem(progress: List<AbsMediaProgress>): Map<String, AbsMediaProgress> =
            progress.filter { it.episodeId == null }.mapNotNull { p -> p.libraryItemId?.let { it to p } }.toMap()

        /** issue #832 — each book's status from [progress]; unchanged when there's none to go by. */
        fun List<BookSummary>.withStatuses(progress: Map<String, AbsMediaProgress>?): List<BookSummary> =
            if (progress == null) {
                this
            } else {
                map { it.copy(readingStatus = progress[AudiobookHalf.serverBookId(it.id)].readingStatus(it.format)) }
            }

        fun coverUrl(server: Server, itemId: String): String = server.resolve("/api/items/$itemId/cover")

        private fun hasAudio(item: AbsItem): Boolean = (item.media.numTracks ?: 0) > 0 || item.media.tracks.isNotEmpty()

        /** The format of the item's ebook (the list and the detail name it differently); UNKNOWN if none. */
        private fun ebookFormatOf(item: AbsItem): ContentFormat =
            when ((item.media.ebookFile?.ebookFormat ?: item.media.ebookFormat)?.lowercase()) {
                "epub" -> ContentFormat.EPUB
                "pdf" -> ContentFormat.PDF
                "cbz", "cbr" -> ContentFormat.COMIC
                "mobi" -> ContentFormat.MOBI
                "azw3" -> ContentFormat.AZW3
                "fb2" -> ContentFormat.FB2
                else -> ContentFormat.UNKNOWN
            }

        /**
         * issue #873 — whether [item] holds both an audiobook and an ebook the app can open: then
         * it's listed as its ebook and its audiobook half ([AudiobookHalf]).
         */
        fun isMerged(item: AbsItem): Boolean = hasAudio(item) && ebookFormatOf(item) != ContentFormat.UNKNOWN

        /** What the app opens [item]'s own id as: its ebook when it has one it can open, else its audiobook. */
        fun formatOf(item: AbsItem): ContentFormat = when {
            !hasAudio(item) || isMerged(item) -> ebookFormatOf(item)
            else -> ContentFormat.AUDIOBOOK
        }

        /** issue #873 — whether this record holds a place in the book as [format]: listened, or read. */
        fun AbsMediaProgress.hasPlaceFor(format: ContentFormat): Boolean =
            if (format == ContentFormat.AUDIOBOOK) (currentTime ?: 0.0) > 0 else (ebookProgress ?: 0.0) > 0

        fun AbsMetadata.authorList(): List<String> =
            authors.map { it.name }.filter { it.isNotBlank() }.ifEmpty { authorName.names() }

        private fun String?.names(): List<String> =
            this?.split(", ")?.map { it.trim() }?.filter { it.isNotEmpty() }.orEmpty()

        /** The first series a book belongs to, from whichever form this answer uses. */
        fun AbsMetadata.firstSeries(): SeriesPlace? {
            val structured: JsonElement? = series
            val entry = when (structured) {
                is JsonArray -> structured.firstOrNull() as? JsonObject
                is JsonObject -> structured
                else -> null
            }
            if (entry != null) {
                val name = entry.text("name")
                if (name != null) return SeriesPlace(entry.text("id"), name, entry.text("sequence")?.toDoubleOrNull())
            }
            // The list shape only has the display text: "Mistborn #2, Cosmere #5".
            val shown = seriesName?.takeIf { it.isNotBlank() } ?: return null
            val numbered = Regex("^(.*?) #([^,]+)").find(shown)
            return if (numbered != null) {
                SeriesPlace(null, numbered.groupValues[1], numbered.groupValues[2].trim().toDoubleOrNull())
            } else {
                SeriesPlace(null, shown, null)
            }
        }

        private fun JsonObject.text(key: String): String? =
            this[key]?.let { runCatching { it.jsonPrimitive.contentOrNull }.getOrNull() }?.takeIf { it.isNotBlank() }

        fun AbsTrack.extension(): String? =
            (metadata?.ext?.removePrefix(".") ?: metadata?.filename?.substringAfterLast('.', ""))
                ?.lowercase()?.takeIf { it.isNotBlank() }

        fun Double.toMillis(): Long = (this * 1000).roundToLong()

        /**
         * The book's status as [format]. issue #873 — one record holds both places, so the
         * audiobook goes by how far it's been listened to and the ebook by how far it's been read.
         */
        fun AbsMediaProgress?.readingStatus(format: ContentFormat): ReadingStatus = when {
            this == null -> ReadingStatus.UNREAD
            isFinished -> ReadingStatus.READ
            hasPlaceFor(format) -> ReadingStatus.READING
            else -> ReadingStatus.UNREAD
        }
    }
}

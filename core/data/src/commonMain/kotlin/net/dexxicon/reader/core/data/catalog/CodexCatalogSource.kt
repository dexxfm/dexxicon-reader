package net.dexxicon.reader.core.data.catalog

import io.ktor.client.plugins.ResponseException
import kotlinx.io.IOException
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
import net.dexxicon.reader.core.serverapi.browse.CodexApi
import net.dexxicon.reader.core.serverapi.browse.CodexBook
import net.dexxicon.reader.core.serverapi.browse.CodexBrowsePage
import net.dexxicon.reader.core.serverapi.browse.CodexException
import net.dexxicon.reader.core.serverapi.browse.CodexGroup

/**
 * issue #511 — browses Codex through its REST API (see [CodexApi]). A Codex comic is one file
 * and the app's book; its publishers are the app's libraries, its series the app's series.
 *
 * Codex's browser is a tree — publishers, imprints, series, volumes, then comics; imprints and
 * volumes hidden unless the account shows them — and a level lists the groups under the ones
 * asked for. So a group here is addressed as `"{collection}:{ids}"` (e.g. `series:2`), and a
 * level that holds groups rather than comics comes back as cards that open the next level
 * ([BookSummary.opensGroup]), the way Codex's own web app steps down. Folders, story arcs and
 * reading lists aren't browsable here.
 *
 * Books are fetched whole ([AcquisitionRelation.OPEN_ACCESS]): Codex's download route ignores
 * range requests. CB7 and CBT, which the app can't open, are read page by page as Codex renders
 * them, like its own reader.
 */
class CodexCatalogSource(
    private val api: CodexApi,
) : CatalogSource {

    /** The publishers, as for [groups]: the shelves are only a flat view of the same thing. */
    override suspend fun shelves(server: Server): Outcome<List<CatalogShelf>> = call {
        publishers(server).map { CatalogShelf(id = it.id, title = it.name, bookCount = it.bookCount) }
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
        if (!offersAny(formats)) return@call BookPage(emptyList(), page, hasMore = false, total = 0)
        val ref = shelfId?.let(GroupRef::parse)
        if (ref != null) {
            listLevel(server, ref, query, sort, page)
        } else {
            val (orderBy, reverse) = comicOrder(sort)
            browse(server, CodexApi.browsePath(COMICS, null, page + 1, orderBy, reverse, query.orEmpty().trim()))
                .toBookPage(server, page)
        }
    }

    override suspend fun detail(server: Server, bookId: String): Outcome<BookDetail> = call {
        val comic = api.metadata(server.resolve(CodexApi.metadataPath(bookId)))
        val extension = extensionOf(comic.fileName, comic.fileType)
        val format = formatOf(extension)
        val summary = BookSummary(
            id = comic.pk.toString(),
            serverId = server.id,
            title = title(
                series = comic.seriesList.firstOrNull()?.name,
                issue = comic.issueNumber?.toDoubleOrNull(),
                suffix = comic.issueSuffix,
                name = comic.name,
                fileName = comic.fileName,
            ),
            authors = comic.creditedAs(*WRITER_ROLES),
            series = comic.seriesList.firstOrNull()?.name?.takeIf { it.isNotBlank() },
            seriesIndex = comic.issueNumber?.toDoubleOrNull(),
            coverUrl = coverUrl(server, comic.pk),
            format = format,
        )
        val pages = comic.pageCount
        BookDetail(
            summary = summary,
            description = (comic.summary?.takeIf { it.isNotBlank() } ?: comic.seriesSummary)
                ?.htmlToPlainText()?.takeIf { it.isNotBlank() },
            publisher = comic.publisherList.firstOrNull()?.name?.takeIf { it.isNotBlank() },
            publishedDate = comic.year?.let { year ->
                listOfNotNull(year.toString(), comic.month?.pad(), comic.month?.let { comic.day?.pad() }).joinToString("-")
            },
            language = comic.language?.name?.takeIf { it.isNotBlank() },
            pageCount = pages.takeIf { it > 0 },
            categories = (comic.genres + comic.tags).mapNotNull { it.name?.takeIf(String::isNotBlank) }.distinct(),
            readingStatus = readingStatus(comic.finished, comic.page),
            fileExtension = extension,
            fileSizeBytes = comic.size?.takeIf { it > 0 },
            pageStream = if (extension in STREAMED_EXTENSIONS && pages > 0) {
                PageStreamInfo(
                    hrefTemplate = server.resolve("/api/v4/comics/${comic.pk}/pages/${PageStreamInfo.PAGE_NUMBER}"),
                    count = pages,
                    // Codex labels every page image/jpeg, whatever it is.
                    mediaType = "image/jpeg",
                    lastRead = comic.page?.takeIf { it > 0 && comic.finished != true },
                    firstPage = 0,
                )
            } else {
                null
            },
            acquisitions = listOf(
                Acquisition(
                    href = downloadUrl(server, comic.pk.toString(), extension),
                    mediaType = mediaTypeOf(extension),
                    format = format,
                    // Codex sends the whole file whatever range is asked for, so readers fetch
                    // it in one go (as for Komga).
                    relation = AcquisitionRelation.OPEN_ACCESS,
                    sizeBytes = comic.size?.takeIf { it > 0 },
                ),
            ),
        )
    }

    /**
     * Comics part-way through, most recently read first, each with how far through it is and
     * its file's address (the one [detail] gives). Asked for by bookmark date rather than Codex's
     * "in progress" filter: a filter in a browse request would be remembered by the web app (see
     * [CodexApi]). Throws, for the seeder.
     */
    suspend fun inProgress(server: Server): List<InProgress> =
        browse(server, CodexApi.browsePath(COMICS, null, 1, "bookmark_updated_at", true))
            .books
            .filter { (it.page ?: 0) > 0 && it.finished != true }
            .map {
                InProgress(
                    book = it.toSummary(server),
                    percent = percentRead(it.page, it.pageCount),
                    fileUrl = downloadUrl(server, it.pk.toString(), extensionOf(it.fileName, null)),
                )
            }

    data class InProgress(val book: BookSummary, val percent: Double?, val fileUrl: String)

    override suspend fun groups(server: Server, kind: BookGroupKind): Outcome<List<BookGroup>> = call {
        when (kind) {
            BookGroupKind.LIBRARY -> publishers(server)
            BookGroupKind.COLLECTION, BookGroupKind.SMART, BookGroupKind.SERIES -> emptyList()
        }
    }

    /**
     * Every series (under every publisher, and imprint if those are shown), searched by Codex.
     * A Codex account that hides series has none to list.
     */
    override suspend fun series(server: Server, query: String?, page: Int, pageSize: Int): Outcome<BookGroupPage> = call {
        var collection = PUBLISHERS
        var level: CodexBrowsePage
        var depth = 0
        do {
            level = browse(server, CodexApi.browsePath(collection, ALL, page + 1, "sort_name", false, query.orEmpty().trim()))
            collection = level.modelCollection ?: break
        } while (collection in ABOVE_SERIES && depth++ < ABOVE_SERIES.size)
        val groups = level.collections.filter { it.collection == SERIES || it.collection == VOLUMES }
        BookGroupPage(
            groups = groups.map { it.toGroup(server) },
            hasMore = groups.isNotEmpty() && page + 1 < level.numPages,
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
        val ref = GroupRef.parse(group.id) ?: throw NotFoundException()
        if (!offersAny(formats)) return@call BookPage(emptyList(), page, hasMore = false, total = 0)
        listLevel(server, ref, query, sort, page)
    }

    /** The level under [ref]: its groups as cards that open them, and its comics. */
    private suspend fun listLevel(server: Server, ref: GroupRef, query: String?, sort: BookSort, page: Int): BookPage {
        // A series (or volume) reads in its own order, Codex's "name" order: by issue.
        val (orderBy, reverse) = if (ref.collection == SERIES || ref.collection == VOLUMES) "sort_name" to false else groupOrder(sort)
        return browse(server, CodexApi.browsePath(ref.collection, ref.ids, page + 1, orderBy, reverse, query.orEmpty().trim()))
            .toBookPage(server, page)
    }

    private suspend fun publishers(server: Server): List<BookGroup> {
        val groups = mutableListOf<BookGroup>()
        var page = 1
        do {
            val level = browse(server, CodexApi.browsePath(PUBLISHERS, null, page, "sort_name", false))
            groups += level.collections.map { it.toGroup(server) }
        } while (page++ < level.numPages && page <= MAX_PUBLISHER_PAGES)
        return groups
    }

    /** A level, or nothing where Codex redirects (a hidden level, or a page past the end). */
    private suspend fun browse(server: Server, path: String): CodexBrowsePage = try {
        api.browse(server.resolve(path))
    } catch (e: ResponseException) {
        if (e.response.status.value == 303) CodexBrowsePage() else throw e
    }

    private fun CodexBrowsePage.toBookPage(server: Server, page: Int) = BookPage(
        books = collections.map { it.toCard(server) } + books.map { it.toSummary(server) },
        page = page,
        hasMore = page + 1 < numPages,
        total = count,
    )

    private fun CodexBook.toSummary(server: Server): BookSummary {
        val extension = extensionOf(fileName, null)
        return BookSummary(
            id = pk.toString(),
            serverId = server.id,
            title = title(seriesName, issueNumber, issueSuffix, name, fileName),
            series = seriesName?.takeIf { it.isNotBlank() },
            seriesIndex = issueNumber,
            coverUrl = coverUrl(server, pk),
            format = formatOf(extension),
        )
    }

    private fun CodexGroup.toGroup(server: Server) = BookGroup(
        serverId = server.id,
        kind = kindOf(collection),
        id = GroupRef(collection, ids).id,
        name = groupName(collection, name),
        bookCount = childCount,
        // The comic Codex picked to stand for the group (or the admin's own cover for it).
        coverUrl = coverCustomPk?.let { server.resolve("/api/v4/covers/custom/$it") }
            ?: coverPk?.let { coverUrl(server, it) },
        serverName = server.displayName,
    )

    /** A group listed among books: a card that opens the level below it. */
    private fun CodexGroup.toCard(server: Server): BookSummary {
        val group = toGroup(server)
        return BookSummary(
            id = group.id,
            serverId = server.id,
            title = group.name,
            series = group.name.takeIf { group.kind == BookGroupKind.SERIES },
            coverUrl = group.coverUrl,
            format = ContentFormat.COMIC,
            opensGroup = group,
        )
    }

    private class NotFoundException : RuntimeException()

    private suspend inline fun <T> call(block: () -> T): Outcome<T> = try {
        Outcome.Success(block())
    } catch (e: ResponseException) {
        when (val status = e.response.status.value) {
            // Codex says 403, never 401, when the session is missing or has lapsed.
            401, 403 -> Outcome.Failure(DexxiconError.Unauthorized("Codex refused the sign-in — check the password in Settings"))
            // issue #251 — "gone" has to be told apart from "unreachable" for Home to prune.
            404 -> Outcome.Failure(DexxiconError.NotFound("That's no longer on the server"))
            else -> Outcome.Failure(DexxiconError.Network("Server returned HTTP $status"))
        }
    } catch (e: NotFoundException) {
        Outcome.Failure(DexxiconError.NotFound("That's no longer on the server"))
    } catch (e: CodexException) {
        Outcome.Failure(DexxiconError.Parse(e.message))
    } catch (e: IOException) {
        Outcome.Failure(DexxiconError.Network(e.message ?: "Network error", cause = e))
    } catch (e: Exception) {
        Outcome.Failure(DexxiconError.Unknown(e.message, e))
    }

    /** A Codex group as the app addresses it: `"{collection}:{ids}"`, e.g. `series:2` or `publishers:2,3`. */
    data class GroupRef(val collection: String, val ids: List<Int>) {
        val id: String get() = "$collection:${ids.joinToString(",")}"

        companion object {
            fun parse(id: String): GroupRef? {
                val collection = id.substringBefore(':', "").takeIf { it in BROWSABLE } ?: return null
                val ids = id.substringAfter(':').split(',').mapNotNull { it.trim().toIntOrNull() }
                return GroupRef(collection, ids).takeIf { ids.isNotEmpty() }
            }
        }
    }

    internal companion object {
        const val PUBLISHERS = "publishers"
        const val IMPRINTS = "imprints"
        const val SERIES = "series"
        const val VOLUMES = "volumes"
        const val COMICS = "comics"
        const val FOLDERS = "folders"
        private val ABOVE_SERIES = setOf(PUBLISHERS, IMPRINTS)
        private val BROWSABLE = setOf(PUBLISHERS, IMPRINTS, SERIES, VOLUMES, FOLDERS)

        /** Codex's "every group" id: `/browse/publishers/0` lists all publishers' series. */
        private val ALL = listOf(0)
        private const val MAX_PUBLISHER_PAGES = 20

        private val WRITER_ROLES = arrayOf("writer", "author", "story", "plot", "script", "creator")

        /** The app can't open these, so Codex's own page images are read instead. */
        private val STREAMED_EXTENSIONS = setOf("cb7", "cbt")
        private val COMIC_EXTENSIONS = setOf("cbz", "cbr", "cb7", "cbt", "zip", "rar")

        fun comicOrder(sort: BookSort): Pair<String, Boolean> = when (sort) {
            BookSort.RECENT -> "created_at" to true
            BookSort.TITLE -> "sort_name" to false
            BookSort.SERIES -> "series_name" to false
        }

        /** Groups have no series to sort by: by name. */
        fun groupOrder(sort: BookSort): Pair<String, Boolean> = when (sort) {
            BookSort.RECENT -> "created_at" to true
            BookSort.TITLE, BookSort.SERIES -> "sort_name" to false
        }

        fun kindOf(collection: String): BookGroupKind =
            if (collection == SERIES || collection == VOLUMES) BookGroupKind.SERIES else BookGroupKind.LIBRARY

        /** Codex lists comics with no publisher under a publisher with no name. */
        fun groupName(collection: String, name: String?): String = name?.takeIf { it.isNotBlank() } ?: when (collection) {
            PUBLISHERS -> "No publisher"
            IMPRINTS -> "No imprint"
            SERIES -> "No series"
            VOLUMES -> "No volume"
            else -> "Untitled"
        }

        /** Codex has no EPUBs: a list of only those (or audiobooks) is empty without asking. */
        fun offersAny(formats: Set<ContentFormat>?): Boolean =
            formats == null || ContentFormat.COMIC in formats || ContentFormat.PDF in formats

        /** "Rocket Tales #1: Lift Off", as Codex names a comic; else its name or file name. */
        fun title(series: String?, issue: Double?, suffix: String?, name: String?, fileName: String?): String {
            val numbered = series?.takeIf { it.isNotBlank() }?.let { s ->
                issue?.let { "$s #${issueLabel(it)}${suffix.orEmpty()}" }
            }
            val named = name?.takeIf { it.isNotBlank() }
            return when {
                numbered != null && named != null -> "$numbered: $named"
                numbered != null -> numbered
                named != null -> named
                else -> fileName?.substringBeforeLast('.')?.takeIf { it.isNotBlank() } ?: "Untitled"
            }
        }

        /** 1.0 -> "1", 2.5 -> "2.5". */
        fun issueLabel(issue: Double): String =
            if (issue == kotlin.math.floor(issue) && !issue.isInfinite()) issue.toLong().toString() else issue.toString()

        fun extensionOf(fileName: String?, fileType: String?): String =
            fileName?.substringAfterLast('.', "")?.lowercase()?.takeIf { it.isNotBlank() }
                ?: fileType?.lowercase().orEmpty()

        fun formatOf(extension: String): ContentFormat = when (extension) {
            "pdf" -> ContentFormat.PDF
            in COMIC_EXTENSIONS -> ContentFormat.COMIC
            else -> ContentFormat.UNKNOWN
        }

        fun mediaTypeOf(extension: String): String = when (extension) {
            "pdf" -> "application/pdf"
            "cbr", "rar" -> "application/vnd.comicbook-rar"
            "cb7" -> "application/x-cb7"
            "cbt" -> "application/x-cbt"
            "cbz", "zip" -> "application/vnd.comicbook+zip"
            else -> "application/octet-stream"
        }

        /** The file. Codex ignores the name at the end; this one only gives it an extension. */
        fun downloadUrl(server: Server, pk: String, extension: String): String =
            server.resolve("/api/v4/comics/$pk/download/$pk${extension.takeIf { it.isNotBlank() }?.let { ".$it" }.orEmpty()}")

        /**
         * A comic's cover, by the route Codex's own web app uses. Asked for with
         * `Accept: application/json` alone (a Ktor client's default) it's a 406.
         */
        fun coverUrl(server: Server, pk: Int): String = server.resolve("/api/v4/covers/comic/$pk")

        /** Read once finished, reading once past the first page (Codex counts pages from 0). */
        fun readingStatus(finished: Boolean?, page: Int?): ReadingStatus = when {
            finished == true -> ReadingStatus.READ
            (page ?: 0) > 0 -> ReadingStatus.READING
            else -> ReadingStatus.UNREAD
        }

        /** How far through a comic at 0-based [page] of [pageCount] is: the start of that page (issue #656). */
        fun percentRead(page: Int?, pageCount: Int): Double? {
            if (page == null || pageCount <= 0) return null
            return pagePercent(page + 1, pageCount)
        }

        private fun Int.pad() = toString().padStart(2, '0')
    }
}

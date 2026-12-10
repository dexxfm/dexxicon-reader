package net.dexxicon.reader.core.data.catalog

import io.ktor.client.plugins.ResponseException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import net.dexxicon.reader.core.common.DexxiconError
import net.dexxicon.reader.core.common.Logger
import net.dexxicon.reader.core.common.Outcome
import net.dexxicon.reader.core.common.currentTimeMillis
import net.dexxicon.reader.core.data.webdav.BookFileReader
import net.dexxicon.reader.core.data.webdav.WebDavDetailsRule
import net.dexxicon.reader.core.data.webdav.WebDavDetailsStore
import net.dexxicon.reader.core.data.webdav.WebDavFormats
import net.dexxicon.reader.core.data.webdav.WebDavLibraries
import net.dexxicon.reader.core.model.Acquisition
import net.dexxicon.reader.core.model.AcquisitionRelation
import net.dexxicon.reader.core.model.BookDetail
import net.dexxicon.reader.core.model.BookGroup
import net.dexxicon.reader.core.model.BookGroupKind
import net.dexxicon.reader.core.model.BookPage
import net.dexxicon.reader.core.model.BookSort
import net.dexxicon.reader.core.model.BookSummary
import net.dexxicon.reader.core.model.CatalogFolder
import net.dexxicon.reader.core.model.CatalogFolderLink
import net.dexxicon.reader.core.model.CatalogShelf
import net.dexxicon.reader.core.model.ContentFormat
import net.dexxicon.reader.core.model.Server
import net.dexxicon.reader.core.network.NetworkStatus
import net.dexxicon.reader.core.serverapi.webdav.WebDavClient
import net.dexxicon.reader.core.serverapi.webdav.WebDavEntry
import net.dexxicon.reader.core.serverapi.webdav.WebDavPaths
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

/**
 * issue #616 — a WebDAV folder as a server. The folders ticked under Libraries are its libraries
 * (see [WebDavLibraries]); "All books" is every book in them, and Folders browses them a level at
 * a time. A book's id is its path under the server's address (`Books/Classics/Middlemarch.epub`).
 *
 * Titles, authors and covers are read from inside the files (see [BookFileReader]) as they're
 * listed — on Wi-Fi, or on mobile data when the user allows it ([WebDavDetailsRule]) — and kept
 * on the device ([WebDavDetailsStore]). Until then a book shows its file name. A page waits a
 * few seconds for its books' details; the rest arrive in the background and [detailsLoaded] says
 * so, for the screen to show them.
 *
 * Folder listings are kept for a few minutes, so moving between All books, Folders and a book's
 * page doesn't walk the server again each time.
 */
class WebDavCatalogSource(
    private val client: WebDavClient,
    private val detailsStore: WebDavDetailsStore,
    private val networkStatus: () -> NetworkStatus,
    private val readOnMobileData: suspend () -> Boolean,
    private val background: CoroutineScope,
    private val clock: () -> Long = ::currentTimeMillis,
) : CatalogSource {

    private val _detailsLoaded = MutableSharedFlow<String>(extraBufferCapacity = 16)

    /** A server's id, each time more of its books' details have been read in the background. */
    val detailsLoaded: SharedFlow<String> = _detailsLoaded

    private class Listing(val entries: List<WebDavEntry>, val at: Long)

    private val cacheMutex = Mutex()
    private val listings = mutableMapOf<String, Listing>()
    private val inFlightMutex = Mutex()
    private val inFlight = mutableMapOf<String, Job>()

    /** A book file found in a library: its path under the address, and what the server said. */
    data class FileBook(val path: String, val entry: WebDavEntry, val format: ContentFormat)

    /** issue #616 — a removed server's book details and covers are deleted from the device. */
    suspend fun forget(serverId: String) = detailsStore.clear(serverId)

    // ---- Listing ----

    /** One folder's contents ([path] under [baseUrl]), from the cache when fresh. */
    suspend fun list(baseUrl: String, path: String, authorization: String? = null, fresh: Boolean = false): List<WebDavEntry> {
        val key = baseUrl.trimEnd('/') + "|" + path
        if (!fresh) cacheMutex.withLock { listings[key]?.takeIf { clock() - it.at < LISTING_TTL_MS } }?.let { return it.entries }
        val entries = client.list(WebDavPaths.url(baseUrl, path, folder = true), authorization)
        cacheMutex.withLock { listings[key] = Listing(entries, clock()) }
        return entries
    }

    /** Every book under [folders], walking their folders a level at a time (Nextcloud refuses `Depth: infinity`). */
    suspend fun booksUnder(baseUrl: String, folders: List<String>, authorization: String? = null): List<FileBook> = coroutineScope {
        val out = mutableListOf<FileBook>()
        val seen = mutableSetOf<String>()
        var level = folders.distinct()
        var depth = 0
        val gate = Semaphore(PARALLEL_REQUESTS)
        while (level.isNotEmpty() && depth <= MAX_DEPTH && seen.size < MAX_FOLDERS) {
            level = level.filter { seen.add(it) }
            val listed = level.map { folder ->
                async { folder to gate.withPermit { runCatching { list(baseUrl, folder, authorization) }.getOrElse { if (depth == 0) throw it else emptyList() } } }
            }.awaitAll()
            val next = mutableListOf<String>()
            listed.forEach { (folder, entries) ->
                entries.forEach { e ->
                    if (WebDavFormats.isHidden(e.name)) return@forEach
                    val path = WebDavPaths.join(folder, e.name)
                    if (e.isFolder) next += path
                    else WebDavFormats.formatOf(e.name)?.let { out += FileBook(path, e, it) }
                }
            }
            level = next
            depth++
        }
        out
    }

    /** [server]'s libraries: its ticked folders, or the whole address when none are. */
    private fun libraries(server: Server): List<String> = WebDavLibraries.normalize(server.libraryPaths).ifEmpty { listOf("") }

    // ---- CatalogSource ----

    override suspend fun shelves(server: Server): Outcome<List<CatalogShelf>> =
        Outcome.Success(WebDavLibraries.groups(server.withLibraries()).map { CatalogShelf(it.id, it.name) })

    override suspend fun groups(server: Server, kind: BookGroupKind): Outcome<List<BookGroup>> =
        Outcome.Success(if (kind == BookGroupKind.LIBRARY) WebDavLibraries.groups(server.withLibraries()) else emptyList())

    override suspend fun books(
        server: Server,
        shelfId: String?,
        query: String?,
        sort: BookSort,
        page: Int,
        pageSize: Int,
        formats: Set<ContentFormat>?,
        facetHref: String?,
    ): Outcome<BookPage> = attempt {
        val files = when {
            shelfId == null -> booksUnder(server.baseUrl, libraries(server))
            shelfId.startsWith(FOLDER_PREFIX) -> folderBooks(server, shelfId.removePrefix(FOLDER_PREFIX))
            else -> booksUnder(server.baseUrl, listOf(shelfId))
        }
        pageOf(server, files, query, sort, page, pageSize, formats)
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
    ): Outcome<BookPage> = books(server, group.id, query, sort, page, pageSize, formats, facetHref)

    /**
     * Folders: the root lists the libraries; a folder lists its own folders (with what each
     * holds) and the books directly in it. [url] is `dir:` and the folder's path.
     */
    override suspend fun folder(server: Server, url: String?): Outcome<CatalogFolder> = attempt {
        if (url == null) {
            val libs = libraries(server)
            val names = WebDavLibraries.groups(server.withLibraries()).associate { it.id to it.name }
            val links = subfolderLinks(server.baseUrl, libs) { names[it] ?: WebDavPaths.name(it) }
            CatalogFolder(ROOT_URL, server.displayName, links, BookPage(emptyList(), 0, hasMore = false))
        } else {
            val path = url.removePrefix(FOLDER_PREFIX)
            val entries = list(server.baseUrl, path)
            val subfolders = entries.filter { it.isFolder && !WebDavFormats.isHidden(it.name) }
                .sortedWith(compareBy(NaturalNames) { it.name })
                .map { WebDavPaths.join(path, it.name) }
            val links = subfolderLinks(server.baseUrl, subfolders) { WebDavPaths.name(it) }
            val books = pageOf(server, folderBooks(server, path), null, BookSort.TITLE, 0, FOLDER_PAGE, null)
            CatalogFolder(url, WebDavPaths.name(path).ifEmpty { server.displayName }, links, books)
        }
    }

    override suspend fun detail(server: Server, bookId: String): Outcome<BookDetail> = attempt {
        val parent = WebDavPaths.parent(bookId)
        val name = WebDavPaths.name(bookId)
        val entry = runCatching { list(server.baseUrl, parent).firstOrNull { it.name == name } }.getOrNull()
            ?: client.stat(WebDavPaths.url(server.baseUrl, bookId))
            ?: throw NotThere()
        val format = WebDavFormats.formatOf(name) ?: ContentFormat.UNKNOWN
        val file = FileBook(bookId, entry, format)
        val stored = ensureDetails(server, listOf(file))[bookId]
        val summary = summaryOf(server, file, stored)
        BookDetail(
            summary = summary,
            description = stored?.description,
            publisher = stored?.publisher,
            language = stored?.language,
            acquisitions = listOf(
                Acquisition(
                    href = WebDavPaths.url(server.baseUrl, bookId),
                    mediaType = WebDavFormats.mediaType(format, name),
                    format = format,
                    relation = AcquisitionRelation.ACQUIRE,
                    sizeBytes = entry.size,
                ),
            ),
            fileExtension = name.substringAfterLast('.', "").lowercase().takeIf { it.isNotEmpty() },
            fileSizeBytes = entry.size,
            extraDetails = listOfNotNull(
                "File" to bookId,
                entry.modifiedMillis?.let { "Modified" to formatDate(it) },
            ),
        )
    }

    // ---- Add server ----

    /** One row of the Libraries picker: a folder, and what's in it. */
    data class PickerFolder(val path: String, val name: String, val contents: String)

    /** The folders at [path] for the Libraries picker, each with what it holds. */
    suspend fun pickerFolders(baseUrl: String, path: String, authorization: String?): List<PickerFolder> = coroutineScope {
        val gate = Semaphore(PARALLEL_REQUESTS)
        list(baseUrl, path, authorization)
            .filter { it.isFolder && !WebDavFormats.isHidden(it.name) }
            .sortedWith(compareBy(NaturalNames) { it.name })
            .map { e ->
                async {
                    val child = WebDavPaths.join(path, e.name)
                    val inside = gate.withPermit { runCatching { list(baseUrl, child, authorization) }.getOrNull() }
                    PickerFolder(child, e.name, inside?.let(::contentsOf) ?: "")
                }
            }.awaitAll()
    }

    // ---- Internals ----

    private fun Server.withLibraries(): Server = if (libraryPaths.isEmpty()) copy(libraryPaths = listOf("")) else this

    private suspend fun folderBooks(server: Server, path: String): List<FileBook> =
        list(server.baseUrl, path).mapNotNull { e ->
            if (e.isFolder || WebDavFormats.isHidden(e.name)) return@mapNotNull null
            WebDavFormats.formatOf(e.name)?.let { FileBook(WebDavPaths.join(path, e.name), e, it) }
        }

    private suspend fun subfolderLinks(baseUrl: String, paths: List<String>, title: (String) -> String): List<CatalogFolderLink> = coroutineScope {
        val gate = Semaphore(PARALLEL_REQUESTS)
        paths.map { p ->
            async {
                val inside = gate.withPermit { runCatching { list(baseUrl, p) }.getOrNull() }
                CatalogFolderLink(FOLDER_PREFIX + p, title(p), inside?.let { contentsOf(it, separator = " · ") })
            }
        }.awaitAll()
    }

    private fun contentsOf(entries: List<WebDavEntry>, separator: String = ", "): String {
        val visible = entries.filterNot { WebDavFormats.isHidden(it.name) }
        val folders = visible.count { it.isFolder }
        val books = visible.count { !it.isFolder && WebDavFormats.formatOf(it.name) != null }
        val files = visible.count { !it.isFolder } - books
        return WebDavLibraries.contentsLine(folders, books, files, separator)
    }

    private suspend fun pageOf(
        server: Server,
        files: List<FileBook>,
        query: String?,
        sort: BookSort,
        page: Int,
        pageSize: Int,
        formats: Set<ContentFormat>?,
    ): BookPage {
        val known = files.associate { f -> f.path to detailsStore.get(server.id, f.path, signatureOf(f.entry)) }
        val needle = query?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }
        val matching = files
            .filter { formats == null || it.format in formats }
            .filter { f ->
                needle == null || f.entry.name.lowercase().contains(needle) ||
                    known[f.path]?.title?.lowercase()?.contains(needle) == true ||
                    known[f.path]?.authors?.any { it.lowercase().contains(needle) } == true
            }
        val titleOf = { f: FileBook -> known[f.path]?.title ?: WebDavFormats.titleFromFileName(f.entry.name) }
        val sorted = when (sort) {
            BookSort.RECENT -> matching.sortedByDescending { it.entry.modifiedMillis ?: 0L }
            BookSort.TITLE -> matching.sortedWith(compareBy(NaturalNames, titleOf))
            BookSort.SERIES -> matching.sortedWith(
                compareBy<FileBook> { known[it.path]?.series?.lowercase() ?: "￿" }
                    .thenBy { known[it.path]?.seriesIndex ?: Double.MAX_VALUE }
                    .thenBy(NaturalNames, titleOf),
            )
        }
        val slice = sorted.drop(page * pageSize).take(pageSize)
        val details = ensureDetails(server, slice)
        val waiting = slice.any { details[it.path] == null && it.format.hasDetails(it.entry.name) } && !mayReadDetails()
        return BookPage(
            books = slice.map { summaryOf(server, it, details[it.path]) },
            page = page,
            hasMore = (page + 1) * pageSize < sorted.size,
            total = sorted.size,
            detailsWaitForWifi = waiting,
        )
    }

    private fun ContentFormat.hasDetails(name: String) =
        this == ContentFormat.EPUB || (this == ContentFormat.COMIC && name.endsWith(".cbz", true))

    private suspend fun mayReadDetails(): Boolean =
        WebDavDetailsRule.mayRead(networkStatus(), runCatching { readOnMobileData() }.getOrDefault(false))

    /**
     * What's known about [files]' contents, reading what isn't yet when allowed: in the
     * background, waited for up to [DETAILS_WAIT_MS] so most pages arrive with their details.
     */
    private suspend fun ensureDetails(server: Server, files: List<FileBook>): Map<String, WebDavDetailsStore.Stored?> {
        val known = files.associate { it.path to detailsStore.get(server.id, it.path, signatureOf(it.entry)) }
        val missing = files.filter { known[it.path] == null && it.format.hasDetails(it.entry.name) }
        if (missing.isEmpty() || !mayReadDetails()) return known
        val jobs = inFlightMutex.withLock {
            missing.map { f ->
                val key = server.id + "|" + f.path
                inFlight.getOrPut(key) {
                    background.launch {
                        try {
                            readGate.withPermit { readDetails(server, f) }
                        } finally {
                            inFlightMutex.withLock { inFlight.remove(key) }
                        }
                    }
                }
            }
        }
        val finished = withTimeoutOrNull(DETAILS_WAIT_MS) { jobs.forEach { it.join() } } != null
        detailsStore.flush(server.id)
        if (!finished) {
            background.launch {
                jobs.forEach { it.join() }
                detailsStore.flush(server.id)
                _detailsLoaded.tryEmit(server.id)
            }
        }
        return files.associate { it.path to detailsStore.get(server.id, it.path, signatureOf(it.entry)) }
    }

    private val readGate = Semaphore(PARALLEL_REQUESTS)

    private suspend fun readDetails(server: Server, f: FileBook) {
        val size = f.entry.size ?: return
        val url = WebDavPaths.url(server.baseUrl, f.path)
        try {
            val details = BookFileReader.read({ offset, length -> client.readRange(url, offset, length) }, size, f.entry.name)
            detailsStore.put(server.id, f.path, signatureOf(f.entry), details)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Not stored: tried again next time (a dropped connection shouldn't stick).
            Logger.w(TAG, "details ${f.path}: ${e.message}")
        }
    }

    private fun summaryOf(server: Server, f: FileBook, stored: WebDavDetailsStore.Stored?) = BookSummary(
        id = f.path,
        serverId = server.id,
        // Until its details are read (or for a file with none to read), a book is its file name.
        title = stored?.title ?: f.entry.name,
        authors = stored?.authors.orEmpty(),
        series = stored?.series,
        seriesIndex = stored?.seriesIndex,
        coverUrl = stored?.let { detailsStore.coverFile(server.id, it) }?.let { "file://$it" },
        format = f.format,
        shelfId = WebDavLibraries.libraryOf(server, f.path),
        // Not for PDF or CBR: they have no details to read, so they'd never stop waiting.
        detailsPending = stored == null && f.format.hasDetails(f.entry.name),
    )

    private fun signatureOf(e: WebDavEntry) = WebDavDetailsStore.signature(e.etag, e.size, e.modifiedMillis)

    private suspend fun <T> attempt(block: suspend () -> T): Outcome<T> = try {
        Outcome.Success(block())
    } catch (e: CancellationException) {
        throw e
    } catch (e: NotThere) {
        Outcome.Failure(DexxiconError.NotFound("This book is no longer on the server"))
    } catch (e: ResponseException) {
        Outcome.Failure(
            when (e.response.status.value) {
                401, 403 -> DexxiconError.Unauthorized("The WebDAV server didn't accept the saved username and password")
                404 -> DexxiconError.NotFound("This folder is no longer on the server")
                else -> DexxiconError.Network("The WebDAV server returned HTTP ${e.response.status.value}")
            },
        )
    } catch (e: Exception) {
        Outcome.Failure(DexxiconError.Network(e.message ?: "Couldn't reach the WebDAV server"))
    }

    private class NotThere : Exception()

    companion object {
        /** A folder's id in Folders (and the shelf its books page from). */
        const val FOLDER_PREFIX = "dir:"
        private const val ROOT_URL = "dir:"
        private const val TAG = "WebDavCatalog"
        private const val LISTING_TTL_MS = 5 * 60 * 1000L
        private const val DETAILS_WAIT_MS = 6_000L
        private const val PARALLEL_REQUESTS = 4
        private const val MAX_DEPTH = 24
        private const val MAX_FOLDERS = 5_000
        private const val FOLDER_PAGE = 60

        @OptIn(ExperimentalTime::class)
        internal fun formatDate(millis: Long): String {
            val d = Instant.fromEpochMilliseconds(millis).toLocalDateTime(TimeZone.currentSystemDefault()).date
            val month = listOf("Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec")[d.month.ordinal]
            return "${d.day} $month ${d.year}"
        }
    }
}

/** Names compared case-blind, numbers by value: "Book 2" before "Book 10". */
private val NaturalNames: Comparator<String> = Comparator { a, b -> net.dexxicon.reader.core.data.webdav.NaturalOrder.compare(a, b) }

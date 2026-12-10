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
import net.dexxicon.reader.core.data.webdav.AudioFileDetails
import net.dexxicon.reader.core.data.webdav.AudioFileReader
import net.dexxicon.reader.core.data.webdav.BookFileReader
import net.dexxicon.reader.core.data.webdav.WebDavAudiobooks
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
import net.dexxicon.reader.core.model.Chapter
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

    /**
     * A book found in a library: its path under the address, and what the server said. issue #642
     * — a folder that is one audiobook (see [WebDavAudiobooks]) is a book too: [path] and [entry]
     * are the folder's, [parts] its audio files in name order, [folderCover] a picture beside them.
     */
    data class FileBook(
        val path: String,
        val entry: WebDavEntry,
        val format: ContentFormat,
        val parts: List<FileBook> = emptyList(),
        val folderCover: WebDavEntry? = null,
    ) {
        val isFolderBook: Boolean get() = parts.isNotEmpty()

        /** The file this book's details are read from: its own, or a folder book's first. */
        val detailsFile: FileBook get() = parts.firstOrNull() ?: this
    }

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
        val folderEntries = mutableMapOf<String, WebDavEntry>()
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
                // The folders asked for are the libraries' own: never an audiobook of their own.
                out += booksIn(folder, folderEntries[folder].takeIf { depth > 0 }, entries)
                entries.forEach { e ->
                    if (e.isFolder && !WebDavFormats.isHidden(e.name)) {
                        val path = WebDavPaths.join(folder, e.name)
                        folderEntries[path] = e
                        next += path
                    }
                }
            }
            level = next
            depth++
        }
        out
    }

    /**
     * The books a folder's own files make: each book file, or by the folder rule (issue #642) the
     * folder as one audiobook of its files. [folderEntry] is the folder as its parent lists it;
     * null for a library's own folder, which is never an audiobook itself.
     */
    private fun booksIn(folder: String, folderEntry: WebDavEntry?, entries: List<WebDavEntry>): List<FileBook> {
        val parts = if (folderEntry == null) emptyList() else WebDavAudiobooks.bookParts(entries, isLibraryTop = false)
        val inBook = parts.map { it.name }.toSet()
        val files = entries.mapNotNull { e ->
            if (e.isFolder || WebDavFormats.isHidden(e.name) || e.name in inBook) return@mapNotNull null
            WebDavFormats.formatOf(e.name)?.let { FileBook(WebDavPaths.join(folder, e.name), e, it) }
        }
        if (folderEntry == null || parts.isEmpty()) return files
        return files + folderBook(folder, folderEntry, entries, parts)
    }

    private fun folderBook(folder: String, folderEntry: WebDavEntry, entries: List<WebDavEntry>, parts: List<WebDavEntry>) = FileBook(
        path = folder,
        entry = folderEntry,
        format = ContentFormat.AUDIOBOOK,
        parts = parts.map { FileBook(WebDavPaths.join(folder, it.name), it, ContentFormat.AUDIOBOOK) },
        folderCover = WebDavAudiobooks.coverImage(entries),
    )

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
            val contents = folderContents(server, path)
            val links = contents.folders.map { (p, inside) ->
                CatalogFolderLink(FOLDER_PREFIX + p, WebDavPaths.name(p), inside?.let { contentsOf(it, separator = " · ") })
            }
            val books = pageOf(server, contents.books, null, BookSort.TITLE, 0, FOLDER_PAGE, null)
            CatalogFolder(url, WebDavPaths.name(path).ifEmpty { server.displayName }, links, books)
        }
    }

    override suspend fun detail(server: Server, bookId: String): Outcome<BookDetail> = attempt {
        val parent = WebDavPaths.parent(bookId)
        val name = WebDavPaths.name(bookId)
        val entry = runCatching { list(server.baseUrl, parent).firstOrNull { it.name == name } }.getOrNull()
            ?: client.stat(WebDavPaths.url(server.baseUrl, bookId))
            ?: throw NotThere()
        // issue #642 — a folder that is one audiobook, or an audio file that is one.
        if (entry.isFolder) return@attempt audiobookDetail(server, folderBookAt(server, bookId, entry))
        val format = WebDavFormats.formatOf(name) ?: ContentFormat.UNKNOWN
        if (format == ContentFormat.AUDIOBOOK) return@attempt audiobookDetail(server, FileBook(bookId, entry, format))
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

    // ---- Audiobooks (issue #642) ----

    private suspend fun folderBookAt(server: Server, path: String, entry: WebDavEntry): FileBook {
        val entries = list(server.baseUrl, path)
        val parts = if (path in libraries(server)) emptyList() else WebDavAudiobooks.bookParts(entries, isLibraryTop = false)
        if (parts.isEmpty()) throw NotThere()
        return folderBook(path, entry, entries, parts)
    }

    /**
     * An audiobook's detail, with what playing needs: each file's length and chapters. Those are
     * read now if they weren't while listing, even off Wi-Fi: the book is about to stream, and
     * they're a few kilobytes a file. Off Wi-Fi (unless allowed) the cover isn't read, and the
     * first file isn't kept as read, so its cover is fetched once Wi-Fi allows.
     */
    private suspend fun audiobookDetail(server: Server, book: FileBook): BookDetail = coroutineScope {
        val files = book.parts.ifEmpty { listOf(book) }
        val allowed = mayReadDetails()
        val stored = files.mapIndexed { i, file ->
            async {
                detailsStore.get(server.id, file.path, signatureOf(file.entry))
                    ?: readGate.withPermit {
                        readAudio(server, file, withCover = allowed && i == 0, folderCover = book.folderCover.takeIf { i == 0 }, keep = allowed || i > 0)
                    }
            }
        }.awaitAll()
        detailsStore.flush(server.id)
        val several = files.size > 1
        val parts = files.zip(stored).map { (file, kept) ->
            val length = kept?.durationMs
            if (several && (length == null || length <= 0)) throw Unreadable(file.entry.name)
            WebDavAudiobooks.Part(
                url = WebDavPaths.url(server.baseUrl, file.path),
                fileName = file.entry.name,
                durationMs = length ?: 0L,
                title = kept?.title,
                chapters = kept?.chapters.orEmpty().map { Chapter(it.title, it.startMs) },
                track = kept?.track,
                disc = kept?.disc,
            )
        }
        val ordered = if (several) WebDavAudiobooks.playOrder(parts) else parts
        val first = stored.first()
        val firstFile = files.first { it.entry.name == ordered.first().fileName }
        BookDetail(
            summary = summaryOf(server, book, first),
            description = first?.description,
            narrators = first?.narrators.orEmpty(),
            acquisitions = listOf(
                Acquisition(
                    href = ordered.first().url,
                    mediaType = WebDavAudiobooks.mediaType(firstFile.entry.name),
                    format = ContentFormat.AUDIOBOOK,
                    relation = AcquisitionRelation.ACQUIRE,
                    sizeBytes = firstFile.entry.size,
                ),
            ),
            fileExtension = WebDavAudiobooks.extension(firstFile.entry.name).takeIf { it.isNotEmpty() },
            fileSizeBytes = files.mapNotNull { it.entry.size }.takeIf { it.size == files.size }?.sum(),
            audio = WebDavAudiobooks.info(ordered),
            extraDetails = listOfNotNull(
                (if (several) "Folder" else "File") to book.path,
                ("Files" to files.size.toString()).takeIf { several },
                (book.entry.modifiedMillis ?: firstFile.entry.modifiedMillis)?.let { "Modified" to formatDate(it) },
            ),
        )
    }

    /**
     * Reads [file]'s length, tags, chapters and (with [withCover]) cover, or [folderCover] when the
     * file has none; kept on the device when [keep]. Null when it couldn't be reached.
     */
    private suspend fun readAudio(
        server: Server,
        file: FileBook,
        withCover: Boolean,
        folderCover: WebDavEntry?,
        keep: Boolean,
    ): WebDavDetailsStore.Stored? {
        val size = file.entry.size ?: return null
        val url = WebDavPaths.url(server.baseUrl, file.path)
        val signature = signatureOf(file.entry)
        return try {
            var details = AudioFileReader.read({ offset, length -> client.readRange(url, offset, length) }, size, file.entry.name, withCover)
            val picture = folderCover?.takeIf { withCover && details?.cover == null && (it.size ?: Long.MAX_VALUE) <= MAX_FOLDER_COVER }
            if (picture != null) {
                val bytes = client.readRange(WebDavPaths.url(server.baseUrl, WebDavPaths.join(WebDavPaths.parent(file.path), picture.name)), 0, picture.size!!.toInt())
                details = (details ?: AudioFileDetails(durationMs = null)).copy(bytes, BookFileReader.imageExtension(picture.name))
            }
            if (keep) detailsStore.putAudio(server.id, file.path, signature, details) else WebDavDetailsStore.audioStored(signature, details)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Not kept: tried again next time.
            Logger.w(TAG, "audio details ${file.path}: ${e.message}")
            null
        }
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

    private suspend fun folderBooks(server: Server, path: String): List<FileBook> = folderContents(server, path).books

    /** A folder's books and the folders to browse into, each with what it holds (null: unreadable). */
    private class FolderContents(val books: List<FileBook>, val folders: List<Pair<String, List<WebDavEntry>?>>)

    /**
     * What Folders shows inside [path]: its book files, and its folders, except that a folder that
     * is one audiobook (issue #642) is shown as that book. It stays a folder too when it has
     * folders of its own to browse.
     */
    private suspend fun folderContents(server: Server, path: String): FolderContents = coroutineScope {
        val entries = list(server.baseUrl, path)
        val gate = Semaphore(PARALLEL_REQUESTS)
        val listed = entries.filter { it.isFolder && !WebDavFormats.isHidden(it.name) }
            .sortedWith(compareBy(NaturalNames) { it.name })
            .map { e ->
                async { e to gate.withPermit { runCatching { list(server.baseUrl, WebDavPaths.join(path, e.name)) }.getOrNull() } }
            }.awaitAll()
        val tops = libraries(server)
        val books = booksIn(path, null, entries).toMutableList()
        val folders = mutableListOf<Pair<String, List<WebDavEntry>?>>()
        listed.forEach { (e, inside) ->
            val child = WebDavPaths.join(path, e.name)
            val parts = if (inside == null || child in tops) emptyList() else WebDavAudiobooks.bookParts(inside, isLibraryTop = false)
            if (parts.isNotEmpty()) books += folderBook(child, e, inside!!, parts)
            if (parts.isEmpty() || inside!!.any { it.isFolder && !WebDavFormats.isHidden(it.name) }) folders += child to inside
        }
        FolderContents(books, folders)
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
        val known = files.associate { f -> f.path to storedFor(server, f) }
        val needle = query?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }
        val matching = files
            .filter { formats == null || it.format in formats }
            .filter { f ->
                needle == null || f.entry.name.lowercase().contains(needle) ||
                    known[f.path]?.title?.lowercase()?.contains(needle) == true ||
                    known[f.path]?.authors?.any { it.lowercase().contains(needle) } == true
            }
        val titleOf = { f: FileBook -> titleOf(f, known[f.path]) ?: if (f.isFolderBook) f.entry.name else WebDavFormats.titleFromFileName(f.entry.name) }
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
        val waiting = slice.any { details[it.path] == null && it.hasDetails() } && !mayReadDetails()
        return BookPage(
            books = slice.map { summaryOf(server, it, details[it.path]) },
            page = page,
            hasMore = (page + 1) * pageSize < sorted.size,
            total = sorted.size,
            detailsWaitForWifi = waiting,
        )
    }

    private fun FileBook.hasDetails() = format.hasDetails(entry.name)

    private fun ContentFormat.hasDetails(name: String) =
        this == ContentFormat.EPUB || this == ContentFormat.AUDIOBOOK || (this == ContentFormat.COMIC && name.endsWith(".cbz", true))

    /** What's kept about [f]: a folder audiobook's is its first file's. */
    private suspend fun storedFor(server: Server, f: FileBook): WebDavDetailsStore.Stored? =
        detailsStore.get(server.id, f.detailsFile.path, signatureOf(f.detailsFile.entry))

    /** [f]'s title from its details: a folder audiobook is named by its album, a file by its title. */
    private fun titleOf(f: FileBook, stored: WebDavDetailsStore.Stored?): String? = when {
        f.isFolderBook -> stored?.album ?: stored?.title?.takeIf { f.parts.size == 1 }
        f.format == ContentFormat.AUDIOBOOK -> stored?.title ?: stored?.album
        else -> stored?.title
    }

    private suspend fun mayReadDetails(): Boolean =
        WebDavDetailsRule.mayRead(networkStatus(), runCatching { readOnMobileData() }.getOrDefault(false))

    /**
     * What's known about [files]' contents, reading what isn't yet when allowed: in the
     * background, waited for up to [DETAILS_WAIT_MS] so most pages arrive with their details.
     */
    private suspend fun ensureDetails(server: Server, files: List<FileBook>): Map<String, WebDavDetailsStore.Stored?> {
        val known = files.associate { it.path to storedFor(server, it) }
        val missing = files.filter { known[it.path] == null && it.hasDetails() }
        if (missing.isEmpty() || !mayReadDetails()) return known
        val jobs = inFlightMutex.withLock {
            missing.map { f ->
                val key = server.id + "|" + f.detailsFile.path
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
        return files.associate { it.path to storedFor(server, it) }
    }

    private val readGate = Semaphore(PARALLEL_REQUESTS)

    private suspend fun readDetails(server: Server, f: FileBook) {
        if (f.format == ContentFormat.AUDIOBOOK) {
            readAudio(server, f.detailsFile, withCover = true, folderCover = f.folderCover, keep = true)
            return
        }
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
        // Until its details are read (or for a file with none to read), a book is its file name
        // (a folder audiobook its folder's).
        title = titleOf(f, stored) ?: f.entry.name,
        authors = stored?.authors.orEmpty(),
        series = stored?.series,
        seriesIndex = stored?.seriesIndex,
        coverUrl = stored?.let { detailsStore.coverFile(server.id, it) }?.let { "file://$it" },
        format = f.format,
        shelfId = WebDavLibraries.libraryOf(server, f.path),
        // Not for PDF or CBR: they have no details to read, so they'd never stop waiting.
        detailsPending = stored == null && f.hasDetails(),
    )

    private fun signatureOf(e: WebDavEntry) = WebDavDetailsStore.signature(e.etag, e.size, e.modifiedMillis)

    private suspend fun <T> attempt(block: suspend () -> T): Outcome<T> = try {
        Outcome.Success(block())
    } catch (e: CancellationException) {
        throw e
    } catch (e: NotThere) {
        Outcome.Failure(DexxiconError.NotFound("This book is no longer on the server"))
    } catch (e: Unreadable) {
        Outcome.Failure(DexxiconError.Network("Couldn't read the length of ${e.fileName}. Try again in a moment."))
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

    /** issue #642 — an audiobook file whose length couldn't be read, so the book can't be put together. */
    private class Unreadable(val fileName: String) : Exception()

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
        private const val MAX_FOLDER_COVER = 5L * 1024 * 1024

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

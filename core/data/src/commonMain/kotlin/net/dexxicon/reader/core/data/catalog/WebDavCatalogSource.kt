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
     * are the folder's, [parts] its audio files in play order (disc folders joined), [folderCover]
     * a picture beside them. A part's [disc] is its disc folder's number.
     */
    data class FileBook(
        val path: String,
        val entry: WebDavEntry,
        val format: ContentFormat,
        val parts: List<FileBook> = emptyList(),
        /** A picture beside the files: its path under the address, and what the server said. */
        val folderCover: Pair<String, WebDavEntry>? = null,
        val disc: Int? = null,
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

    /**
     * Every book under [folders], walking their folders a level at a time (Nextcloud refuses
     * `Depth: infinity`). [serverId], where known, lets the album check (issue #642) use the
     * details already read; without it (Add server's count) only the folder rule applies.
     */
    suspend fun booksUnder(baseUrl: String, folders: List<String>, authorization: String? = null, serverId: String? = null): List<FileBook> = coroutineScope {
        val out = mutableListOf<FileBook>()
        val seen = mutableSetOf<String>()
        val folderEntries = mutableMapOf<String, WebDavEntry>()
        var level = folders.distinct()
        var depth = 0
        val gate = Semaphore(PARALLEL_REQUESTS)
        while (level.isNotEmpty() && depth <= MAX_DEPTH && seen.size < MAX_FOLDERS) {
            level = level.filter { seen.add(it) }
            val levelDepth = depth
            val listed = level.map { folder ->
                async {
                    val entries = gate.withPermit { runCatching { list(baseUrl, folder, authorization) }.getOrElse { if (levelDepth == 0) throw it else emptyList() } }
                    // The folders asked for are the libraries' own: never an audiobook of their own.
                    Triple(folder, entries, booksIn(baseUrl, authorization, serverId, folder, folderEntries[folder].takeIf { levelDepth > 0 }, entries, gate))
                }
            }.awaitAll()
            val next = mutableListOf<String>()
            listed.forEach { (folder, entries, found) ->
                out += found.books
                entries.forEach { e ->
                    if (e.isFolder && !WebDavFormats.isHidden(e.name) && e.name !in found.discFolders) {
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

    /** The books a folder's files make, and the disc folders (by name) that were joined into one. */
    private class FolderBooks(val books: List<FileBook>, val discFolders: Set<String> = emptySet())

    /**
     * The books a folder's own files make: each book file, or by the folder rule (issue #642) the
     * folder as one audiobook of its audio files and its disc folders' — unless the details read
     * so far show two different albums, when each file is a book of its own. [folderEntry] is the
     * folder as its parent lists it; null for a library's own folder, never an audiobook itself.
     */
    private suspend fun booksIn(
        baseUrl: String,
        authorization: String?,
        serverId: String?,
        folder: String,
        folderEntry: WebDavEntry?,
        entries: List<WebDavEntry>,
        gate: Semaphore? = null,
    ): FolderBooks {
        if (folderEntry != null) {
            val discs = WebDavAudiobooks.discFolders(entries).map { e ->
                val path = WebDavPaths.join(folder, e.name)
                e.name to runCatching {
                    if (gate != null) gate.withPermit { list(baseUrl, path, authorization) } else list(baseUrl, path, authorization)
                }.getOrDefault(emptyList())
            }
            val parts = WebDavAudiobooks.bookParts(entries, isLibraryTop = false, discs = discs)
            if (parts.isNotEmpty()) {
                val book = folderBook(folder, folderEntry, entries, parts, discs)
                if (serverId == null || albumsAgree(serverId, book.parts)) {
                    val used = book.parts.map { it.path }.toSet()
                    val others = filesIn(folder, entries, used) +
                        discs.flatMap { (name, list) -> filesIn(WebDavPaths.join(folder, name), list, used) }
                    return FolderBooks(listOf(book) + others, discs.map { it.first }.toSet())
                }
            }
        }
        return FolderBooks(filesIn(folder, entries, emptySet()))
    }

    /** Each book file directly in [folder], except those in [used]. */
    private fun filesIn(folder: String, entries: List<WebDavEntry>, used: Set<String>): List<FileBook> = entries.mapNotNull { e ->
        if (e.isFolder || WebDavFormats.isHidden(e.name)) return@mapNotNull null
        val path = WebDavPaths.join(folder, e.name)
        if (path in used) return@mapNotNull null
        WebDavFormats.formatOf(e.name)?.let { FileBook(path, e, it) }
    }

    /** issue #642 — rule 3: the albums read so far from [parts] name one book (or aren't known). */
    private suspend fun albumsAgree(serverId: String, parts: List<FileBook>): Boolean =
        WebDavAudiobooks.albumsAgree(parts.map { detailsStore.get(serverId, it.path, signatureOf(it.entry))?.album })

    private fun folderBook(
        folder: String,
        folderEntry: WebDavEntry,
        entries: List<WebDavEntry>,
        parts: List<WebDavAudiobooks.BookFile>,
        discs: List<Pair<String, List<WebDavEntry>>> = emptyList(),
    ) = FileBook(
        path = folder,
        entry = folderEntry,
        format = ContentFormat.AUDIOBOOK,
        parts = parts.map { FileBook(WebDavPaths.join(folder, it.relativePath), it.entry, ContentFormat.AUDIOBOOK, disc = it.disc) },
        folderCover = WebDavAudiobooks.coverImage(entries)?.let { WebDavPaths.join(folder, it.name) to it }
            ?: discs.firstNotNullOfOrNull { (name, list) -> WebDavAudiobooks.coverImage(list)?.let { WebDavPaths.join(folder, WebDavPaths.join(name, it.name)) to it } },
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
            shelfId == null -> booksUnder(server.baseUrl, libraries(server), serverId = server.id)
            shelfId.startsWith(FOLDER_PREFIX) -> folderBooks(server, shelfId.removePrefix(FOLDER_PREFIX))
            else -> booksUnder(server.baseUrl, listOf(shelfId), serverId = server.id)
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
        if (path in libraries(server)) throw NotThere()
        val entries = list(server.baseUrl, path)
        // Without the album check: the files are read below, and a book split by its albums says so.
        return booksIn(server.baseUrl, null, null, path, entry, entries).books.firstOrNull { it.path == path && it.isFolderBook }
            ?: throw NotThere()
    }

    /**
     * An audiobook's detail, with what playing needs: each file's length and chapters. Those are
     * read now if they weren't while listing, even off Wi-Fi: the book is about to stream, and
     * they're a few kilobytes a file. Off Wi-Fi (unless allowed) the cover isn't read: the first
     * file is marked, so its cover is fetched once Wi-Fi allows. A folder whose files' albums
     * differ isn't one book (issue #642): it fails before anything plays, so no listening place is
     * ever saved under the folder, and the list is refreshed to show the files one by one.
     */
    private suspend fun audiobookDetail(server: Server, book: FileBook): BookDetail = coroutineScope {
        val files = book.parts.ifEmpty { listOf(book) }
        val allowed = mayReadDetails()
        val stored = files.mapIndexed { i, file ->
            async {
                detailsStore.get(server.id, file.path, signatureOf(file.entry))
                    ?: readGate.withPermit {
                        readAudio(server, file, withCover = allowed && i == 0, folderCover = book.folderCover.takeIf { i == 0 }, wantsCover = i == 0)
                    }
            }
        }.awaitAll()
        detailsStore.flush(server.id)
        val several = files.size > 1
        // issue #642 — the files turned out to name two books: they're listed one by one now.
        if (several && !WebDavAudiobooks.albumsAgree(stored.map { it?.album })) {
            _detailsLoaded.tryEmit(server.id)
            throw SeparateBooks()
        }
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
                folderDisc = file.disc,
                sizeBytes = file.entry.size,
            )
        }
        val ordered = if (several) WebDavAudiobooks.playOrder(parts) else parts
        val first = stored.first()
        val firstFile = files.first { WebDavPaths.url(server.baseUrl, it.path) == ordered.first().url }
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
     * file has none, and keeps them on the device. Read without its cover, a book's first file is
     * marked so its cover is read once details may be. Null when it couldn't be reached.
     */
    private suspend fun readAudio(
        server: Server,
        file: FileBook,
        withCover: Boolean,
        folderCover: Pair<String, WebDavEntry>?,
        wantsCover: Boolean = withCover,
    ): WebDavDetailsStore.Stored? {
        val size = file.entry.size ?: return null
        val url = WebDavPaths.url(server.baseUrl, file.path)
        val signature = signatureOf(file.entry)
        return try {
            var details = AudioFileReader.read({ offset, length -> client.readRange(url, offset, length) }, size, file.entry.name, withCover)
            val picture = folderCover?.takeIf { (_, e) -> withCover && details?.cover == null && (e.size ?: Long.MAX_VALUE) <= MAX_FOLDER_COVER }
            if (picture != null) {
                val bytes = client.readRange(WebDavPaths.url(server.baseUrl, picture.first), 0, picture.second.size!!.toInt())
                details = (details ?: AudioFileDetails(durationMs = null)).copy(bytes, BookFileReader.imageExtension(picture.second.name))
            }
            detailsStore.putAudio(server.id, file.path, signature, details, coverSkipped = wantsCover && !withCover)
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
     * is one audiobook (issue #642) is shown as that book. It stays a folder too when it holds
     * more than that book: other books, or folders that aren't its discs. Opened, such a folder
     * shows its book, not the book's files one by one.
     */
    private suspend fun folderContents(server: Server, path: String): FolderContents = coroutineScope {
        val entries = list(server.baseUrl, path)
        val tops = libraries(server)
        val gate = Semaphore(PARALLEL_REQUESTS)
        val listed = entries.filter { it.isFolder && !WebDavFormats.isHidden(it.name) }
            .sortedWith(compareBy(NaturalNames) { it.name })
            .map { e ->
                async {
                    val child = WebDavPaths.join(path, e.name)
                    val inside = gate.withPermit { runCatching { list(server.baseUrl, child) }.getOrNull() }
                    val found = inside?.let { booksIn(server.baseUrl, null, server.id, child, e.takeUnless { child in tops }, it, gate) }
                    Triple(child, inside, found)
                }
            }.awaitAll()
        val self = if (path in tops) null else runCatching { list(server.baseUrl, WebDavPaths.parent(path)).firstOrNull { it.name == WebDavPaths.name(path) } }.getOrNull()
        val own = booksIn(server.baseUrl, null, server.id, path, self, entries)
        val books = own.books.toMutableList()
        val folders = mutableListOf<Pair<String, List<WebDavEntry>?>>()
        listed.forEach { (child, inside, found) ->
            if (WebDavPaths.name(child) in own.discFolders) return@forEach
            val book = found?.books?.firstOrNull { it.path == child && it.isFolderBook }
            if (book != null) books += book
            val more = found == null || book == null || found.books.size > 1 ||
                inside.orEmpty().any { it.isFolder && !WebDavFormats.isHidden(it.name) && it.name !in found.discFolders }
            if (more) folders += child to inside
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
        // issue #642 — a folder whose files turned out to name two albums: listed again, split.
        if (slice.any { it.isFolderBook && !albumsAgree(server.id, it.parts) }) _detailsLoaded.tryEmit(server.id)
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

    /**
     * Whether [f] has details still to read: for a folder audiobook any of its files (the album
     * check needs them all), or its first file's cover when that was skipped off Wi-Fi.
     */
    private suspend fun needsRead(server: Server, f: FileBook): Boolean {
        if (!f.hasDetails()) return false
        val files = f.parts.ifEmpty { listOf(f) }
        return files.withIndex().any { (i, file) ->
            val kept = detailsStore.get(server.id, file.path, signatureOf(file.entry))
            kept == null || (i == 0 && kept.coverSkipped)
        }
    }

    /** [f]'s title from its details: a folder audiobook is named by its album, a file by its title. */
    private fun titleOf(f: FileBook, stored: WebDavDetailsStore.Stored?): String? = when {
        f.isFolderBook -> WebDavAudiobooks.bookAlbum(stored?.album)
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
        if (!mayReadDetails()) return known
        val missing = files.filter { needsRead(server, it) }
        if (missing.isEmpty()) return known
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
            // A folder book's other files are read too, without covers: the album check needs them.
            f.parts.ifEmpty { listOf(f) }.forEachIndexed { i, file ->
                val kept = detailsStore.get(server.id, file.path, signatureOf(file.entry))
                if (kept == null || (i == 0 && kept.coverSkipped)) {
                    readAudio(server, file, withCover = i == 0, folderCover = f.folderCover.takeIf { i == 0 })
                }
            }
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
    } catch (e: SeparateBooks) {
        Outcome.Failure(DexxiconError.NotFound(SEPARATE_BOOKS))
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

    /** issue #642 — a folder book whose files' albums turned out to differ: it isn't one book. */
    private class SeparateBooks : Exception()

    companion object {
        /** A folder's id in Folders (and the shelf its books page from). */
        const val FOLDER_PREFIX = "dir:"

        /**
         * issue #642 — a folder found to hold separate books when its page opens. Trying again
         * can't change it (the books are listed one by one now), so the page offers no retry.
         */
        const val SEPARATE_BOOKS = "These files belong to different books, so they're now listed one by one"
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

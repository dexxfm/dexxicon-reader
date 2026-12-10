package net.dexxicon.reader.core.data.webdav

import net.dexxicon.reader.core.model.BookGroup
import net.dexxicon.reader.core.model.BookGroupKind
import net.dexxicon.reader.core.model.ContentFormat
import net.dexxicon.reader.core.model.Server
import net.dexxicon.reader.core.network.NetworkStatus
import net.dexxicon.reader.core.serverapi.webdav.WebDavPaths

/** issue #616 — which files in a WebDAV folder are books, and what kind. */
object WebDavFormats {
    private val BY_EXTENSION = mapOf(
        "epub" to ContentFormat.EPUB,
        "kepub" to ContentFormat.EPUB,
        "pdf" to ContentFormat.PDF,
        "cbz" to ContentFormat.COMIC,
        "cbr" to ContentFormat.COMIC,
        // issue #642 — audiobooks: see [WebDavAudiobooks] for when a folder of them is one book.
        "mp3" to ContentFormat.AUDIOBOOK,
        "m4b" to ContentFormat.AUDIOBOOK,
        "m4a" to ContentFormat.AUDIOBOOK,
        "flac" to ContentFormat.AUDIOBOOK,
    )

    /** The book format of [fileName], or null when it isn't a book the app reads. */
    fun formatOf(fileName: String): ContentFormat? = BY_EXTENSION[fileName.substringAfterLast('.', "").lowercase()]

    fun isBook(fileName: String): Boolean = !isHidden(fileName) && formatOf(fileName) != null

    /** Dot-files are left out: the progress files among them (see [WebDavProgressFiles]). */
    fun isHidden(name: String): Boolean = name.startsWith(".")

    fun mediaType(format: ContentFormat, fileName: String): String = when (format) {
        ContentFormat.EPUB -> "application/epub+zip"
        ContentFormat.PDF -> "application/pdf"
        ContentFormat.COMIC -> if (fileName.endsWith(".cbr", true)) "application/vnd.comicbook-rar" else "application/vnd.comicbook+zip"
        ContentFormat.AUDIOBOOK -> WebDavAudiobooks.mediaType(fileName)
        else -> "application/octet-stream"
    }

    /** A file name as a title until its details are read: the name without its extension. */
    fun titleFromFileName(fileName: String): String = fileName.substringBeforeLast('.').ifBlank { fileName }
}

/**
 * issue #616 — a WebDAV server's ticked folders as libraries: each is a library of its own, like
 * Grimmory's or Kavita's, and its folders are part of it. A folder ticked inside another ticked
 * folder adds nothing (it's already in that library), so it's dropped.
 */
object WebDavLibraries {

    /** [paths], tidied: no blanks or stray slashes, no duplicates, none inside another. */
    fun normalize(paths: List<String>): List<String> {
        val clean = paths.map { WebDavPaths.split(it).joinToString("/") }.distinct()
        return clean.filter { p -> clean.none { other -> other != p && isInside(p, other) } }
    }

    /** [path] is [folder] or somewhere inside it. The root ("") holds everything. */
    fun isInside(path: String, folder: String): Boolean =
        folder.isEmpty() || path == folder || path.startsWith("$folder/")

    /** The library [bookPath] belongs to, or null when it's outside all of them. */
    fun libraryOf(server: Server, bookPath: String): String? =
        normalize(server.libraryPaths).filter { isInside(bookPath, it) }.maxByOrNull { it.length }

    /** The server's libraries as [BookGroup]s, named by their folders (the whole path where two share a name). */
    fun groups(server: Server, counts: Map<String, Int> = emptyMap()): List<BookGroup> {
        val libraries = normalize(server.libraryPaths)
        return libraries.map { path ->
            BookGroup(
                serverId = server.id,
                kind = BookGroupKind.LIBRARY,
                id = path,
                name = displayName(path, libraries, server),
                bookCount = counts[path],
                serverName = server.displayName,
            )
        }
    }

    fun displayName(path: String, libraries: List<String>, server: Server): String {
        if (path.isEmpty()) return server.displayName
        val name = WebDavPaths.name(path)
        return if (libraries.count { WebDavPaths.name(it) == name } > 1) path.replace("/", " › ") else name
    }

    /**
     * What a folder holds, as the folder lists show it: "38 folders, 412 books", "14 folders",
     * "3 folders, 27 files" (files that aren't books), or "Empty".
     */
    fun contentsLine(folders: Int, books: Int, otherFiles: Int, separator: String = ", "): String {
        val parts = buildList {
            if (folders > 0) add(plural(folders, "folder"))
            if (books > 0) add(plural(books, "book")) else if (otherFiles > 0) add(plural(otherFiles, "file"))
        }
        return parts.joinToString(separator).ifEmpty { "Empty" }
    }

    private fun plural(n: Int, word: String) = "$n $word" + if (n == 1) "" else "s"
}

/**
 * issue #616 — when a book's details may be read from inside its file: on Wi-Fi (an unmetered
 * network) always; on mobile data only when Settings › Downloads › "Read book details on mobile
 * data" is on; never offline.
 */
object WebDavDetailsRule {
    fun mayRead(status: NetworkStatus, onMobileData: Boolean): Boolean = when (status) {
        NetworkStatus.UNMETERED -> true
        NetworkStatus.AVAILABLE -> onMobileData
        NetworkStatus.UNAVAILABLE -> false
    }
}

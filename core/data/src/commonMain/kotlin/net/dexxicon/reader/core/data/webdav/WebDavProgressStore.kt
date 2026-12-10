package net.dexxicon.reader.core.data.webdav

import net.dexxicon.reader.core.common.currentTimeMillis
import net.dexxicon.reader.core.database.dao.BookmarkDao
import net.dexxicon.reader.core.database.dao.HighlightDao
import net.dexxicon.reader.core.database.entity.BookmarkEntity
import net.dexxicon.reader.core.database.entity.HighlightEntity
import net.dexxicon.reader.core.model.Server
import net.dexxicon.reader.core.model.ServerType
import net.dexxicon.reader.core.serverapi.webdav.WebDavClient
import net.dexxicon.reader.core.serverapi.webdav.WebDavConflict
import net.dexxicon.reader.core.serverapi.webdav.WebDavPaths

/**
 * issue #616 — reads and writes the progress file beside a WebDAV book (see [WebDavProgressFile]).
 * A write reads the file first and merges, and is conditional on the copy read (its ETag), so two
 * devices writing at once both land: the loser reads again and merges again.
 */
class WebDavProgressStore(private val client: WebDavClient) {

    /** Whether [server] keeps its reading progress in progress files. */
    fun keepsProgress(server: Server): Boolean = server.type == ServerType.WEBDAV && server.progressFile

    suspend fun read(server: Server, bookPath: String): WebDavProgressFile? =
        client.readFile(urlFor(server, bookPath))?.bytes?.let(WebDavProgressFile::decode)

    /** Merges [ours] into the file on the server and writes it; returns what was written. */
    suspend fun update(server: Server, bookPath: String, ours: WebDavProgressFile): WebDavProgressFile {
        val url = urlFor(server, bookPath)
        repeat(MAX_TRIES - 1) {
            try {
                return writeMerged(url, ours)
            } catch (_: WebDavConflict) {
                // Another device wrote it in between: read theirs again and merge again.
            }
        }
        return writeMerged(url, ours)
    }

    private suspend fun writeMerged(url: String, ours: WebDavProgressFile): WebDavProgressFile {
        val current = client.readFile(url)
        val theirs = current?.bytes?.let(WebDavProgressFile::decode)
        val merged = WebDavProgressFile.merge(WebDavProgressFile.settle(ours, theirs), theirs, currentTimeMillis())
        // Nothing new (the reader saves the same place again as it closes): leave the file alone.
        if (theirs != null && merged == theirs) return merged
        // Nothing to keep yet (a book opened with no highlights): don't leave an empty file beside it.
        if (theirs == null && merged.position == null && merged.status == null &&
            merged.highlights.isEmpty() && merged.bookmarks.isEmpty()
        ) return merged
        client.writeFile(url, merged.encode(), ifMatch = current?.etag, ifNoneMatch = current == null)
        return merged
    }

    private fun urlFor(server: Server, bookPath: String): String =
        WebDavPaths.url(server.baseUrl, WebDavProgressFile.pathFor(bookPath))

    companion object {
        private const val MAX_TRIES = 3
    }
}

/**
 * issue #616 — a WebDAV book's highlights and bookmarks, kept in its progress file when the
 * server's "Include highlights and bookmarks" is on. Each sync sends the device's (deletions as
 * markers), merges with the file's, and brings the device in line with the result.
 */
class WebDavAnnotationSync(
    private val store: WebDavProgressStore,
    private val highlights: HighlightDao,
    private val bookmarks: BookmarkDao,
) {
    fun applies(server: Server): Boolean = store.keepsProgress(server) && server.progressAnnotations

    /** Every book of [server]'s with changes not yet in its file. */
    suspend fun syncPending(server: Server) {
        if (!applies(server)) return
        val books = (highlights.pending().map { it.serverId to it.bookId } + bookmarks.pending().map { it.serverId to it.bookId })
            .filter { it.first == server.id }.map { it.second }.toSet()
        books.forEach { runCatching { sync(server, it) } }
    }

    suspend fun sync(server: Server, bookId: String) {
        if (!applies(server)) return
        val localHighlights = highlights.forBookIncludingDeleted(server.id, bookId)
        val localBookmarks = bookmarks.forBook(server.id, bookId) +
            bookmarks.pending().filter { it.serverId == server.id && it.bookId == bookId && it.deleted }
        val ours = WebDavProgressFile(
            book = WebDavPaths.name(bookId),
            highlights = localHighlights.map { it.toFileMark() },
            bookmarks = localBookmarks.distinctBy { it.id }.map { it.toFileMark() },
        )
        val merged = store.update(server, bookId, ours)
        applyHighlights(server, bookId, merged.highlights, localHighlights.associateBy { it.id })
        applyBookmarks(server, bookId, merged.bookmarks, localBookmarks.associateBy { it.id })
    }

    private suspend fun applyHighlights(
        server: Server,
        bookId: String,
        marks: List<WebDavProgressFile.Highlight>,
        local: Map<String, HighlightEntity>,
    ) {
        marks.forEach { m ->
            val mine = local[m.id]
            when {
                m.deleted -> if (mine != null) highlights.hardDelete(m.id)
                mine == null || m.updatedAt > mine.updatedAt || mine.dirty || mine.remoteId == null -> highlights.upsert(
                    (mine ?: HighlightEntity(
                        id = m.id, serverId = server.id, bookId = bookId, locatorJson = m.locator,
                        progression = m.progression, text = m.text, note = m.note, color = m.color,
                        chapterTitle = m.chapterTitle, createdAt = m.createdAt, updatedAt = m.updatedAt,
                        remoteId = m.id, dirty = false,
                    )).copy(
                        locatorJson = m.locator, progression = m.progression, text = m.text, note = m.note,
                        color = m.color, style = m.style, chapterTitle = m.chapterTitle, updatedAt = m.updatedAt,
                        remoteId = m.id, dirty = false, deleted = false,
                        pendingNote = false, pendingColor = false, pendingStyle = false, pendingUnclassified = false,
                    ),
                )
            }
        }
    }

    private suspend fun applyBookmarks(
        server: Server,
        bookId: String,
        marks: List<WebDavProgressFile.Bookmark>,
        local: Map<String, BookmarkEntity>,
    ) {
        marks.forEach { m ->
            val mine = local[m.id]
            when {
                m.deleted -> if (mine != null) bookmarks.hardDelete(m.id)
                mine == null -> bookmarks.upsert(
                    BookmarkEntity(
                        id = m.id, serverId = server.id, bookId = bookId, locatorJson = m.locator,
                        progression = m.progression, title = m.title, foreignCfi = null,
                        createdAt = m.createdAt, remoteId = m.id, dirty = false,
                    ),
                )
                mine.dirty || mine.remoteId == null -> bookmarks.upsert(mine.copy(remoteId = m.id, dirty = false))
            }
        }
    }
}

internal fun HighlightEntity.toFileMark() = WebDavProgressFile.Highlight(
    id = id, locator = locatorJson, progression = progression, text = text, note = note, color = color,
    style = style, chapterTitle = chapterTitle, createdAt = createdAt, updatedAt = updatedAt, deleted = deleted,
)

internal fun BookmarkEntity.toFileMark() = WebDavProgressFile.Bookmark(
    id = id, locator = locatorJson, progression = progression, title = title, createdAt = createdAt,
    // A bookmark only changes by being deleted, which the device marks without a time: now.
    updatedAt = if (deleted) currentTimeMillis() else createdAt, deleted = deleted,
)

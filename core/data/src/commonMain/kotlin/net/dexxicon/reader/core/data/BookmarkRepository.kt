package net.dexxicon.reader.core.data

import net.dexxicon.reader.core.data.webdav.WebDavAnnotationSync

import io.ktor.client.plugins.ResponseException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.double
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import net.dexxicon.reader.core.common.currentTimeMillis
import net.dexxicon.reader.core.database.dao.BookmarkDao
import net.dexxicon.reader.core.database.entity.BookmarkEntity
import net.dexxicon.reader.core.model.Bookmark
import net.dexxicon.reader.core.model.ContentFormat
import net.dexxicon.reader.core.model.FormatCopy
import net.dexxicon.reader.core.model.Server
import net.dexxicon.reader.core.model.ServerType
import net.dexxicon.reader.core.serverapi.bookmark.BookOrbitBookmarkBody
import net.dexxicon.reader.core.serverapi.bookmark.BookOrbitPageBookmarkBody
import net.dexxicon.reader.core.serverapi.bookmark.BookmarkDto
import net.dexxicon.reader.core.serverapi.bookmark.BookmarkApi
import net.dexxicon.reader.core.serverapi.bookmark.GrimmoryBookmarkBody
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid

/**
 * EPUB bookmarks. The source of truth is the local `bookmarks` table; a best-effort sync
 * mirrors them to the server's bookmark API (both BookOrbit and Grimmory have full CRUD).
 * A bookmark created here has its Readium `Locator` packed into the server's `cfi` field so
 * it round-trips; a bookmark made in a web reader comes back as a real EPUB CFI and is kept
 * in the list but jumps only to its chapter.
 *
 * Phase 2 of the shared-reader-chrome redesign (issue #183) — moved to commonMain following
 * the same fix [net.dexxicon.reader.core.data.ReadingProgressRepository] already received
 * (issue #126): `org.json.JSONObject` (Android/JVM-only) replaced with
 * `kotlinx.serialization.json`, `@Inject`/`@Singleton` dropped (`:app`'s `DataModule` and
 * `:shared`'s `AppContainer` each build this by hand now, same as that repository).
 *
 * issue #785 — on a BookOrbit server with page bookmarks (3.13.0), a PDF bookmark is a page
 * bookmark there instead (see [BookOrbitPageBookmarks]), so BookOrbit's web reader shows it and
 * its own page bookmarks come back here. PDF bookmarks this app saved the old way are moved once.
 */
@OptIn(ExperimentalUuidApi::class)
class BookmarkRepository(
    private val dao: BookmarkDao,
    private val api: BookmarkApi,
    private val serverRepository: ServerRepository,
    private val io: CoroutineDispatcher,
    /** issue #616 — a WebDAV book's bookmarks live in its progress file. */
    private val webDav: WebDavAnnotationSync? = null,
    /**
     * issue #785 — Android only: a PDF locator saved before Readium 3.4.0 may be a page high
     * until its book opens and corrects it (issue #502), so it isn't made a page bookmark before.
     * iOS never had that bug, and its locators carry no stamp to tell.
     */
    private val pdfLocatorsMayBeLegacy: Boolean = false,
) {
    private val pages = BookOrbitPageBookmarks(api)

    fun observe(serverId: String, bookId: String): Flow<List<Bookmark>> =
        dao.observeForBook(serverId, bookId).map { list -> list.map { it.toDomain() } }

    suspend fun add(
        serverId: String,
        bookId: String,
        locatorJson: String,
        progression: Double,
        title: String,
    ): Bookmark = withContext(io) {
        val bookmark = Bookmark(
            id = Uuid.random().toString(),
            serverId = serverId,
            bookId = bookId,
            locatorJson = locatorJson,
            progression = progression,
            title = title.ifBlank { "Bookmark" },
            createdAt = currentTimeMillis(),
            dirty = true,
        )
        dao.upsert(BookmarkEntity.fromDomain(bookmark))
        runCatching { push(serverId) }
        bookmark
    }

    /**
     * issue #502 — puts a corrected place in bookmark [id], on this device only: a correction,
     * not an edit, so nothing is pushed and the bookmark keeps its sync state.
     */
    suspend fun correctLocator(id: String, locatorJson: String, progression: Double, title: String) = withContext(io) {
        val existing = dao.find(id) ?: return@withContext
        dao.upsert(existing.copy(locatorJson = locatorJson, progression = progression, title = title))
    }

    /** The bookmarks of [bookId], deleted ones left out. */
    suspend fun forBook(serverId: String, bookId: String): List<Bookmark> = withContext(io) {
        dao.forBook(serverId, bookId).map { it.toDomain() }
    }

    suspend fun delete(id: String) = withContext(io) {
        val existing = dao.find(id) ?: return@withContext
        if (existing.remoteId == null) {
            dao.hardDelete(id)
        } else {
            dao.markDeleted(id)
            runCatching { push(existing.serverId) }
        }
    }

    /**
     * Push local changes, then pull the server's bookmarks for [bookId] and merge them in.
     *
     * issue #932 — a server keeps the bookmarks of a book's EPUB and PDF in one list: with the
     * [format] being read, only the ones made in that kind of file are taken. Null takes all.
     */
    suspend fun syncFromServer(serverId: String, bookId: String, format: ContentFormat? = null) = withContext(io) {
        val server = serverRepository.get(serverId) ?: return@withContext
        if (webDav?.applies(server) == true) {
            runCatching { webDav.sync(server, bookId) }
            return@withContext
        }
        // issue #291 — an OPDS catalog has no bookmarks API; its bookmarks stay on the device.
        if (!server.type.syncsAnnotations) return@withContext
        push(serverId)

        val remote = runCatching { api.list(server.listUrl(bookId)) }.getOrNull() ?: return@withContext
        val local = dao.forBook(serverId, bookId)
        val knownRemoteIds = local.mapNotNull { it.remoteId }.toSet()

        remote.forEach { dto ->
            val remoteId = dto.id?.toString() ?: return@forEach
            if (remoteId in knownRemoteIds) return@forEach

            // A bookmark we pushed but couldn't record the id for: adopt it by matching CFI.
            val ours = local.firstOrNull { it.remoteId == null && packCfi(it.locatorJson, it.progression) == dto.cfi }
            if (ours != null) {
                dao.upsert(ours.copy(remoteId = remoteId, dirty = false))
                return@forEach
            }

            val (loc, prog) = unpackCfi(dto.cfi)
            if (format != null && isPdfLocator(loc) != (format == ContentFormat.PDF)) return@forEach
            // issue #785 — an old-form PDF bookmark whose page already has a bookmark here (one
            // moved, whose old copy was left behind): removed from the server, not added twice.
            val page = loc?.let(::syncedPage)
            if (page != null && pages.supported(server) &&
                local.any { it.foreignCfi == null && syncedPage(it.locatorJson) == page }
            ) {
                runCatching { api.delete(server.deleteUrl(bookId, remoteId)) }
                return@forEach
            }
            dao.upsert(
                BookmarkEntity(
                    id = Uuid.random().toString(),
                    serverId = serverId,
                    bookId = bookId,
                    locatorJson = loc ?: "{}",
                    progression = prog,
                    title = dto.title?.takeIf { it.isNotBlank() } ?: "Bookmark",
                    // A real EPUB CFI we didn't write → chapter-only, kept for reference.
                    foreignCfi = if (loc == null) dto.cfi else null,
                    createdAt = currentTimeMillis(),
                    remoteId = remoteId,
                    dirty = false,
                ),
            )
        }
        if ((format == null || format == ContentFormat.PDF) && pages.supported(server)) syncPageBookmarks(server, bookId, remote)
    }

    /**
     * issue #785 — BookOrbit's page bookmarks for [bookId]: each one not here yet is added (or
     * matched by page to one here), then this app's old-form PDF bookmarks in [cfiRemote] are moved.
     */
    private suspend fun syncPageBookmarks(server: Server, bookId: String, cfiRemote: List<BookmarkDto>) {
        val remote = runCatching { api.list(server.listUrl(bookId) + "?kind=page") }.getOrNull() ?: return
        val oldForm = cfiRemote.mapNotNull { it.id?.toString() }.toSet()
        val pageIds = remote.mapNotNull { it.id?.toString() }.toSet()
        var local = dao.forBook(server.id, bookId)
        for (dto in remote) {
            val remoteId = dto.id?.toString() ?: continue
            val index = dto.pageIndex ?: continue
            if (local.any { it.remoteId == remoteId }) continue
            val samePage = local.firstOrNull { it.foreignCfi == null && syncedPage(it.locatorJson) == index + 1 }
            when {
                samePage == null -> {
                    val pageCount = pages.pdfFile(server, bookId)?.pageCount
                    dao.upsert(
                        BookmarkEntity(
                            id = Uuid.random().toString(),
                            serverId = server.id,
                            bookId = bookId,
                            locatorJson = pageBookmarkLocator(index, pageCount),
                            progression = pageBookmarkProgression(index, pageCount),
                            title = pageBookmarkTitle(dto.title, index),
                            foreignCfi = null,
                            createdAt = currentTimeMillis(),
                            remoteId = remoteId,
                            dirty = false,
                        ),
                    )
                }
                // This page already has a page bookmark here: the server has two, and only one is shown.
                samePage.remoteId in pageIds -> Unit
                else -> {
                    // Moved earlier (here, or on another device) with its old copy left behind:
                    // the move is finished. Linked to nothing the server still has: linked to this.
                    // A copy left behind again is removed by the next sync's old-form pass above.
                    if (samePage.remoteId in oldForm) runCatching { api.delete(server.deleteUrl(bookId, samePage.remoteId!!)) }
                    dao.upsert(samePage.copy(remoteId = remoteId, dirty = false))
                }
            }
            local = dao.forBook(server.id, bookId)
        }
        // The app's PDF bookmarks still in the old form: made page bookmarks, then the old ones removed.
        local.filter { it.remoteId in oldForm && it.foreignCfi == null && !it.deleted }.forEach { e ->
            runCatching {
                val created = createPage(server, bookId, e) ?: return@forEach
                api.delete(server.deleteUrl(bookId, e.remoteId!!))
                dao.upsert(e.copy(remoteId = created, dirty = false))
            }
        }
    }

    /** issue #785 — [e] as a BookOrbit page bookmark; its id, or null when it can't be one. */
    private suspend fun createPage(server: Server, bookId: String, e: BookmarkEntity): String? {
        val page = syncedPage(e.locatorJson) ?: return null
        if (!pages.supported(server)) return null
        val file = pages.pdfFile(server, bookId) ?: return null
        return api.createBookOrbitPage(
            server.resolve("/api/v1/books/${FormatCopy.wholeId(bookId)}/bookmarks"),
            BookOrbitPageBookmarkBody(page = page - 1, bookFileId = file.id, title = e.title),
        ).id?.toString()
    }

    /** issue #785 — the PDF page of [locatorJson], unless it may be a page high still (see [pdfLocatorsMayBeLegacy]). */
    private fun syncedPage(locatorJson: String): Int? =
        if (pdfLocatorsMayBeLegacy && isLegacyPdfiumLocator(locatorJson)) null else pdfPageOf(locatorJson)

    private suspend fun push(serverId: String) {
        val server = serverRepository.get(serverId) ?: return
        if (webDav?.applies(server) == true) {
            runCatching { webDav!!.syncPending(server) }
            return
        }
        if (!server.type.syncsAnnotations) return // issue #291 — OPDS: nowhere to push to
        dao.pending().filter { it.serverId == serverId }.forEach { e ->
            val remoteId = e.remoteId
            runCatching {
                when {
                    e.deleted && remoteId != null -> {
                        api.delete(server.deleteUrl(e.bookId, remoteId))
                        dao.hardDelete(e.id)
                    }
                    e.deleted -> dao.hardDelete(e.id)
                    remoteId == null -> {
                        val bookIdNum = FormatCopy.wholeId(e.bookId).toLongOrNull() ?: return@forEach
                        // issue #785 — a PDF page bookmark where the server has them.
                        // A refusal (say the book's PDF was replaced by another format) falls back to the old form.
                        val page = if (server.type != ServerType.BOOKORBIT) null else try {
                            createPage(server, e.bookId, e)
                        } catch (ex: ResponseException) {
                            if (ex.response.status.value in 400..499) null else throw ex
                        }
                        if (page != null) {
                            dao.upsert(e.copy(remoteId = page, dirty = false))
                            return@forEach
                        }
                        val cfi = packCfi(e.locatorJson, e.progression)
                        val created = createRemote(server, bookIdNum, cfi, e.title)
                        if (created != null) dao.upsert(e.copy(remoteId = created, dirty = false))
                    }
                    else -> dao.upsert(e.copy(dirty = false))
                }
            }
        }
    }

    /** Creates the bookmark on the server; returns its id, or null to retry later. */
    private suspend fun createRemote(server: Server, bookId: Long, cfi: String, title: String): String? {
        return when (server.type) {
            ServerType.BOOKORBIT ->
                api.createBookOrbit(
                    server.resolve("/api/v1/books/$bookId/bookmarks"),
                    BookOrbitBookmarkBody(cfi = cfi, title = title),
                ).id?.toString()

            else -> try {
                api.createGrimmory(
                    server.resolve("/api/v1/bookmarks"),
                    GrimmoryBookmarkBody(bookId = bookId, cfi = cfi, title = title),
                ).id?.toString()
            } catch (e: ResponseException) {
                // 409 = this cfi is already bookmarked server-side; recover its id.
                if (e.response.status.value != 409) throw e
                runCatching {
                    api.list(server.resolve("/api/v1/bookmarks/book/$bookId"))
                        .firstOrNull { it.cfi == cfi }?.id?.toString()
                }.getOrNull()
            }
        }
    }

    private fun Server.listUrl(bookId: String): String = when (type) {
        ServerType.BOOKORBIT -> resolve("/api/v1/books/${FormatCopy.wholeId(bookId)}/bookmarks")
        else -> resolve("/api/v1/bookmarks/book/${FormatCopy.wholeId(bookId)}")
    }

    private fun Server.deleteUrl(bookId: String, remoteId: String): String = when (type) {
        ServerType.BOOKORBIT -> resolve("/api/v1/books/${FormatCopy.wholeId(bookId)}/bookmarks/$remoteId")
        else -> resolve("/api/v1/bookmarks/$remoteId")
    }

    private fun packCfi(locatorJson: String, progression: Double): String =
        buildJsonObject {
            put("l", Json.parseToJsonElement(locatorJson))
            put("p", progression)
        }.toString()

    private fun unpackCfi(cfi: String?): Pair<String?, Double> {
        if (cfi.isNullOrBlank()) return null to 0.0
        return runCatching {
            val obj = Json.parseToJsonElement(cfi).jsonObject
            val locator = obj["l"]?.jsonObject?.toString()
            val progression = obj["p"]?.jsonPrimitive?.double ?: 0.0
            locator to progression
        }.getOrDefault(null to 0.0)
    }
}

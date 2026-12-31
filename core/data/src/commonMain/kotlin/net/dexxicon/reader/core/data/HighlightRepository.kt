package net.dexxicon.reader.core.data

import net.dexxicon.reader.core.data.webdav.WebDavAnnotationSync

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.double
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import net.dexxicon.reader.core.common.currentTimeMillis
import net.dexxicon.reader.core.common.Logger
import net.dexxicon.reader.core.database.dao.HighlightBookCount
import net.dexxicon.reader.core.database.dao.HighlightDao
import net.dexxicon.reader.core.database.entity.HighlightEntity
import net.dexxicon.reader.core.model.FormatCopy
import net.dexxicon.reader.core.model.Highlight
import net.dexxicon.reader.core.model.HighlightColor
import net.dexxicon.reader.core.model.HighlightStyle
import net.dexxicon.reader.core.model.ServerType
import net.dexxicon.reader.core.model.Server
import net.dexxicon.reader.core.serverapi.annotation.AnnotationApi
import net.dexxicon.reader.core.serverapi.annotation.CreateAnnotationDto
import net.dexxicon.reader.core.serverapi.annotation.UpdateAnnotationDto
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid

/**
 * Highlights & notes. The source of truth is the local `highlights` table; a best-effort
 * sync mirrors them to the server's annotation API. BookOrbit can update and delete imported
 * annotations; local creations stay pending until an exact EPUB CFI can be captured.
 * The Readium `Locator` for a highlight we created on Grimmory is packed into
 * the server's `cfi` field so it round-trips; foreign annotations (real EPUB CFIs from a
 * web reader) are kept for the list but can't be placed precisely.
 *
 * Phase 2 of the shared-reader-chrome redesign (issue #183) — moved to commonMain following
 * the same fix [net.dexxicon.reader.core.data.ReadingProgressRepository] already received
 * (issue #126); see [net.dexxicon.reader.core.data.BookmarkRepository]'s doc comment, which
 * got the identical treatment in the same pass.
 */
@OptIn(ExperimentalUuidApi::class)
class HighlightRepository(
    private val dao: HighlightDao,
    private val api: AnnotationApi,
    private val serverRepository: ServerRepository,
    private val io: CoroutineDispatcher,
    /** issue #616 — a WebDAV book's highlights live in its progress file. */
    private val webDav: WebDavAnnotationSync? = null,
) {
    private val mutationMutex = Mutex()
    private val bookOrbitSyncMutex = Mutex()
    private val grimmorySyncMutex = Mutex()
    private val bookOrbitPush = BookOrbitAnnotationPush(dao, api, mutationMutex)

    /** The colours offered for this server's highlights ([HighlightColor.palette]). */
    suspend fun colorChoices(serverId: String): List<HighlightColor> =
        HighlightColor.palette(serverRepository.get(serverId)?.type)

    fun observe(serverId: String, bookId: String): Flow<List<Highlight>> =
        dao.observeForBook(serverId, bookId).map { list -> list.map { it.toDomain() } }

    /** issue #796 — a book's highlights as they are now. */
    suspend fun forBook(serverId: String, bookId: String): List<Highlight> = withContext(io) {
        dao.forBook(serverId, bookId).map { it.toDomain() }
    }

    /** issue #796 — every book with highlights, with how many and how many have notes. */
    suspend fun highlightedBooks(): List<HighlightBookCount> = withContext(io) { dao.bookCounts() }

    /** issue #506 — highlights in every book made in [from, to) (epoch millis). */
    suspend fun createdBetween(from: Long, to: Long): List<Highlight> = withContext(io) {
        dao.createdBetween(from, to).map { it.toDomain() }
    }

    suspend fun add(
        serverId: String,
        bookId: String,
        locatorJson: String,
        progression: Double,
        text: String,
        color: HighlightColor,
        chapterTitle: String?,
        cfi: String? = null,
        sourceUrl: String? = null,
        note: String? = null,
    ): Highlight = withContext(io) {
        val now = currentTimeMillis()
        val server = serverRepository.get(serverId)
        val fileId = server?.takeIf { it.type == ServerType.BOOKORBIT }?.let { bookOrbitFileId(it, sourceUrl) }
        val highlight = Highlight(
            id = Uuid.random().toString(),
            serverId = serverId,
            bookId = bookId,
            locatorJson = locatorJson,
            progression = progression,
            text = text,
            color = color,
            note = note,
            chapterTitle = chapterTitle,
            createdAt = now,
            updatedAt = now,
            dirty = true,
            cfi = cfi,
            bookOrbitUploadUnavailable = server?.type == ServerType.BOOKORBIT && (cfi == null || fileId == null),
        )
        mutationMutex.withLock {
            dao.upsert(HighlightEntity.fromDomain(highlight).copy(bookOrbitFileId = fileId))
        }
        changed(serverId, bookId, HighlightChange.Kind.ADDED)
        push(serverId)
        highlight
    }

    suspend fun updateNote(id: String, note: String?) = withContext(io) {
        val serverId = mutationMutex.withLock {
            val existing = dao.find(id) ?: return@withContext
            dao.upsert(existing.copy(note = note, dirty = true, pendingNote = true, updatedAt = currentTimeMillis()))
            changed(existing.serverId, existing.bookId, HighlightChange.Kind.EDITED)
            existing.serverId
        }
        push(serverId)
    }

    suspend fun updateColor(id: String, color: HighlightColor) = withContext(io) {
        val serverId = mutationMutex.withLock {
            val existing = dao.find(id) ?: return@withContext
            dao.upsert(existing.copy(color = color.name, dirty = true, pendingColor = true, updatedAt = currentTimeMillis()))
            changed(existing.serverId, existing.bookId, HighlightChange.Kind.EDITED)
            existing.serverId
        }
        push(serverId)
    }

    suspend fun updateStyle(id: String, style: HighlightStyle) = withContext(io) {
        val serverId = mutationMutex.withLock {
            val existing = dao.find(id) ?: return@withContext
            dao.upsert(existing.copy(style = style.serverValue, dirty = true, pendingStyle = true, updatedAt = currentTimeMillis()))
            changed(existing.serverId, existing.bookId, HighlightChange.Kind.EDITED)
            existing.serverId
        }
        push(serverId)
    }

    suspend fun delete(id: String, localOnly: Boolean = false) = withContext(io) {
        val initial = mutationMutex.withLock { dao.find(id) } ?: return@withContext
        changed(initial.serverId, initial.bookId, HighlightChange.Kind.DELETED)
        val server = serverRepository.get(initial.serverId)
        if (server?.type == ServerType.BOOKORBIT) {
            bookOrbitSyncMutex.withLock {
                val needsPush = if (localOnly) {
                    mutationMutex.withLock { dao.hardDelete(id) }
                    false
                } else {
                    markOrDelete(id)
                }
                if (needsPush) bookOrbitPush.push(server)
            }
        } else {
            if (markOrDelete(id)) push(initial.serverId)
        }
    }

    private suspend fun markOrDelete(id: String): Boolean = mutationMutex.withLock {
        val existing = dao.find(id) ?: return@withLock false
        if (existing.remoteId == null) {
            dao.hardDelete(id)
            false
        } else {
            dao.markDeleted(id, currentTimeMillis())
            true
        }
    }

    suspend fun retryBookOrbitCreate(id: String) = withContext(io) {
        val initial = mutationMutex.withLock { dao.find(id) } ?: return@withContext
        val server = serverRepository.get(initial.serverId) ?: return@withContext
        if (server.type != ServerType.BOOKORBIT) return@withContext
        bookOrbitSyncMutex.withLock {
            mutationMutex.withLock {
                val current = dao.find(id)
                if (current != null && current.remoteId == null && current.bookOrbitCreatePending && !current.deleted) {
                    dao.upsert(current.copy(bookOrbitCreatePending = false))
                }
            }
            bookOrbitPush.push(server)
        }
    }

    /** Pull server annotations for a book and merge them in. */
    suspend fun syncFromServer(serverId: String, bookId: String) = withContext(io) {
        val server = serverRepository.get(serverId) ?: return@withContext
        if (webDav?.applies(server) == true) {
            pullLogged(server) { webDav.sync(server, bookId) }
            return@withContext
        }
        // issue #291 — an OPDS catalog has no annotations API; its highlights stay on the device.
        if (!server.type.syncsAnnotations) return@withContext
        if (server.type == ServerType.BOOKORBIT) {
            bookOrbitSyncMutex.withLock {
                bookOrbitPush.push(server)
                pullLogged(server) { syncBookOrbitAnnotations(dao, api, mutationMutex, server, bookId) }
            }
        } else {
            // issue #453 — a pull removes highlights the server no longer has, so it mustn't
            // overlap a push: one uploaded after the list was read would look deleted.
            grimmorySyncMutex.withLock {
                pushGrimmory(server)
                pullLogged(server) { syncGrimmoryAnnotations(dao, api, mutationMutex, server, bookId) }
            }
        }
    }

    private suspend fun pullLogged(server: Server, pull: suspend () -> Unit) {
        runCatching { pull() }.onFailure { error ->
            if (error is CancellationException) throw error
            Logger.w("HighlightRepository", "Annotation pull failed for ${server.type}: ${error::class.simpleName}")
        }
    }

    private suspend fun push(serverId: String) {
        val server = serverRepository.get(serverId) ?: return
        if (webDav?.applies(server) == true) {
            pullLogged(server) { webDav.syncPending(server) }
            return
        }
        if (server.type == ServerType.BOOKORBIT) {
            bookOrbitSyncMutex.withLock { bookOrbitPush.push(server) }
            return
        }
        if (!server.type.syncsAnnotations) return // issue #291 — OPDS: nowhere to push to
        grimmorySyncMutex.withLock { pushGrimmory(server) }
    }

    private suspend fun pushGrimmory(server: Server) {
        val serverId = server.id
        val bookIdNum = { s: String -> FormatCopy.wholeId(s).toLongOrNull() }
        dao.pending().filter { it.serverId == serverId }.forEach { e ->
            runCatching {
                when {
                    e.deleted && e.remoteId != null -> {
                        api.delete(server.resolve("/api/v1/annotations/${e.remoteId}"))
                        dao.hardDelete(e.id)
                    }
                    e.remoteId == null -> {
                        val bookId = bookIdNum(e.bookId) ?: return@forEach
                        val created = api.create(
                            server.resolve("/api/v1/annotations"),
                            CreateAnnotationDto(
                                bookId = bookId,
                                cfi = packCfi(e.locatorJson, e.progression),
                                text = e.text,
                                color = HighlightColor.valueOf(e.color).serverHex,
                                style = e.style,
                                note = e.note,
                                chapterTitle = e.chapterTitle,
                            ),
                        )
                        dao.upsert(e.copy(remoteId = created.id?.toString(), dirty = false))
                    }
                    else -> {
                        api.update(
                            server.resolve("/api/v1/annotations/${e.remoteId}"),
                            UpdateAnnotationDto(
                                color = HighlightColor.valueOf(e.color).serverHex,
                                style = e.style,
                                note = e.note,
                            ),
                        )
                        dao.upsert(e.copy(dirty = false))
                    }
                }
            }
        }
    }

    private fun changed(serverId: String, bookId: String, kind: HighlightChange.Kind) {
        changeEvents.tryEmit(HighlightChange(serverId, bookId, kind))
    }

    companion object {
        private val changeEvents = MutableSharedFlow<HighlightChange>(extraBufferCapacity = 64)

        /**
         * issue #796 — highlights made, changed or deleted here (not ones a server sync brings
         * in), from every instance: Android's readers get their own from Hilt, so this is
         * shared, for Readwise to hear them all.
         */
        val changes: SharedFlow<HighlightChange> = changeEvents.asSharedFlow()
    }

    private fun packCfi(locatorJson: String, progression: Double): String =
        buildJsonObject {
            put("l", Json.parseToJsonElement(locatorJson))
            put("p", progression)
        }.toString()
}

/** issue #796 — a highlight made, changed or deleted in the app. */
data class HighlightChange(val serverId: String, val bookId: String, val kind: Kind) {
    enum class Kind { ADDED, EDITED, DELETED }
}

/**
 * Pull a book's Grimmory annotations and merge them in. The server sends the whole list in one
 * response, so (issue #453) a synced highlight missing from it was deleted on the server and is
 * removed here too, unless it holds a local edit that hasn't been pushed. Highlights never
 * uploaded (no remote ID) are left alone, and a failed pull throws before anything changes.
 */
@OptIn(ExperimentalUuidApi::class)
internal suspend fun syncGrimmoryAnnotations(
    dao: HighlightDao,
    api: AnnotationApi,
    mutationMutex: Mutex,
    server: Server,
    bookId: String,
) {
    val dtos = api.listForBook(server.resolve("/api/v1/annotations/book/${FormatCopy.wholeId(bookId)}"))
    // An entry without an ID can't be matched to anything, so such a list can't vouch for
    // what's missing from it: merge what it has, but remove nothing.
    val complete = dtos.all { it.id != null }
    val remote = dtos.mapNotNull { dto ->
        val (loc, prog) = unpackCfi(dto.cfi)
        RemoteHighlight(
            remoteId = dto.id?.toString() ?: return@mapNotNull null,
            text = dto.text.orEmpty(),
            note = dto.note,
            color = HighlightColor.fromHex(dto.color),
            style = HighlightStyle.fromServer(dto.style),
            chapter = dto.chapterTitle,
            locatorJson = loc,
            progression = prog,
            // A CFI written by Grimmory's own web reader rather than this app's packed locator.
            cfi = dto.cfi?.takeIf { loc == null && it.isNotBlank() },
            createdAt = parseServerTime(dto.createdAt),
        )
    }

    mutationMutex.withLock {
        val local = dao.forBookIncludingDeleted(server.id, bookId)
        if (complete) {
            val remoteIds = remote.map { it.remoteId }.toSet()
            local.filter { it.remoteId != null && it.remoteId !in remoteIds && (!it.dirty || it.deleted) }
                .forEach { dao.hardDelete(it.id) }
        }
        val byRemoteId = local.filter { it.remoteId != null }.associateBy { it.remoteId }
        remote.forEach { r ->
            val existing = byRemoteId[r.remoteId]
            if (existing == null) {
                val now = currentTimeMillis()
                dao.upsert(
                    HighlightEntity(
                        id = Uuid.random().toString(),
                        serverId = server.id,
                        bookId = bookId,
                        locatorJson = r.locatorJson ?: "{}",
                        progression = r.progression,
                        text = r.text,
                        note = r.note,
                        color = r.color.name,
                        style = r.style.serverValue,
                        chapterTitle = r.chapter,
                        createdAt = r.createdAt ?: now,
                        updatedAt = now,
                        remoteId = r.remoteId,
                        dirty = false,
                        cfi = r.cfi,
                        pageNumber = null,
                    ),
                )
            } else if (!existing.dirty && !existing.deleted) {
                val backfilled = existing.copy(
                    color = r.color.name,
                    style = r.style.serverValue,
                    note = r.note,
                    createdAt = r.createdAt ?: existing.createdAt,
                    cfi = existing.cfi ?: r.cfi,
                    chapterTitle = existing.chapterTitle ?: r.chapter,
                )
                if (backfilled != existing) dao.upsert(backfilled)
            }
        }
    }
}

private fun unpackCfi(cfi: String?): Pair<String?, Double> {
    if (cfi.isNullOrBlank()) return null to 0.0
    return runCatching {
        val obj = Json.parseToJsonElement(cfi).jsonObject
        val locator = obj["l"]?.jsonObject?.toString()
        val progression = obj["p"]?.jsonPrimitive?.double ?: 0.0
        locator to progression
    }.getOrDefault(null to 0.0)
}

private data class RemoteHighlight(
    val remoteId: String,
    val text: String,
    val note: String?,
    val color: HighlightColor,
    val style: HighlightStyle,
    val chapter: String?,
    val locatorJson: String?,
    val progression: Double,
    val cfi: String?,
    val createdAt: Long?,
)

internal fun bookOrbitFileId(server: Server, sourceUrl: String?): Long? {
    val prefix = server.resolve("/api/v1/books/files/")
    val path = sourceUrl?.substringBefore('?')?.substringBefore('#') ?: return null
    if (!path.startsWith(prefix)) return null
    return path.removePrefix(prefix).removeSuffix("/serve")
        .takeIf { path.endsWith("/serve") && it.isNotEmpty() && it.all(Char::isDigit) }
        ?.toLongOrNull()?.takeIf { it > 0 }
}

@OptIn(ExperimentalUuidApi::class)
internal suspend fun syncBookOrbitAnnotations(
    dao: HighlightDao,
    api: AnnotationApi,
    mutationMutex: Mutex,
    server: Server,
    bookId: String,
) {
    // The unpaginated endpoint reads one complete snapshot; offset pages can shift during sync.
    val remote = api.listBookOrbit(server.resolve("/api/v1/books/${FormatCopy.wholeId(bookId)}/annotations"))
    val ids = remote.map {
        val id = requireNotNull(it.id) { "BookOrbit annotation is missing its ID" }
        require(id > 0) { "BookOrbit annotation has an invalid ID" }
        id.toString()
    }
    require(ids.size == ids.toSet().size) { "BookOrbit annotation snapshot contains duplicate IDs" }

    mutationMutex.withLock {
        val local = dao.forBookIncludingDeleted(server.id, bookId)
        val byRemoteId = local.filter { it.remoteId != null }.associateBy { it.remoteId }
        val remoteIds = ids.toSet()
        local.filter { it.remoteId != null && it.remoteId !in remoteIds && (!it.dirty || it.deleted) }
            .forEach { dao.hardDelete(it.id) }
        remote.forEachIndexed { index, dto ->
            val existing = byRemoteId[ids[index]]
            if (existing == null) {
                val now = currentTimeMillis()
                dao.upsert(
                    HighlightEntity(
                        id = Uuid.random().toString(),
                        serverId = server.id,
                        bookId = bookId,
                        locatorJson = "{}",
                        progression = 0.0,
                        text = dto.text.orEmpty(),
                        note = dto.note,
                        color = HighlightColor.fromHex(dto.color).name,
                        style = HighlightStyle.fromServer(dto.style).serverValue,
                        chapterTitle = dto.chapterTitle,
                        createdAt = parseServerTime(dto.highlightedAt ?: dto.createdAt) ?: now,
                        updatedAt = now,
                        remoteId = ids[index],
                        dirty = false,
                        cfi = dto.cfi?.takeIf { it.isNotBlank() },
                        pageNumber = dto.pageno,
                    ),
                )
            } else if (!existing.deleted) {
                val unclassified = existing.pendingUnclassified ||
                    (existing.dirty && !existing.pendingNote && !existing.pendingColor && !existing.pendingStyle)
                val merged = existing.copy(
                    color = if (existing.pendingColor || unclassified) existing.color else HighlightColor.fromHex(dto.color).name,
                    style = if (existing.pendingStyle || unclassified) existing.style else HighlightStyle.fromServer(dto.style).serverValue,
                    note = if (existing.pendingNote || unclassified) existing.note else dto.note,
                    createdAt = parseServerTime(dto.highlightedAt ?: dto.createdAt) ?: existing.createdAt,
                    cfi = existing.cfi ?: dto.cfi?.takeIf { it.isNotBlank() },
                    pageNumber = existing.pageNumber ?: dto.pageno,
                    chapterTitle = existing.chapterTitle ?: dto.chapterTitle,
                )
                if (merged != existing) dao.upsert(merged)
            }
        }
    }
}

/**
 * issue #266 — a server timestamp as epoch millis. BookOrbit sends ISO-8601 instants
 * (`2026-09-20T14:03:11.000Z`); Grimmory sends a zoneless `LocalDateTime`
 * (`2026-09-20T14:03:11`), read as UTC. Null for anything unparseable.
 */
@OptIn(kotlin.time.ExperimentalTime::class)
internal fun parseServerTime(value: String?): Long? {
    val raw = value?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    val hasZone = raw.endsWith("Z", ignoreCase = true) || Regex("[+-]\\d{2}:?\\d{2}$").containsMatchIn(raw.substringAfter('T', ""))
    return runCatching { kotlin.time.Instant.parse(if (hasZone) raw else raw + "Z").toEpochMilliseconds() }.getOrNull()
}

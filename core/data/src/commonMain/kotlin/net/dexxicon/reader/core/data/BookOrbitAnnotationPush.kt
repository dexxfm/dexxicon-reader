package net.dexxicon.reader.core.data

import io.ktor.client.plugins.ResponseException
import io.ktor.serialization.ContentConvertException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.io.IOException
import kotlinx.serialization.SerializationException
import net.dexxicon.reader.core.common.Logger
import net.dexxicon.reader.core.database.dao.HighlightDao
import net.dexxicon.reader.core.model.FormatCopy
import net.dexxicon.reader.core.model.HighlightColor
import net.dexxicon.reader.core.model.Server
import net.dexxicon.reader.core.serverapi.annotation.AnnotationApi
import net.dexxicon.reader.core.serverapi.annotation.CreateBookOrbitAnnotationDto

internal class BookOrbitAnnotationPush(
    private val dao: HighlightDao,
    private val api: AnnotationApi,
    private val mutationMutex: Mutex,
    private val warn: (String) -> Unit = { Logger.w("HighlightRepository", it) },
) {
    private val pushMutex = Mutex()

    suspend fun push(server: Server) = pushMutex.withLock {
        val pending = mutationMutex.withLock { dao.pending().filter { it.serverId == server.id } }
        for (snapshot in pending) {
            val remoteId = snapshot.remoteId
            if (remoteId == null) {
                if (!snapshot.deleted && snapshot.cfi != null && snapshot.bookOrbitFileId != null && !snapshot.bookOrbitCreatePending) {
                    create(server, snapshot.id)
                }
                continue
            }
            val url = server.resolve("/api/v1/books/${FormatCopy.wholeId(snapshot.bookId)}/annotations/$remoteId")
            // An edit from before BookOrbit uploads (only notes and colours existed then) isn't
            // known field by field, so both go up once. The pull already keeps both locally.
            val legacy = snapshot.pendingUnclassified
            val sendNote = snapshot.pendingNote || legacy
            val sendColor = snapshot.pendingColor || legacy
            try {
                if (snapshot.deleted) {
                    api.deleteBookOrbit(url)
                    mutationMutex.withLock {
                        val current = dao.find(snapshot.id)
                        if (current?.deleted == true && current.remoteId == remoteId) dao.hardDelete(snapshot.id)
                    }
                } else if (sendNote || sendColor || snapshot.pendingStyle) {
                    api.updateBookOrbit(
                        url = url,
                        updateNote = sendNote,
                        note = snapshot.note,
                        color = if (sendColor) HighlightColor.valueOf(snapshot.color).serverHex else null,
                        style = if (snapshot.pendingStyle) snapshot.style else null,
                    )
                    mutationMutex.withLock {
                        val current = dao.find(snapshot.id)
                        if (current != null && !current.deleted && current.remoteId == remoteId) {
                            val pendingNote = current.pendingNote && !(sendNote && current.note == snapshot.note)
                            val pendingColor = current.pendingColor && !(sendColor && current.color == snapshot.color)
                            val pendingStyle = current.pendingStyle && !(snapshot.pendingStyle && current.style == snapshot.style)
                            val pendingUnclassified = current.pendingUnclassified &&
                                !(legacy && current.note == snapshot.note && current.color == snapshot.color)
                            dao.upsert(
                                current.copy(
                                    pendingNote = pendingNote,
                                    pendingColor = pendingColor,
                                    pendingStyle = pendingStyle,
                                    pendingUnclassified = pendingUnclassified,
                                    dirty = pendingNote || pendingColor || pendingStyle || pendingUnclassified,
                                ),
                            )
                        }
                    }
                }
            } catch (error: ResponseException) {
                warn("BookOrbit annotation push failed: HTTP ${error.response.status.value}")
            } catch (error: IOException) {
                warn("BookOrbit annotation push failed: ${error::class.simpleName}")
            }
        }
    }

    private suspend fun create(server: Server, id: String) {
        val initial = mutationMutex.withLock { dao.find(id) } ?: return
        val url = server.resolve("/api/v1/books/${FormatCopy.wholeId(initial.bookId)}/annotations")
        try {
            // An offline failure here cannot have created an annotation.
            api.listBookOrbit(url)
            val sent = mutationMutex.withLock {
                val current = dao.find(id) ?: return
                if (current.deleted || current.remoteId != null || current.bookOrbitCreatePending) return
                if (current.cfi == null || current.bookOrbitFileId == null) return
                current.copy(bookOrbitCreatePending = true).also { dao.upsert(it) }
            }
            val created = api.createBookOrbit(
                url,
                CreateBookOrbitAnnotationDto(
                    cfi = requireNotNull(sent.cfi),
                    bookFileId = requireNotNull(sent.bookOrbitFileId),
                    text = sent.text,
                    color = HighlightColor.valueOf(sent.color).serverHex,
                    style = sent.style,
                    note = sent.note,
                    chapterTitle = sent.chapterTitle,
                ),
            )
            val remoteId = created.id?.takeIf { it > 0 }?.toString()
            if (remoteId == null) {
                warn("BookOrbit annotation create returned no valid ID; user confirmation is required")
                return
            }
            mutationMutex.withLock {
                val current = dao.find(id) ?: return
                if (current.remoteId == null && current.bookOrbitCreatePending) {
                    val pendingNote = current.note != sent.note
                    val pendingColor = current.color != sent.color
                    val pendingStyle = current.style != sent.style
                    dao.upsert(
                        current.copy(
                            remoteId = remoteId,
                            bookOrbitCreatePending = false,
                            pendingNote = pendingNote,
                            pendingColor = pendingColor,
                            pendingStyle = pendingStyle,
                            dirty = current.deleted || pendingNote || pendingColor || pendingStyle || current.pendingUnclassified,
                        ),
                    )
                }
            }
        } catch (error: ResponseException) {
            warn("BookOrbit annotation create failed: HTTP ${error.response.status.value}")
        } catch (error: IOException) {
            warn("BookOrbit annotation create failed: ${error::class.simpleName}")
        } catch (error: SerializationException) {
            warn("BookOrbit annotation create response could not be read")
        } catch (error: ContentConvertException) {
            (error.cause as? CancellationException)?.let { throw it }
            warn("BookOrbit annotation create response could not be read")
        }
    }
}

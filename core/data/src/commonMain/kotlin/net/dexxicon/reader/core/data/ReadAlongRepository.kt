package net.dexxicon.reader.core.data

import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import net.dexxicon.reader.core.common.Logger
import net.dexxicon.reader.core.model.FormatCopy
import net.dexxicon.reader.core.model.NarrationClip
import net.dexxicon.reader.core.model.NarrationPlaylist
import net.dexxicon.reader.core.model.NarrationPosition
import net.dexxicon.reader.core.model.NarrationSection
import net.dexxicon.reader.core.model.Server
import net.dexxicon.reader.core.model.ServerType
import net.dexxicon.reader.core.serverapi.browse.BookOrbitMediaOverlayPlaylist
import net.dexxicon.reader.core.serverapi.browse.BookOrbitMediaOverlayResource
import net.dexxicon.reader.core.serverapi.browse.BookOrbitNarrationPosition
import net.dexxicon.reader.core.serverapi.browse.BookOrbitProgressWrite
import net.dexxicon.reader.core.serverapi.browse.BookOrbitProgressWrites
import net.dexxicon.reader.core.serverapi.browse.BookOrbitReadAlongApi

/**
 * issue #495 — BookOrbit's narration for a read-along EPUB: the sentence playlist, where each
 * audio file streams from, and the narration position BookOrbit keeps beside the text one.
 */
class ReadAlongRepository(
    private val api: BookOrbitReadAlongApi,
    private val serverRepository: ServerRepository,
    private val io: CoroutineDispatcher,
) {
    /** The playlist for [fileId] of book [bookId]; null when the server has none to give. */
    suspend fun playlist(serverId: String, bookId: String, fileId: Long): NarrationPlaylist? =
        ask(serverId, bookId, fileId) { url -> api.mediaOverlay(url).toPlaylist().takeUnless { it.isEmpty } }

    /** What the audio of [fileId]'s narration weighs, without keeping its playlist; null when the server doesn't say. */
    suspend fun audioBytes(serverId: String, bookId: String, fileId: Long): Long? =
        ask(serverId, bookId, fileId) { url -> api.mediaOverlayResources(url).audioBytes() }

    private suspend fun <T : Any> ask(serverId: String, bookId: String, fileId: Long, read: suspend (url: String) -> T?): T? =
        withContext(io) {
            val server = bookOrbit(serverId) ?: return@withContext null
            try {
                read(server.resolve("/api/v1/epub/${FormatCopy.wholeId(bookId)}/media-overlay?fileId=$fileId"))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                // issue #890 — running out of memory too (an Error, not an Exception): the book is
                // read without its narration then.
                Logger.w(TAG, "Couldn't load the narration: ${e.message}")
                null
            }
        }

    /** Where audio file [href] (a path from the EPUB's root) streams from. */
    suspend fun audioUrl(serverId: String, bookId: String, fileId: Long, href: String): String? {
        val server = bookOrbit(serverId) ?: return null
        return bookOrbitAudioUrl(server, bookId, fileId, href)
    }

    /** Saves where narration is, beside (not over) the text position. Best effort. */
    suspend fun saveNarration(serverId: String, fileId: Long, position: NarrationPosition, clip: NarrationClip) {
        withContext(io) {
            val server = bookOrbit(serverId) ?: return@withContext
            try {
                api.saveProgress(
                    server.resolve("/api/v1/reading-progress"),
                    BookOrbitProgressWrites(
                        listOf(
                            BookOrbitProgressWrite(
                                fileId = fileId,
                                kind = "narration",
                                percentage = (position.fraction * 100.0).coerceIn(0.0, 100.0),
                                narration = BookOrbitNarrationPosition(
                                    seconds = position.seconds,
                                    fragment = clip.fragment,
                                    sectionIndex = clip.sectionIndex,
                                ),
                            ),
                        ),
                    ),
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Logger.w(TAG, "Couldn't save the narration position: ${e.message}")
            }
        }
    }

    private suspend fun bookOrbit(serverId: String): Server? =
        serverRepository.get(serverId)?.takeIf { it.type == ServerType.BOOKORBIT }

    private companion object {
        const val TAG = "ReadAlong"
    }
}

internal fun BookOrbitMediaOverlayPlaylist.toPlaylist(): NarrationPlaylist = NarrationPlaylist(
    clips = items,
    sections = sections.map { NarrationSection(it.index, it.href, it.label) },
    durationSeconds = durationSeconds,
    audioBytes = resources.audioBytes(),
)

private fun List<BookOrbitMediaOverlayResource>.audioBytes(): Long? =
    filter { it.mediaType?.startsWith("audio/") == true }
        .mapNotNull { it.size }
        .takeIf { it.isNotEmpty() }
        ?.sum()

/** BookOrbit's route for one audio file of a read-along EPUB; each path segment is escaped. */
internal fun bookOrbitAudioUrl(server: Server, bookId: String, fileId: Long, href: String): String {
    val path = NarrationPlaylist.normalizeHref(href).split('/').joinToString("/") { encodePathSegment(it) }
    return server.resolve("/api/v1/epub/${FormatCopy.wholeId(bookId)}/media-overlay/file/$path?fileId=$fileId")
}

private fun encodePathSegment(segment: String): String = buildString {
    for (byte in segment.encodeToByteArray()) {
        val c = byte.toInt() and 0xFF
        val ch = c.toChar()
        if (ch.isLetterOrDigit() && c < 0x80 || ch in "-._~") append(ch) else {
            append('%')
            append("0123456789ABCDEF"[c shr 4])
            append("0123456789ABCDEF"[c and 0xF])
        }
    }
}

/**
 * issue #495 — the file a BookOrbit URL is about, written as its `serve` URL. "Book only"
 * downloads a read-along EPUB from `files/{id}/audioless-epub/download`; positions and
 * highlights still belong to file `{id}`, which the rest of the app knows by its `serve` URL.
 */
fun canonicalBookFileUrl(url: String?): String? {
    if (url == null) return null
    val marker = "/audioless-epub/download"
    val path = url.substringBefore('?')
    if (!path.endsWith(marker) || "/books/files/" !in path) return url
    return path.removeSuffix(marker) + "/serve"
}

/**
 * issue #495 — "Read along" on a book's screen: the reader that opens next for this book starts
 * the narration. Taken once, like [PendingReaderJump].
 */
object PendingReadAlong {
    private val pending = MutableStateFlow<Set<String>>(emptySet())

    fun set(serverId: String, bookId: String) {
        pending.update { it + key(serverId, bookId) }
    }

    /** Whether "Read along" is waiting for this book's reader, leaving it for the reader to take. */
    fun isSet(serverId: String, bookId: String): Boolean = key(serverId, bookId) in pending.value

    fun take(serverId: String, bookId: String): Boolean {
        var taken = false
        pending.update { current ->
            taken = key(serverId, bookId) in current
            current - key(serverId, bookId)
        }
        return taken
    }

    private fun key(serverId: String, bookId: String) = "$serverId::$bookId"
}

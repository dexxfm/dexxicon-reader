package net.dexxicon.reader.core.data.sync.sessions

import io.ktor.client.plugins.ResponseException
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import net.dexxicon.reader.core.common.Logger
import net.dexxicon.reader.core.data.pairing.AudiobookHalf
import net.dexxicon.reader.core.database.entity.ReadingSessionEntity
import net.dexxicon.reader.core.model.ContentFormat
import net.dexxicon.reader.core.model.Server
import net.dexxicon.reader.core.model.ServerType
import net.dexxicon.reader.core.serverapi.browse.BookOrbitBook
import net.dexxicon.reader.core.serverapi.browse.BookOrbitFile
import net.dexxicon.reader.core.serverapi.sessions.ReadingSessionReportApi

/**
 * issue #534 — [SessionPoster] against the servers' own APIs. An answer from the server decides
 * the outcome by its status ([sendOutcomeOf]); no answer at all is [SendOutcome.UNREACHABLE].
 */
class ServerSessionPoster(
    private val api: ReadingSessionReportApi,
    private val fileIds: BookOrbitFileIds,
    private val source: SessionSource,
) : SessionPoster {
    override suspend fun post(server: Server, row: ReadingSessionEntity): SendOutcome = try {
        when (server.type) {
            ServerType.BOOKORBIT -> {
                val fileId = fileIds.resolve(server, row)
                if (fileId == null) {
                    SendOutcome.REJECTED
                } else {
                    val url = server.resolve(ReadingSessionReportApi.bookOrbitPath(fileId))
                    sendOutcomeOf(api.bookOrbitSaveSession(url, bookOrbitReport(row, source)).code())
                }
            }
            ServerType.GRIMMORY -> {
                val report = grimmoryReport(row)
                if (report == null) {
                    SendOutcome.REJECTED
                } else {
                    val url = server.resolve(ReadingSessionReportApi.GRIMMORY_PATH)
                    sendOutcomeOf(api.grimmoryRecordSession(url, report).code())
                }
            }
            else -> SendOutcome.REJECTED
        }.also { Logger.i(TAG, "${server.type} session ${row.id} (${row.durationSeconds}s, closed=${row.closed}) -> $it") }
    } catch (e: CancellationException) {
        throw e
    } catch (e: ResponseException) {
        sendOutcomeOf(e.response.status.value)
    } catch (e: Exception) {
        Logger.w(TAG, "${server.type} session ${row.id} not sent: ${e.message}")
        SendOutcome.UNREACHABLE
    }

    private companion object {
        const val TAG = "ReadingSessions"
    }
}

/**
 * issue #534 — the BookOrbit file a session was read from. BookOrbit keeps sessions per file, and
 * its book file URLs carry the id (`/api/v1/books/files/{id}/…`). In order: the file the reader
 * opened, the file the book's progress row or download came from ([knownUrls], reading only),
 * else the book's own files, asked once per book — its audio file for a listening session.
 */
class BookOrbitFileIds(
    private val knownUrls: suspend (serverId: String, bookId: String) -> List<String?>,
    private val book: suspend (server: Server, bookId: String) -> BookOrbitBook,
) {
    private val lock = Mutex()
    private val cache = mutableMapOf<String, Long>()

    suspend fun resolve(server: Server, row: ReadingSessionEntity): Long? {
        bookOrbitFileId(row.fileUrl)?.let { return it }
        val listening = row.kind == SessionKind.LISTEN.name
        if (!listening) {
            knownUrls(row.serverId, row.bookId).firstNotNullOfOrNull(::bookOrbitFileId)?.let { return it }
        }
        val key = "${server.id}::${row.bookId}::${if (listening) "audio" else row.format}"
        lock.withLock { cache[key] }?.let { return it }
        val format = if (listening) ContentFormat.AUDIOBOOK else runCatching { ContentFormat.valueOf(row.format) }.getOrNull()
        // issue #755 — a merged book's audiobook half is the book, on the server.
        return book(server, AudiobookHalf.serverBookId(row.bookId)).sessionFileId(format)
            ?.also { id -> lock.withLock { cache[key] = id } }
    }
}

/** The file id in a BookOrbit book file URL, or null. */
fun bookOrbitFileId(url: String?): Long? {
    if (url == null) return null
    return BOOK_FILE_URL.find(url)?.groupValues?.get(1)?.toLongOrNull()
}

private val BOOK_FILE_URL = Regex("""/books/files/(\d+)(?:[/?#]|$)""")

private val AUDIO_FORMATS = setOf("m4b", "mp3", "m4a", "opus", "ogg", "flac", "aac")

/** The file of [this] book a session in [format] was read from: the primary file when it's of
 *  that format, else the first that is, else the primary file. */
fun BookOrbitBook.sessionFileId(format: ContentFormat?): Long? {
    val names: Set<String> = when (format) {
        ContentFormat.AUDIOBOOK -> AUDIO_FORMATS
        ContentFormat.EPUB -> setOf("epub", "kepub")
        ContentFormat.PDF -> setOf("pdf")
        ContentFormat.COMIC -> setOf("cbz", "cbr")
        else -> emptySet()
    }
    fun matches(file: BookOrbitFile) = file.format?.lowercase() in names
    val primary = primaryFile
    return (primary?.takeIf(::matches) ?: files.firstOrNull(::matches) ?: primary)?.id
}

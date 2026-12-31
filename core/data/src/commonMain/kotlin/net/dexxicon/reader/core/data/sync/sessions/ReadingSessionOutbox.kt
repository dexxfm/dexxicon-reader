package net.dexxicon.reader.core.data.sync.sessions

import net.dexxicon.reader.core.data.pairing.keepsPlaceOnDevice
import kotlin.math.roundToLong
import kotlin.time.ExperimentalTime
import kotlin.time.Instant
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import net.dexxicon.reader.core.common.Logger
import net.dexxicon.reader.core.database.dao.ReadingSessionDao
import net.dexxicon.reader.core.database.entity.ReadingSessionEntity
import net.dexxicon.reader.core.model.ContentFormat
import net.dexxicon.reader.core.model.FormatCopy
import net.dexxicon.reader.core.model.Server
import net.dexxicon.reader.core.model.ServerType
import net.dexxicon.reader.core.serverapi.sessions.BookOrbitSessionReport
import net.dexxicon.reader.core.serverapi.sessions.GrimmorySessionReport

/**
 * issue #534 — the servers that take reading sessions, and how. Everything else records nothing
 * (see [sessionTargetOf]); Audiobookshelf's listening sessions would be the next one to add.
 */
enum class SessionTarget {
    /** Takes checkpoints of an open session, and the same session again: it keeps the longest. */
    BOOKORBIT,

    /** Adds a session for every request: only a closed one is sent, and only once. */
    GRIMMORY,
}

fun sessionTargetOf(type: ServerType): SessionTarget? = when (type) {
    ServerType.BOOKORBIT -> SessionTarget.BOOKORBIT
    ServerType.GRIMMORY -> SessionTarget.GRIMMORY
    else -> null
}

/** How a send went, and so what becomes of the session. */
enum class SendOutcome {
    /** The server has it. */
    SENT,

    /** No answer (refused, timed out, offline): kept, and the server isn't asked again this time. */
    UNREACHABLE,

    /** The sign-in has run out: kept until the user signs in again. */
    SIGNED_OUT,

    /** The server failed (5xx): kept, up to [MAX_SEND_ATTEMPTS] tries. */
    FAILED,

    /** The server won't take it (4xx): dropped. */
    REJECTED,
}

/** Server errors a session survives before it's dropped. */
const val MAX_SEND_ATTEMPTS = 8

fun sendOutcomeOf(status: Int): SendOutcome = when (status) {
    in 200..299 -> SendOutcome.SENT
    401 -> SendOutcome.SIGNED_OUT
    408, 429 -> SendOutcome.FAILED
    in 400..499 -> SendOutcome.REJECTED
    else -> SendOutcome.FAILED
}

/** Sends one stored session to [server]. */
fun interface SessionPoster {
    suspend fun post(server: Server, row: ReadingSessionEntity): SendOutcome
}

/** Only one flush runs at a time in the app, however many outboxes there are. */
private val flushLock = Mutex()

/** This run of the app, the same for every outbox in it. */
@OptIn(ExperimentalUuidApi::class)
val sessionProcessToken: String = Uuid.random().toString()

/**
 * issue #534 — sessions waiting for their server, kept in the database so they survive being
 * offline, a crash or the app being killed.
 *
 * [flush] goes through them in order: BookOrbit gets a checkpoint of an open session whenever it
 * has grown, and the finished one; Grimmory only finished ones, each exactly once — a session is
 * deleted as soon as the server has taken it, and resent only when the request never got an
 * answer. A server that's turned off (issue #507) keeps its sessions until it's back; a removed
 * one loses them. Nothing is sent while [sendingEnabled] says no; the sessions wait.
 */
class ReadingSessionOutbox(
    private val dao: ReadingSessionDao,
    private val servers: suspend (serverId: String) -> Server?,
    private val poster: SessionPoster,
    private val sendingEnabled: suspend () -> Boolean,
    private val clock: () -> Long,
    /** This app process — see [ReadingSessionEntity.processToken]. */
    private val processToken: String = sessionProcessToken,
    private val log: (String) -> Unit = { Logger.w(TAG, it) },
) {
    /** Stores [session], or its newer state, keeping what has been sent of it. */
    suspend fun save(session: RecordedSession) {
        val existing = dao.find(session.id)
        dao.upsert(
            session.toEntity(processToken, clock()).copy(
                sentSeconds = existing?.sentSeconds ?: 0,
                attempts = existing?.attempts ?: 0,
            ),
        )
    }

    /** Sessions an earlier run of the app left open end where they were last saved. */
    suspend fun closeLeftOpen() = dao.closeLeftOpen(processToken)

    /** Forgets every session not sent yet: "Send reading time" was turned off. */
    suspend fun discardAll() = flushLock.withLock { dao.deleteAll() }

    suspend fun flush(): Unit = flushLock.withLock {
        if (!sendingEnabled()) return@withLock
        val skipped = mutableSetOf<String>()
        for (row in dao.all()) {
            if (row.serverId in skipped) continue
            val server = servers(row.serverId)
            if (server == null) {
                dao.delete(row.id)
                continue
            }
            if (!server.enabled) continue
            // issue #617 — a narration, or an audiobook half: its place stays on this device
            // (issue #755 — a BookOrbit audiobook half is sent, as its book).
            if (keepsPlaceOnDevice(row.bookId, server.type)) {
                if (row.closed) dao.delete(row.id)
                continue
            }
            val target = sessionTargetOf(server.type)
            if (target == null) {
                dao.delete(row.id)
                continue
            }
            when (target) {
                SessionTarget.BOOKORBIT -> if (row.durationSeconds <= row.sentSeconds) {
                    if (row.closed) dao.delete(row.id)
                    continue
                }
                SessionTarget.GRIMMORY -> if (!row.closed) continue
            }
            when (poster.post(server, row)) {
                SendOutcome.SENT ->
                    if (row.closed) dao.delete(row.id) else dao.markSent(row.id, row.durationSeconds)
                SendOutcome.UNREACHABLE, SendOutcome.SIGNED_OUT -> skipped += row.serverId
                SendOutcome.FAILED ->
                    if (row.attempts + 1 >= MAX_SEND_ATTEMPTS) {
                        log("Dropping session ${row.id} after ${row.attempts + 1} failed sends")
                        dao.delete(row.id)
                    } else {
                        dao.countAttempt(row.id)
                    }
                SendOutcome.REJECTED -> {
                    log("${server.type} refused session ${row.id}; dropping it")
                    dao.delete(row.id)
                }
            }
        }
    }

    private companion object {
        const val TAG = "ReadingSessions"
    }
}

/** [this] as an outbox row; percentages become 0–100. */
fun RecordedSession.toEntity(processToken: String, now: Long): ReadingSessionEntity = ReadingSessionEntity(
    id = id,
    serverId = book.serverId,
    bookId = book.bookId,
    format = book.format.name,
    kind = kind.name,
    fileUrl = book.fileUrl,
    startedAt = startedAt,
    endedAt = endedAt,
    durationSeconds = durationSeconds,
    startPercent = start?.fraction?.let(::percentOf),
    endPercent = end?.fraction?.let(::percentOf),
    startLocation = start?.location,
    endLocation = end?.location,
    closed = closed,
    processToken = processToken.takeUnless { closed },
    sentSeconds = 0,
    attempts = 0,
    updatedAt = now,
)

/** 0.0–1.0 as a percentage with two decimals. */
internal fun percentOf(fraction: Double): Double = (fraction.coerceIn(0.0, 1.0) * 10_000).roundToLong() / 100.0

private fun ReadingSessionEntity.progressDelta(): Double? {
    val from = startPercent ?: return null
    val to = endPercent ?: return null
    return ((to - from) * 100).roundToLong() / 100.0
}

@OptIn(ExperimentalTime::class)
internal fun isoTime(epochMillis: Long): String = Instant.fromEpochMilliseconds(epochMillis).toString()

/** The client a session came from, as BookOrbit names it. */
enum class SessionSource(val wire: String) { ANDROID("android"), IOS("ios") }

/** [row] for BookOrbit's `POST /books/files/{fileId}/sessions`. */
fun bookOrbitReport(row: ReadingSessionEntity, source: SessionSource): BookOrbitSessionReport = BookOrbitSessionReport(
    sessionId = row.id,
    startedAt = isoTime(row.startedAt),
    endedAt = isoTime(row.endedAt),
    durationSeconds = row.durationSeconds,
    progressDelta = row.progressDelta(),
    endProgress = row.endPercent,
    sessionType = if (row.kind == SessionKind.LISTEN.name) "listen" else "read",
    source = source.wire,
)

/** [row] for Grimmory's `POST /reading-sessions`; null when its book id isn't Grimmory's. */
fun grimmoryReport(row: ReadingSessionEntity): GrimmorySessionReport? {
    val bookId = FormatCopy.wholeId(row.bookId).toLongOrNull() ?: return null
    return GrimmorySessionReport(
        bookId = bookId,
        bookType = grimmoryBookType(row.format, row.kind),
        startTime = isoTime(row.startedAt),
        endTime = isoTime(row.endedAt),
        durationSeconds = row.durationSeconds,
        durationFormatted = formatSessionDuration(row.durationSeconds),
        startProgress = row.startPercent,
        endProgress = row.endPercent,
        progressDelta = row.progressDelta(),
        startLocation = row.startLocation,
        endLocation = row.endLocation,
    )
}

/** Grimmory's `BookFileType` for a stored [format] name. */
fun grimmoryBookType(format: String, kind: String = SessionKind.READ.name): String {
    if (kind == SessionKind.LISTEN.name) return "AUDIOBOOK"
    return when (runCatching { ContentFormat.valueOf(format) }.getOrNull()) {
        ContentFormat.PDF -> "PDF"
        ContentFormat.COMIC -> "CBX"
        ContentFormat.AUDIOBOOK -> "AUDIOBOOK"
        ContentFormat.FB2 -> "FB2"
        ContentFormat.MOBI -> "MOBI"
        ContentFormat.AZW3 -> "AZW3"
        else -> "EPUB"
    }
}

/** "1h 2m 3s", "4m 5s", "6s" — the way Grimmory's web reader writes it. */
fun formatSessionDuration(seconds: Int): String {
    val h = seconds / 3600
    val m = (seconds % 3600) / 60
    val s = seconds % 60
    return when {
        h > 0 -> "${h}h ${m}m ${s}s"
        m > 0 -> "${m}m ${s}s"
        else -> "${s}s"
    }
}

/** An audiobook position as `H:MM:SS`, for Grimmory's start and end locations. */
fun listeningLocation(positionMs: Long): String {
    val total = (positionMs / 1000L).coerceAtLeast(0L)
    val h = total / 3600
    val m = (total % 3600) / 60
    val s = total % 60
    return "$h:${m.toString().padStart(2, '0')}:${s.toString().padStart(2, '0')}"
}

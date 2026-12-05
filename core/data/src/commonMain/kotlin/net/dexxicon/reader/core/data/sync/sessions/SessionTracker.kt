package net.dexxicon.reader.core.data.sync.sessions

import net.dexxicon.reader.core.model.ContentFormat

/** issue #534 — reading a book on screen, or listening to one. */
enum class SessionKind { READ, LISTEN }

/** The book a session is about. [fileUrl] is the server file being read, when known (BookOrbit
 *  records sessions against a file, not a book). */
data class SessionBook(
    val serverId: String,
    val bookId: String,
    val format: ContentFormat,
    val fileUrl: String? = null,
) {
    fun isSameBook(other: SessionBook?): Boolean =
        other != null && other.serverId == serverId && other.bookId == bookId
}

/** Where in the book: [fraction] 0.0–1.0, and a [location] a server can show (an EPUB position,
 *  a page, a time). Either may be unknown. */
data class SessionPoint(val fraction: Double? = null, val location: String? = null)

/** A session as it stands: closed when it has ended, else a checkpoint of one still going. */
data class RecordedSession(
    val id: String,
    val book: SessionBook,
    val kind: SessionKind,
    val startedAt: Long,
    val endedAt: Long,
    /** Time actually spent reading or listening, without pauses or idle time. */
    val activeMs: Long,
    val start: SessionPoint?,
    val end: SessionPoint?,
    val closed: Boolean,
) {
    val durationSeconds: Int get() = (activeMs / 1000L).toInt()
}

/** A session ends after this long without reading (no page turned), or this long paused or
 *  in the background. */
const val SESSION_IDLE_MS: Long = 5 * 60_000L

/** Shorter sessions aren't kept: a book opened to check something isn't a sitting. */
const val MIN_SESSION_MS: Long = 30_000L

/**
 * issue #534 — one kind of session ([SessionKind]) for one book at a time, as a plain state
 * machine: every call takes the time, and returns the sessions it ended (only those of at least
 * [minMs]). Nothing here knows about servers, storage or clocks.
 *
 * - **Counting**: time counts while the book is shown ([SessionKind.READ]) or playing
 *   ([SessionKind.LISTEN]), between [start]/[resume] and [pause]/[close].
 * - **Idle**: reading with no [activity] (page turns) for [idleMs] ends the session at the last
 *   one; listening doesn't idle while it plays.
 * - **Paused**: a pause (the app in the background, or playback paused) that lasts [idleMs] ends
 *   the session where it paused; a shorter one carries on with the same session.
 * - **Another book** ends the session first; [close] ends it at once.
 */
class SessionTracker(
    val kind: SessionKind,
    private val newId: () -> String,
    private val idleMs: Long = SESSION_IDLE_MS,
    private val minMs: Long = MIN_SESSION_MS,
) {
    private class Open(val id: String, var book: SessionBook, val startedAt: Long, val start: SessionPoint?) {
        var end: SessionPoint? = start
        var activeMs = 0L
        /** When counting last (re)started; null while paused. */
        var countingSince: Long? = null
        var lastActivityAt = 0L
        var pausedAt: Long? = null
    }

    var book: SessionBook? = null
        private set
    private var point: SessionPoint? = null
    private var open: Open? = null
    private var running = false
    private val idlesWhileRunning = kind == SessionKind.READ

    val hasOpenSession: Boolean get() = open != null

    /** A session is open and its time is counting. */
    val isCounting: Boolean get() = open?.countingSince != null

    /** [book] is now shown (reading) or playing (listening), at [point]. */
    fun start(book: SessionBook, point: SessionPoint?, now: Long): List<RecordedSession> {
        val ended = mutableListOf<RecordedSession>()
        val current = this.book
        if (current != null && !book.isSameBook(current)) ended += close(now)
        this.book = if (book.isSameBook(current)) book.copy(fileUrl = book.fileUrl ?: current?.fileUrl) else book
        open?.let { it.book = this.book!! }
        if (point != null) this.point = point
        ended += resume(now)
        return ended
    }

    /** The reader moved on (a page turn) or the player moved, to [point]. */
    fun activity(point: SessionPoint?, now: Long): List<RecordedSession> {
        if (book == null) return emptyList()
        val ended = tick(now)
        val before = this.point
        if (point != null) this.point = point
        val o = open
        if (o == null) {
            if (running) begin(now, before ?: point)
        } else {
            if (point != null) o.end = point
            if (o.countingSince != null) o.lastActivityAt = now
        }
        return ended
    }

    /** Time stops counting: the app went to the background, or playback paused. */
    fun pause(now: Long): List<RecordedSession> {
        val ended = tick(now)
        running = false
        val o = open ?: return ended
        val since = o.countingSince ?: return ended
        o.activeMs += countedUntil(o, now) - since
        o.countingSince = null
        o.pausedAt = now
        return ended
    }

    /** Time counts again — a session paused for less than [idleMs] goes on. */
    fun resume(now: Long): List<RecordedSession> {
        val ended = tick(now)
        running = true
        if (book == null) return ended
        val o = open
        if (o == null) {
            begin(now, point)
        } else if (o.countingSince == null) {
            o.countingSince = now
            o.lastActivityAt = now
            o.pausedAt = null
        }
        return ended
    }

    /** The book was closed (or playback stopped): its session ends now. */
    fun close(now: Long): List<RecordedSession> {
        val ended = tick(now).toMutableList()
        open?.let { o -> finish(o, now)?.let { ended += it } }
        open = null
        book = null
        point = null
        running = false
        return ended
    }

    /** Ends a session that has idled or stayed paused for [idleMs]; call now and then. */
    fun tick(now: Long): List<RecordedSession> {
        val o = open ?: return emptyList()
        val pausedAt = o.pausedAt
        val idleSince = when {
            o.countingSince == null && pausedAt != null -> pausedAt
            idlesWhileRunning && o.countingSince != null -> o.lastActivityAt
            else -> return emptyList()
        }
        if (now - idleSince < idleMs) return emptyList()
        return listOfNotNull(finish(o, idleSince))
    }

    /** The open session as it stands, to save in case the app is killed; null when there's none
     *  or it's still too short to keep. Reading counts up to the last page turn, so the session
     *  it becomes is never shorter. */
    fun checkpoint(now: Long): RecordedSession? {
        val o = open ?: return null
        val since = o.countingSince
        val until = when {
            since == null -> o.pausedAt ?: now
            idlesWhileRunning -> o.lastActivityAt
            else -> now
        }
        val active = o.activeMs + (since?.let { until - it } ?: 0L)
        return o.recorded(until, active, closed = false).takeIf { active >= minMs }
    }

    /** Drops the open session and the book without recording anything. */
    fun reset() {
        open = null
        book = null
        point = null
        running = false
    }

    private fun begin(now: Long, start: SessionPoint?) {
        val book = book ?: return
        open = Open(newId(), book, now, start).apply {
            end = point ?: start
            countingSince = now
            lastActivityAt = now
        }
    }

    /** Reading counts up to the last page turn while idle; listening up to [now]. */
    private fun countedUntil(o: Open, now: Long): Long =
        if (idlesWhileRunning && now - o.lastActivityAt >= idleMs) o.lastActivityAt else now

    private fun finish(o: Open, at: Long): RecordedSession? {
        open = null
        val since = o.countingSince
        val endedAt = if (since != null) {
            o.activeMs += (at - since).coerceAtLeast(0L)
            at
        } else {
            o.pausedAt ?: at
        }
        o.countingSince = null
        return o.recorded(endedAt, o.activeMs, closed = true).takeIf { it.activeMs >= minMs }
    }

    private fun Open.recorded(endedAt: Long, activeMs: Long, closed: Boolean) = RecordedSession(
        id = id,
        book = book,
        kind = kind,
        startedAt = startedAt,
        endedAt = endedAt.coerceAtLeast(startedAt),
        activeMs = activeMs,
        start = start,
        end = end,
        closed = closed,
    )
}

/** How far through a [pageCount]-page book page [page] (1-based) is: the last page is the end. */
fun pageFraction(page: Int, pageCount: Int): Double? =
    if (pageCount <= 0) null else (page.toDouble() / pageCount).coerceIn(0.0, 1.0)

package net.dexxicon.reader.core.data.sync.sessions

import kotlin.coroutines.cancellation.CancellationException
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import net.dexxicon.reader.core.common.Logger
import net.dexxicon.reader.core.common.currentTimeMillis
import net.dexxicon.reader.core.model.ServerType

/**
 * issue #534 — records reading and listening sessions and reports them to BookOrbit and
 * Grimmory, so reading time, streaks and sessions show in Stats, on each book and on the server.
 *
 * The readers and the player only say what happens — a book opened, a page turned, the app in
 * the background, playback playing or paused — through the plain, non-`suspend` calls below,
 * from any thread. Those become events handled one at a time, in order, by two
 * [SessionTracker]s (reading and listening, which can overlap); the sessions they end go to the
 * [ReadingSessionOutbox], which sends them when the server can be reached. An open session is
 * checkpointed there too, now and then and whenever it pauses, so being killed loses little.
 *
 * Only servers [sessionTargetOf] names record anything. "Send reading time" ([enabled]) off
 * records nothing, sends nothing, and discards the sessions still waiting to be sent.
 */
@OptIn(ExperimentalUuidApi::class)
class ReadingSessions(
    private val outbox: ReadingSessionOutbox,
    private val serverType: suspend (serverId: String) -> ServerType?,
    enabled: Flow<Boolean>,
    private val scope: CoroutineScope,
    private val clock: () -> Long = ::currentTimeMillis,
    newId: () -> String = { Uuid.random().toString() },
    private val tickMs: Long = TICK_MS,
    /** issue #822 — a book on Peek records no sessions. */
    private val peeking: suspend (serverId: String, bookId: String) -> Boolean = { _, _ -> false },
) {
    private val reading = SessionTracker(SessionKind.READ, newId)
    private val listening = SessionTracker(SessionKind.LISTEN, newId)
    private val events = Channel<Event>(Channel.UNLIMITED)
    private val enabledState = enabled.stateIn(scope, SharingStarted.Eagerly, null)
    private val supported = mutableMapOf<String, Boolean>()
    private val lastCheckpointAt = mutableMapOf<SessionKind, Long>()

    /** issue #822 — the book open on Peek, so its session can start if it's put back on Track. */
    private var peekedBook: SessionBook? = null

    private sealed interface Event {
        val at: Long
    }

    private class Opened(override val at: Long, val book: SessionBook, val point: SessionPoint?) : Event
    private class PageTurned(override val at: Long, val serverId: String, val bookId: String, val point: SessionPoint?) : Event
    private class Closed(override val at: Long, val serverId: String?, val bookId: String?) : Event
    private class Background(override val at: Long) : Event
    private class Foreground(override val at: Long) : Event
    private class Playback(override val at: Long, val book: SessionBook, val playing: Boolean, val point: SessionPoint?) : Event
    private class PlaybackStopped(override val at: Long) : Event
    private class Tick(override val at: Long) : Event
    private class TurnedOff(override val at: Long) : Event

    init {
        scope.launch {
            runCatching { outbox.closeLeftOpen() }.onFailure { Logger.w(TAG, "Closing left-open sessions failed: ${it.message}") }
            flush()
            for (event in events) {
                try {
                    handle(event)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Logger.w(TAG, "Session event failed: ${e.message}")
                }
            }
        }
        scope.launch {
            while (true) {
                delay(tickMs)
                events.trySend(Tick(clock()))
            }
        }
        scope.launch {
            enabledState.filterNotNull().distinctUntilChanged().collect { on ->
                if (!on) events.trySend(TurnedOff(clock()))
            }
        }
    }

    // ---- reading ----

    /** [book] is open in a reader and showing, at [point]. */
    fun bookOpened(book: SessionBook, point: SessionPoint? = null) {
        events.trySend(Opened(clock(), book, point))
    }

    /** The reader moved — a page turned — to [point]. */
    fun pageTurned(serverId: String, bookId: String, point: SessionPoint?) {
        events.trySend(PageTurned(clock(), serverId, bookId, point))
    }

    /** The reader closed: that book's (or with nulls, any book's) reading session ends. */
    fun bookClosed(serverId: String? = null, bookId: String? = null) {
        events.trySend(Closed(clock(), serverId, bookId))
    }

    /** The reader is out of sight (the app went to the background): reading time stops. Open
     *  sessions are saved, and BookOrbit is sent how far they've got. */
    fun background() {
        events.trySend(Background(clock()))
    }

    /** The reader is in sight again. */
    fun foreground() {
        events.trySend(Foreground(clock()))
    }

    // ---- listening ----

    /** The player has [book] loaded at [point], [playing] or paused. Called as often as it likes. */
    fun playback(book: SessionBook, playing: Boolean, point: SessionPoint?) {
        events.trySend(Playback(clock(), book, playing, point))
    }

    /** The player stopped and let the book go. */
    fun playbackStopped() {
        events.trySend(PlaybackStopped(clock()))
    }

    /** Sends whatever is waiting, if it can. */
    fun flush() {
        scope.launch { runCatching { outbox.flush() }.onFailure { Logger.w(TAG, "Sending sessions failed: ${it.message}") } }
    }

    private suspend fun isOn(): Boolean = enabledState.value ?: enabledState.filterNotNull().first()

    private suspend fun handle(event: Event) {
        if (event is TurnedOff) {
            reading.reset()
            listening.reset()
            outbox.discardAll()
            return
        }
        if (!isOn()) {
            reading.reset()
            listening.reset()
            return
        }
        val now = event.at
        val ended = mutableListOf<RecordedSession>()
        val checkpoints = mutableListOf<SessionKind>()
        var send = false
        when (event) {
            is Opened -> {
                peekedBook = null
                ended += if (peeking(event.book.serverId, event.book.bookId)) {
                    // issue #822 — read on Peek: no session (another book's ends as usual).
                    peekedBook = event.book
                    reading.close(now)
                } else if (records(event.book.serverId)) {
                    reading.start(event.book, event.point, now)
                } else {
                    reading.close(now)
                }
            }
            is PageTurned -> {
                val isOpen = reading.book?.let { it.serverId == event.serverId && it.bookId == event.bookId } == true
                val peeked = peekedBook?.takeIf { it.serverId == event.serverId && it.bookId == event.bookId }
                when {
                    peeking(event.serverId, event.bookId) -> if (isOpen) ended += reading.close(now)
                    isOpen -> ended += reading.activity(event.point, now)
                    // issue #822 — put back on Track in the reader: its session starts here.
                    peeked != null -> {
                        peekedBook = null
                        if (records(peeked.serverId)) ended += reading.start(peeked, event.point, now)
                    }
                }
            }
            is Closed -> {
                if (event.serverId == null || peekedBook?.let { it.serverId == event.serverId && it.bookId == event.bookId } == true) {
                    peekedBook = null
                }
                val open = reading.book
                if (open != null && (event.serverId == null || (open.serverId == event.serverId && open.bookId == event.bookId))) {
                    ended += reading.close(now)
                }
            }
            is Background -> {
                ended += reading.pause(now)
                ended += listening.tick(now)
                checkpoints += SessionKind.READ
                checkpoints += SessionKind.LISTEN
                send = true
            }
            is Foreground -> {
                ended += reading.resume(now)
                send = true
            }
            is Playback -> {
                val same = event.book.isSameBook(listening.book)
                // issue #822 — an audiobook on Peek records no listening.
                val peek = peeking(event.book.serverId, event.book.bookId)
                if (!same || peek) ended += listening.close(now)
                if (!peek && records(event.book.serverId)) {
                    if (event.playing) {
                        ended += listening.start(event.book, event.point, now)
                        ended += listening.activity(event.point, now)
                    } else if (same) {
                        val wasCounting = listening.isCounting
                        ended += listening.activity(event.point, now)
                        ended += listening.pause(now)
                        if (wasCounting) checkpoints += SessionKind.LISTEN
                    }
                }
            }
            is PlaybackStopped -> ended += listening.close(now)
            is Tick -> {
                ended += reading.tick(now)
                ended += listening.tick(now)
                for (kind in SessionKind.entries) {
                    if (now - (lastCheckpointAt[kind] ?: 0L) >= CHECKPOINT_EVERY_MS) checkpoints += kind
                }
            }
            is TurnedOff -> Unit
        }
        for (kind in checkpoints) {
            val tracker = if (kind == SessionKind.READ) reading else listening
            tracker.checkpoint(now)?.let {
                outbox.save(it)
                lastCheckpointAt[kind] = now
            }
        }
        ended.forEach { outbox.save(it) }
        if (ended.isNotEmpty() || send) flush()
    }

    private suspend fun records(serverId: String): Boolean {
        supported[serverId]?.let { return it }
        val type = serverType(serverId) ?: return false
        return (sessionTargetOf(type) != null).also { supported[serverId] = it }
    }

    private companion object {
        const val TAG = "ReadingSessions"
        const val TICK_MS = 30_000L
        const val CHECKPOINT_EVERY_MS = 60_000L
    }
}

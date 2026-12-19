package net.dexxicon.reader.core.media

import android.os.Handler
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.FlagSet
import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import java.util.concurrent.CopyOnWriteArraySet
import javax.inject.Inject
import javax.inject.Singleton
import net.dexxicon.reader.core.model.PlaybackSpan
import net.dexxicon.reader.core.model.PlayerSlider
import net.dexxicon.reader.core.model.chapterSpanAt

/**
 * issue #821 — the book's player as the media session shows it. With Settings › Audiobooks ›
 * "Player slider" set to Chapter, the notification, the lock screen and Android Auto show the
 * chapter playing: its place and its length, and a seek from them stays inside it. They all
 * read the session's player, so the change is made here, once.
 *
 * This app's own player screen works in the whole book whatever the setting (it draws the
 * chapter itself), so its seeks pass through as they are ([fromApp]), and it reads the whole
 * book's place from [book] through [BookOnSession]. The skip buttons move through the book as
 * before, into the next or last chapter if that's where they land.
 */
@OptIn(UnstableApi::class)
internal class ChapterScopedPlayer(
    /** The player of the whole book: the phone's, or the Cast one. */
    val book: Player,
    /** Whether the request being carried out comes from this app's own player screen. */
    private val fromApp: () -> Boolean,
) : ForwardingPlayer(book) {

    /** What the session's progress covers. */
    var slider: PlayerSlider = PlayerSlider.BOOK
        set(value) {
            if (field == value) return
            field = value
            announce()
        }

    private val listeners = CopyOnWriteArraySet<Player.Listener>()

    /** The chapter last told to the session's listeners, to tell them when another starts. */
    private var announced: PlaybackSpan? = null

    private var chaptersOf: MediaItem? = null
    private var chapterStarts: List<Long> = emptyList()

    private val handler = Handler(book.applicationLooper)

    private val tick = object : Runnable {
        override fun run() {
            check()
            if (book.isPlaying) handler.postDelayed(this, TICK_MS)
        }
    }

    private val watcher = object : Player.Listener {
        override fun onEvents(player: Player, events: Player.Events) {
            check()
            handler.removeCallbacks(tick)
            if (book.isPlaying) handler.postDelayed(tick, TICK_MS)
        }
    }

    init {
        book.addListener(watcher)
    }

    /** Stops watching the book; for when the service ends. */
    fun detach() {
        handler.removeCallbacks(tick)
        book.removeListener(watcher)
    }

    /** The chapter the session shows, or null when it shows the whole book. */
    fun span(): PlaybackSpan? {
        if (slider != PlayerSlider.CHAPTER) return null
        val duration = book.duration.takeIf { it != C.TIME_UNSET } ?: 0L
        return chapterSpanAt(starts(), duration, book.currentPosition.coerceAtLeast(0L))
    }

    /** The current book's chapter starts, read again only when its item changes. */
    private fun starts(): List<Long> {
        val item = book.currentMediaItem
        if (item !== chaptersOf) {
            chaptersOf = item
            chapterStarts = item?.mediaMetadata?.extras.getChapters().map { it.startMs }
        }
        return chapterStarts
    }

    // ---- what the session reads ----

    override fun getCurrentPosition(): Long = inSpan(book.currentPosition)
    override fun getContentPosition(): Long = inSpan(book.contentPosition)
    override fun getBufferedPosition(): Long = inSpan(book.bufferedPosition)
    override fun getContentBufferedPosition(): Long = inSpan(book.contentBufferedPosition)
    override fun getDuration(): Long = span()?.durationMs ?: book.duration
    override fun getContentDuration(): Long = span()?.durationMs ?: book.contentDuration

    private fun inSpan(bookMs: Long): Long = span()?.positionOf(bookMs) ?: bookMs

    // ---- seeking ----

    override fun seekTo(positionMs: Long) = book.seekTo(toBook(positionMs))

    override fun seekTo(mediaItemIndex: Int, positionMs: Long) = book.seekTo(mediaItemIndex, toBook(positionMs))

    /** A place the notification or the car asked for, in the book. */
    private fun toBook(positionMs: Long): Long {
        if (positionMs == C.TIME_UNSET || fromApp()) return positionMs
        return span()?.bookPositionOf(positionMs) ?: positionMs
    }

    // ---- telling the session ----

    override fun addListener(listener: Player.Listener) {
        listeners.add(listener)
        super.addListener(listener)
    }

    override fun removeListener(listener: Player.Listener) {
        listeners.remove(listener)
        super.removeListener(listener)
    }

    /** Another chapter started, or the setting changed: the session reads the place and length again. */
    private fun check() {
        if (span() != announced) announce()
    }

    private fun announce() {
        announced = span()
        if (listeners.isEmpty()) return
        val timeline = currentTimeline
        val place = Player.PositionInfo(
            /* windowUid = */ null,
            currentMediaItemIndex,
            currentMediaItem,
            /* periodUid = */ null,
            currentPeriodIndex,
            currentPosition,
            contentPosition,
            C.INDEX_UNSET,
            C.INDEX_UNSET,
        )
        val events = Player.Events(
            FlagSet.Builder().addAll(Player.EVENT_TIMELINE_CHANGED, Player.EVENT_POSITION_DISCONTINUITY).build(),
        )
        listeners.forEach {
            it.onTimelineChanged(timeline, Player.TIMELINE_CHANGE_REASON_SOURCE_UPDATE)
            it.onPositionDiscontinuity(place, place, Player.DISCONTINUITY_REASON_INTERNAL)
            it.onEvents(this, events)
        }
    }

    private companion object {
        /** How often a playing book is checked for a new chapter. */
        const val TICK_MS = 1_000L
    }
}

/** The whole book's player under [this], if it's the session's chapter-aware one. */
internal fun Player.wholeBook(): Player = (this as? ChapterScopedPlayer)?.book ?: this

/**
 * issue #821 — the book's player on the playback service's session, for this app's own player
 * screen. While the session shows a chapter, the screen's place and length in the whole book
 * come from here; the session's own figures are the chapter's.
 */
@Singleton
class BookOnSession @Inject constructor() {
    internal var player: ChapterScopedPlayer? = null

    /** The whole book's player while the session shows a chapter; null otherwise. */
    internal fun whileScoped(): Player? = player?.takeIf { it.span() != null }?.book
}

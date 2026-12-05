package net.dexxicon.reader.core.media

import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import net.dexxicon.reader.core.model.AUDIOBOOK_END_TOLERANCE_MS

/**
 * Persists the listening position straight from the playback service, so it is saved (and
 * pushed to the server) no matter who is driving playback — the in-app player, the media
 * notification, or Android Auto with no app UI in the picture at all.
 *
 * The book is identified by the current [androidx.media3.common.MediaItem]'s `mediaId`,
 * which is always `"serverId::bookId"`.
 */
internal class ServicePositionWriter(
    private val player: Player,
    private val sink: PlaybackProgressSink,
    private val scope: CoroutineScope,
) {
    private var ticker: Job? = null
    private val played = PlayedBook()

    private val listener = object : Player.Listener {
        override fun onIsPlayingChanged(isPlaying: Boolean) {
            if (isPlaying) {
                notePlaying()
                startTicking()
            } else {
                stopTickingAndSave()
            }
            reportPlayback(isPlaying)
        }

        override fun onMediaItemTransition(item: MediaItem?, reason: Int) {
            played.onCurrentItem(item?.mediaId)
            if (player.isPlaying) notePlaying()
            save()
            reportPlayback(player.isPlaying)
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            if (playbackState == Player.STATE_ENDED) save()
        }

        /** issue #398 — a seek while paused moves the position with nothing above to save it. */
        override fun onPositionDiscontinuity(
            oldPosition: Player.PositionInfo,
            newPosition: Player.PositionInfo,
            reason: Int,
        ) {
            if (reason != Player.DISCONTINUITY_REASON_SEEK) return
            // From the end back to the start is a finished book starting over: it stays
            // finished until it is played, and reopening it starts over anyway.
            val duration = player.duration
            val restart = newPosition.positionMs <= 0L && duration > 0L &&
                oldPosition.positionMs >= duration - AUDIOBOOK_END_TOLERANCE_MS
            if (!restart) save(sought = true)
        }
    }

    fun attach() {
        player.addListener(listener)
        if (player.isPlaying) {
            notePlaying()
            startTicking()
            reportPlayback(true)
        }
    }

    fun detach() {
        stopTickingAndSave()
        // issue #534 — a paused session ends by itself if nothing takes the book up again.
        reportPlayback(false)
        player.removeListener(listener)
    }

    private fun notePlaying() {
        player.currentMediaItem?.mediaId?.let(played::onPlayedOrSought)
    }

    private fun startTicking() {
        if (ticker?.isActive == true) return
        ticker = scope.launch {
            while (true) {
                delay(SAVE_INTERVAL_MS)
                save()
                reportPlayback(player.isPlaying)
            }
        }
    }

    private fun stopTickingAndSave() {
        ticker?.cancel()
        ticker = null
        save()
    }

    /**
     * Reads the player on the caller's (application) thread, then persists off it. Nothing is
     * saved for a book that was only loaded (issue #404, [PlayedBook]), and the start of the
     * book only when [sought] there: a player still loading reports it too.
     */
    private fun save(sought: Boolean = false) {
        val mediaId = player.currentMediaItem?.mediaId ?: return
        val parts = mediaId.split("::", limit = 2).takeIf { it.size == 2 } ?: return
        val (serverId, bookId) = parts
        if (sought) played.onPlayedOrSought(mediaId)
        if (!played.shouldSave(mediaId)) return
        val duration = player.duration.takeIf { it > 0L }
        // A skip past the end reports the time asked for until the player has caught up.
        val positionMs = player.currentPosition.coerceIn(0L, duration ?: Long.MAX_VALUE)
        if (positionMs == 0L && !sought) return
        val percent = duration?.let { positionMs.toDouble() / it }
        scope.launch { sink.save(serverId, bookId, positionMs, percent) }
    }

    /** issue #534 — tells the listening session what the player is doing. */
    private fun reportPlayback(playing: Boolean) {
        val mediaId = player.currentMediaItem?.mediaId ?: return
        val parts = mediaId.split("::", limit = 2).takeIf { it.size == 2 } ?: return
        val duration = player.duration.takeIf { it > 0L }
        val positionMs = player.currentPosition.coerceIn(0L, duration ?: Long.MAX_VALUE)
        sink.playbackChanged(parts[0], parts[1], playing, positionMs, duration)
    }

    private companion object {
        const val SAVE_INTERVAL_MS = 10_000L
    }
}

package net.dexxicon.reader.core.media

import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.AdPlaybackState
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.DeviceInfo
import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Metadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import androidx.media3.common.TrackSelectionParameters
import androidx.media3.common.Tracks
import androidx.media3.common.VideoSize
import androidx.media3.common.text.Cue
import androidx.media3.common.text.CueGroup
import androidx.media3.common.util.UnstableApi
import java.util.concurrent.CopyOnWriteArraySet

/**
 * issue #614 — the Cast player as the media session sees it.
 *
 * A Cast receiver plays one file per item, so a book made of several files (issue #352) is sent
 * as a queue of them, each served by the phone's relay (issue #434), and the receiver moves from
 * one to the next by itself. Everything above the player — the in-app player, the notification,
 * the car, the saved place and the server's — expects what the phone's player gives for such a
 * book: one item, one timeline, a place in the whole book. So while a book of several files is
 * loaded this shows its queue as that one item ([BookFiles] converts the places), and seeking,
 * skipping and chapters work across files. Anything else passes straight through.
 */
@OptIn(UnstableApi::class)
internal class CastBookPlayer(private val cast: Player) : ForwardingPlayer(cast) {

    /** A book of several files, as the session sees it while its queue is loaded. */
    private class Book(val item: MediaItem, val files: BookFiles) {
        val timeline = BookTimeline(item, files.totalMs)
    }

    private var book: Book? = null

    /** The book's place when last read from the receiver, for when its queue can't say. */
    private var lastBookPositionMs = 0L

    /** The speed asked for, put back if a receiver drops it on moving to the next file. */
    private var wantedParameters: PlaybackParameters? = null
    private var checkSpeed = false

    private val listeners = CopyOnWriteArraySet<BookListener>()

    init {
        cast.addListener(
            object : Player.Listener {
                override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                    if (book != null && reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO) checkSpeed = true
                }

                override fun onPlaybackStateChanged(playbackState: Int) {
                    if (playbackState != Player.STATE_READY || !checkSpeed) return
                    checkSpeed = false
                    val wanted = wantedParameters ?: return
                    if (book != null && cast.playbackParameters != wanted) cast.playbackParameters = wanted
                }
            },
        )
    }

    // ---- listeners ----

    override fun addListener(listener: Player.Listener) {
        val wrapped = BookListener(listener)
        if (listeners.add(wrapped)) cast.addListener(wrapped)
    }

    override fun removeListener(listener: Player.Listener) {
        val wrapped = BookListener(listener)
        listeners.remove(wrapped)
        cast.removeListener(wrapped)
    }

    // ---- loading ----

    override fun setMediaItem(mediaItem: MediaItem) = setMediaItems(listOf(mediaItem), true)

    override fun setMediaItem(mediaItem: MediaItem, startPositionMs: Long) =
        setMediaItems(listOf(mediaItem), 0, startPositionMs)

    override fun setMediaItem(mediaItem: MediaItem, resetPosition: Boolean) =
        setMediaItems(listOf(mediaItem), resetPosition)

    override fun setMediaItems(mediaItems: List<MediaItem>) = setMediaItems(mediaItems, true)

    override fun setMediaItems(mediaItems: List<MediaItem>, resetPosition: Boolean) {
        val several = severalFiles(mediaItems)
        if (several == null) {
            book = null
            super.setMediaItems(mediaItems, resetPosition)
            return
        }
        val keepPlace = !resetPosition && book?.item?.mediaId == several.mediaId
        join(several, if (keepPlace) lastBookPositionMs else 0L)
    }

    override fun setMediaItems(mediaItems: List<MediaItem>, startIndex: Int, startPositionMs: Long) {
        val several = severalFiles(mediaItems)
        if (several == null) {
            book = null
            super.setMediaItems(mediaItems, startIndex, startPositionMs)
            return
        }
        join(several, startPositionMs.takeIf { it != C.TIME_UNSET } ?: 0L)
    }

    /** The single item of [items] if it's a book of several files. */
    private fun severalFiles(items: List<MediaItem>): MediaItem? =
        items.singleOrNull()?.takeIf { it.mediaMetadata.extras.getTracks().size > 1 }

    private fun join(item: MediaItem, positionMs: Long) {
        val extras = item.mediaMetadata.extras
        val tracks = extras.getTracks()
        val plan = castQueuePlan(
            urls = tracks.map { it.url },
            durationsMs = tracks.map { it.durationMs },
            types = extras.getTrackTypes(),
            fallbackType = item.localConfiguration?.mimeType ?: FALLBACK_CAST_MIME_TYPE,
            positionMs = positionMs,
        )
        val shown = item.buildUpon()
            .setMediaMetadata(item.mediaMetadata.buildUpon().setExtras(extras?.withoutTracks()).build())
            .build()
        val files = BookFiles(plan.files.map { it.durationMs })
        // Set before the queue is, so what the Cast player reports while loading it is the book's.
        book = Book(shown, files)
        listeners.forEach { it.announcedId = null }
        lastBookPositionMs = files.bookPosition(plan.start.index, plan.start.offsetMs)
        val fileMetadata = item.mediaMetadata.buildUpon().setExtras(null).build()
        val queue = plan.files.mapIndexed { i, file ->
            MediaItem.Builder()
                .setMediaId("${item.mediaId}$FILE_ID_SEPARATOR$i")
                .setUri(file.url)
                .setMimeType(file.mimeType)
                .setMediaMetadata(fileMetadata)
                .build()
        }
        Log.i(TAG, "casting ${queue.size} files from file ${plan.start.index}")
        cast.setMediaItems(queue, plan.start.index, plan.start.offsetMs)
    }

    override fun clearMediaItems() {
        book = null
        super.clearMediaItems()
    }

    override fun removeMediaItem(index: Int) = removeMediaItems(index, index + 1)

    override fun removeMediaItems(fromIndex: Int, toIndex: Int) {
        if (book == null) return super.removeMediaItems(fromIndex, toIndex)
        if (fromIndex <= 0 && toIndex > 0) clearMediaItems()
    }

    override fun replaceMediaItem(index: Int, mediaItem: MediaItem) = replaceMediaItems(index, index + 1, listOf(mediaItem))

    override fun replaceMediaItems(fromIndex: Int, toIndex: Int, mediaItems: List<MediaItem>) {
        val current = book ?: return super.replaceMediaItems(fromIndex, toIndex, mediaItems)
        val replacement = mediaItems.singleOrNull()
        if (fromIndex != 0 || replacement == null) return
        if (replacement.mediaId != current.item.mediaId) {
            setMediaItems(mediaItems, 0, 0L)
            return
        }
        // The same book with new details (a chapter title): the queue on the receiver stays.
        val extras = replacement.mediaMetadata.extras?.withoutTracks()
        val shown = replacement.buildUpon()
            .setMediaMetadata(replacement.mediaMetadata.buildUpon().setExtras(extras).build())
            .build()
        val updated = Book(shown, current.files)
        book = updated
        listeners.forEach {
            it.listener.onTimelineChanged(updated.timeline, Player.TIMELINE_CHANGE_REASON_PLAYLIST_CHANGED)
            it.listener.onMediaMetadataChanged(shown.mediaMetadata)
        }
    }

    // A book is one item: nothing is added to it or moved within it.
    override fun addMediaItem(mediaItem: MediaItem) = addMediaItems(listOf(mediaItem))

    override fun addMediaItem(index: Int, mediaItem: MediaItem) = addMediaItems(index, listOf(mediaItem))

    override fun addMediaItems(mediaItems: List<MediaItem>) {
        if (book == null) super.addMediaItems(mediaItems) else Log.w(TAG, "ignored items added to a book")
    }

    override fun addMediaItems(index: Int, mediaItems: List<MediaItem>) {
        if (book == null) super.addMediaItems(index, mediaItems) else Log.w(TAG, "ignored items added to a book")
    }

    override fun moveMediaItem(currentIndex: Int, newIndex: Int) {
        if (book == null) super.moveMediaItem(currentIndex, newIndex)
    }

    override fun moveMediaItems(fromIndex: Int, toIndex: Int, newIndex: Int) {
        if (book == null) super.moveMediaItems(fromIndex, toIndex, newIndex)
    }

    // ---- seeking ----

    override fun seekTo(positionMs: Long) {
        if (book == null) super.seekTo(positionMs) else seekInBook(positionMs)
    }

    override fun seekTo(mediaItemIndex: Int, positionMs: Long) {
        if (book == null) return super.seekTo(mediaItemIndex, positionMs)
        seekInBook(positionMs.takeIf { it != C.TIME_UNSET } ?: 0L)
    }

    override fun seekToDefaultPosition() {
        if (book == null) super.seekToDefaultPosition() else seekInBook(0L)
    }

    override fun seekToDefaultPosition(mediaItemIndex: Int) {
        if (book == null) super.seekToDefaultPosition(mediaItemIndex) else seekInBook(0L)
    }

    override fun seekBack() {
        if (book == null) return super.seekBack()
        seekInBook((currentPosition - seekBackIncrement).coerceAtLeast(0L))
    }

    override fun seekForward() {
        if (book == null) return super.seekForward()
        seekInBook(currentPosition + seekForwardIncrement)
    }

    override fun seekToPrevious() {
        if (book == null) return super.seekToPrevious()
        if (currentPosition > maxSeekToPreviousPosition) seekInBook(0L)
    }

    override fun seekToPreviousMediaItem() {
        if (book == null) super.seekToPreviousMediaItem()
    }

    override fun seekToNext() {
        if (book == null) super.seekToNext()
    }

    override fun seekToNextMediaItem() {
        if (book == null) super.seekToNextMediaItem()
    }

    private fun seekInBook(positionMs: Long) {
        val files = book?.files ?: return
        val spot = files.locate(positionMs)
        lastBookPositionMs = files.bookPosition(spot.index, spot.offsetMs)
        cast.seekTo(spot.index, spot.offsetMs)
    }

    // ---- speed ----

    override fun setPlaybackParameters(playbackParameters: PlaybackParameters) {
        wantedParameters = playbackParameters
        super.setPlaybackParameters(playbackParameters)
    }

    override fun setPlaybackSpeed(speed: Float) {
        wantedParameters = playbackParameters.withSpeed(speed)
        super.setPlaybackSpeed(speed)
    }

    // ---- the book as one item ----

    override fun getCurrentTimeline(): Timeline = book?.timeline ?: super.getCurrentTimeline()

    override fun getCurrentPeriodIndex(): Int = if (book != null) 0 else super.getCurrentPeriodIndex()

    override fun getCurrentMediaItemIndex(): Int = if (book != null) 0 else super.getCurrentMediaItemIndex()

    override fun getNextMediaItemIndex(): Int = if (book != null) C.INDEX_UNSET else super.getNextMediaItemIndex()

    override fun getPreviousMediaItemIndex(): Int = if (book != null) C.INDEX_UNSET else super.getPreviousMediaItemIndex()

    override fun hasNextMediaItem(): Boolean = book == null && super.hasNextMediaItem()

    override fun hasPreviousMediaItem(): Boolean = book == null && super.hasPreviousMediaItem()

    override fun getCurrentMediaItem(): MediaItem? = book?.item ?: super.getCurrentMediaItem()

    override fun getMediaItemCount(): Int = if (book != null) 1 else super.getMediaItemCount()

    override fun getMediaItemAt(index: Int): MediaItem = book?.item ?: super.getMediaItemAt(index)

    override fun getMediaMetadata(): MediaMetadata = book?.item?.mediaMetadata ?: super.getMediaMetadata()

    override fun isCurrentMediaItemSeekable(): Boolean = book != null || super.isCurrentMediaItemSeekable()

    override fun isCurrentMediaItemDynamic(): Boolean = book == null && super.isCurrentMediaItemDynamic()

    override fun isCurrentMediaItemLive(): Boolean = book == null && super.isCurrentMediaItemLive()

    override fun getDuration(): Long = book?.files?.totalMs ?: super.getDuration()

    override fun getContentDuration(): Long = book?.files?.totalMs ?: super.getContentDuration()

    override fun getCurrentPosition(): Long = if (book != null) bookPosition() else super.getCurrentPosition()

    override fun getContentPosition(): Long = if (book != null) bookPosition() else super.getContentPosition()

    override fun getBufferedPosition(): Long {
        val files = book?.files ?: return super.getBufferedPosition()
        if (!queueIsLoaded(files)) return lastBookPositionMs
        return files.bookPosition(cast.currentMediaItemIndex, cast.bufferedPosition)
    }

    override fun getContentBufferedPosition(): Long = if (book != null) bufferedPosition else super.getContentBufferedPosition()

    /**
     * The place in the whole book. Where the receiver's queue isn't the book's (as when it's
     * gone with the session), the last place read stands: it's the one to carry on from on the
     * phone when casting stops.
     */
    private fun bookPosition(): Long {
        val files = book?.files ?: return 0L
        if (queueIsLoaded(files)) {
            lastBookPositionMs = files.bookPosition(cast.currentMediaItemIndex, cast.currentPosition)
        }
        return lastBookPositionMs
    }

    private fun queueIsLoaded(files: BookFiles): Boolean = cast.currentTimeline.windowCount == files.count

    private fun Book.position(info: Player.PositionInfo): Player.PositionInfo {
        val window = timeline.getWindow(0, Timeline.Window())
        return Player.PositionInfo(
            window.uid,
            0,
            item,
            timeline.getUidOfPeriod(0),
            0,
            files.bookPosition(info.mediaItemIndex, info.positionMs),
            files.bookPosition(info.mediaItemIndex, info.contentPositionMs),
            C.INDEX_UNSET,
            C.INDEX_UNSET,
        )
    }

    /**
     * Passes the Cast player's events on as this player's. While a book of several files is
     * loaded, its timeline and places are the book's, and moving from one file to the next is
     * not a new item (as on the phone, where the files play as one).
     */
    private inner class BookListener(val listener: Player.Listener) : Player.Listener {

        /** The id of the item last passed on to [listener] as current. */
        var announcedId: String? = null

        override fun onEvents(player: Player, events: Player.Events) = listener.onEvents(this@CastBookPlayer, events)

        override fun onTimelineChanged(timeline: Timeline, reason: Int) =
            listener.onTimelineChanged(book?.timeline ?: timeline, reason)

        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            val current = book
            if (current == null) {
                announcedId = mediaItem?.mediaId
                listener.onMediaItemTransition(mediaItem, reason)
                return
            }
            // The book starting is heard, then nothing of its files changing, whatever the reason
            // the receiver gives (its queue is reported again as it fetches the files' details).
            if (announcedId == current.item.mediaId) return
            announcedId = current.item.mediaId
            listener.onMediaItemTransition(current.item, reason)
            listener.onMediaMetadataChanged(current.item.mediaMetadata)
        }

        override fun onMediaMetadataChanged(mediaMetadata: MediaMetadata) {
            if (book == null) listener.onMediaMetadataChanged(mediaMetadata)
        }

        @Deprecated("Deprecated in Java")
        @Suppress("DEPRECATION")
        override fun onPositionDiscontinuity(reason: Int) {
            if (book != null && reason == Player.DISCONTINUITY_REASON_AUTO_TRANSITION) return
            listener.onPositionDiscontinuity(reason)
        }

        override fun onPositionDiscontinuity(
            oldPosition: Player.PositionInfo,
            newPosition: Player.PositionInfo,
            reason: Int,
        ) {
            val current = book ?: return listener.onPositionDiscontinuity(oldPosition, newPosition, reason)
            // One file running into the next is no jump in the book.
            if (reason == Player.DISCONTINUITY_REASON_AUTO_TRANSITION) return
            listener.onPositionDiscontinuity(current.position(oldPosition), current.position(newPosition), reason)
        }

        override fun onTracksChanged(tracks: Tracks) = listener.onTracksChanged(tracks)
        override fun onPlaylistMetadataChanged(mediaMetadata: MediaMetadata) = listener.onPlaylistMetadataChanged(mediaMetadata)
        override fun onIsLoadingChanged(isLoading: Boolean) = listener.onIsLoadingChanged(isLoading)

        @Deprecated("Deprecated in Java")
        @Suppress("DEPRECATION")
        override fun onLoadingChanged(isLoading: Boolean) = listener.onLoadingChanged(isLoading)

        override fun onAvailableCommandsChanged(availableCommands: Player.Commands) =
            listener.onAvailableCommandsChanged(availableCommands)

        override fun onTrackSelectionParametersChanged(parameters: TrackSelectionParameters) =
            listener.onTrackSelectionParametersChanged(parameters)

        @Deprecated("Deprecated in Java")
        @Suppress("DEPRECATION")
        override fun onPlayerStateChanged(playWhenReady: Boolean, playbackState: Int) =
            listener.onPlayerStateChanged(playWhenReady, playbackState)

        override fun onPlaybackStateChanged(playbackState: Int) = listener.onPlaybackStateChanged(playbackState)
        override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) =
            listener.onPlayWhenReadyChanged(playWhenReady, reason)

        override fun onPlaybackSuppressionReasonChanged(playbackSuppressionReason: Int) =
            listener.onPlaybackSuppressionReasonChanged(playbackSuppressionReason)

        override fun onIsPlayingChanged(isPlaying: Boolean) = listener.onIsPlayingChanged(isPlaying)
        override fun onRepeatModeChanged(repeatMode: Int) = listener.onRepeatModeChanged(repeatMode)
        override fun onShuffleModeEnabledChanged(shuffleModeEnabled: Boolean) =
            listener.onShuffleModeEnabledChanged(shuffleModeEnabled)

        override fun onPlayerError(error: PlaybackException) = listener.onPlayerError(error)
        override fun onPlayerErrorChanged(error: PlaybackException?) = listener.onPlayerErrorChanged(error)
        override fun onPlaybackParametersChanged(playbackParameters: PlaybackParameters) =
            listener.onPlaybackParametersChanged(playbackParameters)

        override fun onSeekBackIncrementChanged(seekBackIncrementMs: Long) =
            listener.onSeekBackIncrementChanged(seekBackIncrementMs)

        override fun onSeekForwardIncrementChanged(seekForwardIncrementMs: Long) =
            listener.onSeekForwardIncrementChanged(seekForwardIncrementMs)

        override fun onMaxSeekToPreviousPositionChanged(maxSeekToPreviousPositionMs: Long) =
            listener.onMaxSeekToPreviousPositionChanged(maxSeekToPreviousPositionMs)

        override fun onAudioSessionIdChanged(audioSessionId: Int) = listener.onAudioSessionIdChanged(audioSessionId)
        override fun onAudioAttributesChanged(audioAttributes: AudioAttributes) =
            listener.onAudioAttributesChanged(audioAttributes)

        override fun onVolumeChanged(volume: Float) = listener.onVolumeChanged(volume)
        override fun onSkipSilenceEnabledChanged(skipSilenceEnabled: Boolean) =
            listener.onSkipSilenceEnabledChanged(skipSilenceEnabled)

        override fun onDeviceInfoChanged(deviceInfo: DeviceInfo) = listener.onDeviceInfoChanged(deviceInfo)
        override fun onDeviceVolumeChanged(volume: Int, muted: Boolean) = listener.onDeviceVolumeChanged(volume, muted)
        override fun onVideoSizeChanged(videoSize: VideoSize) = listener.onVideoSizeChanged(videoSize)
        override fun onSurfaceSizeChanged(width: Int, height: Int) = listener.onSurfaceSizeChanged(width, height)
        override fun onRenderedFirstFrame() = listener.onRenderedFirstFrame()

        @Deprecated("Deprecated in Java")
        @Suppress("DEPRECATION")
        override fun onCues(cues: List<Cue>) = listener.onCues(cues)

        override fun onCues(cueGroup: CueGroup) = listener.onCues(cueGroup)
        override fun onMetadata(metadata: Metadata) = listener.onMetadata(metadata)

        override fun equals(other: Any?): Boolean = other is BookListener && other.listener == listener
        override fun hashCode(): Int = listener.hashCode()
    }

    private companion object {
        const val TAG = "CastBookPlayer"

        /** Between a book's id and a file's number in a queue item's id. */
        const val FILE_ID_SEPARATOR = "#file"
    }
}

/** issue #614 — a book of several files as one item, as the phone's player shows it. */
private class BookTimeline(private val item: MediaItem, durationMs: Long) : Timeline() {
    private val durationUs = if (durationMs > 0L) durationMs * 1000L else C.TIME_UNSET
    private val windowUid = Any()
    private val periodUid = Any()

    override fun getWindowCount(): Int = 1

    override fun getWindow(windowIndex: Int, window: Window, defaultPositionProjectionUs: Long): Window =
        window.set(
            windowUid,
            item,
            null,
            C.TIME_UNSET,
            C.TIME_UNSET,
            C.TIME_UNSET,
            true,
            false,
            null,
            0L,
            durationUs,
            0,
            0,
            0L,
        )

    override fun getPeriodCount(): Int = 1

    override fun getPeriod(periodIndex: Int, period: Period, setIds: Boolean): Period =
        period.set(
            if (setIds) periodUid else null,
            if (setIds) periodUid else null,
            0,
            durationUs,
            0L,
            AdPlaybackState.NONE,
            false,
        )

    override fun getIndexOfPeriod(uid: Any): Int = if (uid == periodUid) 0 else C.INDEX_UNSET

    override fun getUidOfPeriod(periodIndex: Int): Any = periodUid
}

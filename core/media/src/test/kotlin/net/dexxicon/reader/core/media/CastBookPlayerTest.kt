package net.dexxicon.reader.core.media

import android.os.Bundle
import android.os.Looper
import androidx.annotation.OptIn
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.common.SimpleBasePlayer
import androidx.media3.common.util.UnstableApi
import com.google.common.truth.Truth.assertThat
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import net.dexxicon.reader.core.model.AudioTrack
import net.dexxicon.reader.core.model.Chapter
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** issue #614 — a book of several files on a Cast player, as the media session sees it. */
@OptIn(UnstableApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class CastBookPlayerTest {

    private val receiver = FakeReceiver()
    private val player = CastBookPlayer(receiver)

    // 10 min, 5 min, 7.5 min: the files start at 0, 600 000 and 900 000 ms.
    private val files = listOf(
        AudioTrack("http://192.168.1.2:4000/a", 0L, 600_000L),
        AudioTrack("http://192.168.1.2:4000/b", 600_000L, 300_000L),
        AudioTrack("http://192.168.1.2:4000/c", 900_000L, 450_000L),
    )

    private val book = MediaItem.Builder()
        .setMediaId("server::book")
        .setUri(files.first().url)
        .setMimeType("audio/mpeg")
        .setMediaMetadata(
            MediaMetadata.Builder()
                .setTitle("A Long Book")
                .setExtras(
                    Bundle()
                        .putChapters(listOf(Chapter("One", 0L), Chapter("Two", 700_000L)))
                        .putTracks(files)
                        .putTrackTypes(listOf("audio/mpeg", "audio/mp4", "audio/mpeg")),
                )
                .build(),
        )
        .build()

    private fun idle() = shadowOf(Looper.getMainLooper()).idle()

    @Test
    fun `the receiver gets a queue of the files, starting in the right one`() {
        player.setMediaItem(book, 750_000L)
        idle()

        assertThat(receiver.queue.map { it.localConfiguration?.uri.toString() })
            .containsExactly("http://192.168.1.2:4000/a", "http://192.168.1.2:4000/b", "http://192.168.1.2:4000/c")
            .inOrder()
        assertThat(receiver.queue.map { it.localConfiguration?.mimeType })
            .containsExactly("audio/mpeg", "audio/mp4", "audio/mpeg").inOrder()
        assertThat(receiver.queue.map { it.mediaMetadata.title.toString() }).containsExactly("A Long Book", "A Long Book", "A Long Book")
        assertThat(receiver.currentMediaItemIndex).isEqualTo(1)
        assertThat(receiver.currentPosition).isEqualTo(150_000L)
    }

    @Test
    fun `the session sees one item, the whole book`() {
        player.setMediaItem(book, 750_000L)
        idle()

        assertThat(player.mediaItemCount).isEqualTo(1)
        assertThat(player.currentMediaItemIndex).isEqualTo(0)
        assertThat(player.currentMediaItem?.mediaId).isEqualTo("server::book")
        assertThat(player.currentTimeline.windowCount).isEqualTo(1)
        assertThat(player.duration).isEqualTo(1_350_000L)
        assertThat(player.currentPosition).isEqualTo(750_000L)
        assertThat(player.hasNextMediaItem()).isFalse()
    }

    @Test
    fun `the item shown keeps its chapters but not the files' addresses`() {
        player.setMediaItem(book, 0L)
        idle()

        val extras = player.currentMediaItem?.mediaMetadata?.extras
        assertThat(extras.getChapters()).hasSize(2)
        assertThat(extras.getTracks()).isEmpty()
        assertThat(extras.getTrackTypes()).isEmpty()
    }

    @Test
    fun `moving on to the next file is no new item, and the place runs on`() {
        val heard = Heard()
        player.addListener(heard)
        player.setMediaItem(book, 590_000L)
        idle()
        heard.transitions.clear()

        receiver.moveTo(1, 10_000L)
        idle()

        assertThat(heard.transitions).isEmpty()
        assertThat(heard.autoJumps).isEqualTo(0)
        assertThat(player.currentPosition).isEqualTo(610_000L)
        assertThat(player.currentMediaItem?.mediaId).isEqualTo("server::book")
    }

    @Test
    fun `the book starting is heard once`() {
        val heard = Heard()
        player.addListener(heard)

        player.setMediaItem(book, 0L)
        idle()

        assertThat(heard.transitions).containsExactly("server::book")
    }

    @Test
    fun `seeking into another file seeks the receiver there`() {
        player.setMediaItem(book, 0L)
        idle()

        player.seekTo(1_000_000L)
        idle()

        assertThat(receiver.currentMediaItemIndex).isEqualTo(2)
        assertThat(receiver.currentPosition).isEqualTo(100_000L)
        assertThat(player.currentPosition).isEqualTo(1_000_000L)
    }

    @Test
    fun `a seek is heard as a place in the book`() {
        val heard = Heard()
        player.addListener(heard)
        player.setMediaItem(book, 100_000L)
        idle()

        player.seekTo(700_000L)
        idle()

        assertThat(heard.seeks).contains(100_000L to 700_000L)
    }

    @Test
    fun `skipping back crosses into the file before`() {
        player.setMediaItem(book, 605_000L)
        idle()

        player.seekBack()
        idle()

        assertThat(receiver.currentMediaItemIndex).isEqualTo(0)
        assertThat(receiver.currentPosition).isEqualTo(590_000L)
        assertThat(player.currentPosition).isEqualTo(590_000L)
    }

    @Test
    fun `skipping forward crosses into the next file`() {
        player.setMediaItem(book, 880_000L)
        idle()

        player.seekForward()
        idle()

        assertThat(receiver.currentMediaItemIndex).isEqualTo(2)
        assertThat(receiver.currentPosition).isEqualTo(10_000L)
    }

    @Test
    fun `when the receiver's queue goes, the last place stands`() {
        player.setMediaItem(book, 0L)
        idle()
        receiver.moveTo(2, 30_000L)
        idle()
        assertThat(player.currentPosition).isEqualTo(930_000L)

        receiver.forget()
        idle()

        assertThat(player.currentPosition).isEqualTo(930_000L)
        assertThat(player.currentMediaItem?.mediaId).isEqualTo("server::book")
    }

    @Test
    fun `a book of one file passes straight through`() {
        val single = MediaItem.Builder().setMediaId("server::short").setUri("http://192.168.1.2:4000/s")
            .setMimeType("audio/mpeg").build()

        player.setMediaItem(single, 5_000L)
        idle()

        assertThat(receiver.queue).hasSize(1)
        assertThat(player.currentMediaItem?.mediaId).isEqualTo("server::short")
        assertThat(player.currentPosition).isEqualTo(5_000L)
        player.seekTo(9_000L)
        idle()
        assertThat(receiver.currentPosition).isEqualTo(9_000L)
    }

    @Test
    fun `the same book with new details keeps the receiver's queue`() {
        player.setMediaItem(book, 0L)
        idle()
        val loads = receiver.loads

        player.replaceMediaItem(0, book.buildUpon().setMediaMetadata(book.mediaMetadata.buildUpon().setArtist("Chapter 2").build()).build())
        idle()

        assertThat(receiver.loads).isEqualTo(loads)
        assertThat(player.mediaMetadata.artist.toString()).isEqualTo("Chapter 2")
    }

    @Test
    fun `clearing the book clears the receiver`() {
        player.setMediaItem(book, 0L)
        idle()

        player.clearMediaItems()
        idle()

        assertThat(receiver.queue).isEmpty()
        assertThat(player.mediaItemCount).isEqualTo(0)
    }

    private class Heard : Player.Listener {
        val transitions = mutableListOf<String?>()
        val seeks = mutableListOf<Pair<Long, Long>>()
        var autoJumps = 0

        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            transitions += mediaItem?.mediaId
        }

        override fun onPositionDiscontinuity(
            oldPosition: Player.PositionInfo,
            newPosition: Player.PositionInfo,
            reason: Int,
        ) {
            if (reason == Player.DISCONTINUITY_REASON_SEEK) seeks += oldPosition.positionMs to newPosition.positionMs
            if (reason == Player.DISCONTINUITY_REASON_AUTO_TRANSITION) autoJumps++
        }
    }

    /** A Cast player's queue, as far as these tests need one. */
    private class FakeReceiver : SimpleBasePlayer(Looper.getMainLooper()) {
        var queue: List<MediaItem> = emptyList()
        var loads = 0
        private var index = 0
        private var positionMs = 0L

        fun moveTo(index: Int, positionMs: Long) {
            this.index = index
            this.positionMs = positionMs
            invalidateState()
        }

        /** The receiver drops its queue, as when its session goes. */
        fun forget() {
            queue = emptyList()
            index = 0
            positionMs = 0L
            invalidateState()
        }

        override fun getState(): State = State.Builder()
            .setAvailableCommands(Player.Commands.Builder().addAllCommands().build())
            .setPlaylist(
                queue.mapIndexed { i, item ->
                    MediaItemData.Builder("$i:${item.mediaId}").setMediaItem(item).setIsSeekable(true).build()
                },
            )
            .setCurrentMediaItemIndex(if (queue.isEmpty()) 0 else index)
            .setContentPositionMs(positionMs)
            .setSeekBackIncrementMs(15_000L)
            .setSeekForwardIncrementMs(30_000L)
            .build()

        override fun handleSetMediaItems(
            mediaItems: MutableList<MediaItem>,
            startIndex: Int,
            startPositionMs: Long,
        ): ListenableFuture<*> {
            queue = mediaItems.toList()
            loads++
            index = startIndex.coerceAtLeast(0)
            positionMs = startPositionMs.coerceAtLeast(0L)
            return Futures.immediateVoidFuture()
        }

        override fun handleSeek(mediaItemIndex: Int, positionMs: Long, seekCommand: Int): ListenableFuture<*> {
            index = mediaItemIndex
            this.positionMs = positionMs
            return Futures.immediateVoidFuture()
        }

        override fun handleRemoveMediaItems(fromIndex: Int, toIndex: Int): ListenableFuture<*> {
            queue = queue.filterIndexed { i, _ -> i < fromIndex || i >= toIndex }
            index = 0
            positionMs = 0L
            return Futures.immediateVoidFuture()
        }
    }
}

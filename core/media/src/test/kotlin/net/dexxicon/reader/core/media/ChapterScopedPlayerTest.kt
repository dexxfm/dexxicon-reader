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
import net.dexxicon.reader.core.model.Chapter
import net.dexxicon.reader.core.model.PlayerSlider
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** issue #821 — the notification's and the car's progress in Chapter mode. */
@OptIn(UnstableApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ChapterScopedPlayerTest {

    private val phone = FakePhone()
    private var fromApp = false
    private val player = ChapterScopedPlayer(phone) { fromApp }

    // Three chapters: 0 to 60 s, 60 s to 150 s, and 150 s to the end at 200 s.
    private fun book(chapters: List<Chapter> = listOf(Chapter("One", 0L), Chapter("Two", 60_000L), Chapter("Three", 150_000L))) =
        MediaItem.Builder()
            .setMediaId("server::book")
            .setUri("https://example.test/book.m4b")
            .setMediaMetadata(MediaMetadata.Builder().setExtras(Bundle().putChapters(chapters)).build())
            .build()

    private fun idle() = shadowOf(Looper.getMainLooper()).idle()

    private fun load(item: MediaItem = book(), at: Long) {
        phone.setMediaItem(item, at)
        idle()
    }

    @Test
    fun `the whole book shows as before`() {
        load(at = 100_000L)
        assertThat(player.currentPosition).isEqualTo(100_000L)
        assertThat(player.duration).isEqualTo(200_000L)
    }

    @Test
    fun `in chapter mode the chapter's place and length show`() {
        load(at = 100_000L)
        player.slider = PlayerSlider.CHAPTER
        assertThat(player.currentPosition).isEqualTo(40_000L)
        assertThat(player.duration).isEqualTo(90_000L)
    }

    @Test
    fun `the last chapter runs to the book's end`() {
        load(at = 170_000L)
        player.slider = PlayerSlider.CHAPTER
        assertThat(player.currentPosition).isEqualTo(20_000L)
        assertThat(player.duration).isEqualTo(50_000L)
    }

    @Test
    fun `a seek from the notification stays inside the chapter`() {
        load(at = 100_000L)
        player.slider = PlayerSlider.CHAPTER
        player.seekTo(10_000L)
        idle()
        assertThat(phone.currentPosition).isEqualTo(70_000L)
    }

    @Test
    fun `a seek past the chapter's end stops at its last moment`() {
        load(at = 100_000L)
        player.slider = PlayerSlider.CHAPTER
        player.seekTo(500_000L)
        idle()
        assertThat(phone.currentPosition).isEqualTo(149_999L)
        assertThat(player.duration).isEqualTo(90_000L)
    }

    @Test
    fun `a seek to the chapter's start lands on it`() {
        load(at = 100_000L)
        player.slider = PlayerSlider.CHAPTER
        player.seekTo(0L)
        idle()
        assertThat(phone.currentPosition).isEqualTo(60_000L)
    }

    @Test
    fun `the app's own seeks are places in the whole book`() {
        load(at = 100_000L)
        player.slider = PlayerSlider.CHAPTER
        fromApp = true
        player.seekTo(10_000L)
        idle()
        assertThat(phone.currentPosition).isEqualTo(10_000L)
    }

    @Test
    fun `in whole book mode seeks pass through`() {
        load(at = 100_000L)
        player.seekTo(10_000L)
        idle()
        assertThat(phone.currentPosition).isEqualTo(10_000L)
    }

    @Test
    fun `a book without chapters shows the whole book in chapter mode`() {
        load(book(emptyList()), at = 100_000L)
        player.slider = PlayerSlider.CHAPTER
        assertThat(player.span()).isNull()
        assertThat(player.currentPosition).isEqualTo(100_000L)
        assertThat(player.duration).isEqualTo(200_000L)
        player.seekTo(10_000L)
        idle()
        assertThat(phone.currentPosition).isEqualTo(10_000L)
    }

    @Test
    fun `the session hears when the setting changes`() {
        load(at = 100_000L)
        val heard = mutableListOf<Long>()
        player.addListener(
            object : Player.Listener {
                override fun onTimelineChanged(timeline: androidx.media3.common.Timeline, reason: Int) {
                    heard += player.duration
                }
            },
        )
        player.slider = PlayerSlider.CHAPTER
        player.slider = PlayerSlider.BOOK
        assertThat(heard).containsExactly(90_000L, 200_000L).inOrder()
    }

    @Test
    fun `the session hears when another chapter starts`() {
        phone.playing = true
        load(at = 100_000L)
        player.slider = PlayerSlider.CHAPTER
        val heard = mutableListOf<Long>()
        player.addListener(
            object : Player.Listener {
                override fun onPositionDiscontinuity(old: Player.PositionInfo, new: Player.PositionInfo, reason: Int) {
                    heard += player.duration
                }
            },
        )
        // Played on into the last chapter: no seek, only the clock.
        phone.moveTo(160_000L)
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(2))
        assertThat(heard).contains(50_000L)
    }

    @Test
    fun `the app reads the whole book while the session shows a chapter`() {
        load(at = 100_000L)
        val holder = BookOnSession().apply { this.player = this@ChapterScopedPlayerTest.player }
        assertThat(holder.whileScoped()).isNull()
        player.slider = PlayerSlider.CHAPTER
        assertThat(holder.whileScoped()?.currentPosition).isEqualTo(100_000L)
    }

    /** The phone's player, holding one book of 200 s. */
    private class FakePhone : SimpleBasePlayer(Looper.getMainLooper()) {
        private var item: MediaItem? = null
        private var positionMs = 0L
        var playing = false

        fun moveTo(positionMs: Long) {
            this.positionMs = positionMs
            invalidateState()
        }

        override fun getState(): State = State.Builder()
            .setAvailableCommands(Player.Commands.Builder().addAllCommands().build())
            .setPlaylist(
                listOfNotNull(item).map {
                    MediaItemData.Builder(it.mediaId).setMediaItem(it).setDurationUs(200_000_000L).setIsSeekable(true).build()
                },
            )
            .setContentPositionMs(positionMs)
            .setPlayWhenReady(playing, Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST)
            .setPlaybackState(if (item == null) Player.STATE_IDLE else Player.STATE_READY)
            .build()

        override fun handleSetMediaItems(
            mediaItems: MutableList<MediaItem>,
            startIndex: Int,
            startPositionMs: Long,
        ): ListenableFuture<*> {
            item = mediaItems.firstOrNull()
            positionMs = startPositionMs.coerceAtLeast(0L)
            return Futures.immediateVoidFuture()
        }

        override fun handleSeek(mediaItemIndex: Int, positionMs: Long, seekCommand: Int): ListenableFuture<*> {
            this.positionMs = positionMs
            return Futures.immediateVoidFuture()
        }
    }
}

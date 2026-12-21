package net.dexxicon.reader.feature.reader.epub

import android.content.Context
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import net.dexxicon.reader.core.media.AudiobookExtractorsFactory
import net.dexxicon.reader.shared.reader.readalong.ReadAlongAudio
import net.dexxicon.reader.shared.reader.readalong.ReadAlongAudioListener
import okhttp3.OkHttpClient
import org.readium.r2.shared.publication.Publication

/**
 * issue #495 — read-along's audio on Android: one ExoPlayer, the narration's audio files as its
 * playlist, streamed through the app's authenticated OkHttp client (BookOrbit's audio route
 * takes the same bearer token as everything else) or read from local files — or, for a book that
 * carries its own narration (issue #529), out of the EPUB itself. Reports where it is
 * to its controller five times a second while it plays (issue #870: read-along's or Read Along (AI)'s).
 *
 * It lives with the reader, not in the audiobook service: narration plays while the book is
 * open. Taking audio focus pauses an audiobook that was playing.
 */
@OptIn(UnstableApi::class)
internal class ReadAlongPlayer(
    private val context: Context,
    private val httpClient: OkHttpClient,
    private val scope: CoroutineScope,
    /** issue #529 — set when the narration's audio is inside this book, not on a server. */
    private val bookAudio: Publication? = null,
    /** issue #870 — playing the book's paired audiobook for Read Along (AI). */
    private val aiAudiobook: Boolean = false,
) {
    private var player: ExoPlayer? = null
    private var ticker: Job? = null
    var controller: ReadAlongAudioListener? = null

    val audio = ReadAlongAudio(
        load = { urls, index, seconds -> load(urls, index, seconds) },
        play = { player?.play() },
        pause = { player?.pause() },
        seek = { index, seconds ->
            player?.seekTo(index, (seconds * 1000).toLong())
            report()
        },
        setSpeed = { speed ->
            pendingSpeed = speed
            player?.setPlaybackSpeed(speed)
        },
        release = { release() },
    )

    private var pendingSpeed = 1f

    private fun load(urls: List<String>, index: Int, seconds: Double) {
        val exo = player ?: ExoPlayer.Builder(context)
            .setMediaSourceFactory(
                DefaultMediaSourceFactory(
                    bookAudio?.let { EpubAudioDataSource.Factory(it) }
                        ?: DefaultDataSource.Factory(context, OkHttpDataSource.Factory(httpClient)),
                    // issue #872 — a read-along's audio can be one very long M4B too.
                    AudiobookExtractorsFactory(),
                ),
            )
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(C.USAGE_MEDIA)
                    .setContentType(C.AUDIO_CONTENT_TYPE_SPEECH)
                    .build(),
                /* handleAudioFocus = */ true,
            )
            .setHandleAudioBecomingNoisy(true)
            .build()
            .also { exo ->
                player = exo
                exo.addListener(listener)
                exo.setPlaybackSpeed(pendingSpeed)
            }
        exo.setMediaItems(urls.map { MediaItem.fromUri(it) }, index, (seconds * 1000).toLong())
        exo.prepare()
        startTicker()
    }

    private val listener = object : Player.Listener {
        override fun onPlaybackStateChanged(playbackState: Int) {
            if (playbackState == Player.STATE_ENDED) controller?.onAudioEnded() else report()
        }

        override fun onIsPlayingChanged(isPlaying: Boolean) {
            report()
        }

        override fun onPlayerError(error: PlaybackException) {
            controller?.onAudioError("Couldn't play the " + if (bookAudio == null && aiAudiobook) "audiobook" else "narration")
        }
    }

    private fun startTicker() {
        if (ticker?.isActive == true) return
        ticker = scope.launch {
            while (isActive) {
                if (player?.isPlaying == true) report()
                delay(TICK_MS)
            }
        }
    }

    private fun report() {
        val exo = player ?: return
        controller?.onAudioProgress(
            audioIndex = exo.currentMediaItemIndex,
            seconds = exo.currentPosition / 1000.0,
            playing = exo.isPlaying,
            buffering = exo.playbackState == Player.STATE_BUFFERING,
        )
    }

    fun release() {
        ticker?.cancel()
        ticker = null
        player?.removeListener(listener)
        player?.release()
        player = null
    }

    private companion object {
        const val TICK_MS = 200L
    }
}

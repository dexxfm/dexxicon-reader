package net.dexxicon.reader.core.media

import androidx.media3.common.PlaybackException
import androidx.media3.datasource.HttpDataSource
import java.io.InterruptedIOException
import java.net.SocketException
import java.net.UnknownHostException
import javax.net.ssl.SSLException

/**
 * A short, user-facing message for an ExoPlayer-reported playback failure (issue #190).
 *
 * issue #880 — `ERROR_CODE_IO_UNSPECIFIED` is Media3's catch-all for any failure while loading,
 * not only the network's, so it says "Couldn't reach the server" only when the cause really is
 * the connection. A failure on the phone (a downloaded copy, or a file too big for memory, #872)
 * no longer blames the server.
 */
internal fun playbackErrorMessage(error: PlaybackException): String {
    val causes = generateSequence(error.cause) { it.cause }.take(MAX_CAUSES).toList()
    if (causes.any { it is OutOfMemoryError }) return PlaybackErrorText.TOO_LARGE
    return when (error.errorCode) {
        PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS,
        PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED,
        PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT,
        -> PlaybackErrorText.SERVER
        PlaybackException.ERROR_CODE_IO_UNSPECIFIED ->
            if (causes.any { it.isNetwork() }) PlaybackErrorText.SERVER else PlaybackErrorText.COULD_NOT_PLAY
        PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND,
        PlaybackException.ERROR_CODE_IO_NO_PERMISSION,
        -> PlaybackErrorText.NOT_FOUND
        PlaybackException.ERROR_CODE_DECODER_INIT_FAILED,
        PlaybackException.ERROR_CODE_DECODING_FAILED,
        PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED,
        PlaybackException.ERROR_CODE_PARSING_MANIFEST_MALFORMED,
        -> PlaybackErrorText.FORMAT
        else -> PlaybackErrorText.FAILED
    }
}

internal object PlaybackErrorText {
    const val SERVER = "Couldn't reach the server — check your connection and try again."
    const val NOT_FOUND = "This audiobook's file couldn't be found on the server."
    const val FORMAT = "This audiobook's file format isn't supported."
    const val COULD_NOT_PLAY = "This audiobook couldn't be played — try again."
    const val TOO_LARGE = "This audiobook is too large to play on this device."
    const val FAILED = "Playback failed — try again."
}

private const val MAX_CAUSES = 10

private fun Throwable.isNetwork(): Boolean =
    this is HttpDataSource.HttpDataSourceException ||
        this is SocketException ||
        this is UnknownHostException ||
        this is InterruptedIOException ||
        this is SSLException

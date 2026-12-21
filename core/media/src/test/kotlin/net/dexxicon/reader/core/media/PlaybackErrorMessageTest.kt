package net.dexxicon.reader.core.media

import androidx.media3.common.PlaybackException
import com.google.common.truth.Truth.assertThat
import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** issue #880 — only a real network failure blames the server. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PlaybackErrorMessageTest {

    private fun error(code: Int, cause: Throwable?) = PlaybackException("test", cause, code)

    @Test
    fun outOfMemoryWhileLoadingSaysTooLarge() {
        // #872: Media3 wraps the error in an UnexpectedLoaderException (an IOException).
        val cause = IOException("Unexpected OutOfMemoryError", OutOfMemoryError("Failed to allocate"))
        assertThat(playbackErrorMessage(error(PlaybackException.ERROR_CODE_IO_UNSPECIFIED, cause)))
            .isEqualTo(PlaybackErrorText.TOO_LARGE)
    }

    @Test
    fun unspecifiedWithoutANetworkCauseDoesNotBlameTheServer() {
        assertThat(playbackErrorMessage(error(PlaybackException.ERROR_CODE_IO_UNSPECIFIED, IOException("read failed"))))
            .isEqualTo(PlaybackErrorText.COULD_NOT_PLAY)
        assertThat(playbackErrorMessage(error(PlaybackException.ERROR_CODE_IO_UNSPECIFIED, null)))
            .isEqualTo(PlaybackErrorText.COULD_NOT_PLAY)
    }

    @Test
    fun unspecifiedWithANetworkCauseBlamesTheConnection() {
        listOf(UnknownHostException("host"), ConnectException("refused"), SocketTimeoutException("slow")).forEach { net ->
            val cause = IOException("wrapped", net)
            assertThat(playbackErrorMessage(error(PlaybackException.ERROR_CODE_IO_UNSPECIFIED, cause)))
                .isEqualTo(PlaybackErrorText.SERVER)
        }
    }

    @Test
    fun theOtherCodesKeepTheirMessages() {
        assertThat(playbackErrorMessage(error(PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED, null)))
            .isEqualTo(PlaybackErrorText.SERVER)
        assertThat(playbackErrorMessage(error(PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS, null)))
            .isEqualTo(PlaybackErrorText.SERVER)
        assertThat(playbackErrorMessage(error(PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND, null)))
            .isEqualTo(PlaybackErrorText.NOT_FOUND)
        assertThat(playbackErrorMessage(error(PlaybackException.ERROR_CODE_DECODING_FAILED, null)))
            .isEqualTo(PlaybackErrorText.FORMAT)
        assertThat(playbackErrorMessage(error(PlaybackException.ERROR_CODE_REMOTE_ERROR, null)))
            .isEqualTo(PlaybackErrorText.FAILED)
    }
}

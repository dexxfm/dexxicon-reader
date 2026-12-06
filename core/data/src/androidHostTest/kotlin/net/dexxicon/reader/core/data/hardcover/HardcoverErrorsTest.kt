package net.dexxicon.reader.core.data.hardcover

import com.google.common.truth.Truth.assertThat
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.io.IOException
import net.dexxicon.reader.core.network.ServerUnreachableException
import net.dexxicon.reader.core.serverapi.hardcover.HardcoverApiException
import net.dexxicon.reader.core.serverapi.hardcover.HardcoverAuthException
import org.junit.Test

/** issue #568 — Hardcover failures, said so a reader knows what went wrong. */
class HardcoverErrorsTest {

    @Test
    fun `a slow Hardcover says it took too long`() {
        assertThat(HardcoverErrors.describe(HardcoverTimeoutException(15))).startsWith("Hardcover took too long to answer")
        assertThat(HardcoverErrors.describe(SocketTimeoutException("timeout"))).startsWith("Hardcover took too long to answer")
    }

    @Test
    fun `no internet says you're offline`() {
        val offline = HardcoverErrors.describe(UnknownHostException("Unable to resolve host \"api.hardcover.app\""))
        assertThat(offline).startsWith("You're offline")
    }

    @Test
    fun `other connection failures name the cause`() {
        assertThat(HardcoverErrors.describe(IOException("Connection reset")))
            .isEqualTo("Couldn't reach Hardcover: Connection reset.")
        assertThat(HardcoverErrors.describe(ServerUnreachableException("api.hardcover.app", "timed out")))
            .startsWith("Hardcover isn't answering right now")
    }

    @Test
    fun `Hardcover's own answers are explained`() {
        assertThat(HardcoverErrors.describe(HardcoverApiException("busy", status = 429)))
            .startsWith("Hardcover's limit of 60 requests a minute was reached")
        assertThat(HardcoverErrors.describe(HardcoverApiException("down", status = 503)))
            .isEqualTo("Hardcover is having trouble right now (HTTP 503). Try again later.")
        assertThat(HardcoverErrors.describe(HardcoverApiException("field 'x' not found.")))
            .isEqualTo("Hardcover turned the request down: field 'x' not found.")
        assertThat(HardcoverErrors.describe(HardcoverAuthException("expired")))
            .isEqualTo("Your Hardcover sign-in has run out. Sign in again in Settings › Hardcover.")
    }

    @Test
    fun `a call skipped while Hardcover is down gives the first failure's reason`() {
        val first = UnknownHostException("Unable to resolve host \"api.hardcover.app\"")
        assertThat(HardcoverErrors.describe(HardcoverDownException(first))).isEqualTo(HardcoverErrors.describe(first))
    }

    @Test
    fun `background work can be told apart from a screen's calls`() = runBlocking {
        assertThat(currentCoroutineContext()[HardcoverBackground.Key]).isNull()
        withContext(HardcoverBackground) {
            assertThat(currentCoroutineContext()[HardcoverBackground.Key]).isSameInstanceAs(HardcoverBackground)
        }
    }

    @Test
    fun `only can't-reach failures stop a sync`() {
        assertThat(HardcoverErrors.isUnreachable(HardcoverTimeoutException(15))).isTrue()
        assertThat(HardcoverErrors.isUnreachable(IOException("reset"))).isTrue()
        assertThat(HardcoverErrors.isUnreachable(HardcoverApiException("busy", status = 429))).isTrue()
        assertThat(HardcoverErrors.isUnreachable(HardcoverApiException("down", status = 502))).isTrue()
        assertThat(HardcoverErrors.isUnreachable(HardcoverApiException("bad field"))).isFalse()
        assertThat(HardcoverErrors.isUnreachable(HardcoverAuthException("expired"))).isFalse()
    }
}

package net.dexxicon.reader.core.data

import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import net.dexxicon.reader.core.common.DexxiconError
import net.dexxicon.reader.core.common.Outcome
import net.dexxicon.reader.core.common.isUnreachable
import net.dexxicon.reader.core.model.Server
import net.dexxicon.reader.core.network.HostHealth
import org.junit.Test

/** issue #507 — one server that isn't answering can't hold up a list it shares with others. */
class CombinedDeadlineTest {
    private val calibre = Server(id = "1", displayName = "Calibre", baseUrl = "http://10.0.0.9")
    private val komga = Server(id = "2", displayName = "Komga", baseUrl = "http://10.0.0.10")
    private val health = HostHealth(now = { 0L })

    @Test
    fun `asked together, a silent server is given up on and the others' books show`() = runTest {
        val (silent, answered) = listOf(
            async { inTime(calibre, askedTogether = 2, health = health) { awaitCancellation() } },
            async { inTime(komga, askedTogether = 2, health = health) { delay(300); Outcome.Success(listOf("Dune")) } },
        ).awaitAll()
        assertThat(currentTime).isEqualTo(COMBINED_DEADLINE_MILLIS)
        assertThat(answered).isEqualTo(Outcome.Success(listOf("Dune")))
        val error = (silent as Outcome.Failure).error
        assertThat(error.message).isEqualTo("Calibre didn't answer in time")
        assertThat(error.isUnreachable).isTrue()
        // The next lists don't wait on it again.
        assertThat(health.refusal("http://10.0.0.9:80")).isNotNull()
        assertThat(health.refusal("http://10.0.0.10:80")).isNull()
    }

    @Test
    fun `asked alone, a server takes as long as it takes`() = runTest {
        val result = inTime(calibre, askedTogether = 1) { delay(60_000); Outcome.Success("slow but there") }
        assertThat(result).isEqualTo(Outcome.Success("slow but there"))
    }

    @Test
    fun `a server's own failure comes back unchanged`() = runTest {
        val failure = Outcome.Failure(DexxiconError.Unauthorized("Session expired"))
        assertThat(inTime(calibre, askedTogether = 3) { failure }).isEqualTo(failure)
    }
}

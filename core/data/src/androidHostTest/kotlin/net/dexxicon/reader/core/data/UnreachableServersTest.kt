package net.dexxicon.reader.core.data

import com.google.common.truth.Truth.assertThat
import java.io.IOException
import net.dexxicon.reader.core.common.DexxiconError
import net.dexxicon.reader.core.common.Outcome
import net.dexxicon.reader.core.common.isUnreachable
import net.dexxicon.reader.core.model.Server
import org.junit.Test

class UnreachableServersTest {
    private val home = Server(id = "1", displayName = "Home Orbit", baseUrl = "http://127.0.0.1:3001")
    private val cabin = Server(id = "2", displayName = "Cabin Komga", baseUrl = "http://10.0.0.9")
    private val attic = Server(id = "3", displayName = "Attic", baseUrl = "http://10.0.0.10")

    // What iOS's Ktor engine puts in the message when a connection is refused.
    private val refused = Outcome.Failure(
        DexxiconError.Network(
            "Exception in http request: Error Domain=NSURLErrorDomain Code=-1004 \"Could not connect to the server.\"",
            cause = IOException("refused"),
        ),
    )

    @Test
    fun `a server that couldn't be reached is named, not the system's error`() {
        val failure = combinedFailure(listOf(home to refused))
        assertThat(failure.error.message).isEqualTo("Couldn't reach Home Orbit")
        assertThat(failure.error.message).doesNotContain("NSURLErrorDomain")
    }

    @Test
    fun `two are named, more are summed up`() {
        assertThat(combinedFailure(listOf(home to refused, cabin to refused)).error.message)
            .isEqualTo("Couldn't reach Home Orbit or Cabin Komga")
        assertThat(combinedFailure(listOf(home to refused, cabin to refused, attic to refused)).error.message)
            .isEqualTo("Couldn't reach your servers")
    }

    @Test
    fun `a server that answered with an error is told as it is`() {
        val expired = Outcome.Failure(DexxiconError.Unauthorized("Session expired — reopen the server"))
        assertThat(combinedFailure(listOf(home to expired, cabin to refused)).error)
            .isEqualTo(expired.error)
        val http = Outcome.Failure(DexxiconError.Network("Server returned HTTP 500"))
        assertThat(combinedFailure(listOf(home to http)).error.message).isEqualTo("Server returned HTTP 500")
    }

    @Test
    fun `only connection failures count as unreachable`() {
        assertThat(refused.error.isUnreachable).isTrue()
        assertThat(DexxiconError.Network("Server returned HTTP 500").isUnreachable).isFalse()
        assertThat(DexxiconError.Unknown("boom").isUnreachable).isFalse()
    }

    @Test
    fun `nothing to go on still reads plainly`() {
        assertThat(combinedFailure(emptyList()).error.message).isEqualTo("Couldn't reach your server")
        assertThat(combinedFailure(listOf(null to refused)).error.message).isEqualTo("Couldn't reach your server")
    }
}

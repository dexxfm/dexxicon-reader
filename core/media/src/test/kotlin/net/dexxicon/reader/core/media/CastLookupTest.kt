package net.dexxicon.reader.core.media

import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Test

class CastLookupTest {

    @Test
    fun `a lookup's answer is passed on`() = runBlocking {
        assertThat(lookUpForCast { "book" }).isEqualTo("book")
    }

    @Test
    fun `a failed lookup is no book`() = runBlocking {
        assertThat(lookUpForCast<String> { error("server gone") }).isNull()
    }

    @Test
    fun `a cancelled lookup goes no further`() = runBlocking {
        val started = CompletableDeferred<Unit>()
        var carriedOn = false
        val handover = launch(start = CoroutineStart.UNDISPATCHED) {
            lookUpForCast<String> {
                started.complete(Unit)
                awaitCancellation()
            }
            // Where the old code went on to end the Cast session.
            carriedOn = true
        }
        started.await()
        handover.cancel()
        handover.join()
        assertThat(handover.isCancelled).isTrue()
        assertThat(carriedOn).isFalse()
    }
}

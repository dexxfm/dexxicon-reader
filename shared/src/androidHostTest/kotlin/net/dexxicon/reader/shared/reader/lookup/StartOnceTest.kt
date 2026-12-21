package net.dexxicon.reader.shared.reader.lookup

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

/** issue #871 — ML Kit starts once, whichever part of the app asks first. */
class StartOnceTest {
    @Test
    fun startsOnlyOnce() {
        val once = StartOnce()
        var starts = 0
        repeat(3) { once.ensure { starts++ } }
        assertEquals(1, starts)
    }

    @Test
    fun alreadyStartedElsewhereCountsAsStarted() {
        val once = StartOnce()
        var starts = 0
        once.ensure {
            starts++
            throw IllegalStateException("MlKitContext is already initialized")
        }
        once.ensure { starts++ }
        assertEquals(1, starts)
    }

    @Test
    fun anyOtherFailureIsThrownAndTriedAgain() {
        val once = StartOnce()
        assertThrows(IllegalStateException::class.java) {
            once.ensure { throw IllegalStateException("something else") }
        }
        var starts = 0
        once.ensure { starts++ }
        assertEquals(1, starts)
    }
}

package net.dexxicon.reader.core.data.series

import org.junit.Test
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue

/** issue #636 — continuing into the next issue opens it at page 1. */
class PendingFirstPageTest {

    @Test
    fun takenOnceForItsOwnBook() {
        PendingFirstPage.set("s", "13")
        assertFalse(PendingFirstPage.take("s", "14"))
        assertFalse(PendingFirstPage.take("other", "13"))
        assertTrue(PendingFirstPage.take("s", "13"))
        // Opened again later (from the library, say): back to where it was left.
        assertFalse(PendingFirstPage.take("s", "13"))
    }

    @Test
    fun continuingOpensAtPageOne() {
        assertEquals(1, PendingFirstPage.openingPage(continued = true, resumed = 17))
        assertEquals(1, PendingFirstPage.openingPage(continued = true, resumed = null))
        assertEquals(17, PendingFirstPage.openingPage(continued = false, resumed = 17))
        assertNull(PendingFirstPage.openingPage(continued = false, resumed = null))
    }
}

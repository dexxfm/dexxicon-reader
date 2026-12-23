package net.dexxicon.reader.shared.reader.epub

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** issues #904, #908 */
class EpubLastPageTest {
    private fun atEnd(
        position: Int?,
        measured: Boolean? = null,
        lastFile: Boolean = true,
        count: Int = 21,
        progression: Double? = null,
        fixed: Boolean = false,
    ) = epubAtEnd(lastFile, measured, position, count, progression, fixed)

    @Test
    fun aLastPageOfSeveralPositionsIsTheEnd() {
        // "Page 19 of 21", with nothing after it.
        assertTrue(atEnd(19, measured = true))
        assertFalse(atEnd(17, measured = false))
    }

    @Test
    fun thePageBeforeTheLastIsNot() {
        assertFalse(atEnd(20, measured = false))
        assertFalse(atEnd(21, measured = false))
    }

    @Test
    fun theLastPageOfAnotherFileIsNot() {
        assertFalse(atEnd(20, measured = true, lastFile = false))
    }

    @Test
    fun untilThePageHasAnsweredThePositionDecides() {
        assertTrue(atEnd(20))
        assertFalse(atEnd(19))
        assertTrue(atEnd(null, progression = 0.996))
        assertFalse(atEnd(null, progression = 0.9))
        assertFalse(atEnd(null))
    }

    @Test
    fun inFixedLayoutThePositionIsThePage() {
        assertTrue(atEnd(21, fixed = true))
        assertFalse(atEnd(20, fixed = true, measured = true))
        assertEquals(true, atEnd(21, fixed = true, measured = false))
    }
}

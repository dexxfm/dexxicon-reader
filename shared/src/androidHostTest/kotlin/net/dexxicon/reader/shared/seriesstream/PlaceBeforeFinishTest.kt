package net.dexxicon.reader.shared.seriesstream

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** issue #645 — Undo puts a finished issue back where it was, never at 100%. */
class PlaceBeforeFinishTest {
    @Test
    fun aPlaceShortOfTheEndIsKeptAsItIs() {
        // Android saves page 3 of 3 as 2/3: Undo already restored that.
        assertEquals(2.0 / 3, placeBeforeFinish(2.0 / 3, 3))
        assertEquals(0.25, placeBeforeFinish(0.25, 3))
        assertEquals(0.0, placeBeforeFinish(0.0, 3))
    }

    @Test
    fun theEndGoesBackToTheStartOfTheLastPage() {
        // iOS saves page 3 of 3 as 100% (and the finish saves 100% too).
        assertEquals(2.0 / 3, placeBeforeFinish(1.0, 3))
        assertEquals(23.0 / 24, placeBeforeFinish(1.0, 24))
        assertEquals(0.0, placeBeforeFinish(1.0, 1))
    }

    @Test
    fun nothingSavedPutsNothingBack() {
        assertNull(placeBeforeFinish(null, 3))
    }

    @Test
    fun theEndWithoutAPageCountPutsNothingBack() {
        assertNull(placeBeforeFinish(1.0, null))
        assertNull(placeBeforeFinish(1.0, 0))
    }
}

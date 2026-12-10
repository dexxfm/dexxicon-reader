package net.dexxicon.reader.shared.endofbook

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import net.dexxicon.reader.core.model.ContentFormat

/** issue #657 — Undo on the end-of-book page puts a finished comic back at its last page, never at 100%. */
class EndPlaceBeforeTest {
    @Test
    fun aComicSavedAtTheEndGoesBackToTheStartOfItsLastPage() {
        // iPhone saved its last page as 100% until #656; a server can say 100% too.
        assertEquals(2.0 / 3, endPlaceBefore(1.0, ContentFormat.COMIC, 3))
        assertEquals(23.0 / 24, endPlaceBefore(1.0, ContentFormat.COMIC, 24))
    }

    @Test
    fun aComicShortOfTheEndKeepsItsPlace() {
        // The last page of three, as both platforms save it since #656.
        assertEquals(2.0 / 3, endPlaceBefore(2.0 / 3, ContentFormat.COMIC, 3))
        assertEquals(0.25, endPlaceBefore(0.25, ContentFormat.COMIC, 3))
    }

    @Test
    fun aComicAtTheEndWithoutAPageCountPutsNothingBack() {
        assertNull(endPlaceBefore(1.0, ContentFormat.COMIC, null))
        assertNull(endPlaceBefore(null, ContentFormat.COMIC, 3))
    }

    @Test
    fun otherBooksKeepTheirPlaceAsItWas() {
        assertEquals(1.0, endPlaceBefore(1.0, ContentFormat.EPUB, 300))
        assertEquals(1.0, endPlaceBefore(1.0, ContentFormat.AUDIOBOOK, null))
        assertEquals(0.4, endPlaceBefore(0.4, ContentFormat.PDF, 10))
        assertEquals(1.0, endPlaceBefore(1.0, null, 10))
    }
}

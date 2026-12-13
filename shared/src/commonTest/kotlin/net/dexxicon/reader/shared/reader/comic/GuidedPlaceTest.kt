package net.dexxicon.reader.shared.reader.comic

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import net.dexxicon.reader.core.datastore.ReaderDisplayPreferences

class GuidedPlaceTest {
    @Test
    fun goesFromTheWholePageThroughEachPanelAndThenTurnsThePage() {
        val framed = generateSequence(GuidedPlace.Start) { it.next(3) }.map { it.framed }.toList()
        assertEquals(listOf(-1, 0, 1, 2), framed)
        assertNull(GuidedPlace.last(3).next(3))
    }

    @Test
    fun goesBackFromTheLastPanelToTheWholePageAndThenTurnsBack() {
        val framed = generateSequence(GuidedPlace.last(3)) { it.previous() }.map { it.framed }.toList()
        assertEquals(listOf(2, 1, 0, -1), framed)
    }

    @Test
    fun aPageWithoutPanelsTurnsStraightAway() {
        assertEquals(GuidedPlace.Start, GuidedPlace.last(0))
        assertNull(GuidedPlace.Start.next(0))
        assertNull(GuidedPlace.Start.previous())
    }

    @Test
    fun afterZoomingOutForwardGoesToTheNextPanelAndBackToTheSameOne() {
        val out = GuidedPlace.at(1).zoomedOut()
        assertEquals(-1, out.framed)
        assertEquals(2, out.next(3)?.framed)
        assertEquals(1, out.previous()?.framed)
        assertNull(GuidedPlace.last(3).zoomedOut().next(3), "after the last panel the page turns")
    }

    @Test
    fun theHintNamesTheSideThatGoesForward() {
        assertTrue("right side" in guidedViewHint(ReaderDisplayPreferences()))
        assertTrue("left side" in guidedViewHint(ReaderDisplayPreferences(comicRightToLeft = true)))
        assertTrue("Swipe" in guidedViewHint(ReaderDisplayPreferences(tapNavigation = false)))
    }
}

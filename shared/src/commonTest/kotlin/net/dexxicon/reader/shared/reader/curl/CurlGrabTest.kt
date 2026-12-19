package net.dexxicon.reader.shared.reader.curl

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** issue #856 — where a finger can take hold of the page for a curl on the iPhone. */
class CurlGrabTest {
    @Test
    fun theFingerOnThePageViewTakesHold() {
        assertTrue(curlGrabTakes(onPageView = true, onPaper = false, marginHeld = false))
        // Another finger on a margin doesn't matter.
        assertTrue(curlGrabTakes(onPageView = true, onPaper = false, marginHeld = true))
    }

    @Test
    fun theMarginsTakeHoldOnlyWhenTheyHaveTheFinger() {
        // The paper round the page, with the margins' own area under the finger.
        assertTrue(curlGrabTakes(onPageView = false, onPaper = true, marginHeld = true))
        // The same place with a control over it (the toolbar, the slider, a pill, the settings).
        assertFalse(curlGrabTakes(onPageView = false, onPaper = true, marginHeld = false))
    }

    @Test
    fun outsideThePageAreaNothingTakesHold() {
        assertFalse(curlGrabTakes(onPageView = false, onPaper = false, marginHeld = true))
        assertFalse(curlGrabTakes(onPageView = false, onPaper = false, marginHeld = false))
    }

    @Test
    fun theHoldLastsWhileAnyMarginFingerIsDown() {
        val hold = CurlMarginHold()
        assertFalse(hold.held)
        hold.update(down = true)
        assertTrue(hold.held)
        hold.update(down = true)
        hold.update(down = false)
        assertTrue(hold.held)
        hold.update(down = false)
        assertFalse(hold.held)
    }

    @Test
    fun anExtraLiftDoesNotLeaveTheHoldBelowNone() {
        val hold = CurlMarginHold()
        hold.update(down = false)
        assertFalse(hold.held)
        hold.update(down = true)
        assertTrue(hold.held)
        hold.update(down = false)
        assertFalse(hold.held)
    }
}

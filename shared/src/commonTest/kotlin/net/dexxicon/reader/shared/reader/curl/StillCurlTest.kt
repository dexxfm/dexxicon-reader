package net.dexxicon.reader.shared.reader.curl

import androidx.compose.ui.geometry.Rect
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** issue #805 — Curl over the iPhone's PDF and EPUB pages, from stills. */
class StillCurlTest {
    // A page area with margins: the page view's box starts at 0, the margins lie outside it.
    private val sheet = Rect(-40f, -60f, 1240f, 1660f)

    @Test
    fun aSinglePageTurnsWholeFromTheRight() {
        val layout = stillCurlLayout(sheet, spineX = 600f, spread = false, rtl = false)
        assertEquals(sheet, layout.page)
        assertTrue(layout.freeEdgeRight)
        assertFalse(layout.spread)
        assertNull(layout.staying)
    }

    @Test
    fun rightToLeftBooksTurnFromTheLeft() {
        val layout = stillCurlLayout(sheet, spineX = 600f, spread = false, rtl = true)
        assertEquals(sheet, layout.page)
        assertFalse(layout.freeEdgeRight)
    }

    @Test
    fun twoPagesTheRightOneTurnsOverTheSpineAndTheLeftOneStays() {
        val layout = stillCurlLayout(sheet, spineX = 600f, spread = true, rtl = false)
        assertEquals(Rect(600f, -60f, 1240f, 1660f), layout.page)
        assertTrue(layout.freeEdgeRight)
        assertTrue(layout.spread)
        assertEquals(Rect(-40f, -60f, 600f, 1660f), layout.staying)
    }

    @Test
    fun twoPagesRightToLeftTheLeftOneTurns() {
        val layout = stillCurlLayout(sheet, spineX = 600f, spread = true, rtl = true)
        assertEquals(Rect(-40f, -60f, 600f, 1660f), layout.page)
        assertFalse(layout.freeEdgeRight)
        assertEquals(Rect(600f, -60f, 1240f, 1660f), layout.staying)
    }

    @Test
    fun aSpineOutsideThePageAreaTurnsItWhole() {
        val layout = stillCurlLayout(sheet, spineX = 0f - 100f, spread = true, rtl = false)
        assertEquals(sheet, layout.page)
        assertFalse(layout.spread)
    }

    @Test
    fun onlyClearSidewaysPansThatStartAtOnceCurl() {
        assertTrue(pageCurlPanBegins(dx = -14.0, dy = 3.0, heldSeconds = 0.08, selecting = false, zoomed = false))
        assertTrue(pageCurlPanBegins(dx = 12.0, dy = -9.0, heldSeconds = 0.1, selecting = false, zoomed = false))
        // Mostly up or down: the page view's.
        assertFalse(pageCurlPanBegins(dx = 8.0, dy = 12.0, heldSeconds = 0.08, selecting = false, zoomed = false))
        assertFalse(pageCurlPanBegins(dx = 10.0, dy = 9.0, heldSeconds = 0.08, selecting = false, zoomed = false))
        // A finger held still first is choosing text.
        assertFalse(pageCurlPanBegins(dx = -14.0, dy = 0.0, heldSeconds = 0.6, selecting = false, zoomed = false))
        // Text selected, or the page zoomed in.
        assertFalse(pageCurlPanBegins(dx = -14.0, dy = 0.0, heldSeconds = 0.08, selecting = true, zoomed = false))
        assertFalse(pageCurlPanBegins(dx = -14.0, dy = 0.0, heldSeconds = 0.08, selecting = false, zoomed = true))
        assertFalse(pageCurlPanBegins(dx = 0.0, dy = 0.0, heldSeconds = 0.0, selecting = false, zoomed = false))
    }

    @Test
    fun aDragWouldTurnPastTheMiddleOrOnAFlick() {
        // A slow drag past the middle of a 400-point page turns it, before the middle it doesn't.
        assertTrue(pageCurlWouldTurn(along = 220.0, velocity = 50.0, pageWidth = 400.0))
        assertFalse(pageCurlWouldTurn(along = 150.0, velocity = 50.0, pageWidth = 400.0))
        // A quick flick turns it from a short drag, but not from almost none.
        assertTrue(pageCurlWouldTurn(along = 40.0, velocity = 900.0, pageWidth = 400.0))
        assertFalse(pageCurlWouldTurn(along = 6.0, velocity = 900.0, pageWidth = 400.0))
        // A flick back doesn't, however far it came.
        assertFalse(pageCurlWouldTurn(along = 300.0, velocity = -900.0, pageWidth = 400.0))
    }

    @Test
    fun aMoveMadeElsewhereCurlsTheWayTheBookWent() {
        assertEquals(1, pageCurlMoveDirection(before = 0.20, after = 0.21, moved = true))
        assertEquals(-1, pageCurlMoveDirection(before = 0.21, after = 0.20, moved = true))
        assertEquals(0, pageCurlMoveDirection(before = 0.20, after = 0.20, moved = false))
        // Not known where: the way books are read aloud.
        assertEquals(1, pageCurlMoveDirection(before = null, after = 0.2, moved = true))
    }
}

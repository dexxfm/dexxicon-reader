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
        // issue #854 — slanting, up to 60 degrees from level: a corner pulled up or down curls too.
        assertTrue(pageCurlPanBegins(dx = 10.0, dy = 9.0, heldSeconds = 0.08, selecting = false, zoomed = false))
        assertTrue(pageCurlPanBegins(dx = 8.0, dy = 12.0, heldSeconds = 0.08, selecting = false, zoomed = false))
        assertTrue(pageCurlPanBegins(dx = -6.0, dy = -10.0, heldSeconds = 0.08, selecting = false, zoomed = false))
        // Steeper than that: the page view's (scrolling, panning).
        assertFalse(pageCurlPanBegins(dx = 5.0, dy = 12.0, heldSeconds = 0.08, selecting = false, zoomed = false))
        assertFalse(pageCurlPanBegins(dx = 0.0, dy = 12.0, heldSeconds = 0.08, selecting = false, zoomed = false))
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

    @Test
    fun aLetterboxedPageTurnsFromItsOwnEdges() {
        // issue #813 — a portrait PDF page with grey above and below it: the page itself turns,
        // so its corner lifts flush with its bottom edge, not the screen's.
        val box = Rect(0f, 0f, 1206f, 2436f)
        val page = Rect(0f, 520f, 1206f, 2080f)
        val layout = stillCurlLayout(stillCurlSheet(box, page), stillCurlSpine(null, box.width), spread = false, rtl = false)
        assertEquals(page, layout.page)
        assertTrue(layout.freeEdgeRight)
        assertNull(layout.staying)
    }

    @Test
    fun noPageRectangleTurnsTheWholeArea() {
        assertEquals(sheet, stillCurlSheet(sheet, null))
        // An empty or off-screen page rectangle is no use: the whole area turns.
        assertEquals(sheet, stillCurlSheet(sheet, Rect(10f, 10f, 10f, 400f)))
        assertEquals(sheet, stillCurlSheet(sheet, Rect(5000f, 0f, 6000f, 100f)))
        // A page reaching past the area is kept inside it.
        assertEquals(Rect(-40f, 0f, 1240f, 1660f), stillCurlSheet(sheet, Rect(-100f, 0f, 1300f, 1800f)))
    }

    @Test
    fun twoLetterboxedPagesTurnOverTheirOwnSpine() {
        // issue #813 — a two-up PDF spread, letterboxed, its spine a little off the middle.
        val box = Rect(0f, 0f, 2420f, 1604f)
        val pages = Rect(140f, 90f, 2260f, 1520f)
        val layout = stillCurlLayout(stillCurlSheet(box, pages), stillCurlSpine(1190f, box.width), spread = true, rtl = false)
        assertEquals(Rect(1190f, 90f, 2260f, 1520f), layout.page)
        assertEquals(Rect(140f, 90f, 1190f, 1520f), layout.staying)
        // With no spine from the view, the middle of the view.
        assertEquals(1210f, stillCurlSpine(null, box.width))
    }
}

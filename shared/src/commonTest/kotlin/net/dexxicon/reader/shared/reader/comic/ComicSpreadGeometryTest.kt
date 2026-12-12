package net.dexxicon.reader.shared.reader.comic

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import net.dexxicon.reader.core.common.comic.PanelRect

class ComicSpreadGeometryTest {

    private val landscape = Size(2000f, 1000f)
    private val portrait = Size(1000f, 2000f)

    private fun assertRect(expected: Rect, actual: Rect, tolerance: Float = 0.5f) {
        assertEquals(expected.left, actual.left, tolerance, "left of $actual")
        assertEquals(expected.top, actual.top, tolerance, "top of $actual")
        assertEquals(expected.right, actual.right, tolerance, "right of $actual")
        assertEquals(expected.bottom, actual.bottom, tolerance, "bottom of $actual")
    }

    @Test
    fun aSpreadOfTwoPortraitPagesFillsTheHeightCentred() {
        // Two 0.5-aspect pages make a square spread: 1000x1000 in a 2000x1000 screen.
        val base = spreadBaseRect(landscape, listOf(0.5f, 0.5f), fitWidth = false)
        assertRect(Rect(500f, 0f, 1500f, 1000f), base)
    }

    @Test
    fun theTwoPagesSitFlushWithNoGap() {
        val base = spreadBaseRect(landscape, listOf(0.5f, 0.75f), fitWidth = false)
        val (left, right) = spreadPageRects(base, listOf(0.5f, 0.75f))
        assertEquals(left.right, right.left, 0.01f)
        assertEquals(left.height, right.height, 0.01f)
        assertEquals(0.5f, left.width / left.height, 0.01f)
        assertEquals(0.75f, right.width / right.height, 0.01f)
    }

    @Test
    fun aSpreadTooWideForTheHeightFitsTheWidthInstead() {
        val base = spreadBaseRect(Size(1000f, 1000f), listOf(1f, 1f), fitWidth = false)
        assertRect(Rect(0f, 250f, 1000f, 750f), base)
    }

    @Test
    fun fitWidthStartsATallPageAtItsTop() {
        val base = spreadBaseRect(Size(1000f, 1000f), listOf(0.5f), fitWidth = true)
        assertRect(Rect(0f, 0f, 1000f, 2000f), base)
    }

    @Test
    fun fitWidthCentresAPageShorterThanTheScreen() {
        val base = spreadBaseRect(Size(1000f, 1000f), listOf(2f), fitWidth = true)
        assertRect(Rect(0f, 250f, 1000f, 750f), base)
    }

    @Test
    fun theFittedTransformDrawsTheBaseRect() {
        val base = spreadBaseRect(landscape, listOf(0.5f, 0.5f), fitWidth = false)
        val identity = identityTransform(base).clamped(base, landscape)
        assertRect(base, identity.drawnRect(base))
        assertFalse(identity.isZoomed)
    }

    @Test
    fun pinchZoomKeepsThePointUnderTheFingersStill() {
        val base = spreadBaseRect(portrait, listOf(0.5f), fitWidth = false)
        val focus = Offset(600f, 900f)
        val before = identityTransform(base)
        val after = before.zoomedAbout(2f, focus, base, portrait)
        // The content point under the focus, as a fraction of the content, is unchanged.
        val fractionBefore = (focus.x - before.left) / (base.width * before.scale)
        val fractionAfter = (focus.x - after.left) / (base.width * after.scale)
        assertEquals(fractionBefore, fractionAfter, 0.001f)
        assertEquals(2f, after.scale, 0.001f)
    }

    @Test
    fun zoomIsHeldBetweenFittedAndTheMaximum() {
        val base = spreadBaseRect(portrait, listOf(0.5f), fitWidth = false)
        val centre = Offset(500f, 1000f)
        assertEquals(1f, identityTransform(base).zoomedAbout(0.2f, centre, base, portrait).scale)
        assertEquals(MAX_SPREAD_ZOOM, identityTransform(base).zoomedAbout(50f, centre, base, portrait).scale)
    }

    @Test
    fun panningStopsAtThePageEdge() {
        val base = spreadBaseRect(portrait, listOf(0.5f), fitWidth = false)
        val zoomed = identityTransform(base).zoomedAbout(2f, Offset(500f, 1000f), base, portrait)
        val panned = zoomed.pannedBy(10_000f, 10_000f, base, portrait)
        assertEquals(0f, panned.left, 0.01f)
        assertEquals(0f, panned.top, 0.01f)
        val other = zoomed.pannedBy(-10_000f, -10_000f, base, portrait)
        assertEquals(portrait.width, other.drawnRect(base).right, 0.01f)
        assertEquals(portrait.height, other.drawnRect(base).bottom, 0.01f)
    }

    @Test
    fun aSwipeTurnsThePageOnlyOnceThereIsNothingLeftToPanThatWay() {
        val base = spreadBaseRect(portrait, listOf(0.5f), fitWidth = false)
        assertFalse(identityTransform(base).canPanHorizontally(-10f, base, portrait), "fitted: swipe turns")
        val zoomed = identityTransform(base).zoomedAbout(2f, Offset(500f, 1000f), base, portrait)
        assertTrue(zoomed.canPanHorizontally(-10f, base, portrait))
        assertTrue(zoomed.canPanHorizontally(10f, base, portrait))
        val atLeftEdge = zoomed.pannedBy(10_000f, 0f, base, portrait)
        assertFalse(atLeftEdge.canPanHorizontally(10f, base, portrait), "at the left edge: a right swipe turns")
        assertTrue(atLeftEdge.canPanHorizontally(-10f, base, portrait))
    }

    @Test
    fun aTallFitWidthPageScrollsVertically() {
        val base = spreadBaseRect(Size(1000f, 1000f), listOf(0.5f), fitWidth = true)
        val fitted = identityTransform(base).clamped(base, Size(1000f, 1000f))
        assertTrue(fitted.overflowsVertically(base, Size(1000f, 1000f)))
        assertFalse(fitted.isZoomed)
    }

    @Test
    fun doubleTapZoomsInAndThenBackOut() {
        val base = spreadBaseRect(portrait, listOf(0.5f), fitWidth = false)
        val zoomed = identityTransform(base).doubleTapped(Offset(500f, 1000f), base, portrait)
        assertEquals(DOUBLE_TAP_ZOOM, zoomed.scale, 0.001f)
        val back = zoomed.doubleTapped(Offset(500f, 1000f), base, portrait)
        assertRect(base, back.drawnRect(base))
    }

    @Test
    fun framingAPanelCentresItWhenThereIsRoomToPan() {
        val base = spreadBaseRect(portrait, listOf(0.5f), fitWidth = false)
        // The middle quarter of the page.
        val panel = Rect(0.375f, 0.375f, 0.625f, 0.625f)
        val t = frameTransform(panel, base, portrait)
        val drawn = t.drawnRect(base)
        val panelCentre = Offset(drawn.left + panel.center.x * drawn.width, drawn.top + panel.center.y * drawn.height)
        assertEquals(portrait.width / 2f, panelCentre.x, 0.5f)
        assertEquals(portrait.height / 2f, panelCentre.y, 0.5f)
        assertEquals(3f, t.scale, 0.001f) // capped
    }

    @Test
    fun framingACornerPanelKeepsThePageAgainstTheScreenEdge() {
        val base = spreadBaseRect(portrait, listOf(0.5f), fitWidth = false)
        val t = frameTransform(Rect(0f, 0f, 0.5f, 0.3f), base, portrait)
        assertEquals(0f, t.left, 0.01f)
        assertEquals(0f, t.top, 0.01f)
    }

    @Test
    fun panelsOfASpreadAreInReadingOrderAcrossBothPages() {
        val leftHalf = PanelRect(0f, 0f, 0.5f, 1f)
        val rightHalf = PanelRect(0.5f, 0f, 1f, 1f)
        val panels = spreadPanels(
            pages = listOf(1, 2),
            aspectOf = { 0.5f },
            panelsOf = { listOf(leftHalf, rightHalf) },
            rightToLeft = false,
        )
        assertEquals(4, panels.size)
        // Page 1 sits on the left half of the spread, page 2 on the right.
        assertEquals(0f, panels[0].left, 0.001f)
        assertEquals(0.25f, panels[1].left, 0.001f)
        assertEquals(0.5f, panels[2].left, 0.001f)
        assertEquals(0.75f, panels[3].left, 0.001f)
    }

    @Test
    fun rightToLeftPutsTheLeadingPageOnTheRightAndReadsItFirst() {
        val whole = PanelRect(0f, 0f, 1f, 1f)
        val panels = spreadPanels(
            pages = listOf(1, 2),
            aspectOf = { 0.5f },
            panelsOf = { page -> if (page == 1) listOf(whole) else listOf(whole) },
            rightToLeft = true,
        )
        assertEquals(0.5f, panels[0].left, 0.001f) // page 1: right half, first
        assertEquals(0f, panels[1].left, 0.001f) // page 2: left half
    }

    @Test
    fun aPageWithoutPanelsIsFramedWholeBesideOneThatHasThem() {
        val halves = listOf(PanelRect(0f, 0f, 1f, 0.5f), PanelRect(0f, 0.5f, 1f, 1f))
        fun panels(of: Map<Int, List<PanelRect>>) =
            spreadPanels(listOf(1, 2), aspectOf = { 0.5f }, panelsOf = { of[it].orEmpty() }, rightToLeft = false)
        val found = panels(mapOf(1 to halves))
        assertEquals(3, found.size)
        assertRect(Rect(0.5f, 0f, 1f, 1f), found[2])
        assertEquals(emptyList(), panels(emptyMap()), "neither page has panels")
    }

    @Test
    fun aDoubleTapFindsThePanelUnderTheFinger() {
        val panels = listOf(Rect(0f, 0f, 0.5f, 0.5f), Rect(0.5f, 0f, 1f, 0.5f), Rect(0f, 0.5f, 1f, 1f))
        val drawn = Rect(100f, 0f, 1100f, 1000f) // a spread drawn 1000 wide, 100 in from the left
        assertEquals(0, panelAt(Offset(200f, 200f), panels, drawn))
        assertEquals(1, panelAt(Offset(900f, 200f), panels, drawn))
        assertEquals(2, panelAt(Offset(600f, 900f), panels, drawn))
    }

    @Test
    fun aDoubleTapOffEveryPanelFindsNone() {
        val panels = listOf(Rect(0.1f, 0.1f, 0.45f, 0.9f), Rect(0.55f, 0.1f, 0.9f, 0.9f))
        val drawn = Rect(0f, 0f, 1000f, 1000f)
        assertEquals(-1, panelAt(Offset(500f, 500f), panels, drawn), "the gutter")
        assertEquals(-1, panelAt(Offset(-50f, 500f), panels, drawn), "off the page")
        assertEquals(-1, panelAt(Offset(500f, 500f), emptyList(), drawn), "no panels found")
        assertEquals(-1, panelAt(Offset(500f, 500f), panels, Rect.Zero), "nothing drawn yet")
    }

    @Test
    fun aDoubleTapFollowsTheZoomedSpread() {
        val panels = listOf(Rect(0f, 0f, 0.5f, 1f), Rect(0.5f, 0f, 1f, 1f))
        // Zoomed so the right half of the spread fills the screen.
        val drawn = Rect(-1000f, 0f, 1000f, 2000f)
        assertEquals(1, panelAt(Offset(100f, 500f), panels, drawn))
    }

    @Test
    fun whereADoubleTapLandsOnOverlappingPanelsTheSmallestWins() {
        val panels = listOf(Rect(0f, 0f, 1f, 1f), Rect(0.4f, 0.4f, 0.6f, 0.6f))
        assertEquals(1, panelAt(Offset(500f, 500f), panels, Rect(0f, 0f, 1000f, 1000f)))
    }

    @Test
    fun pagesOfDifferentWidthsTakeTheirShareOfTheSpread() {
        val whole = PanelRect(0f, 0f, 1f, 1f)
        val panels = spreadPanels(
            pages = listOf(1, 2),
            aspectOf = { page -> if (page == 1) 0.5f else 1.5f },
            panelsOf = { listOf(whole) },
            rightToLeft = false,
        )
        assertEquals(0.25f, panels[0].right, 0.001f)
        assertEquals(0.25f, panels[1].left, 0.001f)
        assertEquals(1f, panels[1].right, 0.001f)
    }
}

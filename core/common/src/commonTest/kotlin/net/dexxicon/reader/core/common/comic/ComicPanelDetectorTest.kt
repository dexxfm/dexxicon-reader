package net.dexxicon.reader.core.common.comic

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ComicPanelDetectorTest {

    private val white = 0xFFFFFFFF.toInt()
    private val black = 0xFF000000.toInt()
    private val grey = 0xFF808080.toInt()

    /** A plain ARGB canvas: [fill] it, then [rect] solid rectangles onto it. */
    private class Page(val width: Int, val height: Int, background: Int) {
        val pixels = IntArray(width * height) { background }

        fun rect(left: Int, top: Int, right: Int, bottom: Int, color: Int) {
            for (y in top until bottom) for (x in left until right) pixels[y * width + x] = color
        }
    }

    // left, top, right, bottom — a 2x2 grid of black panels on a white 400x600 page.
    private val panelRects = listOf(
        intArrayOf(20, 20, 180, 280),
        intArrayOf(220, 20, 380, 280),
        intArrayOf(20, 320, 180, 580),
        intArrayOf(220, 320, 380, 580),
    )

    private fun fourPanelPage(scale: Int = 1, offsetX: Int = 0, width: Int = 400 * scale, background: Int = white): Page =
        Page(width, 600 * scale, background).apply {
            if (offsetX > 0) rect(offsetX, 0, offsetX + 400 * scale, 600 * scale, white)
            panelRects.forEach { (l, t, r, b) -> rect(offsetX + l * scale, t * scale, offsetX + r * scale, b * scale, black) }
        }

    private fun detect(page: Page, rightToLeft: Boolean = false) =
        ComicPanelDetector.detectPanels(page.pixels, page.width, page.height, rightToLeft)

    @Test
    fun findsA2x2GridInTopToBottomLeftToRightOrder() {
        val panels = detect(fourPanelPage())

        assertEquals(4, panels.size)
        assertTrue(panels[0].left < panels[1].left)
        assertTrue(panels[0].top < panels[2].top)
        assertTrue(panels[1].top < panels[3].top)
        assertTrue(panels[2].left < panels[3].left)
        panels.forEach { p ->
            assertTrue(p.left >= 0f && p.top >= 0f && p.right <= 1f && p.bottom <= 1f, "not a page fraction: $p")
        }
    }

    @Test
    fun panelsLandWhereTheyWereDrawn() {
        val panels = detect(fourPanelPage())

        // Top-left panel is (20,20)-(180,280) on a 400x600 page.
        val first = panels[0]
        assertEquals(20f / 400, first.left, 0.02f)
        assertEquals(20f / 600, first.top, 0.02f)
        assertEquals(180f / 400, first.right, 0.02f)
        assertEquals(280f / 600, first.bottom, 0.02f)
    }

    @Test
    fun rightToLeftReversesOrderWithinEachRowNotTheRowOrder() {
        val ltr = detect(fourPanelPage(), rightToLeft = false)
        val rtl = detect(fourPanelPage(), rightToLeft = true)

        assertEquals(4, rtl.size)
        assertTrue(rtl[0].left > rtl[1].left)
        assertTrue(rtl[2].left > rtl[3].left)
        assertTrue(rtl[0].top < rtl[2].top)
        assertEquals(ltr[1], rtl[0])
        assertEquals(ltr[0], rtl[1])
    }

    @Test
    fun aPageWithNoGuttersReturnsNoPanels() {
        assertTrue(detect(Page(400, 600, grey)).isEmpty())
    }

    @Test
    fun aSingleFullBleedPanelIsNotTreatedAsMultiplePanels() {
        val page = Page(400, 600, white).apply { rect(10, 10, 390, 590, black) }

        assertTrue(detect(page).isEmpty())
    }

    /** A reader-view snapshot letterboxes the page against a solid fill; the panels must
     * still be found, at fractions of the whole snapshot. */
    @Test
    fun pillarboxedPageStillFindsItsPanelsAtTheRightPosition() {
        val margin = 200
        val page = fourPanelPage(offsetX = margin, width = 400 + margin * 2, background = black)

        val panels = detect(page)

        assertEquals(4, panels.size)
        val pageLeft = margin / page.width.toFloat()
        val pageRight = (margin + 400) / page.width.toFloat()
        panels.forEach { p ->
            assertTrue(p.left >= pageLeft - 0.02f && p.right <= pageRight + 0.02f, "outside the page: $p")
        }
    }

    /** A full-resolution scan (here 2000x3000) is shrunk to the analysis size first; the thin
     * gutters must survive that and the fractions must not change. */
    @Test
    fun aLargePageIsDownsampledAndGivesTheSameFractions() {
        val small = detect(fourPanelPage())
        val large = detect(fourPanelPage(scale = 5))

        assertEquals(4, large.size)
        small.zip(large).forEach { (s, l) ->
            assertEquals(s.left, l.left, 0.01f)
            assertEquals(s.top, l.top, 0.01f)
            assertEquals(s.right, l.right, 0.01f)
            assertEquals(s.bottom, l.bottom, 0.01f)
        }
    }

    /** A bordered panel, white inside like the page, with [art] in the middle of it. */
    private fun Page.paleArt(left: Int, top: Int, right: Int, bottom: Int, vararg art: IntArray) {
        rect(left, top, right, bottom, black)
        rect(left + 2, top + 2, right - 2, bottom - 2, white)
        art.forEach { (l, t, r, b) -> rect(l, t, r, b, grey) }
    }

    /** issue #621 — the plain sides of a pale panel belong to it; they aren't gutters. */
    @Test
    fun aPalePanelKeepsItsWholeFrame() {
        val page = Page(400, 600, white).apply {
            rect(20, 20, 180, 280, black)
            paleArt(220, 20, 380, 280, intArrayOf(270, 60, 330, 240))
            // Full width, with art at its left and right and nothing between.
            paleArt(20, 320, 380, 580, intArrayOf(40, 360, 140, 560), intArrayOf(260, 360, 360, 560))
        }

        val panels = detect(page)

        assertEquals(3, panels.size)
        assertEquals(220f / 400, panels[1].left, 0.01f)
        assertEquals(380f / 400, panels[1].right, 0.01f)
        assertEquals(20f / 400, panels[2].left, 0.01f)
        assertEquals(380f / 400, panels[2].right, 0.01f)
    }

    @Test
    fun aPalePanelIsNotCutBetweenItsTextAndItsArt() {
        val page = Page(400, 600, white).apply {
            // Its sides line up with the panels below, nearly the height of the page.
            paleArt(10, 10, 390, 350, intArrayOf(60, 30, 340, 90), intArrayOf(60, 190, 340, 330))
            rect(10, 358, 390, 460, black)
            rect(10, 468, 390, 590, black)
        }

        val panels = detect(page)

        assertEquals(3, panels.size)
        assertEquals(10f / 600, panels[0].top, 0.01f)
        assertEquals(350f / 600, panels[0].bottom, 0.01f)
    }

    @Test
    fun aLineAroundThePageDoesNotHideItsPanels() {
        val page = Page(440, 640, white).apply {
            paleArt(6, 6, 434, 634)
            panelRects.forEach { (l, t, r, b) -> rect(l + 20, t + 20, r + 20, b + 20, black) }
        }

        assertEquals(4, detect(page).size)
    }

    @Test
    fun tooFewPixelsForTheStatedSizeReturnsNoPanels() {
        assertTrue(ComicPanelDetector.detectPanels(IntArray(10), 400, 600).isEmpty())
        assertTrue(ComicPanelDetector.detectPanels(IntArray(0), 0, 0).isEmpty())
    }
}

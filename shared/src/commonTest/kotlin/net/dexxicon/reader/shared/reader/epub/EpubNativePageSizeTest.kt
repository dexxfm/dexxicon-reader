package net.dexxicon.reader.shared.reader.epub

import kotlin.math.round
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** issue #864 — on iOS, Readium's page view is a whole number of points wide, so a chapter's last page turns on. */
class EpubNativePageSizeTest {
    /** WebKit's columns are whole CSS pixels (points) wide. */
    private fun columnWidth(viewWidth: Double) = round(viewWidth)

    /**
     * Readium Swift's `EPUBReflowableSpreadView.go(to:)`: it turns within the chapter (returning
     * true) while the next page's start, in steps of the view's width, is short of the content's end.
     * False means the navigator goes on to the next chapter.
     */
    private fun readiumTurnsWithinChapter(viewWidth: Double, offset: Double, contentWidth: Double): Boolean {
        val target = round((offset + viewWidth) / viewWidth) * viewWidth
        return target >= 0 && target < contentWidth
    }

    /** From the last page of an 8-page chapter laid out in a view [viewWidth] wide. */
    private fun turnsWithinFromLastPage(viewWidth: Double, pages: Int = 8): Boolean {
        val content = pages * columnWidth(viewWidth)
        // The last page: scrolled as far as the content goes.
        return readiumTurnsWithinChapter(viewWidth, content - viewWidth, content)
    }

    @Test
    fun aFractionalWidthLeavesTheLastPageStuck() {
        // What the iPhone Duo's outer screen gave the page: 320.67 points, columns of 321.
        assertTrue(turnsWithinFromLastPage(320.0 + 2.0 / 3.0))
    }

    @Test
    fun wholePointsLetTheLastPageGoOnToTheNextChapter() {
        val (width, _) = epubNativePageSize(320.0 + 2.0 / 3.0, 610.0)
        assertEquals(320.0, width)
        assertFalse(turnsWithinFromLastPage(width))
        for (pages in 1..40) assertFalse(turnsWithinFromLastPage(width, pages), "$pages pages")
    }

    @Test
    fun everyPageBeforeTheLastStillTurnsWithinTheChapter() {
        val (width, _) = epubNativePageSize(320.4, 610.0)
        val content = 8 * columnWidth(width)
        for (page in 0 until 7) {
            assertTrue(readiumTurnsWithinChapter(width, page * width, content), "page ${page + 1}")
        }
    }

    @Test
    fun sizesAreCutDownToWholePoints() {
        assertEquals(320.0 to 609.0, epubNativePageSize(320.6667, 609.3333))
        assertEquals(402.0 to 874.0, epubNativePageSize(402.0, 874.0))
        // Floating-point error just under a whole point doesn't cost the page a point.
        assertEquals(321.0 to 610.0, epubNativePageSize(320.9999999999, 610.0))
        assertEquals(0.0 to 0.0, epubNativePageSize(0.0, -1.0))
    }
}

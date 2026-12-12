package net.dexxicon.reader.shared.reader.epub

import kotlin.test.Test
import kotlin.test.assertEquals

/** issue #699 — the page is drawn between the controls while they show, with the same text on it. */
class EpubPageZoomTest {
    private val margins = EpubMarginGeometry(40f, 50f, 40f, 50f, 0.0, spread = false)
    private fun near(expected: Float, actual: Float) = assertEquals(expected, actual, 0.01f)

    @Test
    fun nothingCoveredLeavesThePageAlone() {
        assertEquals(EpubPageZoom.None, epubPageZoom(margins, 800f, 1000f, 0f, 0f))
        assertEquals(margins, margins.zoomed(EpubPageZoom.None, 800f, 1000f))
    }

    @Test
    fun theWholePageFitsBetweenTheControlsAndStaysCentred() {
        val zoom = epubPageZoom(margins, 800f, 1000f, coveredTop = 80f, coveredBottom = 120f)
        near(0.8f, zoom.scale)
        val around = margins.zoomed(zoom, 800f, 1000f)
        // The page's own margins shrink with it: 80 + 0.8 * 50, and 120 + 0.8 * 50.
        near(120f, around.top)
        near(160f, around.bottom)
        // 800 wide drawn at 640: 80 either side, and 0.8 * 40 of margin.
        near(112f, around.left)
        near(112f, around.right)
    }

    @Test
    fun unevenMarginsKeepTheirSides() {
        val uneven = margins.copy(left = 100f, right = 0f)
        val around = uneven.zoomed(epubPageZoom(uneven, 800f, 1000f, 80f, 120f), 800f, 1000f)
        near(160f, around.left)
        near(80f, around.right)
    }

    @Test
    fun aTapOnTheSmallerPageIsWhereItIsOnTheScreen() {
        // At 2 px to a dp: the page is 1600 px wide, drawn 1280 wide from 160 in.
        val zoom = epubPageZoom(margins.copy(left = 0f, right = 0f), 800f, 1000f, 80f, 120f)
        near(160f, zoom.screenX(0f, density = 2f))
        near(800f, zoom.screenX(800f, density = 2f))
        near(1440f, zoom.screenX(1600f, density = 2f))
    }

    @Test
    fun aVeryLowWindowStillShowsAPage() {
        near(0.3f, epubPageZoom(margins, 800f, 200f, 100f, 100f).scale)
        near(1f, epubPageZoom(margins, 800f, 1000f, -5f, 0f).scale)
    }
}

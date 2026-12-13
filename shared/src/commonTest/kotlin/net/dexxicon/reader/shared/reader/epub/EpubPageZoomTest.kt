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
        // At 2 px to a dp, 1600 px across: the page is drawn 1280 wide from 160 in, its view
        // (1440 wide inside the margins) from 160 + 0.8 * 80.
        val zoom = epubPageZoom(margins, 800f, 1000f, 80f, 120f)
        near(224f / 1600, epubTapPosition(margins, zoom, 0f, 1440f, density = 2f))
        near(0.5f, epubTapPosition(margins, zoom, 720f, 1440f, density = 2f))
        near(1376f / 1600, epubTapPosition(margins, zoom, 1440f, 1440f, density = 2f))
    }

    @Test
    fun marginsDoNotWidenTheSideZones() {
        // A phone 400 wide with 20 of margin each side: a tap 25% across is 80 into the text.
        val phone = margins.copy(left = 20f, right = 20f)
        near(0.25f, epubTapPosition(phone, EpubPageZoom.None, 80f, 360f))
        near(0.75f, epubTapPosition(phone, EpubPageZoom.None, 280f, 360f))
    }

    /** issue #715 — the small player stays while the controls are hidden, and covered the last line. */
    @Test
    fun withTheControlsHiddenTheTextEndsAboveTheSmallPlayer() {
        val zoom = epubPageZoomAbovePill(margins, 800f, 1000f, pillTop = 910f)
        // The text ended 950 down; the player starts at 910, and 8 stay free above it.
        near(902f, 950f * zoom.scale)
        val around = margins.zoomed(zoom, 800f, 1000f)
        near(902f, 1000f - around.bottom)
        near(around.left, around.right)
    }

    @Test
    fun aPlayerInTheMarginUnderTheTextLeavesThePageAlone() {
        val tall = margins.copy(bottom = 120f)
        assertEquals(EpubPageZoom.None, epubPageZoomAbovePill(tall, 800f, 1000f, pillTop = 910f))
        // An iPhone's page also leaves the home indicator's space free: the text ends at 916.
        near(902f, 916f * epubPageZoomAbovePill(margins, 800f, 1000f, pillTop = 910f, underText = 34f).scale)
    }

    @Test
    fun aVeryLowWindowStillShowsAPage() {
        near(0.3f, epubPageZoom(margins, 800f, 200f, 100f, 100f).scale)
        near(1f, epubPageZoom(margins, 800f, 1000f, -5f, 0f).scale)
    }
}

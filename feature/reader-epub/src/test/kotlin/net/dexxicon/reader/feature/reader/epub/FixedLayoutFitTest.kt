package net.dexxicon.reader.feature.reader.epub

import com.google.common.truth.Truth.assertThat
import org.junit.Test

/**
 * issue #479 — the numbers from the landscape tablet the bug was found on (pixels): a reader area
 * 2560 × 1360, a 600 × 900 page laid out by Readium at its slot's width and centred top to bottom.
 */
class FixedLayoutFitTest {

    /** Where an edge at [edge] lands once drawn at [scale] about [pivot]. */
    private fun landed(edge: Float, pivot: Float, scale: Float) = edge + pivot * (1 - scale)

    @Test
    fun `a page alone fits the height and stays centred`() {
        // Full width: 2560 × 3840, so it hangs 1240 above and below the 1360 slot.
        val fit = fixedPageFit(2560, 1360, left = 0, top = -1240, width = 2560, height = 3840, side = PageSide.ALONE)
        assertThat(fit.scale).isWithin(1e-4f).of(1360f / 3840)
        val top = landed(-1240f, fit.pivotY, fit.scale)
        val left = landed(0f, fit.pivotX, fit.scale)
        assertThat(top).isWithin(0.5f).of(0f)
        assertThat(top + 3840 * fit.scale).isWithin(0.5f).of(1360f)
        // 2560 × 0.354 ≈ 907 wide, centred: as much space on either side.
        assertThat(left).isWithin(0.5f).of((2560 - 2560 * fit.scale) / 2)
    }

    @Test
    fun `a spread's pages fit the height and meet in the middle`() {
        // Each half: 1280 × 1920, hanging 280 above and below.
        val leftPage = fixedPageFit(2560, 1360, left = 0, top = -280, width = 1280, height = 1920, side = PageSide.LEFT)
        val rightPage = fixedPageFit(2560, 1360, left = 1280, top = -280, width = 1280, height = 1920, side = PageSide.RIGHT)
        assertThat(leftPage.scale).isWithin(1e-4f).of(1360f / 1920)
        // The left page's right edge and the right page's left edge stay at 1280.
        assertThat(landed(0f, leftPage.pivotX, leftPage.scale) + 1280 * leftPage.scale).isWithin(0.5f).of(1280f)
        assertThat(landed(1280f, rightPage.pivotX, rightPage.scale)).isWithin(0.5f).of(1280f)
        for (page in listOf(leftPage, rightPage)) {
            assertThat(landed(-280f, page.pivotY, page.scale)).isWithin(0.5f).of(0f)
        }
    }

    @Test
    fun `a page that already fits is drawn as laid out`() {
        // A phone held upright: 1080 wide, the page 1620 tall in a 2100 slot.
        val fit = fixedPageFit(1080, 2100, left = 0, top = 240, width = 1080, height = 1620, side = PageSide.ALONE)
        assertThat(fit.scale).isEqualTo(1f)
        assertThat(fixedPageFit(1080, 1620, 0, 0, 1080, 1620, PageSide.ALONE).scale).isEqualTo(1f)
    }

    @Test
    fun `nothing laid out yet is left alone`() {
        assertThat(fixedPageFit(0, 0, 0, 0, 1280, 1920, PageSide.LEFT).scale).isEqualTo(1f)
    }
}

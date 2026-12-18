package net.dexxicon.reader.core.designsystem.component

import androidx.compose.ui.geometry.Rect
import com.google.common.truth.Truth.assertThat
import org.junit.Test

/** issue #805 — how a curl follows the finger, forwards, backwards and for manga. */
class PageCurlStateTest {
    private val page = Rect(0f, 0f, 1000f, 1500f)

    @Test
    fun goingForwardTheCornerFollowsTheFinger() {
        val curl = PageCurlState()
        curl.begin(page, freeEdgeRight = true, backward = false, grabY = 1450f)
        assertThat(curl.active).isTrue()
        assertThat(curl.progress).isEqualTo(0f)
        curl.drag(-500f, 0f)
        // Half the page's width is a quarter of the whole turn (the corner goes two widths).
        assertThat(curl.progress).isWithin(1e-4f).of(0.25f)
        val fold = curl.fold(maxRadius = 48f)
        assertThat(fold.curling).isTrue()
        // Lifted leftwards: the fold faces right, towards the free edge.
        assertThat(fold.dirX).isGreaterThan(0.9f)
    }

    @Test
    fun goingBackThePageLiesTurnedOverAndComesBackWithTheFold() {
        val curl = PageCurlState()
        curl.begin(page, freeEdgeRight = true, backward = true, grabY = 750f)
        assertThat(curl.progress).isEqualTo(1f)
        // Dragging right lays it back down; the fold follows the finger, twice as fast as the corner would.
        curl.drag(250f, 0f)
        assertThat(curl.progress).isWithin(1e-4f).of(0.75f)
        curl.drag(-100f, 0f)
        assertThat(curl.progress).isEqualTo(1f)
    }

    @Test
    fun goingBackAPageTurnedOverInViewFollowsTheFingerLikeGoingForward() {
        val curl = PageCurlState()
        curl.begin(page, freeEdgeRight = true, backward = true, grabY = 750f, turnedInView = true)
        curl.drag(500f, 0f)
        assertThat(curl.progress).isWithin(1e-4f).of(0.75f)
    }

    @Test
    fun mangaTurnsFromTheLeftEdge() {
        val curl = PageCurlState()
        curl.begin(page, freeEdgeRight = false, backward = false, grabY = 1450f)
        assertThat(curl.spineX).isEqualTo(1000f)
        // Dragging left is the wrong way for manga.
        curl.drag(-300f, 0f)
        assertThat(curl.progress).isEqualTo(0f)
        curl.drag(500f, 0f)
        assertThat(curl.progress).isWithin(1e-4f).of(0.25f)
        val fold = curl.fold(maxRadius = 48f)
        // Mirrored: the fold faces left, towards the free edge.
        assertThat(fold.dirX).isLessThan(-0.9f)
    }

    @Test
    fun grabbedMidEdgeTheFoldStaysUpright() {
        val curl = PageCurlState()
        curl.begin(page, freeEdgeRight = true, backward = false, grabY = 750f)
        curl.drag(-400f, 300f)
        val fold = curl.fold(maxRadius = 48f)
        assertThat(fold.dirY).isWithin(1e-4f).of(0f)
    }

    @Test
    fun grabbedAtACornerTheFoldTiltsWithTheFinger() {
        val curl = PageCurlState()
        curl.begin(page, freeEdgeRight = true, backward = false, grabY = 1480f)
        curl.drag(-400f, -200f)
        val fold = curl.fold(maxRadius = 48f)
        assertThat(fold.dirY).isGreaterThan(0.1f)
    }

    @Test
    fun endingStopsTheDrawing() {
        val curl = PageCurlState()
        curl.begin(page, freeEdgeRight = true, backward = false, grabY = null)
        curl.end()
        assertThat(curl.active).isFalse()
    }

    /** A page grabbed at its bottom corner, the finger moved ([dx], [dy]). */
    private fun curlAt(dx: Float, dy: Float): CurlFold {
        val curl = PageCurlState()
        curl.begin(page, freeEdgeRight = true, backward = false, grabY = 1450f)
        curl.drag(dx, dy)
        return curl.fold(maxRadius = 48f)
    }

    /** issue #807 — the part of the page lifted off the flat: its points `s` > 0 from the fold. */
    private fun lifted(fold: CurlFold, x: Float, y: Float) = (x - fold.axisX) * fold.dirX + (y - fold.axisY) * fold.dirY > 0f

    @Test
    fun aBottomCornerPulledBelowThePageSlidesAlongItsEdge() {
        // issue #807 — the owner's PDF: the bottom corner, the finger dipping a few pixels down.
        val level = curlAt(-40f, 0f)
        val levelAxis = level.axisX
        val dipped = curlAt(-40f, 8f)
        // The fold stays upright where it was, rather than swinging round to turn the top of the page.
        assertThat(dipped.dirY).isWithin(1e-4f).of(0f)
        assertThat(dipped.axisX).isWithin(1e-3f).of(levelAxis)
        assertThat(lifted(dipped, 990f, 10f)).isTrue()
        assertThat(lifted(dipped, 500f, 10f)).isFalse()
    }

    @Test
    fun aTopCornerPulledAboveThePageSlidesAlongItsEdge() {
        val curl = PageCurlState()
        curl.begin(page, freeEdgeRight = true, backward = false, grabY = 30f)
        curl.drag(-300f, -60f)
        val fold = curl.fold(maxRadius = 48f)
        assertThat(fold.dirY).isWithin(1e-4f).of(0f)
        // The bottom of the page beyond the fold is lifted with the rest of the strip, not left behind.
        assertThat(lifted(fold, 990f, 1490f)).isTrue()
    }

    @Test
    fun goingBackPastTheStartWithTheCornerDownNeverTurnsThePage() {
        val curl = PageCurlState()
        curl.begin(page, freeEdgeRight = true, backward = false, grabY = 1450f)
        // Dragged right (back past where it started) and down.
        curl.drag(30f, 20f)
        val fold = curl.fold(maxRadius = 48f)
        // Nothing is lifted: the page lies flat rather than flipping over its bottom edge.
        assertThat(fold.curling && lifted(fold, 500f, 750f)).isFalse()
    }

    @Test
    fun aCornerPulledAsFarAsItGoesKeepsTheSpineDown() {
        val curl = PageCurlState()
        curl.begin(page, freeEdgeRight = true, backward = false, grabY = 1450f)
        // Up and far to the left: the corner is held a page's width from the spine's bottom corner.
        curl.drag(-1500f, -1400f)
        val fold = curl.fold(maxRadius = 48f)
        assertThat(fold.curling).isTrue()
        for (y in floatArrayOf(0f, 1500f)) {
            val s = (0f - fold.axisX) * fold.dirX + (y - fold.axisY) * fold.dirY
            assertThat(s).isAtMost(1e-2f)
        }
    }

    @Test
    fun aCornerJustLiftedTiltsLessThanTheFinger() {
        // A tall page: the fold is as long as the page is high, so a small tilt swings its far end a long way.
        val tall = Rect(0f, 0f, 900f, 2300f)
        val curl = PageCurlState()
        curl.begin(tall, freeEdgeRight = true, backward = false, grabY = 30f)
        curl.drag(-100f, 10f)
        val early = curl.fold(maxRadius = 48f)
        // The corner has come 100 px of the 575 it takes to follow fully: it drops 100/575 of the 10 px.
        assertThat(-early.dirY).isWithin(2e-3f).of(10f * 100f / 575f / 100f)
        curl.drag(-700f, 70f)
        val later = curl.fold(maxRadius = 48f)
        // Far enough in, the corner follows the finger fully again.
        assertThat(-later.dirY / later.dirX).isWithin(1e-3f).of(70f / 700f)
    }

    @Test
    fun shadowsFallOnlyOnPaper() {
        // A page on its own: nothing past its spine, above or below it.
        assertThat(shadowBounds(page, spine = 0f, overSpine = false)).isEqualTo(page)
        // A page turning over onto the facing page of a spread: that page too.
        assertThat(shadowBounds(page, spine = 0f, overSpine = true)).isEqualTo(Rect(-1000f, 0f, 1000f, 1500f))
    }
}

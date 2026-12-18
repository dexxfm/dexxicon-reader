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
}

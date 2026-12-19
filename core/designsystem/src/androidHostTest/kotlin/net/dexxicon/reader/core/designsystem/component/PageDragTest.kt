package net.dexxicon.reader.core.designsystem.component

import com.google.common.truth.Truth.assertThat
import org.junit.Test
import kotlin.math.cos
import kotlin.math.sin

/** issue #854 — a slanting drag curls the page; a drag past the slop is never a tap. */
class PageDragTest {
    private val slop = 16f

    /** A drag [length] long at [degrees] from level; leftwards when [left]. */
    private fun at(degrees: Double, length: Float = 100f, left: Boolean = true, up: Boolean = true): PageDrag {
        val radians = Math.toRadians(degrees)
        val dx = (length * cos(radians)).toFloat() * (if (left) -1f else 1f)
        val dy = (length * sin(radians)).toFloat() * (if (up) -1f else 1f)
        return pageDrag(dx, dy, slop)
    }

    @Test
    fun withinTheSlopNothingIsDecided() {
        assertThat(pageDrag(0f, 0f, slop)).isEqualTo(PageDrag.UNDECIDED)
        assertThat(pageDrag(10f, 10f, slop)).isEqualTo(PageDrag.UNDECIDED)
        assertThat(pageDrag(0f, -16f, slop)).isEqualTo(PageDrag.UNDECIDED)
        assertThat(pageDrag(-16f, 0f, slop)).isEqualTo(PageDrag.UNDECIDED)
    }

    @Test
    fun movingPastTheSlopInAnyDirectionIsADrag() {
        // Diagonally: neither part is past the slop on its own, together they are.
        assertThat(movedPastSlop(12f, 12f, slop)).isTrue()
        assertThat(movedPastSlop(0f, 17f, slop)).isTrue()
        assertThat(movedPastSlop(-17f, 0f, slop)).isTrue()
        assertThat(movedPastSlop(11f, 11f, slop)).isFalse()
        assertThat(pageDrag(12f, 12f, slop)).isNotEqualTo(PageDrag.UNDECIDED)
    }

    @Test
    fun levelAndSlantingDragsUpTo60DegreesTurnThePageBothWays() {
        for (degrees in listOf(0.0, 20.0, 35.0, 45.0, 50.0, 55.0, 59.5)) {
            for (left in listOf(true, false)) {
                for (up in listOf(true, false)) {
                    assertThat(at(degrees, left = left, up = up)).isEqualTo(PageDrag.TURN)
                }
            }
        }
    }

    @Test
    fun steeperDragsAreLeftToThePage() {
        for (degrees in listOf(60.5, 70.0, 80.0, 90.0)) {
            for (left in listOf(true, false)) {
                for (up in listOf(true, false)) {
                    assertThat(at(degrees, left = left, up = up)).isEqualTo(PageDrag.OTHER)
                }
            }
        }
    }

    @Test
    fun aSlideStillWantsAClearlySidewaysDrag() {
        assertThat(slideDrag(-30f, 5f, slop)).isEqualTo(PageDrag.TURN)
        // 45 degrees: up or down, as before #854.
        assertThat(slideDrag(-30f, 30f, slop)).isEqualTo(PageDrag.OTHER)
        assertThat(slideDrag(10f, 3f, slop)).isEqualTo(PageDrag.UNDECIDED)
    }
}

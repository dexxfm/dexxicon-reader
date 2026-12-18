package net.dexxicon.reader.core.designsystem.component

import com.google.common.truth.Truth.assertThat
import kotlin.math.PI
import kotlin.math.hypot
import kotlin.math.sin
import org.junit.Test

/** issue #805 — where a curling page folds, and when and how fast it finishes once let go. */
class PageCurlGeometryTest {
    private val fold = CurlFold()

    /** Where a point of the page at distance [s] from the fold, along the lift, lands on screen. */
    private fun landsAt(s: Float, radius: Float): Float = when {
        s < 0f -> s
        s <= PI.toFloat() * radius -> radius * sin(s / radius)
        else -> PI.toFloat() * radius - s
    }

    @Test
    fun aPageNotYetMovedLiesFlat() {
        computeCurlFold(fold, 1000f, 1500f, 1000f, 1500f, -1000f, 1500f, maxRadius = 48f)
        assertThat(fold.curling).isFalse()
        assertThat(fold.radius).isEqualTo(0f)
    }

    @Test
    fun theLiftedCornerLandsUnderTheFinger() {
        // Bottom-right corner of a 1000-wide page dragged to (600, 1400).
        computeCurlFold(fold, 1000f, 1500f, 600f, 1400f, -1000f, 1500f, maxRadius = 48f)
        assertThat(fold.curling).isTrue()
        // The corner's distance from the fold, measured along the lift, rolls round the tube
        // and back: it must come back to where the finger is.
        val s = (1000f - fold.axisX) * fold.dirX + (1500f - fold.axisY) * fold.dirY
        val fingerFromAxis = (600f - fold.axisX) * fold.dirX + (1400f - fold.axisY) * fold.dirY
        assertThat(landsAt(s, fold.radius)).isWithin(0.5f).of(fingerFromAxis)
        // The fold runs at right angles to the drag.
        assertThat(hypot(fold.dirX, fold.dirY)).isWithin(1e-4f).of(1f)
        assertThat(fold.dirX).isWithin(1e-3f).of(400f / hypot(400f, 100f))
    }

    @Test
    fun theTubeGrowsFromNothingAndShrinksBeforeLanding() {
        computeCurlFold(fold, 1000f, 1500f, 990f, 1500f, -1000f, 1500f, maxRadius = 48f)
        val justLifted = fold.radius
        computeCurlFold(fold, 1000f, 1500f, 0f, 1500f, -1000f, 1500f, maxRadius = 48f)
        val halfway = fold.radius
        computeCurlFold(fold, 1000f, 1500f, -990f, 1500f, -1000f, 1500f, maxRadius = 48f)
        val landing = fold.radius
        assertThat(justLifted).isWithin(0.01f).of(10f / PI.toFloat())
        assertThat(halfway).isEqualTo(48f)
        assertThat(landing).isWithin(0.01f).of(10f / PI.toFloat())
        assertThat(fold.strength).isLessThan(0.1f)
    }

    @Test
    fun mirroringTurnsTheFoldTheOtherWay() {
        computeCurlFold(fold, 1000f, 1500f, 600f, 1500f, -1000f, 1500f, maxRadius = 48f)
        val axis = fold.axisX
        val dir = fold.dirX
        fold.mirrorAbout(500f)
        assertThat(fold.axisX).isWithin(1e-3f).of(1000f - axis)
        assertThat(fold.dirX).isEqualTo(-dir)
    }

    @Test
    fun aCornerCantBePulledFurtherThanThePageReaches() {
        // Spine on the left at x = 0, page 1000 x 1500, bottom corner grabbed.
        val held = constrainCorner(-1500f, 2500f, spineX = 0f, nearY = 1500f, farY = 0f, width = 1000f, height = 1500f)
        assertThat(hypot(held.x - 0f, held.y - 1500f)).isAtMost(1000.01f)
        assertThat(hypot(held.x - 0f, held.y - 0f)).isAtMost(hypot(1000f, 1500f) + 0.01f)
        // A corner within reach stays where it is.
        val free = constrainCorner(400f, 1400f, spineX = 0f, nearY = 1500f, farY = 0f, width = 1000f, height = 1500f)
        assertThat(free.x).isEqualTo(400f)
        assertThat(free.y).isEqualTo(1400f)
    }

    @Test
    fun aSlowReleaseTurnsOnlyPastTheMiddle() {
        assertThat(curlCompletes(0.49f, 0f, flickVelocity = 900f, minFlickTravel = 0.02f)).isFalse()
        assertThat(curlCompletes(0.51f, 0f, flickVelocity = 900f, minFlickTravel = 0.02f)).isTrue()
        assertThat(curlCompletes(0.7f, 300f, flickVelocity = 900f, minFlickTravel = 0.02f)).isTrue()
    }

    @Test
    fun aFlickTurnsEvenFromAShortDragAndAFlickBackCancels() {
        assertThat(curlCompletes(0.05f, 1200f, flickVelocity = 900f, minFlickTravel = 0.02f)).isTrue()
        // Too short to be more than a tap.
        assertThat(curlCompletes(0.01f, 1200f, flickVelocity = 900f, minFlickTravel = 0.02f)).isFalse()
        // Past the middle, but flicked back.
        assertThat(curlCompletes(0.8f, -1200f, flickVelocity = 900f, minFlickTravel = 0.02f)).isFalse()
    }

    @Test
    fun aFasterFlickFinishesSooner() {
        val still = curlFinishMillis(1f, 0f)
        val slow = curlFinishMillis(1f, 1f)
        val fast = curlFinishMillis(1f, 6f)
        assertThat(still).isEqualTo(440)
        assertThat(slow).isLessThan(still)
        assertThat(fast).isLessThan(slow)
        assertThat(fast).isAtLeast(110)
        // Half the turn left takes half as long.
        assertThat(curlFinishMillis(0.5f, 0f)).isEqualTo(220)
        assertThat(curlFinishMillis(0f, 3f)).isEqualTo(0)
    }

    @Test
    fun theShadingHasNoStepsAlongTheTube() {
        // Flat front, unshaded, meets the tube with no step.
        assertThat(curlShade(0f)).isWithin(1e-4f).of(0f)
        assertThat(curlShade(1e-3f)).isWithin(1e-3f).of(0f)
        // The far side of the tube meets the flat back with no step.
        val top = PI.toFloat()
        assertThat(curlShade(top - 1e-3f)).isWithin(0.005f).of(curlShade(top + 1e-3f))
        // Every shade is a darkening between none and full.
        for (i in 0..80) {
            val shade = curlShade(i / 10f)
            assertThat(shade).isAtLeast(0f)
            assertThat(shade).isAtMost(1f)
        }
    }
}

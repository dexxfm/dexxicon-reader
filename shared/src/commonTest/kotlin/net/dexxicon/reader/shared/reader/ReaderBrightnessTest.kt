package net.dexxicon.reader.shared.reader

import androidx.compose.ui.geometry.Offset
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ReaderBrightnessTest {
    @Test
    fun dragAdjustsBrightnessRelativeToViewportHeight() {
        assertEquals(0.75f, brightnessAfterDrag(0.5f, -250f, 1000f))
        assertEquals(0.25f, brightnessAfterDrag(0.5f, 250f, 1000f))
    }

    @Test
    fun brightnessIsClampedAtBothEnds() {
        assertEquals(1f, brightnessAfterDrag(0.8f, -1000f, 1000f))
        assertEquals(0.01f, brightnessAfterDrag(0.2f, 1000f, 1000f))
    }

    private val one = Offset(50f, 500f)
    private val two = Offset(150f, 480f)

    private fun drag(first: Offset, second: Offset) = twoFingerDrag(one, two, one + first, two + second, slop = 10f)

    @Test
    fun twoFingersGoingTheSameWayUpOrDownChangeTheBrightness() {
        assertEquals(TwoFingerDrag.BRIGHTNESS, drag(Offset(0f, -40f), Offset(5f, -35f)))
        assertEquals(TwoFingerDrag.BRIGHTNESS, drag(Offset(-5f, 40f), Offset(0f, 30f)))
    }

    @Test
    fun aPinchOrASidewaysSwipeDoesNot() {
        assertEquals(TwoFingerDrag.SOMETHING_ELSE, drag(Offset(-30f, 0f), Offset(30f, 0f)))
        assertEquals(TwoFingerDrag.SOMETHING_ELSE, drag(Offset(40f, 5f), Offset(40f, 5f)))
        // A pinch along the page's height: the fingers go opposite ways.
        assertEquals(
            TwoFingerDrag.SOMETHING_ELSE,
            twoFingerDrag(Offset(90f, 300f), Offset(90f, 500f), Offset(90f, 260f), Offset(90f, 530f), slop = 10f),
        )
    }

    @Test
    fun nothingIsDecidedUntilTheFingersHaveMoved() {
        assertEquals(TwoFingerDrag.UNDECIDED, drag(Offset(0f, -6f), Offset(0f, -6f)))
        assertEquals(TwoFingerDrag.UNDECIDED, drag(Offset(0f, -24f), Offset.Zero))
    }

    @Test
    fun bothFingersHaveToLandOnTheLeftHalf() {
        assertTrue(startsOnBrightnessSide(one, two, pageWidth = 400f))
        assertFalse(startsOnBrightnessSide(one, Offset(201f, 480f), pageWidth = 400f))
    }

    @Test
    fun leavingTheAppGivesTheOriginalBackUntilTheReaderReturns() {
        var screen = 0.5f
        val brightness = PausableBrightness({ screen }, { screen = it })
        brightness.set(0.2f)
        brightness.pause()
        assertEquals(0.5f, screen)
        brightness.resume()
        assertEquals(0.2f, screen)
        brightness.restore()
        assertEquals(0.5f, screen)
    }

    @Test
    fun aBrightnessChosenOutsideTheAppWins() {
        var screen = 0.5f
        val brightness = PausableBrightness({ screen }, { screen = it })
        brightness.set(0.2f)
        brightness.pause()
        screen = 0.9f
        brightness.resume()
        assertEquals(0.9f, screen)
        brightness.restore()
        assertEquals(0.9f, screen)
    }

    @Test
    fun aReaderThatNeverChangedTheBrightnessLeavesItAlone() {
        val writes = mutableListOf<Float>()
        val brightness = PausableBrightness({ 0.5f }, { writes += it })
        brightness.pause()
        brightness.resume()
        brightness.restore()
        assertEquals(emptyList(), writes)
    }
}

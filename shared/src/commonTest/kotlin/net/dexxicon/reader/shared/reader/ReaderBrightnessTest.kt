package net.dexxicon.reader.shared.reader

import kotlin.test.Test
import kotlin.test.assertEquals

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
}

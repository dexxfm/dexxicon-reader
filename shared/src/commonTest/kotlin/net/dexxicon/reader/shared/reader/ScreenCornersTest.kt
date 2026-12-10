package net.dexxicon.reader.shared.reader

import androidx.compose.ui.unit.dp
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ScreenCornersTest {
    @Test
    fun squareCornersAndTextBeyondTheCurveNeedNoInset() {
        assertEquals(0.dp, cornerInset(0.dp, 4.dp))
        assertEquals(0.dp, cornerInset(40.dp, 40.dp))
        assertEquals(0.dp, cornerInset(40.dp, 60.dp))
    }

    @Test
    fun textAtTheEdgeIsPushedInByTheWholeRadius() {
        assertEquals(40f, cornerInset(40.dp, 0.dp).value, 0.001f)
    }

    @Test
    fun theCurveFlattensAwayFromTheEdge() {
        val near = cornerInset(40.dp, 4.dp)
        val far = cornerInset(40.dp, 20.dp)
        assertTrue(near > far && far > 0.dp)
        // A circle of radius 40 is 40 - sqrt(40² - 36²) = 22.5 in from the side, 4 down.
        assertEquals(22.5f, near.value, 0.1f)
    }
}

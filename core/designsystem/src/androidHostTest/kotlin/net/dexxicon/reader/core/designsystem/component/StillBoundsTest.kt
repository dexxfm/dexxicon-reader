package net.dexxicon.reader.core.designsystem.component

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.unit.IntSize
import com.google.common.truth.Truth.assertThat
import org.junit.Test

/** issue #739 — where the still of the page goes inside the page-turn box. */
class StillBoundsTest {
    @Test
    fun aViewFillingTheBoxCoversItExactly() {
        val bounds = stillBounds(Offset(0f, 120f), IntSize(1080, 2280), boxInWindow = Offset(0f, 120f))
        assertThat(bounds).isEqualTo(Rect(0f, 0f, 1080f, 2280f))
    }

    @Test
    fun aViewInsetInTheBoxKeepsItsPlaceAndSize() {
        val bounds = stillBounds(Offset(24f, 200f), IntSize(1000, 1800), boxInWindow = Offset(0f, 150f))
        assertThat(bounds).isEqualTo(Rect(24f, 50f, 1024f, 1850f))
    }
}

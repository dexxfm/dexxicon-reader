package net.dexxicon.reader.core.designsystem.theme

import androidx.compose.ui.graphics.Color
import org.junit.Test
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull

/** issue #638 — the Library's search field and filter chips under the E-ink appearance. */
class EinkControlsTest {

    @Test
    fun einkControlsAreWhiteWithABlackOutline() {
        assertEquals(Color.White, controlContainer(EinkColors, eink = true))
        val border = einkControlBorder(eink = true)!!
        assertEquals(EinkOutlineWidth, border.width)
    }

    @Test
    fun aFilledControlNeedsNoOutline() {
        assertNull(einkControlBorder(eink = true, filled = true))
    }

    @Test
    fun otherAppearancesKeepTheirGrey() {
        assertEquals(LightColors.surfaceContainerHigh, controlContainer(LightColors, eink = false))
        assertEquals(DarkColors.surfaceContainerHigh, controlContainer(DarkColors, eink = false))
        assertNull(einkControlBorder(eink = false))
    }
}

package net.dexxicon.reader.shared.home

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class HomeHeroTest {
    @Test
    fun commonPhoneSpellsOutDetails() {
        // 390dp wide: 28 of page padding, 24 of card padding, a 112 cover and a 14 gap.
        assertTrue(heroSpellsOutDetails(widthDp = 212f, fontScale = 1f))
    }

    @Test
    fun narrowPhoneShowsDetailsAsAnIcon() {
        assertFalse(heroSpellsOutDetails(widthDp = 182f, fontScale = 1f))
    }

    @Test
    fun largerTextNeedsMoreRoom() {
        assertFalse(heroSpellsOutDetails(widthDp = 234f, fontScale = 1.3f))
    }

    @Test
    fun buttonsStayBesideTheCoverOnANarrowPhone() {
        // 360dp wide leaves 182 for the text.
        assertTrue(heroActionsFitBesideCover(textWidthDp = 182f, fontScale = 1f))
    }

    @Test
    fun largeTextOnANarrowPhoneMovesTheButtonsUnderTheCover() {
        assertFalse(heroActionsFitBesideCover(textWidthDp = 182f, fontScale = 1.3f))
    }
}

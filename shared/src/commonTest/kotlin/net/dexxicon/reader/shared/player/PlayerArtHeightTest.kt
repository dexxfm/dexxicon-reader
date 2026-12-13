package net.dexxicon.reader.shared.player

import kotlin.test.Test
import kotlin.test.assertEquals

/** issue #698 — the player's cover makes room for the controls below it. */
class PlayerArtHeightTest {
    @Test
    fun theCoverIsFullHeightWhenTheControlsFit() {
        assertEquals(440, playerArtHeight(viewport = 1000, controls = 560, minArt = 200, maxArt = 440))
        assertEquals(440, playerArtHeight(viewport = 1000, controls = 300, minArt = 200, maxArt = 440))
    }

    @Test
    fun theCoverShrinksSoTallControlsStillFit() {
        val art = playerArtHeight(viewport = 1000, controls = 660, minArt = 200, maxArt = 440)
        assertEquals(340, art)
        assertEquals(1000, art + 660)
    }

    @Test
    fun theCoverKeepsItsLeastHeightWhenNothingFits() {
        assertEquals(200, playerArtHeight(viewport = 1000, controls = 900, minArt = 200, maxArt = 440))
    }
}

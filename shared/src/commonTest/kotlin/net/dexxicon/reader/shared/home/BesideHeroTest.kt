package net.dexxicon.reader.shared.home

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** issues #395 and #471 — what a Continue shelf keeps once the hero has taken its book. */
class BesideHeroTest {
    @Test
    fun theOnlyBookInTheHeroLeavesNothing() {
        // The shelf hides when this is empty, instead of a header over an empty row.
        assertTrue(besideHero(listOf("manga"), hero = "manga").isEmpty())
    }

    @Test
    fun theOtherBooksStayInOrder() {
        assertEquals(listOf("b", "c"), besideHero(listOf("a", "b", "c"), hero = "a"))
    }

    @Test
    fun aHeroFromTheOtherShelfTakesNothingHere() {
        assertEquals(listOf("a", "b"), besideHero(listOf("a", "b"), hero = "audiobook"))
        assertEquals(listOf("a"), besideHero(listOf("a"), hero = null))
    }
}

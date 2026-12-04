package net.dexxicon.reader.shared.home

import kotlin.test.Test
import kotlin.test.assertEquals

/** issue #470 — Home's section link reads "See all (5)", with no chevron. */
class SeeAllLabelTest {
    @Test
    fun countInBrackets() {
        assertEquals("See all (5)", seeAllLabel(5))
        assertEquals("See all (1)", seeAllLabel(1))
    }

    @Test
    fun noCountNoBrackets() {
        assertEquals("See all", seeAllLabel(null))
    }
}

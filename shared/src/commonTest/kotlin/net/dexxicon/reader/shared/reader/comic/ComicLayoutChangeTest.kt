package net.dexxicon.reader.shared.reader.comic

import kotlin.test.Test
import kotlin.test.assertEquals
import net.dexxicon.reader.shared.reader.SpreadLayoutAnchor

/** issue #809 — the page a change between one and two pages keeps on screen in a comic. */
class ComicLayoutChangeTest {

    /** What the pager does: spreads rebuilt for the new layout, then the kept page's spread shown. */
    private class Reader(private val pageCount: Int, private var twoPage: Boolean, start: Int, private val wide: Set<Int> = emptySet()) {
        private val anchor = SpreadLayoutAnchor<Int>()
        private var spreads = comicSpreads(pageCount, twoPage, wide)
        var showing: ComicSpread = spreads[spreads.indexOfPage(start)]
            private set

        init {
            anchor.arrived(showing.pages, byLayout = false)
        }

        fun turnDevice(): List<Int> {
            twoPage = !twoPage
            val keep = anchor.toKeep(showing.pages, twoPage)
            spreads = comicSpreads(pageCount, twoPage, wide)
            showing = spreads[spreads.indexOfPage(keep)]
            anchor.arrived(showing.pages, byLayout = true)
            return showing.pages
        }

        fun turnPage(forward: Boolean): List<Int> {
            showing = spreads[spreads.indexOf(showing) + if (forward) 1 else -1]
            anchor.arrived(showing.pages, byLayout = false)
            return showing.pages
        }

        fun jumpTo(page: Int): List<Int> {
            showing = spreads[spreads.indexOfPage(page)]
            anchor.arrived(showing.pages, byLayout = false)
            return showing.pages
        }
    }

    @Test
    fun twoPagesToOneShowsTheFurthestPage() {
        val reader = Reader(10, twoPage = true, start = 5)
        assertEquals(listOf(5, 6), reader.showing.pages)
        assertEquals(listOf(6), reader.turnDevice())
    }

    @Test
    fun onePageToTwoShowsTheSpreadHoldingIt() {
        assertEquals(listOf(5, 6), Reader(10, twoPage = false, start = 6).turnDevice())
        assertEquals(listOf(5, 6), Reader(10, twoPage = false, start = 5).turnDevice())
    }

    @Test
    fun turningBackAndForthFromTwoPagesStaysPut() {
        val reader = Reader(10, twoPage = true, start = 5)
        repeat(3) {
            assertEquals(listOf(6), reader.turnDevice())
            assertEquals(listOf(5, 6), reader.turnDevice())
        }
    }

    @Test
    fun turningBackAndForthFromOnePageStaysPut() {
        // Page 5 shows alone, then as the left of 5+6: back to one page shows 5 again, not 6.
        val reader = Reader(10, twoPage = false, start = 5)
        repeat(3) {
            assertEquals(listOf(5, 6), reader.turnDevice())
            assertEquals(listOf(5), reader.turnDevice())
        }
    }

    @Test
    fun aPageTurnedInTwoPagesGoesOnFromTheFurthestPage() {
        val reader = Reader(10, twoPage = false, start = 5)
        reader.turnDevice()
        assertEquals(listOf(7, 8), reader.turnPage(forward = true))
        assertEquals(listOf(8), reader.turnDevice())
    }

    @Test
    fun turningBackInTwoPagesStillShowsTheFurthestPage() {
        val reader = Reader(10, twoPage = false, start = 7)
        reader.turnDevice()
        assertEquals(listOf(5, 6), reader.turnPage(forward = false))
        assertEquals(listOf(6), reader.turnDevice())
    }

    @Test
    fun aJumpInTwoPagesShowsTheFurthestPageOfWhereItWent() {
        val reader = Reader(10, twoPage = false, start = 3)
        reader.turnDevice()
        assertEquals(listOf(9, 10), reader.jumpTo(9))
        assertEquals(listOf(10), reader.turnDevice())
    }

    @Test
    fun aLastPageAloneStaysAlone() {
        val reader = Reader(5, twoPage = true, start = 5)
        assertEquals(listOf(5), reader.showing.pages)
        assertEquals(listOf(5), reader.turnDevice())
        assertEquals(listOf(5), reader.turnDevice())
    }

    @Test
    fun anOddBookTurnsAroundItsLastPair() {
        val reader = Reader(5, twoPage = true, start = 3)
        assertEquals(listOf(4), reader.turnDevice())
        assertEquals(listOf(3, 4), reader.turnDevice())
    }

    @Test
    fun theFirstSpreadGivesItsSecondPage() {
        assertEquals(listOf(2), Reader(6, twoPage = true, start = 1).turnDevice())
    }

    @Test
    fun aWidePageShowsAloneEitherWay() {
        // Pages pair as 1+2, 3 (wide), 4+5, 6.
        val reader = Reader(6, twoPage = true, start = 3, wide = setOf(3))
        assertEquals(listOf(3), reader.showing.pages)
        assertEquals(listOf(3), reader.turnDevice())
        assertEquals(listOf(3), reader.turnDevice())
    }

    @Test
    fun thePairAfterAWidePageGivesItsSecondPage() {
        val reader = Reader(6, twoPage = true, start = 4, wide = setOf(3))
        assertEquals(listOf(4, 5), reader.showing.pages)
        assertEquals(listOf(5), reader.turnDevice())
        assertEquals(listOf(4, 5), reader.turnDevice())
    }

    @Test
    fun everyPageMapsToTheSpreadHoldingIt() {
        // 9 pages, 4 wide: 1+2, 3 (before the wide page), 4, 5+6, 7+8, 9.
        val spreads = comicSpreads(9, twoPage = true, widePages = setOf(4))
        assertEquals(listOf(listOf(1, 2), listOf(3), listOf(4), listOf(5, 6), listOf(7, 8), listOf(9)), spreads.map { it.pages })
        val expected = mapOf(1 to 0, 2 to 0, 3 to 1, 4 to 2, 5 to 3, 6 to 3, 7 to 4, 8 to 4, 9 to 5)
        expected.forEach { (page, index) -> assertEquals(index, spreads.indexOfPage(page), "page $page") }
    }
}

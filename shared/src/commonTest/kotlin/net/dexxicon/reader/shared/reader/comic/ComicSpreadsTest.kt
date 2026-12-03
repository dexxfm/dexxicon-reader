package net.dexxicon.reader.shared.reader.comic

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import net.dexxicon.reader.core.datastore.ReaderPageLayout

class ComicSpreadsTest {

    private fun pagesOf(spreads: List<ComicSpread>) = spreads.map { it.pages }

    @Test
    fun singlePageLayoutIsOnePagePerScreen() {
        assertEquals(listOf(listOf(1), listOf(2), listOf(3)), pagesOf(comicSpreads(3, twoPage = false)))
    }

    @Test
    fun twoPageLayoutPairsFromThePageOne() {
        assertEquals(
            listOf(listOf(1, 2), listOf(3, 4), listOf(5, 6)),
            pagesOf(comicSpreads(6, twoPage = true)),
        )
    }

    @Test
    fun anOddLastPageStandsAlone() {
        assertEquals(listOf(listOf(1, 2), listOf(3, 4), listOf(5)), pagesOf(comicSpreads(5, twoPage = true)))
    }

    @Test
    fun aWidePageStandsAloneAndPairingCarriesOnAfterIt() {
        assertEquals(
            listOf(listOf(1, 2), listOf(3), listOf(4, 5), listOf(6)),
            pagesOf(comicSpreads(6, twoPage = true, widePages = setOf(3))),
        )
    }

    @Test
    fun aPageBeforeAWidePageStandsAloneToo() {
        assertEquals(
            listOf(listOf(1), listOf(2), listOf(3, 4)),
            pagesOf(comicSpreads(4, twoPage = true, widePages = setOf(2))),
        )
    }

    @Test
    fun noPagesNoSpreads() {
        assertTrue(comicSpreads(0, twoPage = true).isEmpty())
    }

    @Test
    fun indexOfPageFindsTheSpreadShowingIt() {
        val spreads = comicSpreads(6, twoPage = true)
        assertEquals(0, spreads.indexOfPage(2))
        assertEquals(1, spreads.indexOfPage(3))
        assertEquals(2, spreads.indexOfPage(6))
    }

    @Test
    fun indexOfPageClampsOutsideTheBook() {
        val spreads = comicSpreads(6, twoPage = true)
        assertEquals(0, spreads.indexOfPage(0))
        assertEquals(2, spreads.indexOfPage(99))
    }

    @Test
    fun spreadMembership() {
        val spread = ComicSpread(listOf(3, 4))
        assertTrue(4 in spread)
        assertFalse(5 in spread)
        assertEquals(3, spread.first)
    }

    @Test
    fun twoPageNeedsAWideEnoughScreenEvenWhenChosen() {
        assertTrue(comicTwoPage(ReaderPageLayout.AUTO, 800f))
        assertFalse(comicTwoPage(ReaderPageLayout.AUTO, 400f))
        assertTrue(comicTwoPage(ReaderPageLayout.DOUBLE, 720f))
        assertFalse(comicTwoPage(ReaderPageLayout.DOUBLE, 719f))
        assertFalse(comicTwoPage(ReaderPageLayout.SINGLE, 1200f))
    }
}

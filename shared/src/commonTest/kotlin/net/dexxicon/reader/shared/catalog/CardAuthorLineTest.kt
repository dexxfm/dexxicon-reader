package net.dexxicon.reader.shared.catalog

import kotlin.test.Test
import kotlin.test.assertEquals

/** issue #616 — the line under a book card's title. */
class CardAuthorLineTest {

    @Test
    fun aBookWaitingForItsDetailsSaysSo() {
        assertEquals("Details not loaded", cardAuthorLine("", detailsPending = true))
    }

    @Test
    fun authorsShowWhenKnown() {
        assertEquals("Jane Austen", cardAuthorLine("Jane Austen", detailsPending = false))
        assertEquals("Jane Austen", cardAuthorLine("Jane Austen", detailsPending = true))
    }

    @Test
    fun aBookWithNoAuthorAndNothingToWaitForShowsNothing() {
        assertEquals("", cardAuthorLine("", detailsPending = false))
    }
}

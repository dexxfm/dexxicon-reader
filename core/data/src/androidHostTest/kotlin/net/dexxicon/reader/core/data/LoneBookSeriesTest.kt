package net.dexxicon.reader.core.data

import org.junit.Test
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import net.dexxicon.reader.core.model.BookGroup
import net.dexxicon.reader.core.model.BookGroupKind
import net.dexxicon.reader.core.model.BookSummary
import net.dexxicon.reader.core.model.ContentFormat
import net.dexxicon.reader.core.model.ServerType

/** issue #639 — when a Kavita book's details show its series' review card. */
class LoneBookSeriesTest {

    private fun book(series: String? = null, index: Double? = null, seriesId: String? = "23", opens: BookGroup? = null) = BookSummary(
        id = "2301",
        serverId = "k",
        title = "Quiet Orchard",
        series = series,
        seriesIndex = index,
        seriesId = seriesId,
        format = ContentFormat.COMIC,
        opensGroup = opens,
    )

    @Test
    fun aKavitaSeriesOfOneBookShowsItsReviewOnTheBook() {
        assertEquals("23", loneBookSeriesId(ServerType.KAVITA, book()))
    }

    @Test
    fun aBookInALongerSeriesHasTheSeriesScreenForThat() {
        assertNull(loneBookSeriesId(ServerType.KAVITA, book(series = "Paper Harbour", index = 2.0)))
        assertNull(loneBookSeriesId(ServerType.KAVITA, book(series = "Paper Harbour")))
    }

    @Test
    fun aBookInNoSeriesOrASeriesCardHasNone() {
        assertNull(loneBookSeriesId(ServerType.KAVITA, book(seriesId = null)))
        val group = BookGroup(serverId = "k", kind = BookGroupKind.SERIES, id = "21", name = "Paper Harbour")
        assertNull(loneBookSeriesId(ServerType.KAVITA, book(opens = group)))
    }

    @Test
    fun serversThatDontReviewSeriesHaveNone() {
        ServerType.entries.filter { it != ServerType.KAVITA }.forEach { type ->
            assertNull(type.name, loneBookSeriesId(type, book()))
        }
    }
}

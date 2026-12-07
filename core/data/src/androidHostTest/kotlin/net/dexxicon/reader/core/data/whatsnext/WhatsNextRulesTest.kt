package net.dexxicon.reader.core.data.whatsnext

import com.google.common.truth.Truth.assertThat
import net.dexxicon.reader.core.data.social.SocialLibraryLink
import net.dexxicon.reader.core.datastore.WhatsNextSetup
import net.dexxicon.reader.core.datastore.WhatsNextShelf
import net.dexxicon.reader.core.serverapi.hardcover.HardcoverGenre
import net.dexxicon.reader.core.serverapi.hardcover.HardcoverSeriesEntry
import org.junit.Test

class WhatsNextRulesTest {

    private val mine = SocialLibraryLink("s", "Shelf", bookId = "b")

    private fun book(
        key: String,
        position: Double? = null,
        audiobook: Boolean = false,
        library: SocialLibraryLink? = null,
        hardcoverId: Int? = null,
        read: Boolean = false,
    ) = NextBook(key, key, null, null, position, audiobook, library, hardcoverId, read)

    @Test
    fun `genres leave out the broad ones and keep the three most tagged`() {
        val tags = listOf(
            HardcoverGenre("Fiction", 90),
            HardcoverGenre("Science Fiction", 69),
            HardcoverGenre("Space", 15),
            HardcoverGenre("Hard Science Fiction", 13),
            HardcoverGenre("Adventure", 12),
        )
        assertThat(WhatsNextRules.genres(tags)).containsExactly("Science Fiction", "Space", "Hard Science Fiction").inOrder()
    }

    @Test
    fun `similar books are the ones on most of its lists, never itself`() {
        val lists = listOf(listOf(1, 2, 3, 4), listOf(1, 2, 3), listOf(1, 2, 5), listOf(6, 1))
        assertThat(WhatsNextRules.overlap(lists, self = 1, want = 2)).containsExactly(2, 3).inOrder()
        // Too few on two lists: those on one count too.
        assertThat(WhatsNextRules.overlap(lists, self = 1, want = 4)).containsExactly(2, 3, 4, 5, 6).inOrder()
    }

    @Test
    fun `a series gives the most-read book at each whole number after this one`() {
        val entries = listOf(
            HardcoverSeriesEntry(1.0, 10, 7899),
            HardcoverSeriesEntry(1.5, 15, 1420),
            HardcoverSeriesEntry(2.0, 20, 4197),
            HardcoverSeriesEntry(2.0, 21, 7),
            HardcoverSeriesEntry(2.5, 25, 1320),
            HardcoverSeriesEntry(3.0, 31, 0),
            HardcoverSeriesEntry(3.0, 30, 3660),
        )
        assertThat(WhatsNextRules.seriesPicks(entries, after = 1.0).map { it.bookId }).containsExactly(20, 30).inOrder()
        assertThat(WhatsNextRules.seriesPicks(entries, after = null).map { it.bookId }).containsExactly(10, 20, 30).inOrder()
    }

    @Test
    fun `the series shelf puts your servers first and fills in from Hardcover`() {
        val fromServers = listOf(book("two", 2.0, library = mine), book("four", 4.0, library = mine))
        val fromHardcover = listOf(book("hc2", 2.0, hardcoverId = 20), book("hc3", 3.0, hardcoverId = 30), book("hc4", 4.0, hardcoverId = 40))
        assertThat(WhatsNextRules.mergeSeries(fromServers, fromHardcover).map { it.key })
            .containsExactly("two", "hc3", "four").inOrder()
    }

    @Test
    fun `arrange hides read books, keeps only yours when asked and puts audiobooks first`() {
        val books = listOf(
            book("read", read = true, library = mine),
            book("elsewhere"),
            book("ebook", library = mine),
            book("audio", audiobook = true, library = mine),
        )
        val setup = WhatsNextSetup()
        assertThat(WhatsNextRules.arrange(books, setup, afterAudiobook = false).map { it.key })
            .containsExactly("elsewhere", "ebook", "audio").inOrder()
        assertThat(WhatsNextRules.arrange(books, setup, afterAudiobook = true).map { it.key })
            .containsExactly("audio", "elsewhere", "ebook").inOrder()
        assertThat(WhatsNextRules.arrange(books, setup.copy(onlyMine = true, hideRead = false), afterAudiobook = false).map { it.key })
            .containsExactly("read", "ebook", "audio").inOrder()
        assertThat(WhatsNextRules.arrange(books, setup.copy(audiobooksFirst = false), afterAudiobook = true).first().key)
            .isEqualTo("elsewhere")
        assertThat(WhatsNextRules.arrange(books, setup.copy(perShelf = 2, hideRead = false), afterAudiobook = false)).hasSize(2)
    }

    @Test
    fun `shelf titles`() {
        assertThat(WhatsNextRules.title(WhatsNextShelf.SERIES, "Ivanhoe", "Richard Hannay", null, null)).isEqualTo("Next in Richard Hannay")
        assertThat(WhatsNextRules.title(WhatsNextShelf.SIMILAR, "Ivanhoe", null, null, null)).isEqualTo("Like Ivanhoe")
        assertThat(WhatsNextRules.title(WhatsNextShelf.GENRE, "Ivanhoe", null, "Historical Fiction", null)).isEqualTo("More Historical Fiction")
        assertThat(WhatsNextRules.title(WhatsNextShelf.AUTHOR, "Ivanhoe", null, null, "Walter Scott")).isEqualTo("More by Walter Scott")
    }

    @Test
    fun `author match ignores case and spacing`() {
        assertThat(WhatsNextRules.byAuthor(listOf("Walter  Scott"), "walter scott")).isTrue()
        assertThat(WhatsNextRules.byAuthor(listOf("Walter Scott Jr"), "Walter Scott")).isFalse()
    }

    @Test
    fun `a server book counts as read near its end`() {
        assertThat(WhatsNextRules.readFromPercent(0.99)).isTrue()
        assertThat(WhatsNextRules.readFromPercent(0.5)).isFalse()
        assertThat(WhatsNextRules.readFromPercent(null)).isFalse()
    }
}

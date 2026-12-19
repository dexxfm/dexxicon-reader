package net.dexxicon.reader.core.model

import com.google.common.truth.Truth.assertThat
import org.junit.Test

/** issue #832 — the Library's "Unread only". */
class UnreadFilterTest {

    private fun book(id: String, status: ReadingStatus?) = BookSummary(id, "s", "Title $id", readingStatus = status)

    @Test
    fun `finished did not finish and rereading count as finished`() {
        assertThat(ReadingStatus.entries.filter { it.countsAsFinished })
            .containsExactly(ReadingStatus.READ, ReadingStatus.ABANDONED, ReadingStatus.REREADING)
    }

    @Test
    fun `every other status is unread`() {
        val filter = UnreadFilter()
        val kept = ReadingStatus.entries.filter { filter.keeps(book(it.name, it)) }
        assertThat(kept).containsExactly(
            ReadingStatus.UNREAD, ReadingStatus.WANT_TO_READ, ReadingStatus.READING, ReadingStatus.ON_HOLD,
        )
    }

    @Test
    fun `a book with no status is unread unless read to the end here`() {
        val filter = UnreadFilter(finishedHere = setOf("s::done"))
        assertThat(filter.keeps(book("new", null))).isTrue()
        assertThat(filter.keeps(book("done", null))).isFalse()
    }

    @Test
    fun `the server status wins over the progress on this device`() {
        // Marked unread on the server to read again: it shows, whatever this device last saw.
        val filter = UnreadFilter(finishedHere = setOf("s::again"))
        assertThat(filter.keeps(book("again", ReadingStatus.UNREAD))).isTrue()
    }

    @Test
    fun `finished here means read at least 98_5 percent`() {
        val progress = listOf(0.5, 0.984, 0.985, 1.0, null).mapIndexed { i, p ->
            ReadingProgress("s", "b$i", percent = p)
        }.associateBy { it.key }
        assertThat(UnreadFilter.finishedKeys(progress)).containsExactly("s::b2", "s::b3")
    }

    @Test
    fun `a merged book drops when any copy was finished here`() {
        val book = AggregatedBook(
            "Title",
            copies = listOf(BookCopy("a", "A", "1"), BookCopy("b", "B", "2")),
        )
        assertThat(UnreadFilter(setOf("b::2")).keeps(book)).isFalse()
        assertThat(UnreadFilter(setOf("c::3")).keeps(book)).isTrue()
    }
}

package net.dexxicon.reader.core.model.stats

import com.google.common.truth.Truth.assertThat
import net.dexxicon.reader.core.model.CawpileKind
import net.dexxicon.reader.core.model.CawpileRating
import org.junit.Assert.assertThrows
import org.junit.Test

/** issues #798, #799 — reading history's periods and the CAWPILE card's averages. */
class ReadingHistoryTest {

    private fun read(
        id: Long,
        bookId: String?,
        endedOn: String?,
        cawpile: CawpileRating?,
        serverId: String = "s1",
    ) = HistoryRead(
        serverId = serverId, id = id, bookId = bookId, title = "Book $bookId", authors = emptyList(),
        coverUrl = null, pageCount = null, startedOn = null, endedOn = endedOn,
        outcome = ReadOutcome.COMPLETED, readNumber = 1, completedReads = 1, progressPercent = null,
        sessions = 0, seconds = 0, sources = emptyList(), rating = null, cawpile = cawpile,
        highlightCount = 0, journalCount = 0,
    )

    private fun fiction(vararg scores: Int) = CawpileRating(CawpileKind.FICTION, scores.toList())
    private fun nonfiction(vararg scores: Int) = CawpileRating(CawpileKind.NONFICTION, scores.toList())

    @Test
    fun `a quarter covers its three months`() {
        assertThat(HistoryPeriod(2026, 1).months).isEqualTo(1..3)
        assertThat(HistoryPeriod(2026, 4).months).isEqualTo(10..12)
        assertThat(HistoryPeriod(2026).months).isEqualTo(1..12)
        assertThat(HistoryPeriod.ALL_TIME.months).isEqualTo(1..12)
    }

    @Test
    fun `quarters are named by their months, and months find their quarter`() {
        assertThat((1..4).map(HistoryPeriod::quarterName))
            .containsExactly("January to March", "April to June", "July to September", "October to December").inOrder()
        assertThat((1..12).map(HistoryPeriod::quarterOf)).containsExactly(1, 1, 1, 2, 2, 2, 3, 3, 3, 4, 4, 4).inOrder()
    }

    @Test
    fun `a quarter needs a year`() {
        assertThrows(IllegalArgumentException::class.java) { HistoryPeriod(null, 2) }
        assertThrows(IllegalArgumentException::class.java) { HistoryPeriod(2026, 5) }
    }

    @Test
    fun `each book counts once, with its latest scores`() {
        val reads = listOf(
            read(1, "a", "2025-03-01", fiction(2, 2, 2, 2, 2, 2, 2)),
            read(2, "a", "2026-05-01", fiction(8, 8, 8, 8, 8, 8, 8)),
            read(3, "b", "2026-01-01", fiction(6, 6, 6, 6, 6, 6, 6)),
        )
        val summary = CawpileStats.summarize(reads).getValue(CawpileKind.FICTION)
        assertThat(summary.books.map { it.id }).containsExactly(2L, 3L).inOrder()
        assertThat(summary.average).isEqualTo(7.0)
    }

    @Test
    fun `the same book id on two servers is two books, and a removed book counts alone`() {
        val reads = listOf(
            read(1, "a", "2026-01-01", fiction(5, 5, 5, 5, 5, 5, 5), serverId = "s1"),
            read(1, "a", "2026-01-01", fiction(7, 7, 7, 7, 7, 7, 7), serverId = "s2"),
            read(9, null, "2026-02-01", fiction(9, 9, 9, 9, 9, 9, 9)),
        )
        assertThat(CawpileStats.summarize(reads).getValue(CawpileKind.FICTION).books).hasSize(3)
    }

    @Test
    fun `fiction and non-fiction are kept apart, and an unscored kind is left out`() {
        val reads = listOf(
            read(1, "a", "2026-01-01", fiction(8, 9, 7, 8, 8, 6, 9)),
            read(2, "b", "2026-02-01", nonfiction(5, 5, 5, 5, 5, 5, 5)),
            read(3, "c", "2026-03-01", null),
        )
        val kinds = CawpileStats.summarize(reads)
        assertThat(kinds.keys).containsExactly(CawpileKind.FICTION, CawpileKind.NONFICTION)
        assertThat(kinds.getValue(CawpileKind.NONFICTION).books.map { it.id }).containsExactly(2L)
        assertThat(CawpileStats.summarize(reads.take(1)).keys).containsExactly(CawpileKind.FICTION)
        assertThat(CawpileStats.summarize(emptyList())).isEmpty()
    }

    @Test
    fun `letters average per slot, rounded half up, with the highest and lowest found`() {
        val reads = listOf(
            read(1, "a", "2026-01-01", fiction(8, 9, 7, 8, 8, 6, 9)),
            read(2, "b", "2026-02-01", fiction(7, 10, 7, 8, 9, 5, 8)),
        )
        val summary = CawpileStats.summarize(reads).getValue(CawpileKind.FICTION)
        assertThat(summary.slots).containsExactly(7.5, 9.5, 7.0, 8.0, 8.5, 5.5, 8.5).inOrder()
        assertThat(summary.highest).isEqualTo(1)
        assertThat(summary.lowest).isEqualTo(5)
        // 7.857… and 7.714… → 7.8 overall, from the mean of the two scores (7.9 and 7.7).
        assertThat(summary.average).isEqualTo(7.8)
        // Highest score first.
        assertThat(summary.books.map { it.id }).containsExactly(1L, 2L).inOrder()
    }

    @Test
    fun `a tie names the first letter`() {
        val summary = CawpileStats.summarize(listOf(read(1, "a", "2026-01-01", fiction(5, 5, 5, 5, 5, 5, 5))))
            .getValue(CawpileKind.FICTION)
        assertThat(summary.highest).isEqualTo(0)
        assertThat(summary.lowest).isEqualTo(0)
    }

    @Test
    fun `only a finished second read is a re-read`() {
        assertThat(read(1, "a", null, null).copy(readNumber = 2).rereadNumber).isEqualTo(2)
        assertThat(read(1, "a", null, null).rereadNumber).isNull()
        assertThat(read(1, "a", null, null).copy(readNumber = 2, outcome = ReadOutcome.ABANDONED).rereadNumber).isNull()
    }
}

package net.dexxicon.reader.shared.stats

import net.dexxicon.reader.core.model.CawpileKind
import net.dexxicon.reader.core.model.CawpileRating
import net.dexxicon.reader.core.model.stats.CawpileStats
import net.dexxicon.reader.core.model.stats.HistoryMonth
import net.dexxicon.reader.core.model.stats.HistoryPeriod
import net.dexxicon.reader.core.model.stats.HistoryRead
import net.dexxicon.reader.core.model.stats.HistoryRecordKind
import net.dexxicon.reader.core.model.stats.HistorySummary
import net.dexxicon.reader.core.model.stats.ReadOutcome
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** issues #798, #799 — the words of Reading history and the CAWPILE card. */
class HistoryFormatTest {

    private fun read(
        outcome: ReadOutcome = ReadOutcome.COMPLETED,
        readNumber: Int? = 1,
        startedOn: String? = "2026-12-08",
        endedOn: String? = "2026-12-14",
        seconds: Long = 4 * 3600L + 10 * 60,
        progress: Double? = null,
        sources: List<String> = emptyList(),
        cawpile: CawpileRating? = null,
    ) = HistoryRead(
        serverId = "bo", id = 1, bookId = "7", title = "Dune", authors = listOf("Frank Herbert"), coverUrl = null,
        pageCount = 612, startedOn = startedOn, endedOn = endedOn, outcome = outcome, readNumber = readNumber,
        completedReads = 1, progressPercent = progress, sessions = 9, seconds = seconds, sources = sources,
        rating = null, cawpile = cawpile, highlightCount = 0, journalCount = 0,
    )

    private fun summary(outcomes: Map<ReadOutcome, Int>, sources: List<Pair<String, Int>> = emptyList()) = HistorySummary(
        period = HistoryPeriod(2026), years = emptyList(), reads = 0, books = 0, rereads = 0, pages = 0, seconds = 0,
        daysRead = 0, averageRating = null, ratedReads = 0, notCounted = 0, outcomes = outcomes, monthReads = emptyList(),
        records = emptyMap(), sources = sources, goal = null,
    )

    @Test
    fun ordinals() {
        assertEquals(listOf("1st", "2nd", "3rd", "4th", "11th", "12th", "13th", "21st", "22nd", "101st"), listOf(1, 2, 3, 4, 11, 12, 13, 21, 22, 101).map(::ordinal))
    }

    @Test
    fun periodTitles() {
        assertEquals("2026 reads", periodTitle(HistoryPeriod(2026)))
        assertEquals("January to March 2026", periodTitle(HistoryPeriod(2026, 1)))
        assertEquals("October to December 2025", periodTitle(HistoryPeriod(2025, 4)))
        assertEquals("All reads", periodTitle(HistoryPeriod.ALL_TIME))
    }

    @Test
    fun records() {
        assertEquals("812 pages", recordValue(HistoryRecordKind.LONGEST_BOOK, 812))
        assertEquals("41 days", recordValue(HistoryRecordKind.LONGEST_READ, 41))
        assertEquals("1 day", recordValue(HistoryRecordKind.LONGEST_READ, 1))
        assertEquals("210 pages a day", recordValue(HistoryRecordKind.FASTEST, 210))
        assertEquals("3 reads", recordValue(HistoryRecordKind.MOST_REREAD, 3))
        assertEquals("MOST RE-READ", recordLabel(HistoryRecordKind.MOST_REREAD))
    }

    @Test
    fun readLines() {
        assertEquals("14 Dec · 7 days · 4 h 10 min", readLine(read(), 2026))
        assertEquals("14 Dec 2026 · 7 days · 4 h 10 min", readLine(read(), 2027))
        assertEquals("Put down at 34% · 20 Nov", readLine(read(ReadOutcome.ABANDONED, null, endedOn = "2026-11-20", progress = 34.0), 2026))
        assertEquals("Skimmed to 80% · 14 Dec", readLine(read(ReadOutcome.SKIMMED, null, progress = 80.0), 2026))
        assertEquals("No finish date", readLine(read(endedOn = null, seconds = 0), 2026))
    }

    @Test
    fun readTagsAndHeadlines() {
        assertEquals("2nd read", readTag(read(readNumber = 2)))
        assertNull(readTag(read()))
        assertEquals("Put down", readTag(read(ReadOutcome.ABANDONED)))
        assertEquals("Your 2nd read · finished 14 Dec 2026", readHeadline(read(readNumber = 2)))
        assertEquals("Finished 14 Dec 2026", readHeadline(read()))
        assertEquals("2nd read · finished 14 Dec", latestLine(read(readNumber = 2), 2026))
        assertEquals("Finished 14 Dec", latestLine(read(), 2026))
    }

    @Test
    fun startedLine() {
        assertEquals(
            "Started 8 Dec. Read on the Android app and in BookOrbit.",
            readStartedLine(read(sources = listOf("android", "bookorbit", "web")), 2026),
        )
        assertEquals(
            "Started 8 Dec. Read in KOReader and on a Kobo.",
            readStartedLine(read(sources = listOf("koreader", "kobo")), 2026),
        )
        assertNull(readStartedLine(read(startedOn = null), 2026))
    }

    @Test
    fun daysCountBothEnds() {
        assertEquals(7, readDays(read()))
        assertEquals(1, readDays(read(startedOn = "2026-12-14")))
        assertNull(readDays(read(startedOn = null)))
    }

    @Test
    fun monthHeadings() {
        assertEquals("DECEMBER", monthHeading("2026-12", withYear = false))
        assertEquals("DECEMBER 2025", monthHeading("2025-12", withYear = true))
        assertEquals("NO FINISH DATE", monthHeading("undated", withYear = false))
        assertEquals("2026-12", monthKey(read()))
        assertEquals("undated", monthKey(read(endedOn = null)))
        assertEquals("3 reads · 18 h", monthSum(HistoryMonth("2026-12", 3, 3, 0, 900, 18 * 3600L)))
    }

    @Test
    fun notCountedAndDevices() {
        assertEquals(
            "Not counted: 2 books you put down and 1 you skimmed.",
            notCountedLine(summary(mapOf(ReadOutcome.ABANDONED to 2, ReadOutcome.SKIMMED to 1))),
        )
        assertEquals("Not counted: 1 book you skimmed.", notCountedLine(summary(mapOf(ReadOutcome.SKIMMED to 1))))
        assertNull(notCountedLine(summary(mapOf(ReadOutcome.COMPLETED to 4))))
        assertEquals(
            "Devices: Android app 18 reads, BookOrbit 4, KOReader 3.",
            devicesLine(summary(emptyMap(), listOf("android" to 18, "bookorbit" to 3, "koreader" to 3, "web" to 1))),
        )
        assertNull(devicesLine(summary(emptyMap())))
    }

    @Test
    fun cawpileWords() {
        val rating = CawpileRating(CawpileKind.FICTION, listOf(8, 9, 8, 7, 9, 7, 9))
        assertEquals("C 8 · A 9 · W 8 · P 7 · I 9 · L 7 · E 9", cawpileLetters(rating))
        val kinds = CawpileStats.summarize(listOf(read(cawpile = rating)))
        val fiction = kinds.getValue(CawpileKind.FICTION)
        assertEquals(
            "You score Atmosphere highest and Plot lowest. Each book counts once, with its latest scores.",
            cawpileNote(fiction),
        )
        assertEquals("average across 1 book", cawpileAverageWords(fiction, named = false))
        assertEquals("average across 1 fiction book", cawpileAverageWords(fiction, named = true))
        assertEquals("Fiction · 2nd read, Dec", scoredLine(read(readNumber = 2), CawpileKind.FICTION, 2026))
        assertEquals("Non-fiction · Dec 2026", scoredLine(read(), CawpileKind.NONFICTION, 2027))
    }

    @Test
    fun starsForScreenReaders() {
        assertEquals("4.5 stars", starsWords(4.5))
        assertEquals("1 star", starsWords(1.0))
        assertEquals("3 stars", starsWords(3.0))
    }
}

package net.dexxicon.reader.shared.stats

import kotlinx.datetime.LocalDate
import net.dexxicon.reader.core.data.stats.MonthTime
import net.dexxicon.reader.core.data.stats.PeakHours
import net.dexxicon.reader.core.data.stats.YearBook
import net.dexxicon.reader.core.data.stats.YearData
import net.dexxicon.reader.core.data.stats.YearHighlight
import net.dexxicon.reader.core.data.stats.YearWindow
import net.dexxicon.reader.core.data.stats.buildYearStory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** issue #506 — Year in Review's words. */
class YearFormatTest {

    private fun day(month: Int, day: Int) = LocalDate(2026, month, day)

    private fun book(id: String, finished: LocalDate, audio: Boolean = false, pages: Int? = null, audioSeconds: Long? = null) =
        YearBook(serverId = "s", id = id, title = id, audio = audio, pages = pages, audioSeconds = audioSeconds, finishedOn = finished)

    @Test
    fun hoursAndMinutesReadTheWayTheMockupsDo() {
        assertEquals("417 hours", hoursLong(417 * 3600L))
        assertEquals("1 hour", hoursLong(1200))
        assertEquals("0 hours", hoursLong(0))
        assertEquals("1,250 h", hoursShort(1250 * 3600L))
        assertEquals("74 min", minutesShort(74))
        assertEquals("3 h 10", minutesShort(190))
        assertEquals("2 h", minutesShort(120))
        assertEquals("3 h 05", minutesShort(185))
    }

    @Test
    fun hoursOfTheDayHaveNames() {
        assertEquals("midnight", hourName(0))
        assertEquals("6 am", hourName(6))
        assertEquals("noon", hourName(12))
        assertEquals("8 pm", hourName(20))
        assertEquals("midnight", hourName(24))
        assertEquals("2 am", hourName(26))
    }

    @Test
    fun listsAndDatesReadAsEnglish() {
        assertEquals("BookOrbit", joinAnd(listOf("BookOrbit")))
        assertEquals("BookOrbit and Grimmory", joinAnd(listOf("BookOrbit", "Grimmory")))
        assertEquals("A, B and C", joinAnd(listOf("A", "B", "C")))
        assertEquals("31 October", dayMonth(day(10, 31)))
        assertEquals("1 book", plural(1, "book"))
        assertEquals("1,200 pages", plural(1200, "page"))
    }

    @Test
    fun thePeakIsAfterEightOrAWindow() {
        assertEquals("After 8 pm", peakHeadline(PeakHours(20, 0.43)))
        assertEquals("43% of your time with a book came in the last four hours of the day.", peakLine(PeakHours(20, 0.43)))
        assertEquals("6 am to 10 am", peakHeadline(PeakHours(6, 0.5)))
        assertEquals("50% of your time with a book came between 6 am and 10 am.", peakLine(PeakHours(6, 0.5)))
        assertEquals("10 pm to 2 am", peakHeadline(PeakHours(22, 0.3)))
    }

    @Test
    fun weekendsWinWhenTheyHoldMoreThanTheirShare() {
        assertEquals("Weekends are yours: 38% of your time", weekdayLine(listOf(11L, 12, 13, 12, 14, 19, 19)))
        assertEquals(setOf(5, 6), weekdaysLit(listOf(11L, 12, 13, 12, 14, 19, 19)))
        assertEquals("Tuesdays are yours: 40% of your time", weekdayLine(listOf(10L, 40, 10, 10, 10, 10, 10)))
        assertEquals(setOf(1), weekdaysLit(listOf(10L, 40, 10, 10, 10, 10, 10)))
        assertNull(weekdayLine(List(7) { 0L }))
    }

    @Test
    fun theStoryLinesComeFromItsNumbers() {
        val data = YearData(
            window = YearWindow.bookOrbit(2026),
            books = listOf(
                book("a", day(9, 1), pages = 6000),
                book("b", day(9, 2), pages = 840),
                book("c", day(10, 1), audio = true, audioSeconds = 97 * 3600L),
            ),
            months = List(12) { if (it == 8) MonthTime(reading = 40 * 3600L, listening = 21 * 3600L) else MonthTime(reading = 3600) },
        )
        val story = buildYearStory(2026, listOf("BookOrbit" to data, "Grimmory" to YearData(YearWindow.calendar(2026))), emptyList(), day(12, 20))
        assertEquals("3 finished · 72 hours", bannerLine(story))
        assertEquals("From BookOrbit and Grimmory · 2026", openingLine(story))
        assertEquals("2 read, 1 listened to. 6,840 pages and 97 hours of narration. One every 118 days.", finishedLine(story))
        assertEquals("51 reading, 21 listening", splitLine(story))
        assertEquals("Your biggest month: 61 hours, and 2 books finished.", bestMonthLine(story))
    }

    @Test
    fun cardsWithNothingToShowAreLeftOut() {
        val empty = buildYearStory(2026, emptyList(), emptyList(), day(12, 20))
        assertEquals(listOf(YearCard.OPEN, YearCard.SUMMARY), yearCards(empty))
        val withHighlight = buildYearStory(
            2026,
            listOf("BookOrbit" to YearData(YearWindow.bookOrbit(2026), books = listOf(book("a", day(3, 1))))),
            listOf(YearHighlight("Beware", createdOn = day(3, 12))),
            day(12, 20),
        )
        assertEquals(
            listOf(YearCard.OPEN, YearCard.FINISHED, YearCard.TOP_BOOK, YearCard.HIGHLIGHT, YearCard.SUMMARY),
            yearCards(withHighlight),
        )
    }

    @Test
    fun theSummaryShowsHighlightsOnlyWhenThereAreSome() {
        val data = YearData(YearWindow.bookOrbit(2026), books = listOf(book("a", day(3, 1))))
        val none = buildYearStory(2026, listOf("BookOrbit" to data), emptyList(), day(12, 20))
        assertEquals(listOf("books finished", "reading and listening", "days with a book"), summaryTiles(none).map { it.second })
        val one = buildYearStory(2026, listOf("BookOrbit" to data), listOf(YearHighlight("Beware", createdOn = day(3, 12))), day(12, 20))
        assertEquals("1" to "highlight", summaryTiles(one).last())
    }

    @Test
    fun bookOrbitTimeThatCantBeSplitIsSaidSo() {
        val unsplit = buildYearStory(
            2026,
            listOf("BookOrbit" to YearData(YearWindow.bookOrbit(2026), months = List(12) { MonthTime(unsplit = 3600) })),
            emptyList(),
            day(12, 20),
        )
        assertNull(splitLine(unsplit))
        assertEquals("Your biggest month: 1 hour.", bestMonthLine(unsplit))
    }

    @Test
    fun smallerLines() {
        assertEquals("4 books · 31 h", authorLine(4, 31 * 3600L))
        assertEquals("1 book", authorLine(1, null))
        assertEquals("Bram Stoker · finished 31 October", topBookLine("Bram Stoker", day(10, 31)))
        assertEquals("Frankenstein · Mary Shelley · highlighted 12 March", highlightLine("Frankenstein", "Mary Shelley", day(3, 12)))
        assertEquals("highlighted 12 March", highlightLine(null, null, day(3, 12)))
    }
}

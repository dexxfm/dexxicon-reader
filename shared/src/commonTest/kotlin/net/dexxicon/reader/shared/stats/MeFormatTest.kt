package net.dexxicon.reader.shared.stats

import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toInstant
import net.dexxicon.reader.core.model.ServerType
import net.dexxicon.reader.core.model.stats.BookReading
import net.dexxicon.reader.core.model.stats.FunnelComparison
import net.dexxicon.reader.core.model.stats.LatencyBucket
import net.dexxicon.reader.core.model.stats.PageTurner
import net.dexxicon.reader.core.model.stats.ProgressFunnel
import net.dexxicon.reader.core.model.stats.ReadingGoal
import net.dexxicon.reader.core.model.stats.ReadingSession
import net.dexxicon.reader.core.model.stats.Sourced
import net.dexxicon.reader.shared.catalog.yourReadingFigures
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.time.ExperimentalTime

/** issue #535 — the words and numbers of Me's extra cards and the session lists. */
class MeFormatTest {

    private val zone = TimeZone.UTC
    private val today = LocalDate(2026, 12, 5)

    @OptIn(ExperimentalTime::class)
    private fun at(year: Int, month: Int, day: Int, hour: Int, minute: Int) =
        LocalDateTime(year, month, day, hour, minute).toInstant(zone).toEpochMilliseconds()

    @Test
    fun readingTimeInHoursAndMinutes() {
        assertEquals("41 h 20 m", formatReadingTime(41 * 3600L + 20 * 60))
        assertEquals("9 h 05 m", formatReadingTime(9 * 3600L + 5 * 60 + 59))
        assertEquals("40 min", formatReadingTime(40 * 60L))
        assertEquals("0 min", formatReadingTime(0))
        assertEquals("1,234 h 00 m", formatReadingTime(1234 * 3600L))
    }

    @Test
    fun sessionLengths() {
        assertEquals("48 min", formatSessionLength(48 * 60L))
        assertEquals("1 h 12 min", formatSessionLength(72 * 60L))
        assertEquals("2 h", formatSessionLength(120 * 60L))
        assertEquals("<1 min", formatSessionLength(20))
        assertEquals("1 min", formatSessionLength(45))
        assertEquals("0 min", formatSessionLength(0))
    }

    @Test
    fun hoursOfTheDay() {
        assertEquals("9:12 pm", formatClock(21, 12))
        assertEquals("12:05 am", formatClock(0, 5))
        assertEquals("12:30 pm", formatClock(12, 30))
        assertEquals("9 – 11 pm", formatHourRange(21))
        assertEquals("11 am – 1 pm", formatHourRange(11))
        assertEquals("11 pm – 1 am", formatHourRange(23))
        assertEquals("12 – 2 am", formatHourRange(0))
    }

    @Test
    fun whenASittingStarted() {
        assertEquals("Today, 9:12 pm", formatWhen(at(2026, 12, 5, 21, 12), today, zone))
        assertEquals("Yesterday, 7:05 am", formatWhen(at(2026, 12, 4, 7, 5), today, zone))
        assertEquals("Wed 2 Dec, 10:20 pm", formatWhen(at(2026, 12, 2, 22, 20), today, zone))
        assertEquals("Wed 31 Dec 2025, 9:00 am", formatWhen(at(2025, 12, 31, 9, 0), today, zone))
    }

    @Test
    fun shortDatesNameTheYearOnlyWhenItIsAnother() {
        assertEquals("24 Nov", formatShortDate(LocalDate(2026, 11, 24), 2026))
        assertEquals("24 Nov 2025", formatShortDate(LocalDate(2025, 11, 24), 2026))
    }

    @Test
    fun progressRangesAndGains() {
        assertEquals("55% → 62%", formatProgressRange(55.2, 61.6))
        assertEquals("to 62%", formatProgressRange(null, 62.0))
        assertNull(formatProgressRange(55.0, null))
        assertEquals("+7%", formatGain(7.0))
        assertEquals("+<1%", formatGain(0.3))
        assertNull(formatGain(0.0))
        assertNull(formatGain(-3.0))
        assertNull(formatGain(null))
    }

    @Test
    fun timeToFinish() {
        assertEquals("About 12 days", formatAboutDays(11.6))
        assertEquals("About 1 day", formatAboutDays(0.2))
        assertEquals("Under a week", latencyLabel(LatencyBucket(0, 7, 1)))
        assertEquals("1–4 weeks", latencyLabel(LatencyBucket(8, 30, 1)))
        assertEquals("1–3 months", latencyLabel(LatencyBucket(31, 90, 1)))
        assertEquals("6–12 months", latencyLabel(LatencyBucket(181, 365, 1)))
        assertEquals("Over a year", latencyLabel(LatencyBucket(366, null, 1)))
        val shown = shownLatencyBuckets(
            listOf(LatencyBucket(31, 90, 0), LatencyBucket(0, 7, 2), LatencyBucket(8, 30, 0), LatencyBucket(91, 180, 1), LatencyBucket(731, null, 0)),
        )
        assertEquals(listOf(0, 8, 31, 91), shown.map { it.minDays })
        assertEquals(emptyList(), shownLatencyBuckets(listOf(LatencyBucket(0, 7, 0))))
    }

    @Test
    fun goalAndFunnelLines() {
        assertEquals(
            "The line is where you'd be by now to make it · 6 to go",
            goalLine(ReadingGoal(2026, 20, 14, 18.0)),
        )
        assertEquals("Goal reached · 21 books so far", goalLine(ReadingGoal(2026, 20, 21, 18.0)))
        val funnel = FunnelComparison(365, ProgressFunnel(52, 41, 33, 27, 23), ProgressFunnel(50, 30, 25, 20, 19))
        assertEquals("You finish 44% of the books you start · up from 38% the year before", finishRateLine(funnel))
        assertEquals(
            "You finish 44% of the books you start · down from 60% the 90 days before",
            finishRateLine(FunnelComparison(90, funnel.current, ProgressFunnel(10, 8, 7, 6, 6))),
        )
        assertEquals("You finish 44% of the books you start", finishRateLine(funnel.copy(previous = null)))
        assertNull(finishRateLine(FunnelComparison(365, ProgressFunnel(0, 0, 0, 0, 0), null)))
    }

    @Test
    fun sessionLines() {
        val session = ReadingSession("s", "1", "Ivanhoe", null, 0, 2880, 55.0, 62.0, "KOReader")
        assertEquals("55% → 62% · KOReader", sessionDetail(session))
        assertEquals("KOReader", sessionDetail(session.copy(endProgress = null)))
        assertEquals("", sessionDetail(session.copy(endProgress = null, source = null)))
        val reading = BookReading(totalSeconds = 6 * 3600L + 40 * 60, sittings = 9, startedAt = null, sessions = emptyList())
        assertEquals("Ivanhoe · 9 sittings · 6 h 40 m", sessionsSubtitle("Ivanhoe", reading))
        assertEquals("9 sittings · 4 min on average", pageTurnerDetail(PageTurner("s", "1", "A", null, 90, 9, 240)))
        assertEquals("1 sitting", pageTurnerDetail(PageTurner("s", "1", "A", null, 90, 1, 0)))
        assertEquals("3.9", formatRating(3.94))
        assertEquals("4.0", formatRating(3.96))
    }

    @Test
    fun yourReadingBoxes() {
        val reading = BookReading(totalSeconds = 6 * 3600L + 40 * 60, sittings = 9, startedAt = at(2026, 11, 24, 13, 10), sessions = emptyList())
        val figures = yourReadingFigures(reading, today, zone)!!
        assertEquals("6 h 40 m", figures.timeRead)
        assertEquals("9", figures.sittings)
        assertEquals("24 Nov", figures.started)
        assertEquals("1,234 h", yourReadingFigures(reading.copy(totalSeconds = 1234 * 3600L + 59 * 60), today, zone)!!.timeRead)
        assertEquals("99 h 59 m", yourReadingFigures(reading.copy(totalSeconds = 99 * 3600L + 59 * 60), today, zone)!!.timeRead)
        assertNull(yourReadingFigures(reading.copy(sittings = 0), today, zone))
        assertNull(yourReadingFigures(null, today, zone))
    }

    @Test
    fun readingTimeNoteWithAndWithoutTheDay() {
        assertEquals(
            "Reading in Dexxicon counts from 5 Dec. Reading in your servers' own apps counts from before.",
            readingTimeNote(LocalDate(2026, 12, 5), 2026),
        )
        assertEquals(
            "Reading in Dexxicon counts from when it started sending your reading time. Reading in your servers' own apps counts from before.",
            readingTimeNote(null, 2026),
        )
    }

    @Test
    fun cardsNameTheirServerFamilyOnlyWhenTheUserHasAnother() {
        val both = setOf(ServerType.BOOKORBIT, ServerType.GRIMMORY)
        assertEquals("Grimmory", sourceLabel(Sourced(1, setOf(ServerType.GRIMMORY)), both))
        assertEquals("BookOrbit", sourceLabel(Sourced(1, setOf(ServerType.BOOKORBIT)), both))
        assertNull(sourceLabel(Sourced(1, both), both))
        assertNull(sourceLabel(Sourced(1, setOf(ServerType.GRIMMORY)), setOf(ServerType.GRIMMORY)))
    }
}

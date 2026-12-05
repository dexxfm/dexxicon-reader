package net.dexxicon.reader.core.data.stats

import com.google.common.truth.Truth.assertThat
import kotlinx.datetime.LocalDate
import net.dexxicon.reader.core.model.ServerType
import net.dexxicon.reader.core.model.stats.FinishLatency
import net.dexxicon.reader.core.model.stats.FunnelComparison
import net.dexxicon.reader.core.model.stats.GenreTime
import net.dexxicon.reader.core.model.stats.LatencyBucket
import net.dexxicon.reader.core.model.stats.PageTurner
import net.dexxicon.reader.core.model.stats.ProgressFunnel
import net.dexxicon.reader.core.model.stats.RatingSpread
import net.dexxicon.reader.core.model.stats.ReadingGoal
import net.dexxicon.reader.core.model.stats.ReadingRhythm
import net.dexxicon.reader.core.model.stats.ReadingSession
import net.dexxicon.reader.core.model.stats.ReadingTime
import org.junit.Test

/** issue #535 — adding up the Me tab's extra cards across servers. */
class MeCombineTest {

    private fun day(month: Int, d: Int, year: Int = 2026) = LocalDate(year, month, d)
    private val today = day(12, 5) // a Saturday

    @Test
    fun `streaks count today, or yesterday when today has no reading yet`() {
        val days = setOf(day(12, 1), day(12, 2), day(12, 3), day(12, 4), day(11, 10), day(11, 11))
        assertThat(deriveStreaks(days, today)).isEqualTo(4 to 4)
        assertThat(deriveStreaks(days + day(12, 5), today)).isEqualTo(5 to 5)
        // A day missed: the current streak is over, the longest stays.
        assertThat(deriveStreaks(setOf(day(12, 1), day(12, 2), day(12, 3)), today)).isEqualTo(0 to 3)
        assertThat(deriveStreaks(emptySet(), today)).isEqualTo(0 to 0)
    }

    @Test
    fun `a streak runs across the turn of a year`() {
        val days = setOf(day(12, 30, 2025), day(12, 31, 2025), day(1, 1), day(1, 2))
        assertThat(deriveStreaks(days, day(1, 2))).isEqualTo(4 to 4)
    }

    @Test
    fun `day shades come from time read, or sittings where time isn't known`() {
        assertThat(levelForSeconds(0)).isEqualTo(0)
        assertThat(levelForSeconds(10 * 60)).isEqualTo(1)
        assertThat(levelForSeconds(40 * 60)).isEqualTo(2)
        assertThat(levelForSeconds(2 * 3600)).isEqualTo(3)
        assertThat(levelForSessions(1)).isEqualTo(1)
        assertThat(levelForSessions(7)).isEqualTo(3)
    }

    @Test
    fun `the grid is 26 Monday-first weeks ending this week, with days to come left blank`() {
        val (weeks, months) = readingGrid(today) { if (it == day(12, 1)) 3 else 0 }
        assertThat(weeks).hasSize(ReadingTime.GRID_WEEKS)
        assertThat(weeks.all { it.size == 7 }).isTrue()
        val last = weeks.last()
        assertThat(last.first().date).isEqualTo("2026-11-30") // the Monday
        assertThat(last[1].level).isEqualTo(3) // 1 December
        assertThat(last[5].level).isEqualTo(0) // today
        assertThat(last[6].level).isEqualTo(-1) // tomorrow
        assertThat(weeks.first().first().date).isEqualTo("2026-06-08")
        // December starts in the last column; June 8 is past June's first day, so July comes first.
        assertThat(months.first().second).isEqualTo(7)
        assertThat(months.last()).isEqualTo(25 to 12)
    }

    @Test
    fun `the typical time to finish is the middle book, spread through its bucket`() {
        // 7 + 6 + 5 + 3 + 2 = 23 books; the middle (11.5th) is the 4.5th of the 8–30 bucket.
        val buckets = listOf(
            LatencyBucket(0, 7, 7),
            LatencyBucket(8, 30, 6),
            LatencyBucket(31, 90, 5),
            LatencyBucket(91, 180, 3),
            LatencyBucket(731, null, 2),
        )
        assertThat(estimateMedianDays(buckets)!!).isWithin(0.01).of(8 + 4.5 / 6 * 23)
        assertThat(estimateMedianDays(listOf(LatencyBucket(731, null, 3)))).isEqualTo(731.0)
        assertThat(estimateMedianDays(listOf(LatencyBucket(0, 7, 0)))).isNull()
    }

    @Test
    fun `one server keeps its own median, several are estimated from the summed buckets`() {
        val a = FinishLatency(listOf(LatencyBucket(0, 7, 4), LatencyBucket(8, 30, 0)), typicalDays = 5.0)
        val b = FinishLatency(listOf(LatencyBucket(0, 7, 0), LatencyBucket(8, 30, 4)), typicalDays = 20.0)
        assertThat(combineLatency(listOf(a))).isEqualTo(a)
        val both = combineLatency(listOf(a, b))!!
        assertThat(both.buckets).containsExactly(LatencyBucket(0, 7, 4), LatencyBucket(8, 30, 4)).inOrder()
        assertThat(both.finished).isEqualTo(8)
        assertThat(both.typicalDays!!).isWithin(0.01).of(8.0) // the 4th book ends the first bucket
        assertThat(combineLatency(listOf(FinishLatency(emptyList(), null)))).isNull()
    }

    @Test
    fun `funnels add up, comparing only when every server compared`() {
        val a = FunnelComparison(365, ProgressFunnel(10, 8, 6, 5, 4), ProgressFunnel(10, 5, 4, 3, 2))
        val b = FunnelComparison(365, ProgressFunnel(6, 5, 4, 3, 3), ProgressFunnel(4, 3, 2, 2, 2))
        val both = combineFunnels(listOf(a, b))!!
        assertThat(both.current).isEqualTo(ProgressFunnel(16, 13, 10, 8, 7))
        assertThat(both.previous).isEqualTo(ProgressFunnel(14, 8, 6, 5, 4))
        assertThat(combineFunnels(listOf(a, b.copy(previous = null)))!!.previous).isNull()
        assertThat(combineFunnels(listOf(FunnelComparison(365, ProgressFunnel(0, 0, 0, 0, 0), null)))).isNull()
    }

    @Test
    fun `genres add up by name, whatever the case, most first`() {
        val genres = combineGenres(
            listOf(
                listOf(GenreTime("Fantasy", 3600), GenreTime("History", 600), GenreTime(" ", 50)),
                listOf(GenreTime("fantasy", 1800), GenreTime("Comics", 2000), GenreTime("Poetry", 0)),
            ),
        )
        assertThat(genres).containsExactly(GenreTime("Fantasy", 5400), GenreTime("Comics", 2000), GenreTime("History", 600)).inOrder()
    }

    @Test
    fun `ratings on a ten-point scale are halved, rounding up`() {
        assertThat(ratingSpread(listOf(5 to 6L, 4 to 9L, 1 to 1L)).counts).containsExactly(1L, 0L, 0L, 9L, 6L).inOrder()
        assertThat(ratingSpread(listOf(10 to 2L, 9 to 1L, 3 to 4L)).counts).containsExactly(0L, 4L, 0L, 0L, 3L).inOrder()
        assertThat(combineRatings(listOf(RatingSpread(listOf(1, 0, 0, 0, 0)), RatingSpread(listOf(0, 0, 0, 0, 2))))!!.counts)
            .containsExactly(1L, 0L, 0L, 0L, 2L).inOrder()
        assertThat(combineRatings(listOf(RatingSpread(List(5) { 0L })))).isNull()
    }

    @Test
    fun `goals add up and the pace is where the year has got to`() {
        val goal = combineGoals(listOf(ReadingGoal(2026, 12, 10, 0.0), ReadingGoal(2026, 8, 4, 0.0)), day(7, 2))!!
        assertThat(goal.goalBooks).isEqualTo(20)
        assertThat(goal.finished).isEqualTo(14)
        // 2 July is day 183 of 365.
        assertThat(goal.expectedByNow).isWithin(0.001).of(20.0 * 183 / 365)
        assertThat(combineGoals(emptyList(), today)).isNull()
    }

    @Test
    fun `reading time joins every server's days for streaks and the grid`() {
        val bookOrbit = ServerMe(
            daySeconds = mapOf(day(12, 4) to 3600L, day(12, 3) to 600L, day(11, 2, 2025) to 900L),
            activeDays = setOf(day(12, 4), day(12, 3), day(11, 2, 2025)),
            currentStreak = 2,
            longestStreak = 9,
            secondsThisYear = 4200,
            hasTime = true,
        )
        val grimmory = ServerMe(
            daySessions = mapOf(day(12, 2) to 2),
            activeDays = setOf(day(12, 2), day(12, 5)),
            currentStreak = 1,
            longestStreak = 1,
            secondsThisYear = 1800,
            hasTime = true,
        )
        val time = combineTime(listOf(bookOrbit, grimmory, ServerMe()), today)!!
        assertThat(time.seconds).isEqualTo(6000)
        // 2, 3, 4 and 5 December together, though neither server alone has four in a row.
        assertThat(time.currentStreak).isEqualTo(4)
        // The server's own longest streak is longer than anything in these days.
        assertThat(time.longestStreak).isEqualTo(9)
        assertThat(time.daysRead).isEqualTo(4)
        val week = time.weeks.last()
        assertThat(week[2].level).isEqualTo(2) // 2 December: two sittings
        assertThat(week[4].level).isEqualTo(3) // 4 December: an hour
        assertThat(week[5].level).isEqualTo(1) // today: active, no more known
        assertThat(combineTime(listOf(ServerMe()), today)).isNull()
    }

    @Test
    fun `each card names the server families it came from`() {
        val bookOrbit = ServerMe(
            goal = ReadingGoal(2026, 20, 14, 0.0),
            hasTime = true,
            rhythm = ReadingRhythm(List(24) { if (it == 21) 100L else 0L }, List(7) { 0L }),
            latency = FinishLatency(listOf(LatencyBucket(0, 7, 3)), 4.0),
            genres = listOf(GenreTime("Fantasy", 100)),
        )
        val grimmory = ServerMe(
            hasTime = true,
            rhythm = ReadingRhythm(List(24) { if (it == 22) 50L else 0L }, List(7) { 0L }),
            genres = listOf(GenreTime("Fantasy", 50)),
            ratings = RatingSpread(listOf(0, 0, 1, 0, 0)),
            pageTurners = listOf(
                PageTurner("gr", "1", "A", null, 80, 4, 600),
                PageTurner("gr", "2", "B", null, 92, 9, 900),
                PageTurner("gr", "3", "C", null, 81, 5, 300),
                PageTurner("gr", "4", "D", null, 50, 2, 300),
            ),
        )
        val sessions = listOf(
            ReadingSession("bo", "1", "Old", null, 1_000, 60, null, null, null),
            ReadingSession("bo", "2", "New", null, 5_000, 60, null, null, null),
        )
        val more = combineMe(
            servers = listOf(ServerType.BOOKORBIT to bookOrbit, ServerType.GRIMMORY to grimmory),
            recent = listOf(ServerType.BOOKORBIT to sessions, ServerType.GRIMMORY to emptyList()),
            today = today,
        )
        assertThat(more.goal!!.from).containsExactly(ServerType.BOOKORBIT)
        assertThat(more.time!!.from).containsExactly(ServerType.BOOKORBIT, ServerType.GRIMMORY)
        assertThat(more.rhythm!!.value.peakStart).isEqualTo(21)
        assertThat(more.latency!!.from).containsExactly(ServerType.BOOKORBIT)
        assertThat(more.genres!!.value.single()).isEqualTo(GenreTime("Fantasy", 150))
        assertThat(more.ratings!!.from).containsExactly(ServerType.GRIMMORY)
        assertThat(more.pageTurners!!.value.map { it.title }).containsExactly("B", "C", "A").inOrder()
        assertThat(more.recent!!.value.map { it.title }).containsExactly("New", "Old").inOrder()
        assertThat(more.recent!!.from).containsExactly(ServerType.BOOKORBIT)
        assertThat(more.funnel).isNull()
    }

    @Test
    fun `timestamps come as ISO instants, local date-times or epoch seconds`() {
        assertThat(parseInstantMillis("2026-12-05T21:12:00Z")).isEqualTo(1_796_505_120_000)
        assertThat(parseInstantMillis("2026-12-05T21:12:00.000Z")).isEqualTo(1_796_505_120_000)
        assertThat(parseInstantMillis("2026-12-05T22:12:00+01:00")).isEqualTo(1_796_505_120_000)
        assertThat(parseInstantMillis("2026-12-05T21:12:00")).isEqualTo(1_796_505_120_000)
        assertThat(parseInstantMillis("1796505120.5")).isEqualTo(1_796_505_120_500)
        assertThat(parseInstantMillis("1796505120500")).isEqualTo(1_796_505_120_500)
        assertThat(parseInstantMillis("yesterday")).isNull()
        assertThat(parseInstantMillis(null)).isNull()
    }

    @Test
    fun `ISO weeks start on Monday and belong to the year of their Thursday`() {
        assertThat(isoWeek(day(12, 5))).isEqualTo(2026 to 49)
        assertThat(isoWeek(day(1, 1))).isEqualTo(2026 to 1) // a Thursday
        assertThat(isoWeek(day(12, 31, 2024))).isEqualTo(2025 to 1)
        assertThat(isoWeek(day(1, 1, 2027))).isEqualTo(2026 to 53)
        assertThat(isoWeeksBetween(day(11, 30), day(12, 7))).containsExactly(2026 to 50, 2026 to 49).inOrder()
    }
}

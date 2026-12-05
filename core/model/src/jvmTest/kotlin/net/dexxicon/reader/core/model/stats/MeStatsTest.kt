package net.dexxicon.reader.core.model.stats

import com.google.common.truth.Truth.assertThat
import org.junit.Test

/** issue #535 — the Me tab's card models. */
class MeStatsTest {

    @Test
    fun `finish rate is finished over started, rounded`() {
        assertThat(ProgressFunnel(52, 41, 33, 27, 23).finishRate).isEqualTo(44)
        assertThat(ProgressFunnel(0, 0, 0, 0, 0).finishRate).isNull()
    }

    @Test
    fun `funnels add step by step`() {
        val sum = ProgressFunnel(10, 8, 6, 4, 2) + ProgressFunnel(5, 4, 3, 2, 1)
        assertThat(sum).isEqualTo(ProgressFunnel(15, 12, 9, 6, 3))
    }

    @Test
    fun `peak is the two-hour stretch read most, wrapping past midnight`() {
        val hours = MutableList(24) { 0L }
        hours[21] = 50; hours[22] = 70; hours[8] = 100
        assertThat(ReadingRhythm(hours, List(7) { 0L }).peakStart).isEqualTo(21)

        val late = MutableList(24) { 0L }
        late[23] = 40; late[0] = 40
        assertThat(ReadingRhythm(late, List(7) { 0L }).peakStart).isEqualTo(23)

        assertThat(ReadingRhythm(List(24) { 0L }, List(7) { 0L }).peakStart).isNull()
    }

    @Test
    fun `favourite weekday is the one read most, Monday first`() {
        val rhythm = ReadingRhythm(List(24) { 0L }, listOf(10L, 0, 0, 0, 0, 0, 30))
        assertThat(rhythm.favouriteWeekday).isEqualTo(6)
        assertThat(ReadingRhythm(List(24) { 0L }, List(7) { 0L }).favouriteWeekday).isNull()
        assertThat(ReadingRhythm(List(24) { 0L }, List(7) { 0L }).isEmpty).isTrue()
    }

    @Test
    fun `rating average weighs each star by its count`() {
        val spread = RatingSpread(listOf(0, 1, 4, 9, 6))
        assertThat(spread.rated).isEqualTo(20)
        // (2×1 + 3×4 + 4×9 + 5×6) / 20
        assertThat(spread.average!!).isWithin(0.001).of(4.0)
        assertThat(RatingSpread(List(5) { 0L }).average).isNull()
    }

    @Test
    fun `goal shows what's done, the pace and how many to go`() {
        val goal = ReadingGoal(year = 2026, goalBooks = 20, finished = 14, expectedByNow = 18.4)
        assertThat(goal.toGo).isEqualTo(6)
        assertThat(goal.done).isWithin(0.001f).of(0.7f)
        assertThat(goal.pace).isWithin(0.001f).of(0.92f)
        assertThat(goal.copy(finished = 25).toGo).isEqualTo(0)
        assertThat(goal.copy(finished = 25).done).isEqualTo(1f)
    }

    @Test
    fun `a session's gain is its end less its start, where both are known`() {
        val session = ReadingSession("s", "1", "Ivanhoe", null, 0L, 2880, startProgress = 55.0, endProgress = 62.0, source = null)
        assertThat(session.gained).isEqualTo(7.0)
        assertThat(session.copy(startProgress = null).gained).isNull()
    }

    @Test
    fun `latency counts every bucket's books`() {
        val latency = FinishLatency(listOf(LatencyBucket(0, 7, 7), LatencyBucket(8, 30, 6), LatencyBucket(731, null, 2)), 12.0)
        assertThat(latency.finished).isEqualTo(15)
    }
}

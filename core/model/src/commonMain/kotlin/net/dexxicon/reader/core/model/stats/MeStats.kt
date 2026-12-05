package net.dexxicon.reader.core.model.stats

import net.dexxicon.reader.core.model.ServerType
import kotlin.math.roundToInt

/**
 * issue #535 — the Me tab's cards beyond the reading summary, each added up across the user's
 * servers. A card is null (or empty) when no server had anything for it, and the screen hides it.
 */
data class MeMore(
    val goal: Sourced<ReadingGoal>? = null,
    val time: Sourced<ReadingTime>? = null,
    val recent: Sourced<List<ReadingSession>>? = null,
    val rhythm: Sourced<ReadingRhythm>? = null,
    val funnel: Sourced<FunnelComparison>? = null,
    val latency: Sourced<FinishLatency>? = null,
    val genres: Sourced<List<GenreTime>>? = null,
    val ratings: Sourced<RatingSpread>? = null,
    val pageTurners: Sourced<List<PageTurner>>? = null,
) {
    companion object {
        val EMPTY = MeMore()
    }
}

/** A card's numbers and the server families they came from, for its "BookOrbit" / "Grimmory" label. */
data class Sourced<T>(val value: T, val from: Set<ServerType>)

/** BookOrbit's yearly goal: [goalBooks] books in [year], [finished] so far. */
data class ReadingGoal(
    val year: Int,
    val goalBooks: Int,
    val finished: Int,
    /** Books the user would have finished by today, on pace for the goal. */
    val expectedByNow: Double,
) {
    val toGo: Int get() = (goalBooks - finished).coerceAtLeast(0)

    /** 0–1, how much of the goal is done. */
    val done: Float get() = if (goalBooks <= 0) 0f else (finished.toFloat() / goalBooks).coerceIn(0f, 1f)

    /** 0–1, where the pace line sits. */
    val pace: Float get() = if (goalBooks <= 0) 0f else (expectedByNow / goalBooks).toFloat().coerceIn(0f, 1f)
}

/** One day in the reading grid: [level] 0 (none) to 3 (a lot); -1 for a day still to come. */
data class GridDay(val date: String, val level: Int)

/** The Reading time card: this year's time, the streaks, and the last [GRID_WEEKS] weeks. */
data class ReadingTime(
    val year: Int,
    /** Time read this year, as far as the servers say. */
    val seconds: Long,
    val currentStreak: Int,
    val longestStreak: Int,
    /** Days with reading this year. */
    val daysRead: Int,
    /** [GRID_WEEKS] weeks, oldest first, each Monday to Sunday. */
    val weeks: List<List<GridDay>>,
    /** Month labels for the grid: the week column each month starts in, and the month (1–12). */
    val months: List<Pair<Int, Int>>,
) {
    companion object {
        const val GRID_WEEKS = 26
    }
}

/** Reading time by hour of day (24, from midnight) and by weekday (7, Monday first). */
data class ReadingRhythm(val hourSeconds: List<Long>, val weekdaySeconds: List<Long>) {
    val isEmpty: Boolean get() = hourSeconds.all { it <= 0 } && weekdaySeconds.all { it <= 0 }

    /**
     * The first hour of the two-hour stretch read the most (wrapping past midnight), or null with
     * no reading at all. A tie goes to the earlier hour.
     */
    val peakStart: Int?
        get() {
            if (hourSeconds.size != 24 || hourSeconds.all { it <= 0 }) return null
            return (0 until 24).maxByOrNull { h -> hourSeconds[h] + hourSeconds[(h + 1) % 24] }
        }

    /** 0 = Monday … 6 = Sunday; null with no reading. A tie goes to the earlier day. */
    val favouriteWeekday: Int?
        get() = weekdaySeconds.withIndex().filter { it.value > 0 }.maxByOrNull { it.value }?.index
}

/** How many books got past each point. */
data class ProgressFunnel(
    val started: Int,
    val past25: Int,
    val past50: Int,
    val past75: Int,
    val finished: Int,
) {
    /** 0–100, or null with nothing started. */
    val finishRate: Int? get() = if (started <= 0) null else (100.0 * finished / started).roundToInt()

    operator fun plus(other: ProgressFunnel) = ProgressFunnel(
        started + other.started,
        past25 + other.past25,
        past50 + other.past50,
        past75 + other.past75,
        finished + other.finished,
    )
}

/** The last [days] days, and the [days] before them where every server said. */
data class FunnelComparison(val days: Int, val current: ProgressFunnel, val previous: ProgressFunnel?)

/** Books finished in [minDays]–[maxDays] days from starting; [maxDays] null for "longer". */
data class LatencyBucket(val minDays: Int, val maxDays: Int?, val count: Int)

/** Time to finish: buckets added up, and the typical number of days. */
data class FinishLatency(
    val buckets: List<LatencyBucket>,
    /** The server's own median for one server; an estimate from [buckets] for several. */
    val typicalDays: Double?,
) {
    val finished: Int get() = buckets.sumOf { it.count }
}

data class GenreTime(val genre: String, val seconds: Long)

/** The user's own ratings: [counts] index 0 is one star … index 4 is five. */
data class RatingSpread(val counts: List<Long>) {
    val rated: Long get() = counts.sum()

    val average: Double?
        get() = if (rated <= 0) null else counts.withIndex().sumOf { (i, c) -> (i + 1) * c.toDouble() } / rated
}

/** A Grimmory page-turner: [score] 0–100. */
data class PageTurner(
    val serverId: String,
    val bookId: String,
    val title: String,
    val coverUrl: String?,
    val score: Int,
    val sittings: Int,
    val averageSeconds: Long,
)

/** One sitting with a book, as its server recorded it. */
data class ReadingSession(
    val serverId: String,
    val bookId: String,
    val title: String?,
    val coverUrl: String?,
    /** Epoch milliseconds. */
    val startedAt: Long,
    val durationSeconds: Long,
    /** Percent (0–100) at the start and end, where the server knows. */
    val startProgress: Double?,
    val endProgress: Double?,
    /** Where it was read: "KOReader", "Web reader"…; null where the server doesn't say. */
    val source: String?,
) {
    /** Percent gained, where known. */
    val gained: Double? get() = if (startProgress != null && endProgress != null) endProgress - startProgress else null
}

/** A book's reading on one server: its totals and every session, newest first. */
data class BookReading(
    val totalSeconds: Long,
    val sittings: Int,
    /** Epoch milliseconds of the first session; null with none. */
    val startedAt: Long?,
    val sessions: List<ReadingSession>,
)

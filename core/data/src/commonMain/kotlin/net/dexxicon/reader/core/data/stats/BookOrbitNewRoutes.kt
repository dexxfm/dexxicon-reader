package net.dexxicon.reader.core.data.stats

import io.ktor.client.plugins.ResponseException
import io.ktor.http.URLBuilder
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import net.dexxicon.reader.core.model.Server
import net.dexxicon.reader.core.serverapi.stats.BookOrbitActivityGoal
import net.dexxicon.reader.core.serverapi.stats.BookOrbitActivityOverview
import net.dexxicon.reader.core.serverapi.stats.BookOrbitActivitySnapshot
import net.dexxicon.reader.core.serverapi.stats.BookOrbitCompletionLatency
import net.dexxicon.reader.core.serverapi.stats.BookOrbitDailyReading
import net.dexxicon.reader.core.serverapi.stats.BookOrbitFinishedBooks
import net.dexxicon.reader.core.serverapi.stats.BookOrbitFunnel
import net.dexxicon.reader.core.serverapi.stats.BookOrbitFunnelComparison
import net.dexxicon.reader.core.serverapi.stats.BookOrbitGenreHours
import net.dexxicon.reader.core.serverapi.stats.BookOrbitGenreTime
import net.dexxicon.reader.core.serverapi.stats.BookOrbitHourStat
import net.dexxicon.reader.core.serverapi.stats.BookOrbitLatencyBucket
import net.dexxicon.reader.core.serverapi.stats.BookOrbitReadingCalendar
import net.dexxicon.reader.core.serverapi.stats.BookOrbitReadingRhythm
import net.dexxicon.reader.core.serverapi.stats.BookOrbitReadingYear
import net.dexxicon.reader.core.serverapi.stats.BookOrbitRhythmCell
import net.dexxicon.reader.core.serverapi.stats.BookOrbitStopFunnel
import net.dexxicon.reader.core.serverapi.stats.BookOrbitWeekdayStat
import net.dexxicon.reader.core.serverapi.stats.BookOrbitWhereYouStop

/**
 * issue #782 — BookOrbit 3.13.0 removed the statistics routes the app first used and rebuilt them
 * as its Library Stats and My Reading pages. Older servers still have only the old routes, so the
 * old ones are asked first and the new ones only when the old one answers 404. The new answers
 * are turned into the old shapes here, so the rest of Stats, Me and Year in Review is unchanged.
 */
internal object BookOrbitNewRoutes {
    /** The My Reading routes' rolling period: the last twelve months up to today. */
    const val LAST_12_MONTHS = "last-12-months"

    /** Days in [LAST_12_MONTHS], for the funnel's "compared with the year before". */
    const val LAST_12_MONTHS_DAYS = 365
}

/** Runs [old]; when the server answers 404 (a route 3.13.0 removed), runs [new] instead. */
internal suspend inline fun <T> oldOrNew(old: () -> T, new: () -> T): T = try {
    old()
} catch (e: ResponseException) {
    if (e.response.status.value != 404) throw e
    new()
}

/** A My Reading route for [period] (a year, or [BookOrbitNewRoutes.LAST_12_MONTHS]). */
internal fun Server.readingStatsUrl(name: String, period: String): String =
    URLBuilder(resolve("/api/v1/user-statistics/$name")).apply { parameters.append("period", period) }.buildString()

/** Each day's reading and listening time, as `daily-reading` gave it. */
internal fun BookOrbitReadingCalendar.toDaily(): List<BookOrbitDailyReading> =
    days.map { BookOrbitDailyReading(it.day, it.readingSeconds.coerceAtLeast(0) + it.listeningSeconds.coerceAtLeast(0)) }

/** Time per hour of the day, as `peak-hours` gave it. */
internal fun BookOrbitReadingRhythm.toHours(): List<BookOrbitHourStat> =
    cells.filter { it.hour in 0..23 }.groupBy { it.hour }.map { (hour, cells) ->
        BookOrbitHourStat(hour = hour, readingSeconds = cells.sumOf { it.seconds() })
    }

/** Time per day of the week (0 = Sunday), as `favorite-days` gave it. */
internal fun BookOrbitReadingRhythm.toWeekdays(): List<BookOrbitWeekdayStat> =
    cells.filter { it.dayOfWeek in 0..6 }.groupBy { it.dayOfWeek }.map { (day, cells) ->
        BookOrbitWeekdayStat(dayOfWeek = day, readingSeconds = cells.sumOf { it.seconds() })
    }

private fun BookOrbitRhythmCell.seconds() =
    readingSeconds.coerceAtLeast(0) + listeningSeconds.coerceAtLeast(0)

/** The yearly goal and streaks, as `activity-overview` gave them. */
internal fun BookOrbitReadingYear.toOverview(year: Int) = BookOrbitActivityOverview(
    snapshot = BookOrbitActivitySnapshot(currentStreak = currentStreak, longestStreak = longestStreak),
    goal = BookOrbitActivityGoal(year = year, goalBooks = goalBooks, completedBooks = finishedCount),
)

/** How far books got, against the period before, as `progress-funnel` gave it. */
internal fun BookOrbitWhereYouStop.toFunnel() = BookOrbitFunnelComparison(
    days = BookOrbitNewRoutes.LAST_12_MONTHS_DAYS,
    current = current.all.toFunnel(),
    previous = previous?.all?.toFunnel(),
)

private fun BookOrbitStopFunnel.toFunnel() = BookOrbitFunnel(started, reached25, reached50, reached75, finished)

/** Time per genre, as `genre-reading-time` gave it. Books without a genre are left out, as before. */
internal fun BookOrbitGenreHours.toGenres(): List<BookOrbitGenreTime> =
    genres.mapNotNull { g -> g.name?.takeIf { it.isNotBlank() }?.let { BookOrbitGenreTime(it, g.seconds.coerceAtLeast(0)) } }

/**
 * Days from start to finish of the period's finished books, in the buckets `completion-latency`
 * used (BookOrbit 3.12.0). Books without a start day are left out; null when none has one.
 */
internal fun BookOrbitFinishedBooks.toLatency(zone: TimeZone): BookOrbitCompletionLatency? {
    val days = books.mapNotNull { book ->
        val start = YearInReview.parseDay(book.startedOn, zone) ?: return@mapNotNull null
        val end = YearInReview.parseDay(book.endedOn, zone) ?: return@mapNotNull null
        (end.toEpochDays() - start.toEpochDays()).toInt().takeIf { it >= 0 }
    }.sorted()
    if (days.isEmpty()) return null
    val buckets = LATENCY_BUCKETS.map { (min, max) ->
        BookOrbitLatencyBucket(
            label = if (max == null) "${min}d+" else "$min-${max}d",
            minDays = min,
            maxDays = max,
            count = days.count { it >= min && (max == null || it <= max) },
        )
    }
    return BookOrbitCompletionLatency(totalCompletions = days.size, medianDays = median(days), buckets = buckets)
}

private val LATENCY_BUCKETS = listOf(0 to 7, 8 to 30, 31 to 90, 91 to 180, 181 to 365, 366 to 730, 731 to null)

private fun median(sorted: List<Int>): Double {
    val mid = sorted.size / 2
    return if (sorted.size % 2 == 1) sorted[mid].toDouble() else (sorted[mid - 1] + sorted[mid]) / 2.0
}

/** Last year and this year, the two calendars Me reads its days from. */
internal fun calendarYears(today: LocalDate): List<Int> = listOf(today.year - 1, today.year)

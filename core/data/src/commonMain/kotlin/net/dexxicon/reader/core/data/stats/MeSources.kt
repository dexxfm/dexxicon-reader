package net.dexxicon.reader.core.data.stats

import io.ktor.client.plugins.ResponseException
import io.ktor.http.URLBuilder
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.io.IOException
import net.dexxicon.reader.core.model.Server
import net.dexxicon.reader.core.model.stats.FinishLatency
import net.dexxicon.reader.core.model.stats.FunnelComparison
import net.dexxicon.reader.core.model.stats.GenreTime
import net.dexxicon.reader.core.model.stats.LatencyBucket
import net.dexxicon.reader.core.model.stats.PageTurner
import net.dexxicon.reader.core.model.stats.ProgressFunnel
import net.dexxicon.reader.core.model.stats.ReadingGoal
import net.dexxicon.reader.core.model.stats.ReadingRhythm
import net.dexxicon.reader.core.serverapi.stats.BookOrbitActivityOverview
import net.dexxicon.reader.core.serverapi.stats.BookOrbitCompletionLatency
import net.dexxicon.reader.core.serverapi.stats.BookOrbitDailyReading
import net.dexxicon.reader.core.serverapi.stats.BookOrbitFunnel
import net.dexxicon.reader.core.serverapi.stats.BookOrbitFunnelComparison
import net.dexxicon.reader.core.serverapi.stats.BookOrbitGenreTime
import net.dexxicon.reader.core.serverapi.stats.BookOrbitHourStat
import net.dexxicon.reader.core.serverapi.stats.BookOrbitStatsApi
import net.dexxicon.reader.core.serverapi.stats.BookOrbitWeekdayStat
import net.dexxicon.reader.core.serverapi.stats.GrimmoryBookDistributions
import net.dexxicon.reader.core.serverapi.stats.GrimmoryDayCount
import net.dexxicon.reader.core.serverapi.stats.GrimmoryGenreTime
import net.dexxicon.reader.core.serverapi.stats.GrimmoryHourStat
import net.dexxicon.reader.core.serverapi.stats.GrimmoryPageTurner
import net.dexxicon.reader.core.serverapi.stats.GrimmoryStatsApi
import net.dexxicon.reader.core.serverapi.stats.GrimmoryStreak
import net.dexxicon.reader.core.serverapi.stats.GrimmoryWeekdayStat

/** issue #535 — how one server's extra Me numbers came back. */
sealed interface MeResult {
    data class Ready(val data: ServerMe) : MeResult

    /** The account may not see its reading stats there (Grimmory answers 403). */
    data object NoPermission : MeResult

    data class Failed(val message: String) : MeResult
}

/** issue #535 — one server family's numbers for the Me tab's extra cards. */
interface MeSource {
    suspend fun me(server: Server, today: LocalDate): MeResult
}

/** How far back BookOrbit's look-back routes go for each card. */
internal object BookOrbitWindows {
    /** Two years of days: enough for this year's total and a long streak. */
    const val DAILY = 730

    /** "All time" for hours, weekdays and genres; the most the server allows. */
    const val ALL = 3650

    /** The funnel's period, compared with the one before it. */
    const val FUNNEL = 365
}

/**
 * BookOrbit: everything from its open `user-statistics` routes. The goal and the server's own
 * streaks come from `activity-overview`; days, hours and genres from their own routes. From
 * 3.13.0 those routes are gone and the My Reading ones are read instead (issue #782).
 */
class BookOrbitMeSource(
    private val api: BookOrbitStatsApi,
    private val zone: () -> TimeZone = { TimeZone.currentSystemDefault() },
) : MeSource {
    override suspend fun me(server: Server, today: LocalDate): MeResult = meCall {
        oldOrNew(old = { oldMe(server, today) }, new = { newMe(server, today) })
    }

    /** Up to BookOrbit 3.12: the look-back routes 3.13.0 removed. */
    private suspend fun oldMe(server: Server, today: LocalDate): ServerMe {
        fun path(name: String, vararg params: Pair<String, String>) =
            URLBuilder(server.resolve("/api/v1/user-statistics/$name")).apply {
                params.forEach { (k, v) -> parameters.append(k, v) }
            }.buildString()
        return coroutineScope {
            val overview = async { extra { api.activityOverview(path("activity-overview")) } }
            val hours = async { extra { api.peakHours(path("peak-hours", "days" to "${BookOrbitWindows.ALL}")) } }
            val weekdays = async { extra { api.favoriteDays(path("favorite-days", "days" to "${BookOrbitWindows.ALL}")) } }
            val funnel = async {
                extra {
                    api.progressFunnel(path("progress-funnel", "days" to "${BookOrbitWindows.FUNNEL}", "comparePrevious" to "true"))
                }
            }
            val latency = async { extra { api.completionLatency(path("completion-latency")) } }
            val genres = async { extra { api.genreReadingTime(path("genre-reading-time", "days" to "${BookOrbitWindows.ALL}")) } }
            // The one route that must answer; the rest are extras.
            val daily = api.dailyReading(path("daily-reading", "days" to "${BookOrbitWindows.DAILY}"))
            bookOrbitMe(
                today = today,
                daily = daily,
                overview = overview.await(),
                hours = hours.await(),
                weekdays = weekdays.await(),
                funnel = funnel.await(),
                latency = latency.await(),
                genres = genres.await(),
                zone = zone(),
            )
        }
    }

    /**
     * issue #782 — BookOrbit 3.13.0's My Reading routes. Days come from this year's and last
     * year's calendars (two years, as before); hours, weekdays, genres, the funnel and the time to
     * finish cover the last 12 months, the longest period these routes take.
     */
    private suspend fun newMe(server: Server, today: LocalDate): ServerMe {
        val last12 = BookOrbitNewRoutes.LAST_12_MONTHS
        return coroutineScope {
            val year = async { extra { api.readingYear(server.readingStatsUrl("reading-year", today.year.toString())) } }
            val rhythm = async { extra { api.readingRhythm(server.readingStatsUrl("reading-rhythm", last12)) } }
            val funnel = async { extra { api.whereYouStop(server.readingStatsUrl("where-you-stop", last12)) } }
            val finished = async { extra { api.finishedBooks(server.readingStatsUrl("finished-books", last12)) } }
            val genres = async { extra { api.genreHours(server.readingStatsUrl("genre-hours", last12)) } }
            val (lastYear, thisYear) = calendarYears(today)
            val earlier = async { extra { api.readingCalendar(server.readingStatsUrl("reading-calendar", lastYear.toString())) } }
            // The one route that must answer; the rest are extras.
            val current = api.readingCalendar(server.readingStatsUrl("reading-calendar", thisYear.toString()))
            val r = rhythm.await()
            bookOrbitMe(
                today = today,
                daily = earlier.await()?.toDaily().orEmpty() + current.toDaily(),
                overview = year.await()?.toOverview(today.year),
                hours = r?.toHours(),
                weekdays = r?.toWeekdays(),
                funnel = funnel.await()?.toFunnel(),
                latency = finished.await()?.toLatency(zone()),
                genres = genres.await()?.toGenres(),
                zone = zone(),
            )
        }
    }
}

/** BookOrbit's answers as one server's Me numbers. */
internal fun bookOrbitMe(
    today: LocalDate,
    daily: List<BookOrbitDailyReading>,
    overview: BookOrbitActivityOverview?,
    hours: List<BookOrbitHourStat>?,
    weekdays: List<BookOrbitWeekdayStat>?,
    funnel: BookOrbitFunnelComparison?,
    latency: BookOrbitCompletionLatency?,
    genres: List<BookOrbitGenreTime>?,
    zone: TimeZone,
): ServerMe {
    val days = HashMap<LocalDate, Long>()
    for (d in daily) {
        val date = YearInReview.parseDay(d.day, zone) ?: continue
        if (d.readingSeconds > 0 && date <= today) days[date] = (days[date] ?: 0L) + d.readingSeconds
    }
    val goal = overview?.goal?.takeIf { (it.goalBooks ?: 0) > 0 }?.let {
        ReadingGoal(year = today.year, goalBooks = it.goalBooks!!, finished = it.completedBooks, expectedByNow = 0.0)
    }
    val hourSeconds = LongArray(24)
    hours?.forEach { if (it.hour in 0..23) hourSeconds[it.hour] += it.readingSeconds.coerceAtLeast(0) }
    val weekdaySeconds = LongArray(7)
    // Sunday = 0 on BookOrbit; Monday first here.
    weekdays?.forEach { if (it.dayOfWeek in 0..6) weekdaySeconds[(it.dayOfWeek + 6) % 7] += it.readingSeconds.coerceAtLeast(0) }
    return ServerMe(
        goal = goal,
        daySeconds = days,
        activeDays = days.keys.toSet(),
        currentStreak = overview?.snapshot?.currentStreak,
        longestStreak = overview?.snapshot?.longestStreak,
        secondsThisYear = days.filterKeys { it.year == today.year }.values.sum(),
        hasTime = true,
        rhythm = if (hours == null && weekdays == null) null else ReadingRhythm(hourSeconds.toList(), weekdaySeconds.toList()),
        funnel = funnel?.let { FunnelComparison(it.days.takeIf { d -> d > 0 } ?: BookOrbitWindows.FUNNEL, it.current.toFunnel(), it.previous?.toFunnel()) },
        latency = latency?.let { l ->
            FinishLatency(
                buckets = l.buckets.map { LatencyBucket(it.minDays, it.maxDays, it.count.coerceAtLeast(0)) }.sortedBy { it.minDays },
                typicalDays = l.medianDays,
            )
        },
        genres = genres.orEmpty().map { GenreTime(it.genre, it.readingSeconds) },
    )
}

private fun BookOrbitFunnel.toFunnel() = ProgressFunnel(started, reached25, reached50, reached75, completed)

/**
 * Grimmory: its `user-stats/reading/…` routes. They leave audiobooks out. Time this year is the
 * sum of this year's hours, since Grimmory has no reading time per day; its days come as
 * sittings per day instead.
 */
class GrimmoryMeSource(
    private val api: GrimmoryStatsApi,
    private val zone: () -> TimeZone = { TimeZone.currentSystemDefault() },
) : MeSource {
    override suspend fun me(server: Server, today: LocalDate): MeResult = meCall {
        fun path(name: String, vararg params: Pair<String, String>) =
            URLBuilder(server.resolve("/api/v1/user-stats/$name")).apply {
                params.forEach { (k, v) -> parameters.append(k, v) }
            }.buildString()
        val year = today.year.toString()
        // The one route that must answer: a 403 here means the stats permission is off.
        val streak = api.streak(path("reading/streak"))
        coroutineScope {
            val heatmap = async { extra { api.readingDays(path("reading/heatmap", "year" to year)) } }
            val hoursThisYear = async { extra { api.peakHours(path("reading/peak-hours", "year" to year)) } }
            val hours = async { extra { api.peakHours(path("reading/peak-hours")) } }
            val weekdays = async { extra { api.favoriteDays(path("reading/favorite-days")) } }
            val genres = async { extra { api.genres(path("reading/genres")) } }
            val distributions = async { extra { api.bookDistributions(path("reading/book-distributions")) } }
            val turners = async { extra { api.pageTurners(path("reading/page-turner-scores")) } }
            grimmoryMe(
                server = server,
                today = today,
                streak = streak,
                heatmap = heatmap.await(),
                hoursThisYear = hoursThisYear.await(),
                hours = hours.await(),
                weekdays = weekdays.await(),
                genres = genres.await(),
                distributions = distributions.await(),
                turners = turners.await(),
                zone = zone(),
            )
        }
    }
}

/** Grimmory's answers as one server's Me numbers. */
internal fun grimmoryMe(
    server: Server,
    today: LocalDate,
    streak: GrimmoryStreak,
    heatmap: List<GrimmoryDayCount>?,
    hoursThisYear: List<GrimmoryHourStat>?,
    hours: List<GrimmoryHourStat>?,
    weekdays: List<GrimmoryWeekdayStat>?,
    genres: List<GrimmoryGenreTime>?,
    distributions: GrimmoryBookDistributions?,
    turners: List<GrimmoryPageTurner>?,
    zone: TimeZone,
): ServerMe {
    val active = streak.last52Weeks.filter { it.active }.mapNotNull { YearInReview.parseDay(it.date, zone) }.toMutableSet()
    val sessions = HashMap<LocalDate, Int>()
    heatmap?.forEach { d ->
        val date = YearInReview.parseDay(d.date, zone) ?: return@forEach
        if (d.count > 0) {
            sessions[date] = (sessions[date] ?: 0) + d.count.toInt()
            active += date
        }
    }
    val hourSeconds = LongArray(24)
    hours?.forEach { if (it.hourOfDay in 0..23) hourSeconds[it.hourOfDay] += it.totalDurationSeconds.coerceAtLeast(0) }
    val weekdaySeconds = LongArray(7)
    // Sunday = 1 … Saturday = 7 on Grimmory; Monday first here.
    weekdays?.forEach { if (it.dayOfWeek in 1..7) weekdaySeconds[(it.dayOfWeek + 5) % 7] += it.totalDurationSeconds.coerceAtLeast(0) }
    return ServerMe(
        daySessions = sessions,
        activeDays = active.filter { it <= today }.toSet(),
        currentStreak = streak.currentStreak,
        longestStreak = streak.longestStreak,
        secondsThisYear = hoursThisYear?.sumOf { it.totalDurationSeconds.coerceAtLeast(0) },
        hasTime = true,
        rhythm = if (hours == null && weekdays == null) null else ReadingRhythm(hourSeconds.toList(), weekdaySeconds.toList()),
        genres = genres.orEmpty().mapNotNull { g -> g.genre?.let { GenreTime(it, g.totalDurationSeconds) } },
        ratings = distributions?.let { d -> ratingSpread(d.ratingDistribution.map { it.rating to it.count }) },
        pageTurners = turners.orEmpty().filter { it.bookId > 0 }.map { t ->
            PageTurner(
                serverId = server.id,
                bookId = t.bookId.toString(),
                title = t.bookTitle?.takeIf { it.isNotBlank() } ?: "Untitled",
                coverUrl = server.resolve("/api/v1/media/book/${t.bookId}/cover"),
                score = t.gripScore.coerceIn(0, 100),
                sittings = t.totalSessions.toInt(),
                averageSeconds = t.avgSessionDurationSeconds.toLong(),
            )
        },
    )
}

/** An extra number: missing or failing, the card goes on without it. */
internal suspend inline fun <T> extra(block: () -> T): T? = try {
    block()
} catch (e: CancellationException) {
    throw e
} catch (e: Exception) {
    null
}

private suspend inline fun meCall(block: () -> ServerMe): MeResult = try {
    MeResult.Ready(block())
} catch (e: ResponseException) {
    when (val status = e.response.status.value) {
        403 -> MeResult.NoPermission
        401 -> MeResult.Failed("Session expired — reopen the server")
        404 -> MeResult.Failed("This server version has no reading stats")
        else -> MeResult.Failed("Server returned HTTP $status")
    }
} catch (e: IOException) {
    MeResult.Failed(e.message ?: "Network error")
} catch (e: CancellationException) {
    throw e
} catch (e: Exception) {
    MeResult.Failed(e.message ?: "Something went wrong")
}

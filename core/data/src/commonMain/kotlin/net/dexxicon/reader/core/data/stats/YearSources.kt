package net.dexxicon.reader.core.data.stats

import io.ktor.client.plugins.ResponseException
import io.ktor.http.URLBuilder
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.number
import kotlinx.io.IOException
import net.dexxicon.reader.core.model.Server
import net.dexxicon.reader.core.model.stats.FormatGroup
import net.dexxicon.reader.core.model.stats.formatGroupOf
import net.dexxicon.reader.core.serverapi.browse.BookOrbitBook
import net.dexxicon.reader.core.serverapi.browse.BookOrbitBrowseApi
import net.dexxicon.reader.core.serverapi.browse.BookOrbitFilterGroup
import net.dexxicon.reader.core.serverapi.browse.BookOrbitFilterRule
import net.dexxicon.reader.core.serverapi.browse.BookOrbitPagination
import net.dexxicon.reader.core.serverapi.browse.BookOrbitQuery
import net.dexxicon.reader.core.serverapi.browse.BookOrbitSort
import net.dexxicon.reader.core.serverapi.browse.GrimmoryBook
import net.dexxicon.reader.core.serverapi.stats.BookOrbitDailyReading
import net.dexxicon.reader.core.serverapi.stats.BookOrbitHourStat
import net.dexxicon.reader.core.serverapi.stats.BookOrbitSessionPoint
import net.dexxicon.reader.core.serverapi.stats.BookOrbitStatsApi
import net.dexxicon.reader.core.serverapi.stats.BookOrbitWeekdayStat
import net.dexxicon.reader.core.serverapi.stats.GrimmoryBookTimeline
import net.dexxicon.reader.core.serverapi.stats.GrimmoryDayCount
import net.dexxicon.reader.core.serverapi.stats.GrimmoryHourStat
import net.dexxicon.reader.core.serverapi.stats.GrimmoryListeningDay
import net.dexxicon.reader.core.serverapi.stats.GrimmorySessionPoint
import net.dexxicon.reader.core.serverapi.stats.GrimmoryStatsApi
import net.dexxicon.reader.core.serverapi.stats.GrimmoryWeekdayStat

/** issue #506 — how one server's year came back. */
sealed interface YearResult {
    data class Ready(val data: YearData) : YearResult

    /** The account may not see its reading stats there (Grimmory answers 403). */
    data object NoPermission : YearResult

    data class Failed(val message: String) : YearResult
}

/** issue #506 — one server family's Year in Review numbers. */
interface YearSource {
    /** [today] decides how far back BookOrbit's "last N days" routes must look. */
    suspend fun year(server: Server, year: Int, today: LocalDate, refresh: Boolean): YearResult
}

/**
 * BookOrbit's own year review is locked to its own apps, so this works from the open
 * `user-statistics` routes. They only take "the last N days", so day-by-day numbers are
 * clipped to 1 January – 20 December ([YearWindow.bookOrbit]); hours, weekdays and sessions
 * come as totals over the whole look-back and can't be. From 3.13.0 those routes are gone and
 * the My Reading ones, which take the year itself, are read instead (issue #782). Finished books
 * come from the book query, by their own finish dates.
 */
class BookOrbitYearSource(
    private val stats: BookOrbitStatsApi,
    private val browse: BookOrbitBrowseApi,
    private val zone: () -> TimeZone = { TimeZone.currentSystemDefault() },
) : YearSource {

    override suspend fun year(server: Server, year: Int, today: LocalDate, refresh: Boolean): YearResult = yearCall {
        val window = YearWindow.bookOrbit(year)
        coroutineScope {
            val time = async { oldOrNew(old = { oldTime(server, window, today) }, new = { newTime(server, year) }) }
            val books = finishedBooks(server, window)
            val seriesNames = books.mapNotNull { it.series?.trim()?.takeIf(String::isNotEmpty) }.distinct()
            val members = if (seriesNames.isEmpty()) emptyList() else optional { seriesMembers(server, seriesNames) }.orEmpty()
            val t = time.await()
            bookOrbitYear(
                window = window,
                books = books,
                daily = t.daily,
                hours = t.hours,
                weekdays = t.weekdays,
                sessions = t.sessions,
                series = seriesTally(books, members),
                zone = zone(),
            )
        }
    }

    /** The year's reading time, the part of a BookOrbit year that 3.13.0 moved. */
    private class Time(
        val daily: List<BookOrbitDailyReading>,
        val hours: List<BookOrbitHourStat>,
        val weekdays: List<BookOrbitWeekdayStat>,
        val sessions: List<BookOrbitSessionPoint>,
    )

    /** Up to BookOrbit 3.12: look-back routes that end today. */
    private suspend fun oldTime(server: Server, window: YearWindow, today: LocalDate): Time {
        val days = YearInReview.lookBackDays(today, window.start)
        fun path(name: String) = URLBuilder(server.resolve("/api/v1/user-statistics/$name")).apply {
            parameters.append("days", days.toString())
        }.buildString()
        return coroutineScope {
            val hours = async { optional { stats.peakHours(path("peak-hours")) } }
            val weekdays = async { optional { stats.favoriteDays(path("favorite-days")) } }
            val sessions = async { optional { stats.sessionArchetypes(path("session-archetypes")) } }
            val daily = stats.dailyReading(path("daily-reading"))
            Time(daily, hours.await().orEmpty(), weekdays.await().orEmpty(), sessions.await().orEmpty())
        }
    }

    /**
     * issue #782 — BookOrbit 3.13.0's My Reading routes take the year itself, so hours and
     * weekdays are the year's own now. They give no single sittings, so the sittings card is empty.
     */
    private suspend fun newTime(server: Server, year: Int): Time = coroutineScope {
        val period = year.toString()
        val rhythm = async { optional { stats.readingRhythm(server.readingStatsUrl("reading-rhythm", period)) } }
        val calendar = stats.readingCalendar(server.readingStatsUrl("reading-calendar", period))
        val r = rhythm.await()
        Time(calendar.toDaily(), r?.toHours().orEmpty(), r?.toWeekdays().orEmpty(), emptyList())
    }

    /** Books marked read, latest first, until they're older than the window. */
    private suspend fun finishedBooks(server: Server, window: YearWindow): List<YearBook> {
        val found = ArrayList<YearBook>()
        for (page in 0 until MAX_PAGES) {
            val response = browse.booksQuery(
                server.resolve("/api/v1/books/query"),
                BookOrbitQuery(
                    sort = listOf(BookOrbitSort("finishedAt", "desc")),
                    pagination = BookOrbitPagination(page = page, size = PAGE_SIZE),
                    filter = rule("readStatus", listOf("read")),
                ),
            )
            var older = false
            for (book in response.items) {
                val finished = YearInReview.parseDay(book.readStatus?.finishedAt, zone()) ?: continue
                if (finished < window.start) older = true
                if (finished in window) found += book.toYearBook(server, finished, zone())
            }
            if (older || response.items.size < PAGE_SIZE || (page + 1) * PAGE_SIZE >= response.total) break
        }
        return found
    }

    /** Every book in [names], read or not, so a series can be called finished. */
    private suspend fun seriesMembers(server: Server, names: List<String>): List<SeriesBook> {
        val found = ArrayList<SeriesBook>()
        for (page in 0 until MAX_PAGES) {
            val response = browse.booksQuery(
                server.resolve("/api/v1/books/query"),
                BookOrbitQuery(
                    pagination = BookOrbitPagination(page = page, size = PAGE_SIZE),
                    filter = rule("series", names),
                ),
            )
            response.items.forEach { book ->
                val series = book.seriesName ?: return@forEach
                found += SeriesBook(series, book.readStatus?.status.equals("read", ignoreCase = true))
            }
            if (response.items.size < PAGE_SIZE || (page + 1) * PAGE_SIZE >= response.total) break
        }
        return found
    }

    private fun rule(field: String, values: List<String>) = BookOrbitFilterGroup(
        type = "group",
        join = "AND",
        rules = listOf(BookOrbitFilterRule(type = "rule", field = field, operator = "includesAny", value = values)),
    )

    private companion object {
        const val PAGE_SIZE = 100
        const val MAX_PAGES = 20
    }
}

internal fun BookOrbitBook.toYearBook(server: Server, finished: LocalDate, zone: TimeZone): YearBook {
    val audio = audioMetadata != null || files.any { formatGroupOf(it.format.orEmpty()) == FormatGroup.AUDIOBOOKS }
    return YearBook(
        serverId = server.id,
        id = id.toString(),
        title = title?.takeIf { it.isNotBlank() } ?: "Untitled",
        authors = authors,
        genres = genres,
        coverUrl = server.resolve("/api/v1/books/$id/cover"),
        audio = audio,
        pages = pageCount?.takeIf { !audio && it > 0 },
        audioSeconds = if (audio) {
            audioMetadata?.durationSeconds ?: files.sumOf { it.durationSeconds ?: 0L }.takeIf { it > 0 }
        } else {
            null
        },
        series = seriesName,
        startedOn = YearInReview.parseDay(readStatus?.startedAt, zone)?.takeIf { it <= finished },
        finishedOn = finished,
    )
}

/** BookOrbit's answers as one year. Hours, weekdays and sessions can't be clipped to [window]. */
internal fun bookOrbitYear(
    window: YearWindow,
    books: List<YearBook>,
    daily: List<BookOrbitDailyReading>,
    hours: List<BookOrbitHourStat>,
    weekdays: List<BookOrbitWeekdayStat>,
    sessions: List<BookOrbitSessionPoint>,
    series: Pair<Int, Int>,
    zone: TimeZone,
): YearData {
    val daySeconds = HashMap<LocalDate, Long>()
    for (day in daily) {
        val date = YearInReview.parseDay(day.day, zone)?.takeIf { it in window } ?: continue
        if (day.readingSeconds > 0) daySeconds[date] = (daySeconds[date] ?: 0L) + day.readingSeconds
    }
    val hourSeconds = LongArray(24)
    hours.forEach { if (it.hour in 0..23) hourSeconds[it.hour] += it.readingSeconds.coerceAtLeast(0) }
    val weekdaySeconds = LongArray(7)
    // BookOrbit counts weekdays from Sunday = 0.
    weekdays.forEach { if (it.dayOfWeek in 0..6) weekdaySeconds[(it.dayOfWeek + 6) % 7] += it.readingSeconds.coerceAtLeast(0) }
    return YearData(
        window = window,
        books = books,
        daySeconds = daySeconds,
        activeDays = daySeconds.keys.toSet(),
        // BookOrbit's days don't say whether the time was read or listened.
        months = YearInReview.monthTotals(daySeconds, window.year).map { MonthTime(unsplit = it) },
        hours = hourSeconds.toList(),
        weekdays = weekdaySeconds.toList(),
        sittingMinutes = sessions.map { it.durationMinutes }.filter { it > 0 },
        seriesStarted = series.first,
        seriesFinished = series.second,
    )
}

/**
 * Grimmory's personal stats take `?year=`, so its year is the calendar year. Its reading routes
 * leave audiobooks out and its listening routes are audiobooks only, so time is split between
 * them. Finished books and series come from the book list [GrimmoryStatsSource] already keeps.
 */
class GrimmoryYearSource(
    private val api: GrimmoryStatsApi,
    private val library: GrimmoryStatsSource,
    private val zone: () -> TimeZone = { TimeZone.currentSystemDefault() },
) : YearSource {

    override suspend fun year(server: Server, year: Int, today: LocalDate, refresh: Boolean): YearResult = yearCall {
        val window = YearWindow.calendar(year)
        val lastMonth = if (year == today.year) today.month.number else 12
        fun path(name: String, month: Int? = null) = URLBuilder(server.resolve("/api/v1/user-stats/$name")).apply {
            parameters.append("year", year.toString())
            month?.let { parameters.append("month", it.toString()) }
        }.buildString()
        coroutineScope {
            // The one route that must answer: a 403 here means the stats permission is off.
            val timeline = api.bookTimeline(path("reading/book-timeline"))
            val books = async { library.books(server, refresh) }
            val readingDays = async { optional { api.readingDays(path("reading/heatmap")) } }
            val readingMonths = (1..lastMonth).map { m -> async { optional { api.peakHours(path("reading/peak-hours", m)) }.orEmpty() } }
            val listeningMonths = (1..lastMonth).map { m -> async { optional { api.listeningDays(path("listening/heatmap/monthly", m)) }.orEmpty() } }
            val listeningHours = async { optional { api.peakHours(path("listening/peak-hours")) } }
            val readingWeekdays = async { optional { api.favoriteDays(path("reading/favorite-days")) } }
            val listeningWeekdays = async { optional { api.favoriteDays(path("listening/favorite-days")) } }
            val sessions = async { optional { api.sessionScatter(path("reading/session-scatter")) } }
            grimmoryYear(
                server = server,
                window = window,
                library = books.await(),
                timeline = timeline,
                readingDays = readingDays.await().orEmpty(),
                readingMonths = readingMonths.awaitAll(),
                listeningDays = listeningMonths.awaitAll().flatten(),
                listeningHours = listeningHours.await().orEmpty(),
                weekdays = readingWeekdays.await().orEmpty() + listeningWeekdays.await().orEmpty(),
                sessions = sessions.await().orEmpty(),
                zone = zone(),
            )
        }
    }
}

private val GRIMMORY_FINISHED = setOf("READ")

private fun GrimmoryBook.isAudio(): Boolean {
    val file = primaryFile ?: return false
    return file.bookType.equals("AUDIOBOOK", ignoreCase = true) ||
        formatGroupOf(file.extension?.trimStart('.').orEmpty()) == FormatGroup.AUDIOBOOKS
}

private fun GrimmoryBook.isFinished(): Boolean =
    readStatus?.uppercase() in GRIMMORY_FINISHED || (readPercent ?: 0.0) >= 100.0

/** Grimmory's answers as one year. [readingMonths] holds each month's reading hours, January first. */
internal fun grimmoryYear(
    server: Server,
    window: YearWindow,
    library: List<GrimmoryBook>,
    timeline: List<GrimmoryBookTimeline>,
    readingDays: List<GrimmoryDayCount>,
    readingMonths: List<List<GrimmoryHourStat>>,
    listeningDays: List<GrimmoryListeningDay>,
    listeningHours: List<GrimmoryHourStat>,
    weekdays: List<GrimmoryWeekdayStat>,
    sessions: List<GrimmorySessionPoint>,
    zone: TimeZone,
): YearData {
    val timed = timeline.associateBy { it.bookId }
    val books = library.mapNotNull { book ->
        val sessionsOf = timed[book.id]
        val finished = YearInReview.parseDay(book.dateFinished, zone)
            ?: sessionsOf?.takeIf { book.readStatus?.uppercase() in GRIMMORY_FINISHED }?.let { YearInReview.parseDay(it.lastSessionDate, zone) }
        if (finished == null || finished !in window || book.readStatus?.uppercase() !in GRIMMORY_FINISHED) return@mapNotNull null
        val audio = book.isAudio()
        YearBook(
            serverId = server.id,
            id = book.id.toString(),
            title = book.metadata.title?.takeIf { it.isNotBlank() } ?: sessionsOf?.title ?: "Untitled",
            authors = book.metadata.authors,
            genres = book.metadata.categories,
            coverUrl = server.resolve(if (audio) "/api/v1/media/book/${book.id}/audiobook-cover" else "/api/v1/media/book/${book.id}/cover"),
            audio = audio,
            pages = book.metadata.pageCount?.takeIf { !audio && it > 0 },
            audioSeconds = book.metadata.audiobookMetadata?.durationSeconds?.takeIf { audio && it > 0 },
            series = book.metadata.seriesName,
            startedOn = YearInReview.parseDay(sessionsOf?.firstSessionDate, zone)?.takeIf { it <= finished },
            finishedOn = finished,
            seconds = sessionsOf?.totalDurationSeconds?.takeIf { it > 0 },
            sittings = sessionsOf?.totalSessions?.takeIf { it > 0 },
        )
    }
    val listening = HashMap<LocalDate, Long>()
    val active = HashSet<LocalDate>()
    for (day in listeningDays) {
        val date = YearInReview.parseDay(day.date, zone)?.takeIf { it in window } ?: continue
        if (day.durationMinutes > 0) listening[date] = (listening[date] ?: 0L) + day.durationMinutes * 60
        if (day.sessions > 0 || day.durationMinutes > 0) active += date
    }
    for (day in readingDays) {
        val date = YearInReview.parseDay(day.date, zone)?.takeIf { it in window } ?: continue
        if (day.count > 0) active += date
    }
    val listeningMonths = YearInReview.monthTotals(listening, window.year)
    val months = (0 until 12).map { m ->
        MonthTime(
            reading = readingMonths.getOrNull(m).orEmpty().sumOf { it.totalDurationSeconds.coerceAtLeast(0) },
            listening = listeningMonths[m],
        )
    }
    val hours = LongArray(24)
    (readingMonths.flatten() + listeningHours).forEach { if (it.hourOfDay in 0..23) hours[it.hourOfDay] += it.totalDurationSeconds.coerceAtLeast(0) }
    val weekdaySeconds = LongArray(7)
    // Grimmory counts weekdays from Sunday = 1.
    weekdays.forEach { if (it.dayOfWeek in 1..7) weekdaySeconds[(it.dayOfWeek + 5) % 7] += it.totalDurationSeconds.coerceAtLeast(0) }
    val members = library.mapNotNull { b -> b.metadata.seriesName?.let { SeriesBook(it, b.isFinished()) } }
    val (started, done) = seriesTally(books, members)
    return YearData(
        window = window,
        books = books,
        daySeconds = listening,
        activeDays = active,
        months = months,
        hours = hours.toList(),
        weekdays = weekdaySeconds.toList(),
        sittingMinutes = sessions.map { it.durationMinutes }.filter { it > 0 },
        seriesStarted = started,
        seriesFinished = done,
    )
}

/** An extra number: missing or failing, the story goes on without it. */
private suspend inline fun <T> optional(block: () -> T): T? = try {
    block()
} catch (e: CancellationException) {
    throw e
} catch (e: Exception) {
    null
}

private suspend inline fun yearCall(block: () -> YearData): YearResult = try {
    YearResult.Ready(block())
} catch (e: ResponseException) {
    when (val status = e.response.status.value) {
        403 -> YearResult.NoPermission
        401 -> YearResult.Failed("Session expired — reopen the server")
        404 -> YearResult.Failed("This server version has no reading stats")
        else -> YearResult.Failed("Server returned HTTP $status")
    }
} catch (e: IOException) {
    YearResult.Failed(e.message ?: "Network error")
} catch (e: CancellationException) {
    throw e
} catch (e: Exception) {
    YearResult.Failed(e.message ?: "Something went wrong")
}

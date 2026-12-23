package net.dexxicon.reader.core.data.stats

import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlinx.datetime.Month
import kotlinx.datetime.TimeZone
import kotlinx.datetime.daysUntil
import kotlinx.datetime.isoDayNumber
import kotlinx.datetime.number
import kotlinx.datetime.toLocalDateTime
import kotlin.math.roundToInt
import kotlin.random.Random
import kotlin.time.ExperimentalTime
import kotlin.time.Instant
import net.dexxicon.reader.core.common.alphabeticalOrder

/** issue #506 — the dates one server's Year in Review counts, both ends included. */
data class YearWindow(val year: Int, val start: LocalDate, val end: LocalDate) {
    operator fun contains(day: LocalDate): Boolean = day >= start && day <= end

    companion object {
        /**
         * BookOrbit's year stops on 20 December, the day the story opens. Its open stats only
         * look back "the last N days" from today, so anything later can't be kept apart.
         */
        fun bookOrbit(year: Int) = YearWindow(year, LocalDate(year, 1, 1), LocalDate(year, 12, 20))

        /** Grimmory's stats take a calendar year (`?year=`). */
        fun calendar(year: Int) = YearWindow(year, LocalDate(year, 1, 1), LocalDate(year, 12, 31))
    }
}

/** issue #506 — when the story is offered, and the date helpers its sources share. */
object YearInReview {
    /** The banner and story open on 20 December… */
    const val OPENS_ON_DECEMBER = 20

    /** …and close after 20 January, covering the year just ended until then. */
    const val CLOSES_AFTER_JANUARY = 20

    /** The year the story covers on [today], or null outside 20 December – 20 January. */
    fun storyYear(today: LocalDate): Int? = when {
        today.month == Month.DECEMBER && today.day >= OPENS_ON_DECEMBER -> today.year
        today.month == Month.JANUARY && today.day <= CLOSES_AFTER_JANUARY -> today.year - 1
        else -> null
    }

    /** BookOrbit's `?days=`: a look-back ending [today] that reaches back to [start]. It allows 1–3650. */
    fun lookBackDays(today: LocalDate, start: LocalDate): Int = (start.daysUntil(today) + 1).coerceIn(1, 3650)

    /**
     * The day a server's date or timestamp falls on: `2026-03-14` as written, an instant
     * (`2026-03-14T23:30:00Z`) in [zone]. Null when it's neither.
     */
    @OptIn(ExperimentalTime::class)
    fun parseDay(value: String?, zone: TimeZone = TimeZone.currentSystemDefault()): LocalDate? {
        val text = value?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        if (text.length == 10) return runCatching { LocalDate.parse(text) }.getOrNull()
        runCatching { Instant.parse(text) }.getOrNull()?.let { return it.toLocalDateTime(zone).date }
        // A local date-time without an offset (`2026-03-14T09:30:00`): its date part.
        return runCatching { LocalDate.parse(text.take(10)) }.getOrNull()
    }

    /** Seconds per month of [year], January first, from seconds per day; other years' days are left out. */
    fun monthTotals(daySeconds: Map<LocalDate, Long>, year: Int): List<Long> {
        val months = LongArray(12)
        for ((day, seconds) in daySeconds) if (day.year == year) months[day.month.number - 1] += seconds
        return months.toList()
    }

    /** The most days in a row in [days]. */
    fun longestRun(days: Set<LocalDate>): Int {
        var best = 0
        var run = 0
        var previous: LocalDate? = null
        for (day in days.sorted()) {
            run = if (previous != null && previous.daysUntil(day) == 1) run + 1 else 1
            best = maxOf(best, run)
            previous = day
        }
        return best
    }

    /** Monday-first index (0–6) of [day]. */
    fun weekdayIndex(day: DayOfWeek): Int = day.isoDayNumber - 1
}

/** A book finished within the window. */
data class YearBook(
    val serverId: String,
    val id: String,
    val title: String,
    val authors: List<String> = emptyList(),
    val genres: List<String> = emptyList(),
    val coverUrl: String? = null,
    val audio: Boolean = false,
    /** Printed length, for books read rather than listened to. */
    val pages: Int? = null,
    /** Narration length, for audiobooks. */
    val audioSeconds: Long? = null,
    val series: String? = null,
    val startedOn: LocalDate? = null,
    val finishedOn: LocalDate,
    /** Time spent with it this year, where the server says. */
    val seconds: Long? = null,
    /** Reading sessions this year, where the server says. */
    val sittings: Int? = null,
)

/** Time in one month. [unsplit] is time a server can't tell reading from listening in. */
data class MonthTime(val reading: Long = 0, val listening: Long = 0, val unsplit: Long = 0) {
    val total: Long get() = reading + listening + unsplit

    operator fun plus(other: MonthTime) =
        MonthTime(reading + other.reading, listening + other.listening, unsplit + other.unsplit)
}

/** issue #506 — one server's year, as its source found it; [buildYearStory] adds servers up. */
data class YearData(
    val window: YearWindow,
    /** Books finished within [window]. */
    val books: List<YearBook> = emptyList(),
    /** Seconds per day, where the server times days, within [window]. */
    val daySeconds: Map<LocalDate, Long> = emptyMap(),
    /** Days with any reading or listening within [window], including days it can't time. */
    val activeDays: Set<LocalDate> = emptySet(),
    /** Twelve months, January first. */
    val months: List<MonthTime> = List(12) { MonthTime() },
    /** Seconds per hour of the day, midnight first. */
    val hours: List<Long> = List(24) { 0L },
    /** Seconds per weekday, Monday first. */
    val weekdays: List<Long> = List(7) { 0L },
    /** How long each reading session lasted, in minutes. */
    val sittingMinutes: List<Double> = emptyList(),
    /** Series the user finished a book in this year… */
    val seriesStarted: Int = 0,
    /** …and of those, the ones whose every book is now finished. */
    val seriesFinished: Int = 0,
)

/** A highlight made this year, from the app's own synced copy. */
data class YearHighlight(
    val text: String,
    val bookTitle: String? = null,
    val author: String? = null,
    val createdOn: LocalDate,
)

data class AuthorYear(val name: String, val books: Int, val seconds: Long?)

data class GenreShare(val name: String, val percent: Int)

/** The four hours of the day (wrapping past midnight) with the most time in them. */
data class PeakHours(val startHour: Int, val share: Double)

data class TopBook(val book: YearBook, val daysToFinish: Int?)

/** issue #506 — everything the nine cards show, added up across servers. */
data class YearStory(
    val year: Int,
    /** Server families the numbers come from, e.g. BookOrbit, Grimmory. */
    val sources: List<String>,
    /** Finished books, in the order they were finished. */
    val books: List<YearBook>,
    val readCount: Int,
    val listenedCount: Int,
    val pages: Int,
    val narrationSeconds: Long,
    /** One book every this many days; null with none finished. */
    val everyDays: Int?,
    val months: List<MonthTime>,
    /** Books finished per month, January first. */
    val monthFinished: List<Int>,
    /** The month (0 = January) with the most time, or with the most books finished when untimed. */
    val bestMonth: Int?,
    val hours: List<Long>,
    val peak: PeakHours?,
    val weekdays: List<Long>,
    val activeDays: Set<LocalDate>,
    val daySeconds: Map<LocalDate, Long>,
    val longestRun: Int,
    val windowStart: LocalDate,
    val windowEnd: LocalDate,
    val authorCount: Int,
    val topAuthors: List<AuthorYear>,
    val genres: List<GenreShare>,
    val topBook: TopBook?,
    val highlights: List<YearHighlight>,
    val averageSittingMinutes: Int?,
    val longSittings: Int,
    val seriesStarted: Int,
    val seriesFinished: Int,
) {
    val finished: Int get() = books.size
    val readingSeconds: Long get() = months.sumOf { it.reading }
    val listeningSeconds: Long get() = months.sumOf { it.listening }
    val unsplitSeconds: Long get() = months.sumOf { it.unsplit }
    val totalSeconds: Long get() = months.sumOf { it.total }
    val topAuthor: AuthorYear? get() = topAuthors.firstOrNull()
    val hasSittings: Boolean get() = averageSittingMinutes != null
}

private const val GENRES_SHOWN = 4
private const val AUTHORS_SHOWN = 3
private const val PEAK_SPAN = 4
private const val LONG_SITTING_MINUTES = 120.0

/**
 * issue #506 — the story from each server's year and the year's highlights. [asOf] is today
 * (or the end of the window, if earlier), which "one book every N days" is counted up to.
 */
fun buildYearStory(
    year: Int,
    servers: List<Pair<String, YearData>>,
    highlights: List<YearHighlight>,
    asOf: LocalDate,
): YearStory {
    val data = servers.map { it.second }
    val books = data.flatMap { it.books }.sortedWith(compareBy<YearBook> { it.finishedOn }.thenBy(alphabeticalOrder()) { it.title })
    val months = (0 until 12).map { m -> data.fold(MonthTime()) { acc, d -> acc + (d.months.getOrNull(m) ?: MonthTime()) } }
    val monthFinished = (1..12).map { m -> books.count { it.finishedOn.month.number == m } }
    val hours = (0 until 24).map { h -> data.sumOf { it.hours.getOrElse(h) { 0L } } }
    val weekdays = (0 until 7).map { d -> data.sumOf { it.weekdays.getOrElse(d) { 0L } } }
    val daySeconds = HashMap<LocalDate, Long>()
    data.forEach { d -> d.daySeconds.forEach { (day, s) -> daySeconds[day] = (daySeconds[day] ?: 0L) + s } }
    val activeDays = data.flatMap { it.activeDays }.toSet() + daySeconds.filterValues { it > 0 }.keys
    val windowStart = LocalDate(year, 1, 1)
    val windowEnd = data.maxOfOrNull { it.window.end } ?: YearWindow.bookOrbit(year).end
    val sittings = data.flatMap { it.sittingMinutes }.filter { it > 0 }
    val counted = minOf(asOf, windowEnd)
    val span = (windowStart.daysUntil(counted) + 1).coerceAtLeast(1)
    return YearStory(
        year = year,
        sources = servers.map { it.first }.distinct(),
        books = books,
        readCount = books.count { !it.audio },
        listenedCount = books.count { it.audio },
        pages = books.filter { !it.audio }.sumOf { it.pages ?: 0 },
        narrationSeconds = books.filter { it.audio }.sumOf { it.audioSeconds ?: 0L },
        everyDays = if (books.isEmpty()) null else (span.toDouble() / books.size).roundToInt().coerceAtLeast(1),
        months = months,
        monthFinished = monthFinished,
        bestMonth = bestMonth(months, monthFinished),
        hours = hours,
        peak = peakHours(hours),
        weekdays = weekdays,
        activeDays = activeDays,
        daySeconds = daySeconds,
        longestRun = YearInReview.longestRun(activeDays),
        windowStart = windowStart,
        windowEnd = windowEnd,
        authorCount = books.flatMap { b -> b.authors.map(::nameKey) }.filter { it.isNotEmpty() }.toSet().size,
        topAuthors = topAuthors(books),
        genres = genreShares(books),
        topBook = topBook(books),
        highlights = highlights.sortedBy { it.createdOn },
        averageSittingMinutes = sittings.takeIf { it.isNotEmpty() }?.average()?.roundToInt(),
        longSittings = sittings.count { it >= LONG_SITTING_MINUTES },
        seriesStarted = data.sumOf { it.seriesStarted },
        seriesFinished = data.sumOf { it.seriesFinished },
    )
}

private fun nameKey(name: String) = name.trim().lowercase()

/** The month with the most time; with no time at all, the one with the most books finished. The later wins a tie. */
internal fun bestMonth(months: List<MonthTime>, finished: List<Int>): Int? {
    val byTime = months.indices.filter { months[it].total > 0 }.maxWithOrNull(compareBy({ months[it].total }, { it }))
    if (byTime != null) return byTime
    return finished.indices.filter { finished[it] > 0 }.maxWithOrNull(compareBy({ finished[it] }, { it }))
}

/** The four hours in a row (wrapping past midnight) with the most time; the earliest wins a tie. */
fun peakHours(hours: List<Long>): PeakHours? {
    val total = hours.sum()
    if (total <= 0 || hours.size != 24) return null
    var bestStart = 0
    var best = -1L
    for (start in 0 until 24) {
        val sum = (0 until PEAK_SPAN).sumOf { hours[(start + it) % 24] }
        if (sum > best) {
            best = sum
            bestStart = start
        }
    }
    return PeakHours(bestStart, best.toDouble() / total)
}

/** Authors by books finished, then time; spellings that differ only in case or spaces are one author. */
fun topAuthors(books: List<YearBook>, limit: Int = AUTHORS_SHOWN): List<AuthorYear> {
    val spelling = LinkedHashMap<String, String>()
    val count = HashMap<String, Int>()
    val seconds = HashMap<String, Long>()
    for (book in books) {
        for (raw in book.authors.distinctBy(::nameKey)) {
            val key = nameKey(raw)
            if (key.isEmpty()) continue
            spelling.getOrPut(key) { raw.trim() }
            count[key] = (count[key] ?: 0) + 1
            book.seconds?.let { seconds[key] = (seconds[key] ?: 0L) + it }
        }
    }
    return spelling.keys
        .sortedWith(compareByDescending<String> { count.getValue(it) }.thenByDescending { seconds[it] ?: 0L }.thenBy { it })
        .take(limit)
        .map { AuthorYear(spelling.getValue(it), count.getValue(it), seconds[it]) }
}

/**
 * Genres as a share of the books finished: each book counts once per genre it lists. The top
 * four are named and the rest put together as "Other"; the percentages add up to 100.
 */
fun genreShares(books: List<YearBook>, shown: Int = GENRES_SHOWN): List<GenreShare> {
    val spelling = LinkedHashMap<String, String>()
    val count = HashMap<String, Int>()
    for (book in books) {
        for (raw in book.genres.distinctBy(::nameKey)) {
            val key = nameKey(raw)
            if (key.isEmpty()) continue
            spelling.getOrPut(key) { raw.trim() }
            count[key] = (count[key] ?: 0) + 1
        }
    }
    if (count.isEmpty()) return emptyList()
    val ranked = count.keys.sortedWith(compareByDescending<String> { count.getValue(it) }.thenBy { it })
    val named = ranked.take(shown)
    val other = ranked.drop(shown).sumOf { count.getValue(it) }
    val names = named.map { spelling.getValue(it) } + if (other > 0) listOf("Other") else emptyList()
    val values = named.map { count.getValue(it) } + if (other > 0) listOf(other) else emptyList()
    return names.zip(wholePercents(values)).map { (name, p) -> GenreShare(name, p) }
}

/** Whole percentages of [values] that add up to exactly 100 (largest remainders get the spare points). */
fun wholePercents(values: List<Int>): List<Int> {
    val total = values.sum()
    if (total <= 0) return values.map { 0 }
    val exact = values.map { it * 100.0 / total }
    val floors = exact.map { it.toInt() }.toMutableList()
    var spare = 100 - floors.sum()
    for (i in exact.indices.sortedByDescending { exact[it] - floors[it] }) {
        if (spare <= 0) break
        floors[i]++
        spare--
    }
    return floors
}

/**
 * The one "you couldn't put down": the finished book with the most time, else (with no times)
 * the quickest from start to finish, else the last one finished.
 */
fun topBook(books: List<YearBook>): TopBook? {
    if (books.isEmpty()) return null
    fun days(b: YearBook) = b.startedOn?.let { (it.daysUntil(b.finishedOn) + 1).coerceAtLeast(1) }
    val pick = books.filter { (it.seconds ?: 0L) > 0 }.maxByOrNull { it.seconds!! }
        ?: books.filter { days(it) != null }.minByOrNull { days(it)!! }
        ?: books.maxBy { it.finishedOn }
    return TopBook(pick, days(pick))
}

/** Another highlight to show: any but [current] when there's a choice. */
fun pickHighlight(count: Int, current: Int?, random: Random = Random): Int? {
    if (count <= 0) return null
    if (count == 1 || current == null || current !in 0 until count) return random.nextInt(count)
    val next = random.nextInt(count - 1)
    return if (next >= current) next + 1 else next
}

/** One book in a series the user finished something in this year, and whether it's finished. */
data class SeriesBook(val series: String, val finished: Boolean)

/**
 * Series counts for the "Your Reading Stats" card: series the user finished a book in this
 * year, and of those, how many now have every book in the library finished.
 */
fun seriesTally(finishedThisYear: List<YearBook>, seriesBooks: List<SeriesBook>): Pair<Int, Int> {
    val started = finishedThisYear.mapNotNull { it.series?.let(::nameKey)?.takeIf(String::isNotEmpty) }.toSet()
    val bySeries = seriesBooks.groupBy { nameKey(it.series) }
    val finished = started.count { key -> bySeries[key]?.let { list -> list.isNotEmpty() && list.all { it.finished } } == true }
    return started.size to finished
}

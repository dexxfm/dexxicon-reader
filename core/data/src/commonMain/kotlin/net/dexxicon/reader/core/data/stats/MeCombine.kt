package net.dexxicon.reader.core.data.stats

import kotlinx.datetime.DatePeriod
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlinx.datetime.daysUntil
import kotlinx.datetime.isoDayNumber
import kotlinx.datetime.minus
import kotlinx.datetime.number
import kotlinx.datetime.plus
import net.dexxicon.reader.core.model.ServerType
import net.dexxicon.reader.core.model.stats.FinishLatency
import net.dexxicon.reader.core.model.stats.FunnelComparison
import net.dexxicon.reader.core.model.stats.GenreTime
import net.dexxicon.reader.core.model.stats.GridDay
import net.dexxicon.reader.core.model.stats.LatencyBucket
import net.dexxicon.reader.core.model.stats.MeMore
import net.dexxicon.reader.core.model.stats.PageTurner
import net.dexxicon.reader.core.model.stats.RatingSpread
import net.dexxicon.reader.core.model.stats.ReadingGoal
import net.dexxicon.reader.core.model.stats.ReadingRhythm
import net.dexxicon.reader.core.model.stats.ReadingSession
import net.dexxicon.reader.core.model.stats.ReadingTime
import net.dexxicon.reader.core.model.stats.Sourced
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

/**
 * issue #535 — one server's numbers for the Me tab's extra cards, before they're added up with
 * the other servers' by [combineMe]. Anything the server doesn't have is null or empty.
 */
data class ServerMe(
    val goal: ReadingGoal? = null,
    /** Seconds read per day (BookOrbit). */
    val daySeconds: Map<LocalDate, Long> = emptyMap(),
    /** Sessions started per day (Grimmory). */
    val daySessions: Map<LocalDate, Int> = emptyMap(),
    /** Every day the server knows the user read on. */
    val activeDays: Set<LocalDate> = emptySet(),
    /** Streaks as the server itself counts them, where it does. */
    val currentStreak: Int? = null,
    val longestStreak: Int? = null,
    /** Seconds read this calendar year; null when the server can't say. */
    val secondsThisYear: Long? = null,
    /** True when the server answered for the Reading time card at all. */
    val hasTime: Boolean = false,
    val rhythm: ReadingRhythm? = null,
    val funnel: FunnelComparison? = null,
    val latency: FinishLatency? = null,
    val genres: List<GenreTime> = emptyList(),
    val ratings: RatingSpread? = null,
    val pageTurners: List<PageTurner> = emptyList(),
)

/** How many of each card's rows the Me tab shows. */
object MeLimits {
    const val RECENT_SESSIONS = 4
    const val GENRES = 4
    const val PAGE_TURNERS = 3
}

/**
 * The current streak (ending today, or yesterday when today has no reading yet, as both servers
 * count it) and the longest run of consecutive days in [days].
 */
fun deriveStreaks(days: Set<LocalDate>, today: LocalDate): Pair<Int, Int> {
    var longest = 0
    var run = 0
    var previous: LocalDate? = null
    for (day in days.sorted()) {
        run = if (previous != null && previous.plus(DatePeriod(days = 1)) == day) run + 1 else 1
        longest = maxOf(longest, run)
        previous = day
    }
    var cursor = if (today in days) today else today.minus(DatePeriod(days = 1))
    var current = 0
    while (cursor in days) {
        current++
        cursor = cursor.minus(DatePeriod(days = 1))
    }
    return current to longest
}

/** A day's shade from its reading time: under 20 minutes, under an hour, or more. */
fun levelForSeconds(seconds: Long): Int = when {
    seconds <= 0 -> 0
    seconds < 20 * 60 -> 1
    seconds < 60 * 60 -> 2
    else -> 3
}

/** A day's shade from how many sittings it had, for servers that don't say how long. */
fun levelForSessions(sessions: Int): Int = sessions.coerceIn(0, 3)

/**
 * The reading grid: [ReadingTime.GRID_WEEKS] weeks ending with the one [today] is in, Monday
 * first, and where each month starts. [level] shades a day; days after [today] are -1.
 */
fun readingGrid(today: LocalDate, level: (LocalDate) -> Int): Pair<List<List<GridDay>>, List<Pair<Int, Int>>> {
    val monday = today.minus(DatePeriod(days = today.dayOfWeek.isoDayNumber - DayOfWeek.MONDAY.isoDayNumber))
    val first = monday.minus(DatePeriod(days = 7 * (ReadingTime.GRID_WEEKS - 1)))
    val months = ArrayList<Pair<Int, Int>>()
    val weeks = (0 until ReadingTime.GRID_WEEKS).map { w ->
        val start = first.plus(DatePeriod(days = 7 * w))
        // A month is labelled at the week its first day falls in.
        val firstOfMonth = (0 until 7).map { start.plus(DatePeriod(days = it)) }.firstOrNull { it.day == 1 }
        if (firstOfMonth != null) months += w to firstOfMonth.month.number
        (0 until 7).map { d ->
            val day = start.plus(DatePeriod(days = d))
            GridDay(day.toString(), if (day > today) -1 else level(day).coerceIn(0, 3))
        }
    }
    return weeks to months
}

/**
 * The typical number of days to finish, estimated from bucket counts: the middle book's place,
 * spread evenly through its bucket. An open-ended bucket gives its lower bound.
 */
fun estimateMedianDays(buckets: List<LatencyBucket>): Double? {
    val total = buckets.sumOf { it.count }
    if (total <= 0) return null
    val middle = total / 2.0
    var before = 0
    for (bucket in buckets.sortedBy { it.minDays }) {
        if (bucket.count <= 0) continue
        if (before + bucket.count >= middle) {
            val max = bucket.maxDays ?: return bucket.minDays.toDouble()
            val width = (max - bucket.minDays + 1).coerceAtLeast(1)
            return bucket.minDays + (middle - before) / bucket.count * width
        }
        before += bucket.count
    }
    return buckets.maxOf { it.minDays }.toDouble()
}

/** Several servers' time to finish: buckets added up, and one typical figure. */
fun combineLatency(all: List<FinishLatency>): FinishLatency? {
    val useful = all.filter { it.finished > 0 }
    if (useful.isEmpty()) return null
    if (useful.size == 1) return useful.single()
    val buckets = useful.flatMap { it.buckets }
        .groupBy { it.minDays to it.maxDays }
        .map { (key, list) -> LatencyBucket(key.first, key.second, list.sumOf { it.count }) }
        .sortedBy { it.minDays }
    return FinishLatency(buckets, estimateMedianDays(buckets))
}

/** Funnels added up; the earlier period only when every server gave one. */
fun combineFunnels(all: List<FunnelComparison>): FunnelComparison? {
    val useful = all.filter { it.current.started > 0 }
    if (useful.isEmpty()) return null
    val current = useful.map { it.current }.reduce { a, b -> a + b }
    val previous = if (useful.all { it.previous != null }) useful.mapNotNull { it.previous }.reduce { a, b -> a + b } else null
    return FunnelComparison(useful.first().days, current, previous?.takeIf { it.started > 0 })
}

/** Time per genre added up by name (case aside), most first; genres without time left out. */
fun combineGenres(all: List<List<GenreTime>>): List<GenreTime> {
    val names = LinkedHashMap<String, String>()
    val seconds = HashMap<String, Long>()
    for (genre in all.flatten()) {
        val name = genre.genre.trim()
        if (name.isEmpty() || genre.seconds <= 0) continue
        val key = name.lowercase()
        if (key !in names) names[key] = name
        seconds[key] = (seconds[key] ?: 0L) + genre.seconds
    }
    return names.map { (key, name) -> GenreTime(name, seconds.getValue(key)) }
        .sortedWith(compareByDescending<GenreTime> { it.seconds }.thenBy { it.genre })
}

fun combineRhythm(all: List<ReadingRhythm>): ReadingRhythm? {
    if (all.isEmpty()) return null
    val hours = LongArray(24)
    val weekdays = LongArray(7)
    for (r in all) {
        r.hourSeconds.forEachIndexed { i, s -> if (i < 24) hours[i] += s.coerceAtLeast(0) }
        r.weekdaySeconds.forEachIndexed { i, s -> if (i < 7) weekdays[i] += s.coerceAtLeast(0) }
    }
    return ReadingRhythm(hours.toList(), weekdays.toList()).takeUnless { it.isEmpty }
}

fun combineRatings(all: List<RatingSpread>): RatingSpread? {
    if (all.isEmpty()) return null
    val counts = LongArray(5)
    all.forEach { r -> r.counts.forEachIndexed { i, c -> if (i < 5) counts[i] += c } }
    return RatingSpread(counts.toList()).takeIf { it.rated > 0 }
}

/**
 * Ratings as Grimmory buckets them, 1–5. A server that answers on a ten-point scale is halved,
 * rounding up, so a 9 counts as five stars.
 */
fun ratingSpread(pairs: List<Pair<Int, Long>>): RatingSpread {
    val tenPoint = pairs.any { it.first > 5 && it.second > 0 }
    val counts = LongArray(5)
    for ((rating, count) in pairs) {
        val stars = if (tenPoint) (rating + 1) / 2 else rating
        if (stars in 1..5 && count > 0) counts[stars - 1] += count
    }
    return RatingSpread(counts.toList())
}

/** Goals added up: two servers with goals of 10 and 20 make a goal of 30. */
fun combineGoals(all: List<ReadingGoal>, today: LocalDate): ReadingGoal? {
    if (all.isEmpty()) return null
    val goal = all.sumOf { it.goalBooks }
    val start = LocalDate(today.year, 1, 1)
    val dayOfYear = start.daysUntil(today) + 1
    val daysInYear = start.daysUntil(LocalDate(today.year + 1, 1, 1))
    return ReadingGoal(
        year = today.year,
        goalBooks = goal,
        finished = all.sumOf { it.finished },
        expectedByNow = goal.toDouble() * dayOfYear / daysInYear,
    )
}

/** The Reading time card from every server that has one. */
fun combineTime(all: List<ServerMe>, today: LocalDate): ReadingTime? {
    val timed = all.filter { it.hasTime }
    if (timed.isEmpty()) return null
    val active = HashSet<LocalDate>()
    val seconds = HashMap<LocalDate, Long>()
    val sessions = HashMap<LocalDate, Int>()
    for (s in timed) {
        active += s.activeDays
        s.daySeconds.forEach { (d, v) -> if (v > 0) { seconds[d] = (seconds[d] ?: 0L) + v; active += d } }
        s.daySessions.forEach { (d, v) -> if (v > 0) { sessions[d] = (sessions[d] ?: 0) + v; active += d } }
    }
    val (derivedCurrent, derivedLongest) = deriveStreaks(active, today)
    val current = maxOf(derivedCurrent, timed.maxOf { it.currentStreak ?: 0 })
    val longest = maxOf(derivedLongest, current, timed.maxOf { it.longestStreak ?: 0 })
    val (weeks, months) = readingGrid(today) { day ->
        maxOf(
            levelForSeconds(seconds[day] ?: 0L),
            levelForSessions(sessions[day] ?: 0),
            if (day in active) 1 else 0,
        )
    }
    return ReadingTime(
        year = today.year,
        seconds = timed.sumOf { it.secondsThisYear ?: 0L },
        currentStreak = current,
        longestStreak = longest,
        daysRead = active.count { it.year == today.year && it <= today },
        weeks = weeks,
        months = months,
    )
}

/**
 * issue #535 — every server's numbers as the Me tab's cards. [recent] is every server's latest
 * sessions. Each card says which server families it came from.
 */
fun combineMe(
    servers: List<Pair<ServerType, ServerMe>>,
    recent: List<Pair<ServerType, List<ReadingSession>>>,
    today: LocalDate,
): MeMore {
    fun <T> sourced(value: T?, from: Iterable<ServerType>): Sourced<T>? = value?.let { Sourced(it, from.toSet()) }
    fun typesWith(has: (ServerMe) -> Boolean) = servers.filter { has(it.second) }.map { it.first }

    val goals = servers.mapNotNull { it.second.goal }
    val latest = recent.flatMap { (_, list) -> list }.sortedByDescending { it.startedAt }.take(MeLimits.RECENT_SESSIONS)
    val genres = combineGenres(servers.map { it.second.genres })
    val turners = servers.flatMap { it.second.pageTurners }
        .sortedWith(compareByDescending<PageTurner> { it.score }.thenByDescending { it.sittings })
        .take(MeLimits.PAGE_TURNERS)
    return MeMore(
        goal = sourced(combineGoals(goals, today), typesWith { it.goal != null }),
        time = sourced(combineTime(servers.map { it.second }, today), typesWith { it.hasTime }),
        recent = sourced(latest.takeIf { it.isNotEmpty() }, recent.filter { it.second.isNotEmpty() }.map { it.first }),
        rhythm = sourced(combineRhythm(servers.mapNotNull { it.second.rhythm }), typesWith { it.rhythm?.isEmpty == false }),
        funnel = sourced(combineFunnels(servers.mapNotNull { it.second.funnel }), typesWith { (it.funnel?.current?.started ?: 0) > 0 }),
        latency = sourced(combineLatency(servers.mapNotNull { it.second.latency }), typesWith { (it.latency?.finished ?: 0) > 0 }),
        genres = sourced(genres.takeIf { it.isNotEmpty() }, typesWith { s -> s.genres.any { it.seconds > 0 } }),
        ratings = sourced(combineRatings(servers.mapNotNull { it.second.ratings }), typesWith { (it.ratings?.rated ?: 0) > 0 }),
        pageTurners = sourced(turners.takeIf { it.isNotEmpty() }, typesWith { it.pageTurners.isNotEmpty() }),
    )
}

/**
 * A server's timestamp as epoch milliseconds: an ISO instant (`2026-12-05T21:12:00Z`, with an
 * offset or not — one without is taken as UTC) or epoch seconds (`1764969120.5`). Null when
 * it's neither.
 */
@OptIn(ExperimentalTime::class)
fun parseInstantMillis(value: String?): Long? {
    val text = value?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    text.toDoubleOrNull()?.let { seconds ->
        // Epoch milliseconds are past 10^11; seconds aren't for millennia.
        return if (seconds > 1e11) seconds.toLong() else (seconds * 1000).toLong()
    }
    runCatching { Instant.parse(text) }.getOrNull()?.let { return it.toEpochMilliseconds() }
    if (text.length >= 16 && text[10] == 'T') {
        runCatching { Instant.parse(text + "Z") }.getOrNull()?.let { return it.toEpochMilliseconds() }
    }
    return null
}

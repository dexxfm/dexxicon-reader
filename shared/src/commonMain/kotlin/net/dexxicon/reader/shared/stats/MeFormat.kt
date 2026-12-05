package net.dexxicon.reader.shared.stats

import kotlinx.datetime.DatePeriod
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.isoDayNumber
import kotlinx.datetime.minus
import kotlinx.datetime.number
import kotlinx.datetime.toLocalDateTime
import net.dexxicon.reader.core.model.ServerType
import net.dexxicon.reader.core.model.stats.BookReading
import net.dexxicon.reader.core.model.stats.FunnelComparison
import net.dexxicon.reader.core.model.stats.LatencyBucket
import net.dexxicon.reader.core.model.stats.PageTurner
import net.dexxicon.reader.core.model.stats.ReadingGoal
import net.dexxicon.reader.core.model.stats.ReadingSession
import net.dexxicon.reader.core.model.stats.Sourced
import kotlin.math.roundToLong
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

/** issue #535 — the words and numbers of Me's extra cards and the session lists, kept testable. */

private val WEEKDAY_NAMES = listOf("Monday", "Tuesday", "Wednesday", "Thursday", "Friday", "Saturday", "Sunday")

/** `Sunday` for 6 (Monday first). */
fun weekdayName(index: Int): String = WEEKDAY_NAMES.getOrElse(index) { "" }

/** A total reading time: `41 h 20 m`, `9 h 05 m`, or `40 min` under an hour. */
fun formatReadingTime(seconds: Long): String {
    val minutes = (seconds.coerceAtLeast(0) / 60).toInt()
    if (minutes < 60) return "$minutes min"
    return "${formatCount(minutes / 60)} h ${(minutes % 60).toString().padStart(2, '0')} m"
}

/** One sitting's length: `48 min`, `1 h 12 min`, `2 h`, or `<1 min`. */
fun formatSessionLength(seconds: Long): String {
    val minutes = ((seconds.coerceAtLeast(0) + 30) / 60).toInt()
    return when {
        seconds > 0 && minutes == 0 -> "<1 min"
        minutes < 60 -> "$minutes min"
        minutes % 60 == 0 -> "${minutes / 60} h"
        else -> "${minutes / 60} h ${minutes % 60} min"
    }
}

/** `1 day`, `6 days` */
fun formatDays(days: Int): String = plural(days, "day")

/** `9:12 pm`, `12:05 am` */
fun formatClock(hour: Int, minute: Int): String {
    val h = ((hour % 24) + 24) % 24
    val twelve = if (h % 12 == 0) 12 else h % 12
    return "$twelve:${minute.toString().padStart(2, '0')} ${if (h < 12) "am" else "pm"}"
}

/** A stretch of [hours] from [start]: `9 – 11 pm`, `11 am – 1 pm`, `11 pm – 1 am`. */
fun formatHourRange(start: Int, hours: Int = 2): String {
    fun parts(hour: Int): Pair<Int, String> {
        val h = ((hour % 24) + 24) % 24
        return (if (h % 12 == 0) 12 else h % 12) to (if (h < 12) "am" else "pm")
    }
    val (from, fromHalf) = parts(start)
    val (to, toHalf) = parts(start + hours)
    return if (fromHalf == toHalf) "$from – $to $toHalf" else "$from $fromHalf – $to $toHalf"
}

/** `24 Nov`, or `24 Nov 2025` outside [thisYear]. */
fun formatShortDate(date: LocalDate, thisYear: Int): String {
    val dayMonth = "${date.day} ${monthName(date.month.number)}"
    return if (date.year == thisYear) dayMonth else "$dayMonth ${date.year}"
}

/** A date in epoch milliseconds as [formatShortDate] writes it. */
@OptIn(ExperimentalTime::class)
fun formatShortDate(millis: Long, today: LocalDate, zone: TimeZone): String =
    formatShortDate(Instant.fromEpochMilliseconds(millis).toLocalDateTime(zone).date, today.year)

/**
 * When a sitting started, as the session lists show it: `Today, 9:12 pm`, `Yesterday, 7:05 am`,
 * `Wed 3 Dec, 9:30 pm`, with the year when it isn't [today]'s.
 */
@OptIn(ExperimentalTime::class)
fun formatWhen(millis: Long, today: LocalDate, zone: TimeZone): String {
    val at = Instant.fromEpochMilliseconds(millis).toLocalDateTime(zone)
    val clock = formatClock(at.hour, at.minute)
    val label = when (val day = at.date) {
        today -> "Today"
        today.minus(DatePeriod(days = 1)) -> "Yesterday"
        else -> "${weekdayName(day.dayOfWeek.isoDayNumber - 1).take(3)} ${formatShortDate(day, today.year)}"
    }
    return "$label, $clock"
}

/** `55% → 62%`, `to 62%` when only the end is known; null when the end isn't. */
fun formatProgressRange(start: Double?, end: Double?): String? {
    end ?: return null
    val to = "${end.coerceIn(0.0, 100.0).roundToLong()}%"
    return if (start == null) "to $to" else "${start.coerceIn(0.0, 100.0).roundToLong()}% → $to"
}

/** Progress a sitting gained: `+7%`, `+<1%`; null for none or unknown. */
fun formatGain(gained: Double?): String? {
    if (gained == null || gained <= 0.0) return null
    return if (gained < 0.5) "+<1%" else "+${gained.roundToLong()}%"
}

/** `About 12 days` — the typical time to finish a book. */
fun formatAboutDays(days: Double): String = "About ${formatDays(days.roundToLong().coerceAtLeast(1).toInt())}"

/** A time-to-finish bucket's name: `Under a week`, `1–4 weeks`, `1–3 months`… */
fun latencyLabel(bucket: LatencyBucket): String {
    val max = bucket.maxDays ?: return if (bucket.minDays > 365) "Over a year" else "Over ${formatDays((bucket.minDays - 1).coerceAtLeast(0))}"
    return when {
        max <= 7 -> "Under a week"
        max <= 30 -> "1–4 weeks"
        max <= 90 -> "1–3 months"
        max <= 180 -> "3–6 months"
        max <= 365 -> "6–12 months"
        max <= 730 -> "1–2 years"
        else -> "${bucket.minDays}–$max days"
    }
}

/**
 * The buckets worth a row: from the first to the last with any books, so a long empty tail
 * ("1–2 years: 0") isn't shown.
 */
fun shownLatencyBuckets(buckets: List<LatencyBucket>): List<LatencyBucket> {
    val sorted = buckets.sortedBy { it.minDays }
    val last = sorted.indexOfLast { it.count > 0 }
    return if (last < 0) emptyList() else sorted.take(last + 1)
}

/** The goal card's line: where the pace marker is, and how many to go. */
fun goalLine(goal: ReadingGoal): String =
    if (goal.toGo == 0) {
        "Goal reached · ${plural(goal.finished, "book")} so far"
    } else {
        "The line is where you'd be by now to make it · ${formatCount(goal.toGo)} to go"
    }

/**
 * The funnel card's line: `You finish 44% of the books you start · up from 38% the year before`.
 * Null with nothing started.
 */
fun finishRateLine(funnel: FunnelComparison): String? {
    val rate = funnel.current.finishRate ?: return null
    val base = "You finish $rate% of the books you start"
    val before = funnel.previous?.finishRate ?: return base
    val period = if (funnel.days == 365) "the year before" else "the ${funnel.days} days before"
    return when {
        rate > before -> "$base · up from $before% $period"
        rate < before -> "$base · down from $before% $period"
        else -> "$base · the same as $period"
    }
}

/** `9 sittings · 42 min on average` */
fun pageTurnerDetail(turner: PageTurner): String =
    listOfNotNull(
        plural(turner.sittings, "sitting"),
        turner.averageSeconds.takeIf { it > 0 }?.let { "${formatSessionLength(it)} on average" },
    ).joinToString(" · ")

/** The Sessions screen's subtitle: `Ivanhoe · 9 sittings · 6 h 40 m`. */
fun sessionsSubtitle(title: String?, reading: BookReading): String =
    listOfNotNull(
        title?.takeIf { it.isNotBlank() },
        plural(reading.sittings, "sitting"),
        formatReadingTime(reading.totalSeconds),
    ).joinToString(" · ")

/** A session row's second line: `55% → 62% · KOReader`, either part left out when unknown. */
fun sessionDetail(session: ReadingSession): String =
    listOfNotNull(formatProgressRange(session.startProgress, session.endProgress), session.source).joinToString(" · ")

/** A rating average to one decimal: `3.9` */
fun formatRating(average: Double): String {
    val tenths = (average * 10).roundToLong()
    return "${tenths / 10}.${tenths % 10}"
}

/**
 * The note under the time-based cards: reading in Dexxicon only counts once the app sends its
 * reading time (#534), from [since] where the app knows that day.
 */
fun readingTimeNote(since: LocalDate?, thisYear: Int): String {
    val from = since?.let { "from ${formatShortDate(it, thisYear)}" } ?: "from when it started sending your reading time"
    return "Reading in Dexxicon counts $from. Reading in your servers' own apps counts from before."
}

/**
 * The server family to name on a card: only when all its numbers come from one family and the
 * user has servers of another family too (with one family, naming it says nothing).
 */
fun sourceLabel(card: Sourced<*>, userTypes: Set<ServerType>): String? {
    val only = card.from.singleOrNull() ?: return null
    if (userTypes.size <= 1) return null
    return when (only) {
        ServerType.BOOKORBIT -> "BookOrbit"
        ServerType.GRIMMORY -> "Grimmory"
        else -> null
    }
}

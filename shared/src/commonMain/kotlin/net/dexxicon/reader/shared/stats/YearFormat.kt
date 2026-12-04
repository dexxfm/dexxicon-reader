package net.dexxicon.reader.shared.stats

import kotlinx.datetime.LocalDate
import kotlinx.datetime.number
import net.dexxicon.reader.core.data.stats.PeakHours
import net.dexxicon.reader.core.data.stats.YearStory
import kotlin.math.roundToInt
import kotlin.math.roundToLong

/** issue #506 — Year in Review's words and numbers, kept out of the composables so they can be tested. */

/** The nine cards, in order. */
enum class YearCard { OPEN, FINISHED, MONTHS, WHEN, AUTHORS, TOP_BOOK, HIGHLIGHT, STATS, SUMMARY }

/** The cards this year has something to show on; the opening and the summary always. */
fun yearCards(story: YearStory): List<YearCard> = YearCard.entries.filter { card ->
    when (card) {
        YearCard.OPEN, YearCard.SUMMARY -> true
        YearCard.FINISHED -> story.finished > 0
        YearCard.MONTHS -> story.totalSeconds > 0
        YearCard.WHEN -> story.peak != null || story.activeDays.isNotEmpty()
        YearCard.AUTHORS -> story.topAuthors.isNotEmpty()
        YearCard.TOP_BOOK -> story.topBook != null
        YearCard.HIGHLIGHT -> story.highlights.isNotEmpty()
        YearCard.STATS -> story.hasSittings || story.seriesStarted > 0
    }
}

private val FULL_MONTHS = listOf(
    "January", "February", "March", "April", "May", "June",
    "July", "August", "September", "October", "November", "December",
)

private val WEEKDAYS = listOf("Monday", "Tuesday", "Wednesday", "Thursday", "Friday", "Saturday", "Sunday")

/** `Mon` for 0 (Monday first). */
fun weekdayShort(index: Int): String = WEEKDAYS.getOrElse(index) { "" }.take(3)

/** `31 October` */
fun dayMonth(date: LocalDate): String = "${date.day} ${FULL_MONTHS[date.month.number - 1]}"

/** `1 book`, `23 books` */
fun plural(count: Int, one: String, many: String = one + "s"): String = "${formatCount(count)} ${if (count == 1) one else many}"

/** Whole hours, rounded; a little time still shows as `1`. */
fun wholeHours(seconds: Long): Long = if (seconds <= 0) 0 else (seconds / 3600.0).roundToLong().coerceAtLeast(1)

/** `417 hours`, `1 hour` */
fun hoursLong(seconds: Long): String {
    val h = wholeHours(seconds)
    return "${formatCount(h.toInt())} ${if (h == 1L) "hour" else "hours"}"
}

/** `14 h` */
fun hoursShort(seconds: Long): String = "${formatCount(wholeHours(seconds).toInt())} h"

/** `74 min` under two hours, then `2 h`, `3 h 10` */
fun minutesShort(minutes: Int): String = when {
    minutes < 120 -> "$minutes min"
    minutes % 60 == 0 -> "${minutes / 60} h"
    else -> "${minutes / 60} h ${(minutes % 60).toString().padStart(2, '0')}"
}

/** `midnight`, `6 am`, `noon`, `8 pm` */
fun hourName(hour: Int): String = when (val h = ((hour % 24) + 24) % 24) {
    0 -> "midnight"
    12 -> "noon"
    in 1..11 -> "$h am"
    else -> "${h - 12} pm"
}

/** `BookOrbit and Grimmory`, `A, B and C` */
fun joinAnd(items: List<String>): String = when (items.size) {
    0 -> ""
    1 -> items.single()
    else -> items.dropLast(1).joinToString(", ") + " and " + items.last()
}

/** The Stats-tab banner's second line: `23 finished · 417 hours`. */
fun bannerLine(story: YearStory): String = listOfNotNull(
    "${formatCount(story.finished)} finished",
    story.totalSeconds.takeIf { it > 0 }?.let(::hoursLong),
).joinToString(" · ")

/** `From BookOrbit and Grimmory · 2026` */
fun openingLine(story: YearStory): String =
    if (story.sources.isEmpty()) "${story.year}" else "From ${joinAnd(story.sources)} · ${story.year}"

/** `14 read, 9 listened to. 6,840 pages and 97 hours of narration. One every 15 days.` */
fun finishedLine(story: YearStory): String {
    val parts = mutableListOf<String>()
    when {
        story.readCount > 0 && story.listenedCount > 0 -> parts += "${formatCount(story.readCount)} read, ${formatCount(story.listenedCount)} listened to."
        story.listenedCount > 0 -> parts += "All ${formatCount(story.listenedCount)} listened to."
    }
    val lengths = listOfNotNull(
        story.pages.takeIf { it > 0 }?.let { plural(it, "page") },
        story.narrationSeconds.takeIf { it > 0 }?.let { "${hoursLong(it)} of narration" },
    )
    if (lengths.isNotEmpty()) parts += lengths.joinToString(" and ").replaceFirstChar { it.uppercase() } + "."
    story.everyDays?.let { parts += if (it <= 1) "About one a day." else "One every $it days." }
    return parts.joinToString(" ")
}

/** `278 reading, 139 listening`, or null when the servers can't tell the two apart. */
fun splitLine(story: YearStory): String? {
    val reading = story.readingSeconds
    val listening = story.listeningSeconds
    if (reading + listening <= 0) return null
    val split = "${formatCount(wholeHours(reading).toInt())} reading, ${formatCount(wholeHours(listening).toInt())} listening"
    return if (story.unsplitSeconds > 0) "Including $split" else split
}

/** `Your biggest month: 61 hours, and 5 books finished.` */
fun bestMonthLine(story: YearStory): String? {
    val month = story.bestMonth ?: return null
    val seconds = story.months[month].total
    val finished = story.monthFinished[month]
    val time = if (seconds > 0) hoursLong(seconds) else null
    val books = if (finished > 0) "${plural(finished, "book")} finished" else null
    return "Your biggest month: " + when {
        time != null && books != null -> "$time, and $books."
        time != null -> "$time."
        else -> "$books."
    }
}

/** The When card's headline: `After 8 pm`, or `6 am to 10 am`. */
fun peakHeadline(peak: PeakHours): String =
    if (peak.startHour == 20) "After 8 pm" else "${hourName(peak.startHour)} to ${hourName(peak.startHour + 4)}"

/** `43% of your time with a book came in the last four hours of the day.` */
fun peakLine(peak: PeakHours): String {
    val share = "${(peak.share * 100).roundToInt()}% of your time with a book came"
    return if (peak.startHour == 20) {
        "$share in the last four hours of the day."
    } else {
        "$share between ${hourName(peak.startHour)} and ${hourName(peak.startHour + 4)}."
    }
}

/**
 * `Weekends are yours: 38% of your time` when Saturday and Sunday hold more than their share,
 * else the busiest day: `Tuesdays are yours: 19% of your time`. Null with no weekday times.
 */
fun weekdayLine(weekdays: List<Long>): String? {
    val total = weekdays.sum()
    if (total <= 0 || weekdays.size != 7) return null
    val weekend = (weekdays[5] + weekdays[6]).toDouble() / total
    if (weekend > 2.0 / 7) return "Weekends are yours: ${(weekend * 100).roundToInt()}% of your time"
    val best = weekdays.indices.maxBy { weekdays[it] }
    return "${WEEKDAYS[best]}s are yours: ${(weekdays[best] * 100.0 / total).roundToInt()}% of your time"
}

/** Which weekdays [weekdayLine] is about, to light up. */
fun weekdaysLit(weekdays: List<Long>): Set<Int> {
    val total = weekdays.sum()
    if (total <= 0 || weekdays.size != 7) return emptySet()
    if ((weekdays[5] + weekdays[6]).toDouble() / total > 2.0 / 7) return setOf(5, 6)
    return setOf(weekdays.indices.maxBy { weekdays[it] })
}

/** `211 days with a book · longest run 23 days` */
fun daysLine(story: YearStory): String = listOfNotNull(
    plural(story.activeDays.size, "day") + " with a book",
    story.longestRun.takeIf { it > 1 }?.let { "longest run $it days" },
).joinToString(" · ")

/** `4 books · 31 h` */
fun authorLine(books: Int, seconds: Long?): String =
    listOfNotNull(plural(books, "book"), seconds?.takeIf { it > 0 }?.let(::hoursShort)).joinToString(" · ")

/** `Bram Stoker · finished 31 October` */
fun topBookLine(author: String?, finished: LocalDate): String =
    listOfNotNull(author, "finished ${dayMonth(finished)}").joinToString(" · ")

/** The summary card's tiles, value to label. Highlights only when there are some. */
fun summaryTiles(story: YearStory): List<Pair<String, String>> = listOfNotNull(
    formatCount(story.finished) to "books finished",
    hoursShort(story.totalSeconds) to "reading and listening",
    formatCount(story.activeDays.size) to "days with a book",
    story.highlights.size.takeIf { it > 0 }?.let { formatCount(it) to if (it == 1) "highlight" else "highlights" },
)

/** `Frankenstein · Mary Shelley · highlighted 12 March` */
fun highlightLine(title: String?, author: String?, made: LocalDate): String =
    listOfNotNull(title, author, "highlighted ${dayMonth(made)}").joinToString(" · ")

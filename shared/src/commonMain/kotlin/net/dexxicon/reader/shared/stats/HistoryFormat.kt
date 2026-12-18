package net.dexxicon.reader.shared.stats

import kotlinx.datetime.LocalDate
import kotlinx.datetime.daysUntil
import kotlinx.datetime.number
import net.dexxicon.reader.core.model.Cawpile
import net.dexxicon.reader.core.model.CawpileKind
import net.dexxicon.reader.core.model.CawpileRating
import net.dexxicon.reader.core.model.stats.CawpileKindSummary
import net.dexxicon.reader.core.model.stats.HistoryMonth
import net.dexxicon.reader.core.model.stats.HistoryPeriod
import net.dexxicon.reader.core.model.stats.HistoryRead
import net.dexxicon.reader.core.model.stats.HistoryRecordKind
import net.dexxicon.reader.core.model.stats.HistorySummary
import net.dexxicon.reader.core.model.stats.ReadOutcome
import net.dexxicon.reader.shared.cawpile.CawpileTexts

// issues #798, #799 — the words and numbers of Reading history and the CAWPILE card, kept
// testable. Wording follows the approved mockups (canvas pages history798 and arrange800).

private val FULL_MONTH_NAMES = listOf(
    "January", "February", "March", "April", "May", "June",
    "July", "August", "September", "October", "November", "December",
)

/** A server's ISO day (`2026-12-14`), or null when missing or malformed. */
fun historyDate(iso: String?): LocalDate? = iso?.take(10)?.let { runCatching { LocalDate.parse(it) }.getOrNull() }

/** `1st`, `2nd`, `3rd`, `4th`, `11th`, `22nd`. */
fun ordinal(n: Int): String {
    val suffix = when {
        n % 100 in 11..13 -> "th"
        n % 10 == 1 -> "st"
        n % 10 == 2 -> "nd"
        n % 10 == 3 -> "rd"
        else -> "th"
    }
    return "$n$suffix"
}

/** The title of a period's reads list: `2026 reads`, `January to March 2026`, `All reads`. */
fun periodTitle(period: HistoryPeriod): String {
    val year = period.year ?: return "All reads"
    val quarter = period.quarter ?: return "$year reads"
    return "${HistoryPeriod.quarterName(quarter)} $year"
}

/** A record's value: `812 pages`, `41 days`, `210 pages a day`, `3 reads`. */
fun recordValue(kind: HistoryRecordKind, value: Long): String {
    val n = value.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
    return when (kind) {
        HistoryRecordKind.LONGEST_BOOK -> plural(n, "page")
        HistoryRecordKind.LONGEST_READ -> plural(n, "day")
        HistoryRecordKind.FASTEST -> "${plural(n, "page")} a day"
        HistoryRecordKind.MOST_REREAD -> plural(n, "read")
    }
}

/** A record's label over its book. */
fun recordLabel(kind: HistoryRecordKind): String = when (kind) {
    HistoryRecordKind.LONGEST_BOOK -> "LONGEST BOOK"
    HistoryRecordKind.LONGEST_READ -> "LONGEST READ"
    HistoryRecordKind.FASTEST -> "FASTEST"
    HistoryRecordKind.MOST_REREAD -> "MOST RE-READ"
}

/** How many days a read took, first day and last both counted; null without both dates. */
fun readDays(read: HistoryRead): Int? {
    val start = historyDate(read.startedOn) ?: return null
    val end = historyDate(read.endedOn) ?: return null
    return (start.daysUntil(end) + 1).coerceAtLeast(1)
}

/** `Put down at 34%` or `Skimmed to 80%`; null for a finished read. */
fun outcomeWords(read: HistoryRead): String? {
    val percent = read.progressPercent?.let { " ${if (read.outcome == ReadOutcome.ABANDONED) "at" else "to"} ${formatPercent(it)}" }.orEmpty()
    return when (read.outcome) {
        ReadOutcome.COMPLETED -> null
        ReadOutcome.ABANDONED -> "Put down$percent"
        ReadOutcome.SKIMMED -> "Skimmed$percent"
    }
}

/** The small tag beside a read's title: `2nd read`, `Put down`, `Skimmed`. */
fun readTag(read: HistoryRead): String? = when (read.outcome) {
    ReadOutcome.ABANDONED -> "Put down"
    ReadOutcome.SKIMMED -> "Skimmed"
    ReadOutcome.COMPLETED -> read.rereadNumber?.let { "${ordinal(it)} read" }
}

/**
 * A read's line in the reads list: `14 Dec · 6 days · 4 h 10 min`, or for one that wasn't
 * finished `Put down at 34% · 20 Nov`.
 */
fun readLine(read: HistoryRead, thisYear: Int): String {
    val ended = historyDate(read.endedOn)?.let { formatShortDate(it, thisYear) }
    outcomeWords(read)?.let { return listOfNotNull(it, ended).joinToString(" · ") }
    return listOfNotNull(
        ended ?: "No finish date",
        readDays(read)?.let { formatDays(it) },
        read.seconds.takeIf { it > 0 }?.let { formatSessionLength(it) },
    ).joinToString(" · ")
}

/** A latest read on the Me card: `2nd read · finished 14 Dec` or `Finished 9 Dec`. */
fun latestLine(read: HistoryRead, thisYear: Int): String {
    val ended = historyDate(read.endedOn)?.let { formatShortDate(it, thisYear) }
    val finished = if (ended == null) "Finished" else "Finished $ended"
    return read.rereadNumber?.let { "${ordinal(it)} read · ${finished.replaceFirstChar { c -> c.lowercase() }}" } ?: finished
}

/** The line under a read's title on its page: `Your 2nd read · finished 14 Dec 2026`. */
fun readHeadline(read: HistoryRead): String {
    val ended = historyDate(read.endedOn)?.let { "${it.day} ${monthName(it.month.number)} ${it.year}" }
    outcomeWords(read)?.let { return listOfNotNull(it, ended).joinToString(" · ") }
    val finished = if (ended == null) "finished, with no date" else "finished $ended"
    return read.rereadNumber?.let { "Your ${ordinal(it)} read · $finished" } ?: finished.replaceFirstChar { it.uppercase() }
}

/** BookOrbit's names for where a read happened, grouped as its charts group them. */
fun sourceName(source: String): String = when (source.lowercase()) {
    "android" -> "Android app"
    "ios" -> "iOS app"
    "watchos" -> "Apple Watch"
    "koreader" -> "KOReader"
    "kobo" -> "Kobo"
    else -> "BookOrbit"
}

/** `Started 8 Dec. Read on the Android app and in BookOrbit.` */
fun readStartedLine(read: HistoryRead, thisYear: Int): String? {
    val started = historyDate(read.startedOn)?.let { "Started ${formatShortDate(it, thisYear)}." }
    val places = read.sources.map(::sourceName).distinct().map { name ->
        when (name) {
            "BookOrbit", "KOReader" -> "in $name"
            "Kobo" -> "on a Kobo"
            else -> "on the $name"
        }
    }
    val where = if (places.isEmpty()) null else "Read ${joinAnd(places)}."
    return listOfNotNull(started, where).joinToString(" ").ifEmpty { null }
}

/** A month heading in the reads list: `DECEMBER`, `DECEMBER 2025`, or `NO FINISH DATE`. */
fun monthHeading(key: String, withYear: Boolean): String {
    val year = key.take(4).toIntOrNull()
    val month = key.drop(5).take(2).toIntOrNull()
    if (year == null || month == null || month !in 1..12) return "NO FINISH DATE"
    val name = FULL_MONTH_NAMES[month - 1].uppercase()
    return if (withYear) "$name $year" else name
}

/** The month key (`2026-12` or `undated`) a read is listed under. */
fun monthKey(read: HistoryRead): String = read.endedOn?.take(7)?.takeIf { it.length == 7 } ?: "undated"

/** A month's totals beside its heading: `3 reads · 18 h`. */
fun monthSum(month: HistoryMonth): String =
    listOfNotNull(plural(month.reads, "read"), month.seconds.takeIf { it > 0 }?.let { hoursShort(it) }).joinToString(" · ")

/** `Not counted: 2 books you put down and 1 you skimmed.`; null when every read counted. */
fun notCountedLine(summary: HistorySummary): String? {
    val down = summary.outcomes[ReadOutcome.ABANDONED] ?: 0
    val skimmed = summary.outcomes[ReadOutcome.SKIMMED] ?: 0
    val parts = buildList {
        if (down > 0) add("${plural(down, "book")} you put down")
        if (skimmed > 0) add(if (down > 0) "$skimmed you skimmed" else "${plural(skimmed, "book")} you skimmed")
    }
    return if (parts.isEmpty()) null else "Not counted: ${joinAnd(parts)}."
}

/** `Devices: Android app 18 reads, BookOrbit 4, KOReader 3.`; null without any. */
fun devicesLine(summary: HistorySummary): String? {
    val grouped = summary.sources.groupBy({ sourceName(it.first) }, { it.second }).mapValues { it.value.sum() }
        .entries.sortedByDescending { it.value }
    if (grouped.isEmpty()) return null
    return "Devices: " + grouped.mapIndexed { i, (name, reads) -> if (i == 0) "$name ${plural(reads, "read")}" else "$name $reads" }
        .joinToString(", ") + "."
}

/** A read's CAWPILE scores letter by letter: `C 8 · A 9 · W 8 · P 7 · I 9 · L 7 · E 9`. */
fun cawpileLetters(rating: CawpileRating): String =
    Cawpile.LETTERS.zip(rating.scores).joinToString(" · ") { (letter, score) -> "${letter.uppercaseChar()} $score" }

/** `You score Atmosphere highest and Logic lowest. Each book counts once, with its latest scores.` */
fun cawpileNote(summary: CawpileKindSummary): String {
    val slots = CawpileTexts.slots(summary.kind)
    val counted = "Each book counts once, with its latest scores."
    if (summary.slots.distinct().size <= 1) return "Your scores are even across the seven. $counted"
    return "You score ${slots[summary.highest].name} highest and ${slots[summary.lowest].name} lowest. $counted"
}

/** The words beside the CAWPILE average: `average across 14 books`, naming the kind when it's alone. */
fun cawpileAverageWords(summary: CawpileKindSummary, named: Boolean): String {
    val kind = if (named) "${CawpileTexts.kindName(summary.kind).lowercase()} " else ""
    return "average across ${plural(summary.books.size, "${kind}book")}"
}

/** A top score's line: `Fiction · Dec`, `Fiction · 2nd read, Dec`, `Non-fiction · Oct 2025`. */
fun scoredLine(read: HistoryRead, kind: CawpileKind, thisYear: Int): String {
    val date = historyDate(read.endedOn)?.let { if (it.year == thisYear) monthName(it.month.number) else "${monthName(it.month.number)} ${it.year}" }
    val reread = read.rereadNumber?.let { "${ordinal(it)} read" }
    val tail = listOfNotNull(reread, date).joinToString(", ")
    return listOf(CawpileTexts.kindName(kind), tail).filter { it.isNotEmpty() }.joinToString(" · ")
}

/** A star rating with halves, for screen readers: `4.5 stars`. */
fun starsWords(rating: Double): String {
    val text = if (rating % 1.0 == 0.0) rating.toInt().toString() else formatRating(rating)
    return "$text ${if (rating == 1.0) "star" else "stars"}"
}

/** The choice under Show in the reads list. */
enum class ReadsShow(val label: String, val outcomes: Set<ReadOutcome>) {
    ALL("All reads", ReadOutcome.entries.toSet()),
    FINISHED("Finished", setOf(ReadOutcome.COMPLETED)),
    SKIMMED("Skimmed", setOf(ReadOutcome.SKIMMED)),
    PUT_DOWN("Put down", setOf(ReadOutcome.ABANDONED)),
}

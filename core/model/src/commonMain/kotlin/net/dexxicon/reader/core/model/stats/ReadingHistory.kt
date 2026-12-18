package net.dexxicon.reader.core.model.stats

import net.dexxicon.reader.core.model.Cawpile
import net.dexxicon.reader.core.model.CawpileKind
import net.dexxicon.reader.core.model.CawpileRating
import kotlin.math.roundToLong

/** issue #798 — how a read ended, as BookOrbit's reading history keeps it. */
enum class ReadOutcome(val apiName: String) {
    COMPLETED("completed"),
    SKIMMED("skimmed"),
    ABANDONED("abandoned"),
    ;

    companion object {
        fun of(raw: String?): ReadOutcome = entries.firstOrNull { it.apiName == raw } ?: COMPLETED
    }
}

/**
 * issue #798 — one finished read in BookOrbit's reading history: a completed, skimmed or
 * abandoned attempt. Dates are ISO days (`2026-12-14`) as the server sends them.
 */
data class HistoryRead(
    val serverId: String,
    val id: Long,
    /** Null once the book was deleted from the server; the read keeps its title. */
    val bookId: String?,
    val title: String,
    val authors: List<String>,
    val coverUrl: String?,
    val pageCount: Int?,
    val startedOn: String?,
    val endedOn: String?,
    val outcome: ReadOutcome,
    /** Which finish of the book it was (1, 2…); null unless completed. */
    val readNumber: Int?,
    val completedReads: Int,
    /** How far a skimmed or abandoned read got, in percent. */
    val progressPercent: Double?,
    val sessions: Int,
    val seconds: Long,
    /** Where it was read, as the server names them (`android`, `web`, `koreader`…). */
    val sources: List<String>,
    /** This read's stars, halves included. */
    val rating: Double?,
    val cawpile: CawpileRating?,
    val highlightCount: Int,
    val journalCount: Int,
) {
    /** Unique across servers. */
    val key: String get() = "$serverId::$id"

    /** The re-read number worth showing: 2 and up. */
    val rereadNumber: Int? get() = readNumber?.takeIf { it > 1 && outcome == ReadOutcome.COMPLETED }
}

/** issue #798 — a year, one of its quarters, or every year (both null). */
data class HistoryPeriod(val year: Int?, val quarter: Int? = null) {
    init {
        require(quarter == null || (year != null && quarter in 1..4)) { "A quarter needs a year" }
    }

    /** The months the period covers, 1 to 12; every month for a year or all time. */
    val months: IntRange get() = if (quarter == null) 1..12 else ((quarter - 1) * 3 + 1)..(quarter * 3)

    companion object {
        val ALL_TIME = HistoryPeriod(null, null)

        /** "January to March" for 1. */
        fun quarterName(quarter: Int): String = when (quarter) {
            1 -> "January to March"
            2 -> "April to June"
            3 -> "July to September"
            4 -> "October to December"
            else -> ""
        }

        /** The quarter a month (1–12) falls in. */
        fun quarterOf(month: Int): Int = (month.coerceIn(1, 12) - 1) / 3 + 1
    }
}

/** A month of the reads list: `2026-12`, or `undated`, with its totals under the filters. */
data class HistoryMonth(
    val key: String,
    val reads: Int,
    val completed: Int,
    val rereads: Int,
    val pages: Long,
    val seconds: Long,
)

/** One page of the reads list. [months] only comes with the first page. */
data class HistoryPage(
    val items: List<HistoryRead>,
    val offset: Int,
    val total: Int,
    val months: List<HistoryMonth>?,
)

/** A record and its value: pages, days, pages a day, or reads, by [HistoryRecordKind]. */
data class HistoryRecord(
    val readId: Long,
    val bookId: String?,
    val title: String,
    val coverUrl: String?,
    val value: Long,
)

enum class HistoryRecordKind { LONGEST_BOOK, LONGEST_READ, FASTEST, MOST_REREAD }

/** The reading goal of the period's year: [reached] of [target] books. */
data class HistoryGoal(val target: Int, val reached: Int)

/** issue #798 — BookOrbit's reading-history summary for a period. */
data class HistorySummary(
    val period: HistoryPeriod,
    /** Every year with a completed read, newest first, and how many. */
    val years: List<Pair<Int, Int>>,
    val reads: Int,
    val books: Int,
    val rereads: Int,
    val pages: Long,
    val seconds: Long,
    val daysRead: Int,
    val averageRating: Double?,
    val ratedReads: Int,
    /** Skimmed and abandoned reads: never counted in the totals above. */
    val notCounted: Int,
    val outcomes: Map<ReadOutcome, Int>,
    /** Reads finished in each month of the period's year, January first; empty for all time. */
    val monthReads: List<Int>,
    val records: Map<HistoryRecordKind, HistoryRecord>,
    /** Completed reads with a session from each app or device, by BookOrbit's grouping. */
    val sources: List<Pair<String, Int>>,
    val goal: HistoryGoal?,
) {
    /** Every read in the period, however it ended. */
    val allReads: Int get() = outcomes.values.sum()
}

/** A highlight made during a read. */
data class HistoryMark(val text: String, val note: String?, val color: String)

/** issue #798 — the first few highlights and journal entries a read left, and how many in all. */
data class HistoryMarks(
    val highlights: List<HistoryMark>,
    val highlightCount: Int,
    val journal: List<String>,
    val journalCount: Int,
)

/**
 * issue #799 — the CAWPILE card for one kind (fiction or non-fiction): each book once, with its
 * latest scores.
 */
data class CawpileKindSummary(
    val kind: CawpileKind,
    /** The scored books, highest score first. */
    val books: List<HistoryRead>,
    /** The average of the books' scores, to one decimal. */
    val average: Double,
    /** Each letter's average, C to E, to one decimal. */
    val slots: List<Double>,
) {
    /** Indexes of the highest- and lowest-scored letters (the first one on a tie). */
    val highest: Int get() = slots.indices.maxByOrNull { slots[it] } ?: 0
    val lowest: Int get() = slots.indices.minByOrNull { slots[it] } ?: 0
}

/** issue #799 — the CAWPILE card's numbers, worked out from the reads' scores. */
object CawpileStats {
    /**
     * Each book counts once, with the scores of its latest scored read (latest by finish day,
     * then by id). A read of a deleted book counts on its own. Fiction and non-fiction are kept
     * apart; a kind with no scored books is left out.
     */
    fun summarize(reads: List<HistoryRead>): Map<CawpileKind, CawpileKindSummary> {
        val latest = reads.filter { it.cawpile != null }
            .sortedWith(compareByDescending<HistoryRead> { it.endedOn ?: "" }.thenByDescending { it.id })
            .distinctBy { read -> read.bookId?.let { "${read.serverId}::$it" } ?: read.key }
        return latest.groupBy { it.cawpile!!.kind }.mapValues { (kind, books) ->
            val scores = books.map { it.cawpile!! }
            CawpileKindSummary(
                kind = kind,
                books = books.sortedWith(compareByDescending<HistoryRead> { it.cawpile!!.score }.thenByDescending { it.endedOn ?: "" }),
                average = tenth(scores.map { it.score }.average()),
                slots = (0 until Cawpile.SLOTS).map { slot -> tenth(scores.map { it.scores[slot].toDouble() }.average()) },
            )
        }
    }

    private fun tenth(value: Double): Double = (value * 10).roundToLong() / 10.0
}

package net.dexxicon.reader.core.data.series

import kotlin.math.ceil
import kotlin.math.floor
import net.dexxicon.reader.core.datastore.SeriesStreamSettings
import net.dexxicon.reader.core.datastore.StreamAsk
import net.dexxicon.reader.core.datastore.StreamScope
import net.dexxicon.reader.core.model.FormatCopy

/** issue #612 — one server's copy of an issue. */
data class IssueCopy(
    val serverId: String,
    val serverName: String,
    val bookId: String,
    val downloaded: Boolean = false,
)

/** issue #612 — one issue (or volume) of a series, with every server that has it. */
data class SeriesIssue(
    val title: String,
    val index: Double?,
    val coverUrl: String? = null,
    val copies: List<IssueCopy>,
) {
    fun isCopy(serverId: String, bookId: String): Boolean = FormatCopy.wholeId(bookId).let { own -> copies.any { it.serverId == serverId && it.bookId == own } }
}

/** issue #612 — whole issue numbers none of your servers has, from [first] to [last]. */
data class IssueGap(val first: Long, val last: Long) {
    val count: Long get() = last - first + 1
}

/** issue #612 — the issue a run goes on to, and the copy it opens. */
data class NextIssue(
    val issue: SeriesIssue,
    val copy: IssueCopy,
    /** Issues missing between the finished one and this one. */
    val gap: IssueGap? = null,
    /** Only on another server than the finished issue's. */
    val otherServer: Boolean = false,
)

/** issue #612 — the questions a run can stop to ask. */
enum class StreamQuestion {
    /** "This series" is set, and this series hasn't been answered yet. */
    THIS_SERIES,

    /** Asked each time (owner, 2026-12-08). */
    GAP,
    OTHER_SERVER,
    DOWNLOAD,
}

/** issue #612 — what happens after the last page of an issue. */
sealed interface StreamStep {
    /** Nothing to go on to: the usual end of the book. */
    data object EndOfSeries : StreamStep

    /**
     * issue #635 — a run reached the last issue of the series: the run stops here and its full
     * review page shows, in place of the usual end of the book.
     */
    data object RunEnd : StreamStep

    /** Stopped by a setting or an answer: the run ends here. */
    data object Stop : StreamStep
    data class Ask(val question: StreamQuestion) : StreamStep
    data class Open(val next: NextIssue, val download: Boolean) : StreamStep
}

/** issue #612 — answers given for this run (a question answered without "Remember my choice"). */
data class StreamAnswers(
    val thisSeries: Boolean? = null,
    val gapAccepted: Boolean = false,
    val otherServer: Boolean? = null,
    val download: Boolean? = null,
)

/** issue #612 — whether the full review page shows when a run stops. */
enum class RunReview { NONE, SHOW, SHOW_AND_ASK }

/**
 * issue #612 — reading straight on into the next issue of a comic or manga series (owner
 * decisions, 2026-12-08): which issue comes next on your servers, the questions asked on the
 * way, and when the full review page shows.
 */
object SeriesStreamRules {

    /** Series are matched by name across servers, case and spacing aside. */
    fun seriesKey(name: String): String = name.trim().lowercase().replace(WHITESPACE, " ")

    /** Whether a comic's last page leads on at all (rather than straight to the end of the book). */
    fun handlesEnd(settings: SeriesStreamSettings): Boolean = settings.scope != StreamScope.OFF

    /** Whether this series streams: null when "This series" is set and it hasn't been asked. */
    fun streams(settings: SeriesStreamSettings, seriesKey: String, answer: Boolean? = null): Boolean? = when (settings.scope) {
        StreamScope.OFF -> false
        StreamScope.ALL_SERIES -> true
        StreamScope.THIS_SERIES -> answer ?: settings.seriesChoices[seriesKey]
    }

    /**
     * The issue after the finished one ([serverId]/[bookId], numbered [index]) among [issues],
     * which are in series order. Found by number when both have one, else by place in the list.
     */
    fun nextIssue(issues: List<SeriesIssue>, serverId: String, bookId: String, index: Double?): SeriesIssue? {
        val at = issues.indexOfFirst { it.isCopy(serverId, bookId) }
        val own = index ?: issues.getOrNull(at)?.index
        if (own != null) {
            val later = issues.filter { !it.isCopy(serverId, bookId) && it.index != null && it.index > own }
            if (later.isNotEmpty()) return later.minBy { it.index!! }
            // Numbered issues end here; an unnumbered one listed after it may still follow.
            if (at < 0) return null
            return issues.drop(at + 1).firstOrNull { it.index == null }
        }
        if (at < 0) return null
        return issues.getOrNull(at + 1)
    }

    /** Whole numbers strictly between [from] and [to]: 12 → 15 misses 13 and 14; 12 → 12.5 misses none. */
    fun gap(from: Double?, to: Double?): IssueGap? {
        if (from == null || to == null || to <= from) return null
        val first = floor(from).toLong() + 1
        val last = ceil(to).toLong() - 1
        return if (last >= first) IssueGap(first, last) else null
    }

    /**
     * The copy of [issue] to open: on the finished issue's server when it's there, else a
     * downloaded one, else the first.
     */
    fun chooseCopy(issue: SeriesIssue, serverId: String): IssueCopy? =
        issue.copies.firstOrNull { it.serverId == serverId }
            ?: issue.copies.firstOrNull { it.downloaded }
            ?: issue.copies.firstOrNull()

    /** [issue] as the run's next issue after the finished one (on [serverId], numbered [index]). */
    fun next(issue: SeriesIssue, serverId: String, index: Double?): NextIssue? {
        val copy = chooseCopy(issue, serverId) ?: return null
        return NextIssue(issue, copy, gap(index, issue.index), otherServer = copy.serverId != serverId)
    }

    /**
     * What to do after the last page: the questions in order (this series, a missing issue,
     * another server, downloading), then open the next issue. [runIssues] is how many issues
     * the run read before this one: with none after it, a run that read any ends on its review
     * page (issue #635), unless that page is turned off.
     */
    fun step(
        next: NextIssue?,
        settings: SeriesStreamSettings,
        seriesKey: String,
        answers: StreamAnswers,
        runIssues: Int = 0,
    ): StreamStep {
        if (next == null) return if (endsRun(settings, runIssues)) StreamStep.RunEnd else StreamStep.EndOfSeries
        when (streams(settings, seriesKey, answers.thisSeries)) {
            null -> return StreamStep.Ask(StreamQuestion.THIS_SERIES)
            false -> return StreamStep.EndOfSeries
            true -> {}
        }
        if (next.gap != null && !answers.gapAccepted) return StreamStep.Ask(StreamQuestion.GAP)
        if (next.otherServer) {
            when (answers.otherServer ?: settings.otherServers.answer()) {
                null -> return StreamStep.Ask(StreamQuestion.OTHER_SERVER)
                false -> return StreamStep.Stop
                true -> {}
            }
        }
        val download = if (next.copy.downloaded) {
            false
        } else {
            answers.download ?: settings.download.answer() ?: return StreamStep.Ask(StreamQuestion.DOWNLOAD)
        }
        return StreamStep.Open(next, download)
    }

    /** Whether to download the issue after the one opening, while it's read. */
    fun downloadsAhead(settings: SeriesStreamSettings, answers: StreamAnswers): Boolean =
        answers.download ?: settings.download.answer() ?: false

    /**
     * issue #635 — whether the last issue of a series ends a run on its review page: the run
     * read [runIssues] issues before it, and the review page isn't turned off. Finishing the
     * last issue on its own, or with the page turned off, leaves the usual end of the book.
     */
    fun endsRun(settings: SeriesStreamSettings, runIssues: Int): Boolean =
        runIssues > 0 && reviewAtStop(settings.reviewPage, runIssues + 1) != RunReview.NONE

    /** The full review page when a run of [issuesRead] issues stops. */
    fun reviewAtStop(setting: StreamAsk, issuesRead: Int): RunReview = when {
        issuesRead <= 0 -> RunReview.NONE
        setting == StreamAsk.ALWAYS -> RunReview.SHOW
        setting == StreamAsk.NEVER -> RunReview.NONE
        else -> RunReview.SHOW_AND_ASK
    }

    private fun StreamAsk.answer(): Boolean? = when (this) {
        StreamAsk.ASK -> null
        StreamAsk.ALWAYS -> true
        StreamAsk.NEVER -> false
    }

    private val WHITESPACE = Regex("\\s+")
}

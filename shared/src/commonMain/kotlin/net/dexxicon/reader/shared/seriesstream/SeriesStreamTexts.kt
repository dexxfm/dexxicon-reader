package net.dexxicon.reader.shared.seriesstream

import kotlin.math.floor
import net.dexxicon.reader.core.data.series.IssueGap
import net.dexxicon.reader.core.data.series.RunIssue

// issue #612 — the words of the pages between issues, kept apart so they can be tested. The
// wording is the revised mockups' (owner, 2026-12-09).

/** "Saga #12", or the book's own title when it has no series number. */
fun issueTitle(series: String?, index: Double?, title: String): String =
    if (!series.isNullOrBlank() && index != null) "$series #${number(index)}" else title

/** "#12", or the title when there's no number. */
fun issueShort(index: Double?, title: String): String = index?.let { "#${number(it)}" } ?: title

/** The kicker over the page between issues: "Saga #12 finished". */
fun finishedLine(title: String): String = "$title finished"

/** Under Next issue: "24 pages · Downloaded", "24 pages · Not downloaded", "24 pages · On Harbour Comics". */
fun nextIssueLine(pages: Int?, downloaded: Boolean, otherServerName: String?): String {
    val where = when {
        otherServerName != null -> "On $otherServerName"
        downloaded -> "Downloaded"
        else -> "Not downloaded"
    }
    return listOfNotNull(pages?.takeIf { it > 0 }?.let { if (it == 1) "1 page" else "$it pages" }, where).joinToString(" · ")
}

/** "Turn the page to open Saga #13". */
fun turnPageHint(nextTitle: String): String = "Turn the page to open $nextTitle"

/**
 * A reading site's line on the page between issues: its update, sent once the next issue opens,
 * or at the last issue of the series once you finish (issue #635).
 */
fun siteBetweenLine(update: String, atSeriesEnd: Boolean = false): String {
    val sent = if (atSeriesEnd) "Sent when you finish." else "Sent when the next issue opens."
    return if (update.isBlank()) sent else "${update.trimEnd('.')}. $sent"
}

/** issue #635 — over the card in place of the next issue, at the last issue of the series. */
const val SERIES_END_KICKER = "END OF THE SERIES"

/** Under it: "Saga #14 is the last issue on your servers." */
fun seriesEndLine(title: String): String = "$title is the last issue on your servers."

/** The hint under it: turning the page shows the run's review page. */
const val FINISH_HINT = "Turn the page to finish"

/** Continue directly: the message over the next issue. */
fun directNotice(title: String, serverName: String): String = "$title was marked as Finished on $serverName."

/** The missing-issue question's title: "Saga #13 and #14 are not available". */
fun gapTitle(series: String, gap: IssueGap): String = when (gap.count) {
    1L -> "$series #${gap.first} is not available"
    2L -> "$series #${gap.first} and #${gap.last} are not available"
    else -> "$series #${gap.first} to #${gap.last} are not available"
}

fun gapBody(gap: IssueGap, nextTitle: String): String =
    (if (gap.count == 1L) "None of your servers has this issue." else "None of your servers has these issues.") +
        " The next issue available is $nextTitle."

/** "Continue with #15". */
fun gapContinue(nextShort: String): String = "Continue with $nextShort"

const val DOWNLOAD_TITLE = "Download the next issue?"

fun downloadBody(nextTitle: String): String =
    "$nextTitle is not downloaded. The app can download the next issue in a series while you read, " +
        "so that it opens without an internet connection."

const val OTHER_SERVER_TITLE = "Continue on another server?"

fun otherServerBody(nextTitle: String, serverName: String, otherServerName: String): String =
    "$nextTitle is not on $serverName, but it is available on $otherServerName. " +
        "Its reading progress will be saved on $otherServerName."

const val THIS_SERIES_TITLE = "Continue to the next issue?"

fun thisSeriesBody(series: String): String =
    "When you reach the last page of an issue of $series, the next issue opens. Your answer is kept for $series."

const val REMEMBER_CHOICE = "Remember my choice"
const val REMEMBER_WHERE = "You can change this in Settings › Book Defaults › Books."

/** The full review page's heading: "You read 3 issues". */
fun runHeading(count: Int): String = if (count == 1) "You read 1 issue" else "You read $count issues"

/**
 * Under it: "Saga #12 to #14 are marked as Finished on Tidebank." — the issues marked Finished here
 * (one, two, or a range), on their server or "your servers" when the run crossed servers.
 */
fun runReadLine(series: String?, issues: List<RunIssue>): String? {
    val read = issues.filter { it.markedRead }
    if (read.isEmpty()) return null
    val servers = read.map { it.serverName }.distinct()
    val where = servers.singleOrNull() ?: "your servers"
    val first = read.first()
    val last = read.last()
    val firstTitle = issueTitle(series, first.index, first.title)
    return when (read.size) {
        1 -> "$firstTitle is marked as Finished on $where."
        2 -> "$firstTitle and ${laterTitle(series, last)} are marked as Finished on $where."
        else -> "$firstTitle to ${laterTitle(series, last)} are marked as Finished on $where."
    }
}

/** A run row's line: "Finished · Last issue read", "Finished · Rated", "Finished", or "Not marked as Finished". */
fun runRowLine(issue: RunIssue, last: Boolean): String {
    val state = if (issue.markedRead) "Finished" else "Not marked as Finished"
    return when {
        last -> "$state · Last issue read"
        (issue.stars ?: 0) > 0 -> "$state · Rated"
        else -> state
    }
}

/** A reading site after the run: "Saga #12, #13 and #14 are recorded as read." */
fun runSiteLine(series: String?, issues: List<RunIssue>): String {
    val read = issues.filter { it.markedRead }
    if (read.isEmpty()) return ""
    val names = read.mapIndexed { i, issue -> if (i == 0) issueTitle(series, issue.index, issue.title) else laterTitle(series, issue) }
    val list = if (names.size == 1) names[0] else names.dropLast(1).joinToString(", ") + " and " + names.last()
    return if (names.size == 1) "$list is recorded as read." else "$list are recorded as read."
}

/** "Review Saga #14", or "Review Saga" where the server reviews whole series (Kavita). */
fun runReviewLabel(title: String): String = "Review $title"

const val RUN_ASK_TITLE = "Show this page when you stop reading a series?"
const val RUN_ASK_BODY = "Your answer is saved. You can change it in Settings › Book Defaults › Books."

/** Later issues in a list say only their number: "#13". */
private fun laterTitle(series: String?, issue: RunIssue): String {
    val index = issue.index
    return if (!series.isNullOrBlank() && index != null) "#${number(index)}" else issue.title
}

private fun number(value: Double): String =
    if (value == floor(value)) value.toLong().toString() else value.toString()

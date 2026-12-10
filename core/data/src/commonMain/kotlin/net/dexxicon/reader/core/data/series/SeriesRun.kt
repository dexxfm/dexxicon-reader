package net.dexxicon.reader.core.data.series

/** issue #612 — a book on a server. */
data class IssueRef(val serverId: String, val bookId: String)

/** issue #612 — an issue read in a run, for the full review page when the run stops. */
data class RunIssue(
    val ref: IssueRef,
    val title: String,
    /** Its number in the series, when it has one. */
    val index: Double? = null,
    val serverName: String,
    val coverUrl: String? = null,
    /** The stars given on the page between issues; null when none. */
    val stars: Int? = null,
    /** Marked as Read here (and not undone). */
    val markedRead: Boolean = true,
    /** The reading sites told it was read (their names). */
    val sites: List<String> = emptyList(),
)

/** issue #612 — issues read one after another in a series, without stopping. */
data class SeriesRun(
    val seriesKey: String,
    val seriesName: String,
    val issues: List<RunIssue> = emptyList(),
    /** The issue the run opened last, being read now. */
    val reading: IssueRef? = null,
    val answers: StreamAnswers = StreamAnswers(),
)

/**
 * issue #612 — the run of issues being read, one at a time for the whole app. A run grows by
 * one issue at each page between issues; it stops when you leave that page, stop at a question,
 * or close the reader of an issue it opened before its last page.
 */
class SeriesRunTracker {
    var run: SeriesRun? = null
        private set

    /** The reader of this book closes because its last page was passed, not to stop. */
    private var finishing: IssueRef? = null

    /**
     * [ref]'s last page was passed. Finishing a book the run didn't open starts afresh; the
     * run's own goes on in the same run.
     */
    fun finished(ref: IssueRef) {
        finishing = ref
        if (run?.reading != ref) run = null
    }

    /** The run going on from [ref] in [seriesKey], made if there's none. */
    fun runFor(ref: IssueRef, seriesKey: String, seriesName: String): SeriesRun {
        val current = run?.takeIf { it.seriesKey == seriesKey && (it.reading == null || it.reading == ref) }
        return current ?: SeriesRun(seriesKey, seriesName).also { run = it }
    }

    fun answer(change: (StreamAnswers) -> StreamAnswers) {
        run = run?.let { it.copy(answers = change(it.answers)) }
    }

    /** [issue] was read and the run goes on (or stops) after it. */
    fun passed(issue: RunIssue) {
        val current = run ?: return
        run = current.copy(issues = current.issues.filterNot { it.ref == issue.ref } + issue, reading = null)
    }

    /** The run opened [ref], the next issue. */
    fun opened(ref: IssueRef) {
        run = run?.copy(reading = ref)
        finishing = null
    }

    /** Undo on an issue already passed: it no longer counts as Read. */
    fun undone(ref: IssueRef) {
        val current = run ?: return
        run = current.copy(issues = current.issues.map { if (it.ref == ref) it.copy(markedRead = false) else it })
    }

    /**
     * [ref]'s reader closed. The run stops when it's the issue the run opened and its last page
     * wasn't reached: the stopped run is returned, if it read anything.
     */
    fun readerClosed(ref: IssueRef): SeriesRun? {
        if (finishing == ref) {
            finishing = null
            return null
        }
        val current = run ?: return null
        if (current.reading != ref) return null
        run = null
        return current.takeIf { it.issues.isNotEmpty() }
    }

    /** The run stops here: returned, if it read anything. */
    fun stop(): SeriesRun? {
        val current = run
        run = null
        finishing = null
        return current?.takeIf { it.issues.isNotEmpty() }
    }

    /** Ended without the review page (the series ran out: the usual end of the book follows). */
    fun end() {
        run = null
    }
}

package net.dexxicon.reader.shared.seriesstream

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import net.dexxicon.reader.core.common.currentTimeMillis
import net.dexxicon.reader.core.data.reviewToSave
import net.dexxicon.reader.core.data.series.IssueRef
import net.dexxicon.reader.core.data.series.NextIssue
import net.dexxicon.reader.core.data.series.PendingFirstPage
import net.dexxicon.reader.core.data.series.RunIssue
import net.dexxicon.reader.core.data.series.SeriesStreamRules
import net.dexxicon.reader.core.data.series.StreamQuestion
import net.dexxicon.reader.core.data.series.StreamStep
import net.dexxicon.reader.core.datastore.BetweenIssues
import net.dexxicon.reader.core.datastore.StreamAsk
import net.dexxicon.reader.core.model.BookDetail
import net.dexxicon.reader.core.model.ReadingStatus
import net.dexxicon.reader.core.model.ServerType
import net.dexxicon.reader.shared.detailForOpening
import net.dexxicon.reader.shared.endofbook.SiteEndCard

/** issue #612 — what the page between issues hands back to the app. */
sealed interface BetweenExit {
    /** No next issue (or not in this series): the usual end of the book. */
    data object EndOfBook : BetweenExit

    /** The run stopped here. */
    data object Stopped : BetweenExit

    /** Open the next issue. */
    data class Open(val serverId: String, val bookId: String, val detail: BookDetail) : BetweenExit
}

/** issue #644 — what leaving the page between issues (Close, or system Back) does. */
internal enum class Leave {
    /** Nothing shown or marked yet: as if the stream weren't there. */
    QUIETLY,

    /** The run stops after this issue, and its review page follows when the settings have one. */
    STOP_RUN,
}

internal fun leaveStep(loading: Boolean, markedRead: Boolean): Leave =
    if (loading && !markedRead) Leave.QUIETLY else Leave.STOP_RUN

/**
 * issue #802 — the CAWPILE stars Hardcover still has to hear once the issue is passed: those
 * saved from the page between issues, unless other stars were picked after them (those are sent
 * as any picked stars are).
 */
internal fun cawpileStarsToPass(rated: Int?, cawpileStars: Int?): Int? = cawpileStars?.takeIf { it == rated }

/**
 * issue #645 — where Undo puts a finished issue back: the place it had before the finish. A place
 * saved as the very end (iOS saves its last page as 100%, and the finish itself saves 100% too)
 * goes back to the start of the last page instead, as a page reader counts it ((n-1)/n): where
 * Android already has it. Null when there's nothing to put back.
 */
internal fun placeBeforeFinish(saved: Double?, pageCount: Int?): Double? {
    if (saved == null || saved < 1.0) return saved
    val pages = pageCount?.takeIf { it > 0 } ?: return null
    return (pages - 1).toDouble() / pages
}

/**
 * issue #612 — the short page between two issues (board 1): Marked as Read with Undo, stars,
 * the reading sites' update, and the next issue, which a page turn opens. With "Continue
 * directly" it opens at once instead, unless a question has to be asked first.
 */
class SeriesBetweenState(
    private val stream: SeriesStream,
    val ref: IssueRef,
    private val scope: CoroutineScope,
) {
    private val container = stream.container

    /** Still finding the next issue: a spinner. */
    var loading by mutableStateOf(true)
        private set
    var detail by mutableStateOf<BookDetail?>(null)
        private set
    var serverName by mutableStateOf("your server")
        private set
    var title by mutableStateOf("")
        private set

    var markedRead by mutableStateOf(false)
        private set
    var undone by mutableStateOf(false)
        private set
    private var statusBefore: ReadingStatus? = null
    private var percentBefore: Double? = null

    /** The server keeps stars for a book (BookOrbit, Grimmory). */
    var ratingOn by mutableStateOf(false)
        private set
    var stars by mutableIntStateOf(0)
    private var starsBefore = 0

    /**
     * issue #802 — "Rate with CAWPILE" under the stars: a BookOrbit issue whose server has CAWPILE,
     * with the reader's own setting on.
     */
    var cawpileOn by mutableStateOf(false)
        private set

    /** issue #802 — the stars the server set from CAWPILE scores saved from this page. */
    private var cawpileStars: Int? = null

    /** The server keeps your own review of a book (BookOrbit). */
    var reviewOn by mutableStateOf(false)
        private set
    var writing by mutableStateOf(false)
    var text by mutableStateOf("")

    val siteCards = mutableStateListOf<SiteEndCard>()

    var next by mutableStateOf<NextIssue?>(null)
        private set
    var nextDetail by mutableStateOf<BookDetail?>(null)
        private set
    var nextTitle by mutableStateOf("")
        private set

    /** issue #635 — this is the last issue of the series, and the run ends here on its review page. */
    var seriesEnd by mutableStateOf(false)
        private set

    var question by mutableStateOf<StreamQuestion?>(null)
        private set

    /** issue #643 — the finished issue's reader is still closing: [question] shows once it has gone. */
    val readerClosing get() = stream.readerClosing.closing
    var remember by mutableStateOf(false)

    /** Set once the page is done: the app acts on it. */
    var exit by mutableStateOf<BetweenExit?>(null)
        private set

    /** Manga reads right to left: the page turns the other way. */
    var rightToLeft by mutableStateOf(false)
        private set

    private var seriesKey = ""
    var seriesName by mutableStateOf("")
        private set
    private var thisSeries: Boolean? = null
    private var gapAccepted = false
    private var passed = false
    private var openStep: StreamStep.Open? = null

    init {
        scope.launch { load() }
    }

    private suspend fun load() {
        val opened = currentTimeMillis()
        val server = container.serverRepository.get(ref.serverId)
        val book = container.detailForOpening(ref.serverId, ref.bookId).detail
        val name = book?.summary?.series
        if (server == null || book == null || name.isNullOrBlank()) {
            finish(BetweenExit.EndOfBook)
            return
        }
        detail = book
        serverName = server.displayName
        seriesName = name
        seriesKey = SeriesStreamRules.seriesKey(name)
        title = issueTitle(name, book.summary.seriesIndex, book.summary.title)
        ratingOn = server.type.hasRatings
        reviewOn = server.type.hasReviews
        stars = book.rating ?: 0
        starsBefore = stars
        if (ratingOn && server.type == ServerType.BOOKORBIT) watchCawpile()
        rightToLeft = book.categories.any { it.contains("manga", ignoreCase = true) } ||
            container.readerPreferences.preferences.first().comicRightToLeft
        stream.tracker.runFor(ref, seriesKey, name)

        val found = runCatching { stream.issues.nextAfter(book.summary) }.getOrNull()
        val foundDetail = found?.let { container.detailForOpening(it.copy.serverId, it.copy.bookId).detail }
        if (found != null && foundDetail != null) {
            next = found
            nextDetail = foundDetail
            nextTitle = issueTitle(name, found.issue.index ?: foundDetail.summary.seriesIndex, foundDetail.summary.title)
        }
        advance(direct = stream.settings.value.between == BetweenIssues.DIRECT, sinceOpened = opened)
    }

    /**
     * issue #802 — CAWPILE's access, and the stars its editor just set: they replace the picked
     * ones, and the server has them already (so passing the issue doesn't send them again).
     */
    private fun watchCawpile() {
        scope.launch { cawpileOn = container.cawpile.load(ref.serverId).on }
        scope.launch {
            container.cawpile.edit(ref.serverId, ref.bookId).drop(1).collect { edit ->
                val saved = edit?.stars ?: return@collect
                cawpileStars = saved
                stars = saved
                starsBefore = saved
                detail = detail?.copy(rating = saved, cawpile = edit.cawpile)
            }
        }
    }

    /** On to the next question, or to the next issue. */
    private suspend fun advance(direct: Boolean, sinceOpened: Long? = null) {
        val answers = (stream.tracker.run?.answers ?: net.dexxicon.reader.core.data.series.StreamAnswers())
            .copy(thisSeries = thisSeries, gapAccepted = gapAccepted)
        val runIssues = stream.tracker.run?.issues?.count { it.ref != ref } ?: 0
        when (val step = SeriesStreamRules.step(next, stream.settings.value, seriesKey, answers, runIssues)) {
            StreamStep.RunEnd -> {
                // issue #635 — the last issue of the series: marked Read here, then the run's
                // review page (straight away with Continue directly, else once the page turns).
                markRead()
                seriesEnd = true
                if (direct) stopHere() else loading = false
            }
            StreamStep.EndOfSeries -> {
                if (markedRead) {
                    // Turned off for this series after all: what was read here still counts.
                    stopHere()
                } else {
                    stream.tracker.end()
                    finish(BetweenExit.EndOfBook)
                }
            }
            StreamStep.Stop -> stopHere()
            is StreamStep.Ask -> {
                if (step.question != StreamQuestion.THIS_SERIES) markRead()
                remember = false
                question = step.question
                loading = false
            }
            is StreamStep.Open -> {
                markRead()
                openStep = step
                if (direct) {
                    // iOS presents the next reader as the last one goes: give it a moment to.
                    sinceOpened?.let { delay((MIN_DIRECT_MILLIS - (currentTimeMillis() - it)).coerceAtLeast(0)) }
                    openNext(directly = true)
                } else {
                    loading = false
                }
            }
        }
    }

    /** Reaching the last page marks it Read, where the server keeps a status; Undo puts it back. */
    private suspend fun markRead() {
        if (markedRead) return
        val book = detail ?: return
        // issue #656 — the reader marked it Read on its last page: shown here as marked, with Undo.
        container.bookActions.takeLastPageFinish(ref.serverId, ref.bookId)?.let { before ->
            statusBefore = before.status
            percentBefore = before.place
            markedRead = true
            watchSites(book)
            return
        }
        val server = container.serverRepository.get(ref.serverId) ?: return
        if (book.readingStatus == ReadingStatus.READ || ReadingStatus.READ !in server.type.readingStatuses) return
        statusBefore = book.readingStatus
        percentBefore = placeBeforeFinish(container.progressRepository.get(ref.serverId, ref.bookId)?.percent, book.pageCount)
        // The reading sites hear once the next issue opens or the run stops (their switches decide).
        container.bookActions.markFinished(ref.serverId, ref.bookId, true, toSites = false)
        markedRead = true
        watchSites(book)
    }

    private fun watchSites(book: BookDetail) {
        container.bookActions.readingSites.forEach { listener ->
            scope.launch {
                val preview = runCatching { listener.endPreview(ref.serverId, book) }.getOrNull() ?: return@launch
                siteCards += SiteEndCard(listener, preview)
                siteCards.sortBy { it.preview.site.ordinal }
            }
        }
    }

    fun undo() {
        if (!markedRead || undone) return
        container.bookActions.undoFinished(ref.serverId, ref.bookId, statusBefore, percentBefore)
        undone = true
    }

    /** The answer to [question]: [yes] is the dialog's main button. */
    fun answer(yes: Boolean) {
        val asked = question ?: return
        question = null
        val keep = remember
        scope.launch {
            val store = container.seriesStreamStore
            when (asked) {
                StreamQuestion.THIS_SERIES -> {
                    thisSeries = yes
                    store.setSeriesChoice(seriesKey, yes)
                }
                StreamQuestion.GAP -> if (yes) gapAccepted = true else return@launch stopHere()
                StreamQuestion.OTHER_SERVER -> {
                    if (keep) store.setOtherServers(if (yes) StreamAsk.ALWAYS else StreamAsk.NEVER)
                    stream.tracker.answer { it.copy(otherServer = yes) }
                    if (!yes) return@launch stopHere()
                }
                StreamQuestion.DOWNLOAD -> {
                    if (keep) store.setDownload(if (yes) StreamAsk.ALWAYS else StreamAsk.NEVER)
                    stream.tracker.answer { it.copy(download = yes) }
                }
            }
            advance(direct = stream.settings.value.between == BetweenIssues.DIRECT)
        }
    }

    /** Turn the page (or tap Next issue): on to the next issue. */
    fun turnPage() {
        if (loading || question != null || exit != null) return
        if (seriesEnd) return stopHere()
        openNext(directly = false)
    }

    private fun openNext(directly: Boolean) {
        val step = openStep ?: return
        val book = nextDetail ?: return
        val issue = pass()
        if (step.download) scope.launch { runCatching { container.downloadRepository.enqueue(book) } }
        // issue #636 — continuing, the next issue opens at page 1 even if it was opened before.
        PendingFirstPage.set(step.next.copy.serverId, step.next.copy.bookId)
        stream.opened(step.next, book)
        if (directly && markedRead && !undone) {
            stream.hold(
                StreamNotice(IssueRef(step.next.copy.serverId, step.next.copy.bookId), directNotice(title, serverName)),
                sendSites = { sendSites(null) },
                undo = {
                    undo()
                    stream.tracker.undone(issue.ref)
                },
            )
        } else {
            sendSites(stars.takeIf { it in 1..5 })
        }
        finish(BetweenExit.Open(step.next.copy.serverId, step.next.copy.bookId, book))
    }

    /** The page is left without going on (Close, or system Back): the run stops after this issue. */
    fun leave() {
        if (exit != null) return
        when (leaveStep(loading, markedRead)) {
            Leave.QUIETLY -> {
                stream.tracker.end()
                finish(BetweenExit.Stopped)
            }
            Leave.STOP_RUN -> stopHere()
        }
    }

    private fun stopHere() {
        pass()
        sendSites(stars.takeIf { it in 1..5 })
        stream.stop()
        finish(BetweenExit.Stopped)
    }

    /** This issue is done with: the stars and the review are saved, and the run counts it. */
    private fun pass(): RunIssue {
        val book = detail
        val rated = stars.takeIf { ratingOn && it in 1..5 }
        val issue = RunIssue(
            ref = ref,
            title = book?.summary?.title ?: title,
            index = book?.summary?.seriesIndex,
            serverName = serverName,
            coverUrl = book?.summary?.coverUrl,
            stars = rated ?: book?.rating,
            // Read before this run counts as Read too.
            markedRead = (markedRead || book?.readingStatus == ReadingStatus.READ) && !undone,
            sites = siteCards.filter { it.preview.found && it.on }.map { it.preview.site.label },
        )
        if (passed) return issue
        passed = true
        val review = if (reviewOn) reviewToSave(text) else null
        if (review != null) {
            stream.scope.launch { container.bookActions.saveReview(ref.serverId, ref.bookId, review, rated?.takeIf { it != starsBefore }) }
        } else if (rated != null && rated != starsBefore) {
            container.bookActions.setRating(listOf(ref.serverId to ref.bookId), rated, toSites = false)
        }
        // issue #802 — stars set by CAWPILE are on the server already: Hardcover hears them here,
        // as it would a tap (the reading sites hear them with Read, by their switches).
        cawpileStarsToPass(rated, cawpileStars)?.let { container.hardcoverSync.onRating(listOf(ref.serverId to ref.bookId), it) }
        stream.tracker.passed(issue)
        return issue
    }

    private var sitesSent = false

    /** Read (and the stars) to the reading sites still switched on, once; not after Undo. */
    private fun sendSites(rating: Int?) {
        if (sitesSent || !markedRead || undone) return
        sitesSent = true
        val book = detail ?: return
        val off = siteCards.filterNot { it.on }.map { it.listener }.toSet()
        container.bookActions.readingSites.filterNot { it in off }.forEach { it.onEnd(ref.serverId, book, rating) }
    }

    private fun finish(how: BetweenExit) {
        loading = false
        exit = how
    }

    private companion object {
        /** Continue directly: the next reader opens no sooner than this after the last one closed. */
        const val MIN_DIRECT_MILLIS = 700L
    }
}

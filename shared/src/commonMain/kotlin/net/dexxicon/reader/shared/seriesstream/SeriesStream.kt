package net.dexxicon.reader.shared.seriesstream

import net.dexxicon.reader.core.data.endsBetweenIssues
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import net.dexxicon.reader.core.data.series.IssueRef
import net.dexxicon.reader.core.data.series.NextIssue
import net.dexxicon.reader.core.data.series.RunReview
import net.dexxicon.reader.core.data.series.SeriesIssues
import net.dexxicon.reader.core.data.series.SeriesRun
import net.dexxicon.reader.core.data.series.SeriesRunTracker
import net.dexxicon.reader.core.data.series.SeriesStreamRules
import net.dexxicon.reader.core.datastore.SeriesStreamSettings
import net.dexxicon.reader.core.model.BookDetail
import net.dexxicon.reader.shared.di.AppContainer

/** issue #612 — Continue directly: the message over the next issue, with Undo. */
data class StreamNotice(val over: IssueRef, val text: String)

/**
 * issue #612 — reading straight on from one issue of a comic or manga series into the next.
 * The readers call [comicFinished] past the last page and [readerClosed] when they close; the
 * app shows the page between issues ([betweenRequest]) and, when a run stops, the full review
 * page ([runReviewRequest]). One run at a time, for the whole app.
 */
class SeriesStream(internal val container: AppContainer) {
    internal val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    internal val tracker = SeriesRunTracker()
    internal val issues = SeriesIssues(container.catalogRepository, container.downloadRepository)

    val settings: StateFlow<SeriesStreamSettings> =
        container.seriesStreamStore.settings.stateIn(scope, SharingStarted.Eagerly, SeriesStreamSettings())

    private val _betweenRequest = MutableStateFlow<IssueRef?>(null)

    /** A finished issue whose page between issues the app should show, until it has. */
    val betweenRequest: StateFlow<IssueRef?> = _betweenRequest.asStateFlow()

    private val _runReviewRequest = MutableStateFlow<Long?>(null)

    /** A stopped run whose full review page the app should show (its token), until it has. */
    val runReviewRequest: StateFlow<Long?> = _runReviewRequest.asStateFlow()

    private val _notice = MutableStateFlow<StreamNotice?>(null)
    val notice: StateFlow<StreamNotice?> = _notice.asStateFlow()

    /** Continue directly: the reading sites hear about the issue once its Undo has gone. */
    private var pendingSites: (() -> Unit)? = null
    private var pendingUndo: (() -> Unit)? = null

    /** A comic's reader went past the last page, and closes next. */
    fun comicFinished(serverId: String, bookId: String) {
        // issue #656 — the page that follows takes the reader's last-page mark (and tells the sites).
        container.bookActions.lastPageHandedOver(serverId, bookId)
        flushSites()
        // issue #792 — a magazine issue goes to its own What's next, never the page between issues.
        val between = endsBetweenIssues(SeriesStreamRules.handlesEnd(settings.value), container.bookActions.isMagazineIssue(serverId, bookId))
        if (!between) {
            container.bookFinished(serverId, bookId)
            return
        }
        val ref = IssueRef(serverId, bookId)
        tracker.finished(ref)
        readerClosing.finished()
        _betweenRequest.value = ref
    }

    /** issue #643 — the finished comic's reader is still closing: the page between issues asks nothing yet. */
    internal val readerClosing = ReaderClosing(scope)

    /** issue #643 — a reader has closed (and the app shows again): questions may show. */
    fun readerGone() {
        readerClosing.gone()
    }

    fun betweenShown() {
        _betweenRequest.value = null
    }

    /** A comic's reader closed: the run stops when it was reading an issue the run opened. */
    fun readerClosed(serverId: String, bookId: String) {
        // issue #656 — closed on the last page with no page to follow: the reading sites hear it here.
        container.bookActions.comicReaderClosed(serverId, bookId)
        val stopped = tracker.readerClosed(IssueRef(serverId, bookId)) ?: return
        flushSites()
        _notice.value = null
        review(stopped)
    }

    /** The run stops at the page between issues: its review page follows once that page has gone ([releaseReview]). */
    internal fun stop() {
        flushSites()
        heldReview = tracker.stop()
    }

    private var heldReview: SeriesRun? = null

    /** The page between issues has gone: the stopped run's review page, if any, may show. */
    fun releaseReview() {
        heldReview?.let(::review)
        heldReview = null
    }

    /** The full review page, when the setting has it. */
    private fun review(run: SeriesRun) {
        if (SeriesStreamRules.reviewAtStop(settings.value.reviewPage, run.issues.size) == RunReview.NONE) return
        val token = nextToken++
        runs[token] = run
        _runReviewRequest.value = token
    }

    fun runReviewShown() {
        _runReviewRequest.value = null
    }

    /** The next issue opens; with download ahead on, the one after it downloads while it's read. */
    internal fun opened(next: NextIssue, detail: BookDetail) {
        tracker.opened(IssueRef(next.copy.serverId, next.copy.bookId))
        val answers = tracker.run?.answers ?: return
        if (!SeriesStreamRules.downloadsAhead(settings.value, answers)) return
        scope.launch {
            val after = runCatching { issues.nextAfter(detail.summary) }.getOrNull() ?: return@launch
            if (after.copy.downloaded || after.otherServer) return@launch
            val afterDetail = container.catalogRepository.detail(after.copy.serverId, after.copy.bookId)
            (afterDetail as? net.dexxicon.reader.core.common.Outcome.Success)?.value?.let { container.downloadRepository.enqueue(it) }
        }
    }

    /** Continue directly: [notice] over the next issue; [sendSites] once Undo has gone. */
    internal fun hold(notice: StreamNotice, sendSites: () -> Unit, undo: () -> Unit) {
        flushSites()
        pendingSites = sendSites
        pendingUndo = undo
        _notice.value = notice
    }

    /** The message went away without Undo. */
    fun noticeDone() {
        _notice.value = null
        flushSites()
    }

    fun undoNotice() {
        _notice.value = null
        pendingSites = null
        pendingUndo?.invoke()
        pendingUndo = null
    }

    private fun flushSites() {
        pendingUndo = null
        pendingSites?.invoke()
        pendingSites = null
    }

    // The open pages, kept here rather than in the UI so a recreated activity finds them as they were.
    private var nextToken = 1L
    private val runs = mutableMapOf<Long, SeriesRun>()
    private var between: Triple<Long, SeriesBetweenState, Job>? = null
    private var reviewPage: Triple<Long, SeriesRunReviewState, Job>? = null

    fun between(token: Long, serverId: String, bookId: String): SeriesBetweenState {
        between?.takeIf { it.first == token }?.let { return it.second }
        between?.third?.cancel()
        val job = SupervisorJob()
        val state = SeriesBetweenState(this, IssueRef(serverId, bookId), CoroutineScope(Dispatchers.Main + job))
        between = Triple(token, state, job)
        return state
    }

    fun closeBetween(token: Long) {
        between?.takeIf { it.first == token }?.let {
            it.third.cancel()
            between = null
        }
    }

    /** The full review page for the run stopped as [token]; null once it's gone. */
    fun runReview(token: Long): SeriesRunReviewState? {
        reviewPage?.takeIf { it.first == token }?.let { return it.second }
        val run = runs[token] ?: return null
        reviewPage?.third?.cancel()
        val job = SupervisorJob()
        val state = SeriesRunReviewState(this, run, CoroutineScope(Dispatchers.Main + job))
        reviewPage = Triple(token, state, job)
        return state
    }

    fun closeRunReview(token: Long) {
        runs.remove(token)
        reviewPage?.takeIf { it.first == token }?.let {
            it.third.cancel()
            reviewPage = null
        }
    }
}

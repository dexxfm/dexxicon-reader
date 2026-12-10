package net.dexxicon.reader.shared.seriesstream

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import net.dexxicon.reader.core.data.EndOfBookRules
import net.dexxicon.reader.core.data.EndReviewKind
import net.dexxicon.reader.core.data.SeriesReview
import net.dexxicon.reader.core.data.reviewToSave
import net.dexxicon.reader.core.data.series.RunIssue
import net.dexxicon.reader.core.data.series.RunReview
import net.dexxicon.reader.core.data.series.SeriesRun
import net.dexxicon.reader.core.data.series.SeriesStreamRules
import net.dexxicon.reader.core.datastore.StreamAsk

/**
 * issue #612 — the full review page when you stop reading a run of issues (board 4): what was
 * read and marked Read, the stars given on the way, a review of the last issue (or of the
 * series, on Kavita), and the reading sites already told. The first time, it asks whether to
 * show it again.
 */
class SeriesRunReviewState(
    private val stream: SeriesStream,
    val run: SeriesRun,
    private val scope: CoroutineScope,
) {
    private val container = stream.container
    val issues: List<RunIssue> = run.issues
    val last: RunIssue = run.issues.last()

    var kind by mutableStateOf(EndReviewKind.NONE)
        private set
    private var seriesId: String? = null
    private var seriesReview: SeriesReview? = null
    var text by mutableStateOf("")

    /** "Show this page when you stop reading a series?" until it's answered. */
    var asking by mutableStateOf(
        SeriesStreamRules.reviewAtStop(stream.settings.value.reviewPage, run.issues.size) == RunReview.SHOW_AND_ASK,
    )
        private set

    var saving by mutableStateOf(false)
        private set
    var saveError by mutableStateOf<String?>(null)
        private set
    var done by mutableStateOf(false)
        private set

    /** The reading sites told, each with the issues it was told about. */
    val sites: List<Pair<String, List<RunIssue>>> =
        issues.flatMap { it.sites }.distinct().map { site -> site to issues.filter { site in it.sites } }

    init {
        scope.launch {
            val server = container.serverRepository.get(last.ref.serverId) ?: return@launch
            val kind = EndOfBookRules.kind(server.type)
            if (kind == EndReviewKind.SERIES) {
                val detail = container.catalogRepository.detail(last.ref.serverId, last.ref.bookId)
                seriesId = (detail as? net.dexxicon.reader.core.common.Outcome.Success)?.value?.summary?.seriesId
                val review = seriesId?.let { container.seriesReviews.load(last.ref.serverId, it).getOrNull() }
                if (review != null) {
                    seriesReview = review
                    text = review.review?.text.orEmpty()
                    this@SeriesRunReviewState.kind = kind
                }
            } else if (kind == EndReviewKind.BOOK) {
                this@SeriesRunReviewState.kind = kind
            }
        }
    }

    /** The review's heading: "Review Saga #14", or the series on Kavita. */
    val reviewLabel: String
        get() = runReviewLabel(
            if (kind == EndReviewKind.SERIES) run.seriesName else issueTitle(run.seriesName, last.index, last.title),
        )

    fun answerAsk(always: Boolean) {
        asking = false
        scope.launch { container.seriesStreamStore.setReviewPage(if (always) StreamAsk.ALWAYS else StreamAsk.NEVER) }
    }

    val canSave: Boolean
        get() = when (kind) {
            EndReviewKind.BOOK -> reviewToSave(text) != null
            EndReviewKind.SERIES -> text.trim() != seriesReview?.review?.text?.trim().orEmpty()
            else -> false
        }

    fun save() {
        if (saving) return
        saving = true
        saveError = null
        scope.launch {
            val review = reviewToSave(text)
            val result: Result<Unit> = when (kind) {
                EndReviewKind.BOOK -> if (review == null) Result.success(Unit) else container.bookActions.saveReview(last.ref.serverId, last.ref.bookId, review, null)
                EndReviewKind.SERIES -> {
                    val id = seriesId
                    val before = seriesReview ?: SeriesReview(null, null)
                    if (id == null) Result.success(Unit) else container.seriesReviews.save(last.ref.serverId, id, review ?: before.review?.text, null, before)
                }
                else -> Result.success(Unit)
            }
            saving = false
            if (result.isFailure) {
                saveError = "Couldn't save to ${last.serverName}. Check the connection and try again."
            } else {
                done = true
            }
        }
    }

    fun notNow() {
        done = true
    }
}

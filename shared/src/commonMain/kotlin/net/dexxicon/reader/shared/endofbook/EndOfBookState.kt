package net.dexxicon.reader.shared.endofbook

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import net.dexxicon.reader.core.common.Outcome
import net.dexxicon.reader.core.data.EndOfBookRules
import net.dexxicon.reader.core.data.EndReviewKind
import net.dexxicon.reader.core.data.EndStart
import net.dexxicon.reader.core.data.SeriesReview
import net.dexxicon.reader.core.data.hardcover.HardcoverPost
import net.dexxicon.reader.core.data.reviewToSave
import net.dexxicon.reader.core.data.sites.SiteEndPreview
import net.dexxicon.reader.core.data.sites.SiteListener
import net.dexxicon.reader.core.data.whatsnext.WhatsNextPage
import net.dexxicon.reader.core.datastore.EndOfBookSettings
import net.dexxicon.reader.core.model.BookDetail
import net.dexxicon.reader.core.model.ContentFormat
import net.dexxicon.reader.core.model.ReadingStatus
import net.dexxicon.reader.core.model.DownloadStatus
import net.dexxicon.reader.core.model.IssueEnd
import net.dexxicon.reader.core.model.IssueEndPlan
import net.dexxicon.reader.core.data.catalog.BookOrbitMagazines
import net.dexxicon.reader.core.model.ServerType
import net.dexxicon.reader.shared.detailForOpening
import net.dexxicon.reader.shared.di.AppContainer
import net.dexxicon.reader.shared.seriesstream.placeBeforeFinish

/** issue #583 — where the end of a book is up to. */
enum class EndStage {
    LOADING,
    REVIEW,
    WHATS_NEXT,
    /** Both pages are off, or the book couldn't be loaded: show its details instead. */
    DONE,
}

/** issue #583 — whether the review can go to Hardcover too. */
enum class HardcoverReach {
    /** Not signed in: Connect Hardcover. */
    SIGNED_OUT,
    LOOKING,
    FOUND,
    NOT_FOUND,
    /** Hardcover didn't answer. */
    UNAVAILABLE,
}

/** issues #585, #587 (boards 5 and 15) — a reading site's Update card, switched on to start. */
class SiteEndCard(val listener: SiteListener, val preview: SiteEndPreview) {
    var on by mutableStateOf(true)
}

/**
 * issue #657 — where Undo puts a finished book back: the place it had before the finish. A comic
 * whose place says the very end goes back to the start of its last page instead, as on the page
 * between issues (#645): iPhone saved its last page as 100% until #656, and a server can say 100%
 * too. Other books keep their place as it was.
 */
internal fun endPlaceBefore(saved: Double?, format: ContentFormat?, pageCount: Int?): Double? =
    if (format == ContentFormat.COMIC) placeBeforeFinish(saved, pageCount) else saved

/**
 * issue #583 — the end of a book, comic or audiobook: marks it Read (with Undo), offers the
 * review its server keeps (BookOrbit's book review, Grimmory's stars, Kavita's series review)
 * and Hardcover, then What's next. Kept by [EndOfBookSessions] rather than the screen, so it
 * outlives a trip to Hardcover's sign-in or Customize and back.
 */
class EndOfBookState(
    private val container: AppContainer,
    val serverId: String,
    val bookId: String,
    private val scope: CoroutineScope,
) {
    var stage by mutableStateOf(EndStage.LOADING)
        private set
    var detail by mutableStateOf<BookDetail?>(null)
        private set
    var kind by mutableStateOf(EndReviewKind.NONE)
        private set
    var serverName by mutableStateOf("your server")
        private set

    /** Marked Read here (it wasn't before): the Undo shows. */
    var markedRead by mutableStateOf(false)
        private set
    var undone by mutableStateOf(false)
        private set
    private var statusBefore: ReadingStatus? = null
    private var percentBefore: Double? = null

    /** Kavita: your review of the series so far, to revise. */
    var seriesReview by mutableStateOf<SeriesReview?>(null)
        private set

    var text by mutableStateOf("")
    var stars by mutableIntStateOf(0)
    var spoilers by mutableStateOf(false)
    var postToHardcover by mutableStateOf(true)
    var hardcover by mutableStateOf(HardcoverReach.LOOKING)
        private set

    /** MyAnimeList and Metron, where they take this book. */
    val siteCards = mutableStateListOf<SiteEndCard>()

    /**
     * Read and the stars wait for the review page to be left (Save, Not now or closing), then go
     * to the sites still switched on; Undo before then sends nothing.
     */
    private var sitesPending = false

    var saving by mutableStateOf(false)
        private set
    var saveError by mutableStateOf<String?>(null)
        private set

    /** What's next's line at the top: what was saved and where. */
    var banner by mutableStateOf<String?>(null)
        private set
    var next by mutableStateOf<WhatsNextPage?>(null)
        private set
    var nextLoading by mutableStateOf(false)
        private set

    /** Hardcover book id → the shelf it's on now, after Want to read. */
    val shelved = mutableStateMapOf<Int, String>()
    var shelveError by mutableStateOf<String?>(null)
        private set

    /**
     * issue #783 — "Rate with CAWPILE" shows under the stars (issue #802: on an issue's What's
     * next too): a BookOrbit book whose server has CAWPILE, with the reader's own setting on.
     */
    var cawpileOn by mutableStateOf(false)
        private set

    /** issue #783 — the stars the server set from CAWPILE scores saved from this page. */
    private var cawpileStars: Int? = null

    private var settings = EndOfBookSettings()
    private var nextJob: Job? = null

    init {
        scope.launch { load() }
    }

    val isAudiobook: Boolean get() = detail?.let(EndOfBookRules::isAudiobook) == true

    /** issue #784 — the finished book is an issue of a magazine. */
    val isIssue: Boolean get() = detail?.summary?.issue != null

    /** issue #784 — the next issue, or up to date; null while it loads. */
    var issuePlan by mutableStateOf<IssueEndPlan?>(null)
        private set
    var issuePlanFailed by mutableStateOf(false)
        private set

    /** issue #784 — the magazine's issues downloaded on this device, by book id. */
    var downloadedIssues by mutableStateOf<Set<String>>(emptySet())
        private set

    private suspend fun loadIssueEnd(book: BookDetail) {
        val magazineId = book.summary.issue?.magazineId
        downloadedIssues = container.downloadRepository.downloads.first()
            .filter { it.serverId == serverId && it.status == DownloadStatus.DONE }
            .map { it.bookId }
            .toSet()
        val issues = magazineId?.let {
            container.magazines.issues(serverId, it, BookOrbitMagazines.ALL, newestFirst = false).getOrNull()
        }
        if (issues == null) {
            issuePlanFailed = true
            return
        }
        issuePlan = IssueEnd.plan(issues, bookId)
    }

    /** issue #784 — an issue's optional stars, on its server only. */
    fun rateIssue(rating: Int) {
        if (rating !in 1..5 || rating == stars) return
        stars = rating
        container.bookActions.rateIssue(serverId, bookId, rating)
    }

    private suspend fun load() {
        container.serverRepository.get(serverId)?.let { server ->
            serverName = server.displayName
            kind = EndOfBookRules.kind(server.type)
        }
        val server = container.serverRepository.get(serverId)
        val (result, local) = container.detailForOpening(serverId, bookId)
        val loaded = (result as? Outcome.Success)?.value ?: local
        if (loaded == null || server == null) {
            stage = EndStage.DONE
            return
        }
        detail = loaded
        settings = container.endOfBookStore.settings.first()

        // Reaching the end marks it Read, where the server keeps a status; Undo puts it back.
        // issue #656 — the reader marked it Read on its last page: shown here as marked, with Undo.
        val claimed = container.bookActions.takeLastPageFinish(serverId, bookId)
        val markRead = claimed != null || (loaded.readingStatus != ReadingStatus.READ && ReadingStatus.READ in server.type.readingStatuses)
        if (markRead) {
            statusBefore = loaded.readingStatus
            percentBefore = endPlaceBefore(container.progressRepository.get(serverId, bookId)?.percent, loaded.summary.format, loaded.pageCount)
        }

        claimed?.let {
            statusBefore = it.status
            percentBefore = it.place
        }

        // issue #784 — an issue of a magazine goes straight to its own What's next: the next issue,
        // optional stars at the bottom, and nothing sent to Hardcover or the reading sites.
        if (loaded.summary.issue != null) {
            if (markRead && claimed == null) container.bookActions.setIssueStatus(serverId, bookId, ReadingStatus.READ, 1.0)
            markedRead = markRead
            kind = EndReviewKind.NONE
            stars = loaded.rating ?: 0
            // issue #802 — "Rate with CAWPILE" under its stars; nothing is sent on to Hardcover or the sites.
            if (server.type == ServerType.BOOKORBIT) watchCawpile()
            stage = EndStage.WHATS_NEXT
            loadIssueEnd(loaded)
            return
        }

        var effective = kind
        if (kind == EndReviewKind.SERIES) {
            val seriesId = loaded.summary.seriesId
            val review = seriesId?.let { container.seriesReviews.load(serverId, it).getOrNull() }
            // A Read Only account (null) or a failed load: there's nothing to offer.
            if (review == null) effective = EndReviewKind.NONE else {
                seriesReview = review
                text = review.review?.text.orEmpty()
                stars = review.rating ?: 0
            }
        } else {
            stars = loaded.rating ?: 0
            text = loaded.review?.text.orEmpty()
        }
        kind = effective
        val start = EndOfBookRules.start(effective, loaded, settings)
        if (markRead) {
            // With the review page coming, the reading sites hear once it's left (its switches decide).
            if (claimed == null) {
                container.bookActions.markFinished(serverId, bookId, true, toSites = start != EndStart.REVIEW)
            } else if (start != EndStart.REVIEW) {
                container.bookActions.readingSites.forEach { it.onStatus(listOf(serverId to bookId), ReadingStatus.READ) }
            }
            markedRead = true
        }
        when (start) {
            EndStart.REVIEW -> {
                sitesPending = true
                if (server.type == ServerType.BOOKORBIT && effective != EndReviewKind.NONE && effective != EndReviewKind.SERIES) watchCawpile()
                stage = EndStage.REVIEW
                watchHardcover()
                watchSites(loaded)
            }
            EndStart.WHATS_NEXT -> showNext()
            EndStart.NOTHING -> stage = EndStage.DONE
        }
    }

    /** issue #783 — CAWPILE's access, and the stars its editor just set (they replace the picked ones). */
    private fun watchCawpile() {
        scope.launch { cawpileOn = container.cawpile.load(serverId).on }
        scope.launch {
            container.cawpile.edit(serverId, bookId).drop(1).collect { edit ->
                val saved = edit?.stars ?: return@collect
                cawpileStars = saved
                stars = saved
                detail = detail?.copy(rating = saved, cawpile = edit.cawpile)
            }
        }
    }

    /** Looks the book up on Hardcover now, and again once you've signed in from the page. */
    private fun watchHardcover() {
        scope.launch {
            container.whatsNext.connected.distinctUntilChanged().collect { connected ->
                if (!connected) {
                    hardcover = HardcoverReach.SIGNED_OUT
                    return@collect
                }
                hardcover = HardcoverReach.LOOKING
                val book = detail ?: return@collect
                hardcover = runCatching { container.hardcoverMatcher.matchFor(serverId, serverName, book) }
                    .fold(
                        onSuccess = { if (it.bookId != null) HardcoverReach.FOUND else HardcoverReach.NOT_FOUND },
                        onFailure = { HardcoverReach.UNAVAILABLE },
                    )
            }
        }
    }

    /** Asks each reading site what finishing [book] would send it. */
    private fun watchSites(book: BookDetail) {
        container.bookActions.readingSites.forEach { listener ->
            scope.launch {
                val preview = runCatching { listener.endPreview(serverId, book) }.getOrNull() ?: return@launch
                siteCards += SiteEndCard(listener, preview)
                siteCards.sortBy { it.preview.site.ordinal }
            }
        }
    }

    /** The stars as they'd be sent now; null keeps the server's. */
    val starsToSend: Int? get() = stars.takeIf { it in 1..5 }

    /** Sends Read (and [rating]) to the sites still switched on, once. */
    private fun sendSites(rating: Int?) {
        if (!sitesPending) return
        sitesPending = false
        val d = detail ?: return
        if (undone) return
        // issue #783 — stars set by CAWPILE are saved on the server already: Hardcover hears them
        // too when the page is left without Save (Save posts them there itself).
        val fromCawpile = cawpileStars
        if (rating == null && fromCawpile != null) container.hardcoverSync.onRating(listOf(serverId to bookId), fromCawpile)
        val off = siteCards.filterNot { it.on }.map { it.listener }.toSet()
        container.bookActions.readingSites.filterNot { it in off }.forEach { it.onEnd(serverId, d, rating ?: fromCawpile) }
    }

    /** The page is going away without Save or Not now (closed, or replaced by another book's end). */
    fun leave() = sendSites(null)

    /** Whether Save has something to save. */
    val canSave: Boolean
        get() {
            val d = detail ?: return false
            val wrote = reviewToSave(text) != null
            // issue #783 — after CAWPILE, Save moves on with "Rating saved" (the stars are saved already).
            if (cawpileStars != null && kind != EndReviewKind.NONE) return true
            return when (kind) {
                EndReviewKind.BOOK -> stars != (d.rating ?: 0) || (wrote && text.trim() != d.review?.text?.trim())
                EndReviewKind.STARS -> stars != (d.rating ?: 0) || (wrote && hardcover == HardcoverReach.FOUND)
                EndReviewKind.SERIES -> stars != (seriesReview?.rating ?: 0) || text.trim() != seriesReview?.review?.text?.trim().orEmpty()
                EndReviewKind.NONE -> false
            }
        }

    fun undo() {
        if (!markedRead || undone) return
        if (isIssue) {
            container.bookActions.setIssueStatus(serverId, bookId, statusBefore ?: ReadingStatus.READING, percentBefore)
        } else {
            container.bookActions.undoFinished(serverId, bookId, statusBefore, percentBefore)
        }
        undone = true
    }

    /** Not now: on to What's next (or out) without saving. */
    fun skip() {
        sendSites(null)
        afterReview(banner = null)
    }

    fun save() {
        val d = detail ?: return
        if (saving) return
        saving = true
        saveError = null
        scope.launch {
            val review = reviewToSave(text)
            val rating = stars.takeIf { it in 1..5 }
            val toHardcover = hardcover == HardcoverReach.FOUND && postToHardcover && kind != EndReviewKind.NONE
            val saved: Result<Unit> = when (kind) {
                EndReviewKind.BOOK -> {
                    // A server whose reviews sync to Hardcover anyway: switched off means leave it there alone.
                    if (hardcover == HardcoverReach.FOUND && !postToHardcover && container.hardcoverSync.sendsReviewsFor(serverId)) {
                        container.hardcoverSync.keepReviewOff(serverId, bookId, true)
                    }
                    if (review == null) {
                        if (rating != null && rating != d.rating) container.bookActions.setRating(listOf(serverId to bookId), rating, toSites = false)
                        Result.success(Unit)
                    } else {
                        container.bookActions.saveReview(serverId, bookId, review, rating?.takeIf { it != d.rating })
                    }
                }
                EndReviewKind.STARS -> {
                    if (rating != null && rating != d.rating) container.bookActions.setRating(listOf(serverId to bookId), rating, toSites = false)
                    Result.success(Unit)
                }
                EndReviewKind.SERIES -> {
                    val seriesId = d.summary.seriesId
                    val before = seriesReview ?: SeriesReview(null, null)
                    if (seriesId == null) {
                        Result.success(Unit)
                    } else {
                        container.seriesReviews.save(
                            serverId,
                            seriesId,
                            review ?: before.review?.text,
                            rating?.takeIf { it != before.rating },
                            before,
                        )
                    }
                }
                EndReviewKind.NONE -> Result.success(Unit)
            }
            if (saved.isFailure) {
                saving = false
                saveError = "Couldn't save to $serverName. Check the connection and try again."
                return@launch
            }
            sendSites(rating)
            val what = if (kind == EndReviewKind.STARS) "Rating" else "Review"
            val posted = if (toHardcover && (review != null || rating != null)) {
                container.hardcoverSync.postReview(serverId, bookId, review, rating, spoilers)
            } else {
                null
            }
            saving = false
            afterReview(
                banner = when (posted) {
                    null -> "$what saved on $serverName."
                    HardcoverPost.Posted -> "$what saved on $serverName and posted on Hardcover."
                    HardcoverPost.NotFound -> "$what saved on $serverName. Hardcover doesn't have this book."
                    is HardcoverPost.Failed -> "$what saved on $serverName. Hardcover: ${posted.message}"
                },
            )
        }
    }

    private fun afterReview(banner: String?) {
        val d = detail ?: return
        this.banner = banner
        if (EndOfBookRules.nextAfterReview(d, settings)) showNext() else stage = EndStage.DONE
    }

    private fun showNext() {
        stage = EndStage.WHATS_NEXT
        loadNext()
        // Customize changed the setup: show it as set up now.
        scope.launch {
            container.endOfBookStore.settings.map { it.whatsNext }.distinctUntilChanged().drop(1).collect {
                settings = settings.copy(whatsNext = it)
                loadNext()
            }
        }
    }

    fun loadNext() {
        val d = detail ?: return
        nextJob?.cancel()
        nextLoading = true
        nextJob = scope.launch {
            next = container.whatsNext.load(d, settings.whatsNext)
            nextLoading = false
        }
    }

    fun wantToRead(hardcoverId: Int) {
        if (hardcoverId in shelved) return
        shelveError = null
        scope.launch {
            container.whatsNext.wantToRead(hardcoverId) { shelveError = it }?.let { shelved[hardcoverId] = it }
        }
    }
}

/**
 * issue #583 — the end-of-book flows open now, by request. One at a time: a new book's end
 * replaces whatever was left, in the back stack too.
 */
class EndOfBookSessions(private val container: AppContainer) {
    private val open = mutableMapOf<Long, Pair<EndOfBookState, Job>>()

    fun get(token: Long, serverId: String, bookId: String): EndOfBookState =
        open.getOrPut(token) {
            open.values.forEach { (state, job) ->
                state.leave()
                job.cancel()
            }
            open.clear()
            val job = SupervisorJob()
            EndOfBookState(container, serverId, bookId, CoroutineScope(Dispatchers.Main + job)) to job
        }.first

    fun close(token: Long) {
        open.remove(token)?.let { (state, job) ->
            state.leave()
            job.cancel()
        }
    }
}

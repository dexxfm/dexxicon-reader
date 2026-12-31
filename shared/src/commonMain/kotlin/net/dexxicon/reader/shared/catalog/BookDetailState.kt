package net.dexxicon.reader.shared.catalog

import net.dexxicon.reader.shared.detailInItsFormat
import net.dexxicon.reader.shared.openedId
import net.dexxicon.reader.core.model.IssueEntry
import net.dexxicon.reader.shared.library.ALL_ISSUES
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import net.dexxicon.reader.core.common.DexxiconError
import net.dexxicon.reader.core.common.Outcome
import net.dexxicon.reader.core.data.catalog.WebDavCatalogSource
import net.dexxicon.reader.core.model.AggregatedBook
import net.dexxicon.reader.core.model.BookCopy
import net.dexxicon.reader.core.model.BookSort
import net.dexxicon.reader.core.model.BookDetail
import net.dexxicon.reader.core.data.PendingReadAlong
import net.dexxicon.reader.core.data.ReviewEdit
import net.dexxicon.reader.core.data.SeriesReview
import net.dexxicon.reader.core.data.loneBookSeriesId
import net.dexxicon.reader.core.data.hardcover.HardcoverBookPanel
import net.dexxicon.reader.core.data.hardcover.HardcoverLoad
import net.dexxicon.reader.core.data.withReviewEdit
import net.dexxicon.reader.core.model.Acquisition
import net.dexxicon.reader.core.model.AcquisitionRelation
import net.dexxicon.reader.core.model.ContentFormat
import net.dexxicon.reader.core.model.Download
import net.dexxicon.reader.core.model.FormatCopy
import net.dexxicon.reader.core.model.ReadingProgress
import net.dexxicon.reader.core.model.ReadingStatus
import net.dexxicon.reader.core.model.inFormat
import net.dexxicon.reader.core.model.ServerType
import net.dexxicon.reader.core.model.stats.BookReading
import net.dexxicon.reader.shared.OnOpenReader
import net.dexxicon.reader.shared.di.AppContainer
import net.dexxicon.reader.shared.openReader

/**
 * Phase 4 restructure (issue #126) — the one Book Detail state class, replacing *both*
 * native's Hilt `BookDetailViewModel` and `:shared`'s previous ad-hoc `LaunchedEffect`-in-
 * composable fetch. A plain class built from [AppContainer] via
 * `remember(serverId, bookId) { BookDetailState(container, ...) }`, the same pattern every
 * other `:shared` state class ([net.dexxicon.reader.shared.servers.ServersState] etc.) already
 * uses — see [AppContainer]'s own doc comment for why there's no Hilt/DI framework here.
 *
 * [copyIds] is the resolved `(serverId, bookId)` pair for every server carrying this exact
 * book — native's route decodes its own pipe-delimited `copies` nav arg into this *before*
 * constructing this class (routing/encoding stays a platform concern); `:shared`'s own nav
 * graph has no merged-copies concept yet, so it always passes an empty list, which falls back
 * to just `serverId`/`bookId` below, identical to native's own empty-copies fallback.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class BookDetailState(
    private val container: AppContainer,
    val serverId: String,
    /** The book, or one of its formats (a [FormatCopy] id), which it then opens in. */
    askedId: String,
    copyIds: List<Pair<String, String>>,
    private val scope: CoroutineScope,
) {
    /** The book's own id, whatever format is shown. */
    val bookId: String = FormatCopy.wholeId(askedId)

    /** issue #932 — the format asked for, or picked here; null while the book's own rule decides. */
    private var pickedId: String? = askedId.takeIf(FormatCopy::isCopy)
    private val shown = MutableStateFlow(askedId)

    /** issue #932 — the id of the format on the page: its download, place and highlights are kept under it. */
    val shownId: String get() = shown.value

    var loading by mutableStateOf(true)
        private set
    var detail by mutableStateOf<BookDetail?>(null)
        private set
    var error by mutableStateOf<String?>(null)
        private set

    /** issue #642 — whether trying again could help with [error]; false hides the hint. */
    var errorRetries by mutableStateOf(true)
        private set

    /** issue #256 — the rest of this book's series (every server's copy of it, merged), for
     *  the "More in <series>" shelf. Empty until loaded, and for a book in no series. */
    var seriesBooks by mutableStateOf<List<AggregatedBook>>(emptyList())
        private set

    /**
     * issue #784 — for an issue of a magazine: the next issue, then the ones before it, for the
     * "More issues" shelf. Null for any other book.
     */
    var moreIssues by mutableStateOf<MoreIssues?>(null)
        private set

    /** Every server carrying this exact book. Size 1 unless opened from merged Browse. */
    var copies by mutableStateOf<List<BookCopy>>(emptyList())
        private set

    val download: StateFlow<Download?> =
        shown.flatMapLatest { container.downloadRepository.download(serverId, it) }
            .stateIn(scope, SharingStarted.WhileSubscribed(5_000), null)

    /** Reading position for the Phase 4 (issue #115) progress row on the detail screen — the
     * same [net.dexxicon.reader.core.data.ReadingProgressRepository] the Home shelves already
     * read from, just scoped to this one book. A real capability gain for `:shared` (iOS):
     * this data source didn't exist there before this class replaced the platform-specific
     * fetch logic. */
    val progress: StateFlow<ReadingProgress?> =
        shown.flatMapLatest { container.progressRepository.observe(serverId, it) }
            .stateIn(scope, SharingStarted.WhileSubscribed(5_000), null)

    /** issue #932 — how far each format of the book was read, by its id. */
    val formatProgress: StateFlow<Map<String, Double>> =
        container.progressRepository.observeAll()
            .map { rows ->
                rows.values.filter { it.serverId == serverId && FormatCopy.wholeId(it.bookId) == bookId }
                    .associate { it.bookId to (it.percent ?: 0.0) }
            }
            .distinctUntilChanged()
            .stateIn(scope, SharingStarted.WhileSubscribed(5_000), emptyMap())

    /** issue #932 — the Format list: the page, its buttons and later openings follow [format]. */
    fun chooseFormat(format: ContentFormat) {
        val next = detail?.inFormat(format) ?: return
        if (next.summary.id == shownId) return
        pickedId = next.summary.id
        shown.value = next.summary.id
        detail = next
        narrationBytes = null
        narrationBytesAsked = false
        pairing.load(next)
        scope.launch { container.bookFormats.choose(serverId, next.summary.id) }
    }

    /** Every copy of the book shown here, this server's as the format on the page. */
    private fun shownCopies(): List<Pair<String, String>> =
        copies.map { it.serverId to (if (it.serverId == serverId && it.bookId == bookId) shownId else it.bookId) }
            .ifEmpty { listOf(serverId to shownId) }

    /**
     * issue #822 — this book is on Peek: it opens without saving its place or sending progress.
     * New books start on Track.
     */
    val peek: StateFlow<Boolean> =
        shown.flatMapLatest { container.peekBooks.observe(serverId, it) }
            .stateIn(scope, SharingStarted.Eagerly, false)

    /** issue #822 — the Track / Peek switch beside Read: every copy of the book shown here. */
    fun setPeek(on: Boolean) {
        val pairs = shownCopies()
        scope.launch { container.peekBooks.choose(pairs, on) }
    }

    /**
     * issue #535 — the user's sessions with this book, for "Your reading"; null while loading,
     * for a server family without a sessions API, or when the server couldn't be asked.
     */
    var reading by mutableStateOf<BookReading?>(null)
        private set

    /** issue #568 — this book on Hardcover (your shelf, the most-liked reviews), loaded on its
     *  own once the page is up so a slow Hardcover never holds the page back. Ready(null) when
     *  Hardcover isn't connected or doesn't have the book. */
    var hardcover by mutableStateOf<HardcoverLoad<HardcoverBookPanel?>>(HardcoverLoad.Ready(null))
        private set
    private var hardcoverJob: Job? = null

    /** issue #617 — this book's audiobook, or this audiobook's book. */
    val pairing = BookPairing(container, scope) { message = it }

    /** issue #301 — a pull-to-retry after [error] is in flight. */
    var retrying by mutableStateOf(false)
        private set

    /** issue #551 — the review last saved from the editor, laid over what the server sent. */
    private var lastReviewEdit: ReviewEdit? = null

    /**
     * issue #551 — the server name for "Your review" on book details, when this book's server
     * keeps reviews; null hides the section.
     */
    val reviewServerName: String?
        get() = copies.firstOrNull { it.serverId == serverId && it.hasReview }?.serverName

    /**
     * issue #639 — the series review, for a Kavita book that is its series' only book (Kavita
     * opens such a series straight into the book). Null hides it: any other book, or an account
     * that can't review there (Read Only).
     */
    var seriesReview by mutableStateOf<SeriesReview?>(null)
        private set
    var seriesReviewTarget by mutableStateOf<ReviewTarget.Series?>(null)
        private set
    private var seriesReviewJob: Job? = null

    /**
     * issue #783 — the server's name when CAWPILE shows for this book: a BookOrbit server that
     * has it, with the reader's own "Rate with CAWPILE" setting on. Null hides it.
     */
    var cawpileServerName by mutableStateOf<String?>(null)
        private set

    /** The server name for the series review card. */
    val seriesReviewServerName: String
        get() = copies.firstOrNull { it.serverId == serverId }?.serverName ?: "your server"

    init {
        scope.launch {
            copies = resolveCopies(copyIds.map { (s, b) -> s to FormatCopy.wholeId(b) }.ifEmpty { listOf(serverId to bookId) })
            load()
        }
        scope.launch { loadReading() }
        // issue #783 — whether CAWPILE shows, and the scores just saved in its editor.
        scope.launch {
            val server = container.serverRepository.get(serverId) ?: return@launch
            if (server.type != ServerType.BOOKORBIT) return@launch
            launch { container.cawpile.load(serverId) }
            container.cawpile.access(serverId).collect { access ->
                cawpileServerName = server.displayName.takeIf { access?.on == true }
            }
        }
        scope.launch {
            container.cawpile.edit(serverId, bookId).drop(1).collect { edit ->
                if (edit != null) detail = detail?.copy(cawpile = edit.cawpile, rating = edit.stars ?: detail?.rating)
            }
        }
        scope.launch {
            container.bookActions.reviewEdit(serverId, bookId).collect { edit ->
                lastReviewEdit = edit
                if (edit != null) detail = detail?.withReviewEdit(edit)
            }
        }
    }

    /** issue #301 — try loading again after an error (a catalog's passing 504, a dropped
     *  connection). The error stays on screen, under the refresh indicator, until it resolves. */
    fun retry() {
        if (retrying) return
        retrying = true
        scope.launch {
            load()
            retrying = false
        }
    }

    /** issue #535 — fresh each time the book opens, so a sitting just read shows up. */
    private suspend fun loadReading() {
        reading = container.sessionHistory.forBook(serverId, bookId, refresh = true)
    }

    private suspend fun load() {
        // issue #337 — a downloaded book opens from its local copy if the server is slow to answer.
        val (result, local) = container.detailInItsFormat(serverId, bookId, pickedId)
        (local ?: (result as? Outcome.Success)?.value)?.let { shown.value = openedId(it, bookId) }
        when (result) {
            is Outcome.Success -> {
                detail = lastReviewEdit?.let { result.value.withReviewEdit(it) } ?: result.value
                error = null
                loading = false
                loadSeries(result.value)
                loadSeriesReview(result.value)
                refreshSeriesBadges(result.value)
                loadHardcover(result.value)
                pairing.load(result.value)
            }
            is Outcome.Failure -> {
                // Offline? Fall back to what the downloaded copy remembers.
                val offline = local
                if (offline != null) {
                    detail = offline
                    error = null
                    pairing.load(offline)
                } else {
                    error = result.error.message ?: "Couldn't load this book"
                    errorRetries = retryHelps(result.error)
                }
                loading = false
            }
        }
    }

    /** issue #568 — sends what changed on the server first (the server wins), then shows
     *  what Hardcover says. */
    private fun loadHardcover(detail: BookDetail) {
        hardcoverJob?.cancel()
        hardcoverJob = scope.launch {
            if (!container.hardcoverAccount.isConnected()) {
                hardcover = HardcoverLoad.Ready(null)
                return@launch
            }
            // Keep what's shown while refreshing; show Loading only the first time.
            if (hardcover !is HardcoverLoad.Ready || (hardcover as HardcoverLoad.Ready).value == null) {
                hardcover = HardcoverLoad.Loading
            }
            if (container.hardcoverSync.onDetails(serverId, detail)) {
                container.hardcoverInfo.forget(serverId, detail.summary.id)
            }
            hardcover = container.hardcoverInfo.bookPanel(serverId, detail)
        }
    }

    /** Retry on the Hardcover part after it failed. */
    fun retryHardcover() {
        val shown = detail ?: return
        container.hardcoverInfo.retryNow()
        hardcover = HardcoverLoad.Loading
        loadHardcover(shown)
    }

    private suspend fun resolveCopies(ids: List<Pair<String, String>>): List<BookCopy> =
        ids.map { (sid, bid) ->
            val server = container.serverRepository.get(sid)
            BookCopy(
                serverId = sid,
                serverName = server?.displayName ?: "Library",
                bookId = bid,
                webUrl = server?.webBookUrl(bid),
                isCatalog = server?.type?.supportsNativeApi == false,
                hasRating = server?.type?.hasRatings ?: true,
                statuses = server?.type?.readingStatuses ?: ReadingStatus.entries,
                hasReview = server?.type?.hasReviews ?: false,
            )
        }

    /** issue #282 — Home's Continue and Downloaded shelves show the series badge from what was
     *  stored when the book was opened or downloaded; bring those up to date with the server. */
    private fun refreshSeriesBadges(detail: BookDetail) {
        val s = detail.summary
        if (s.series == null && s.seriesIndex == null) return
        scope.launch {
            val ids = listOf(bookId, shownId) + detail.formats.map { FormatCopy.idOf(bookId, it.format) }
            ids.distinct().forEach { id ->
                runCatching { container.progressRepository.updateSeries(serverId, id, s.series, s.seriesIndex) }
                runCatching { container.downloadRepository.updateSeries(serverId, id, s.series, s.seriesIndex) }
            }
        }
    }

    /** issue #639 — the series review card, when this book stands for its series on Kavita. */
    private fun loadSeriesReview(detail: BookDetail) {
        seriesReviewJob?.cancel()
        seriesReviewJob = scope.launch {
            val type = container.serverRepository.get(serverId)?.type ?: return@launch
            val seriesId = loneBookSeriesId(type, detail.summary) ?: return@launch
            val review = container.seriesReviews.load(serverId, seriesId).getOrNull() ?: return@launch
            seriesReviewTarget = ReviewTarget.Series(serverId, seriesId, detail.summary.title, detail.summary.coverUrl)
            seriesReview = review
            // What was saved from the editor shows straight away, as on the series screen.
            container.seriesReviews.edit(serverId, seriesId).collect { edit -> if (edit != null) seriesReview = edit }
        }
    }

    /** issue #784 — the magazine's issues, for the "More issues" shelf. */
    private fun loadIssues(detail: BookDetail) {
        val magazineId = detail.summary.issue?.magazineId ?: return
        scope.launch {
            val all = container.magazines.issues(serverId, magazineId, ALL_ISSUES, newestFirst = false).getOrNull() ?: return@launch
            moreIssues = moreIssuesOf(all, bookId)
        }
    }

    private fun loadSeries(detail: BookDetail) {
        // issue #784 — an issue gets the magazine's own shelf in place of "More in".
        if (detail.summary.issue != null) return loadIssues(detail)
        val name = detail.summary.series?.takeIf { it.isNotBlank() } ?: return
        scope.launch {
            val groups = container.catalogRepository.seriesNamed(name)
            val page = container.catalogRepository.groupBooks(groups, null, BookSort.SERIES, page = 0)
            val books = (page as? Outcome.Success)?.value?.books ?: return@launch
            seriesBooks = books.filterNot { book ->
                book.copies.any { it.serverId == serverId && it.bookId == bookId }
            }
        }
    }

    fun onDownload() {
        val d = detail ?: return
        scope.launch { container.downloadRepository.enqueue(d) }
    }

    /** issue #495 — what the narration's audio weighs, for the download sheet's "Book only". */
    var narrationBytes by mutableStateOf<Long?>(null)
        private set
    private var narrationBytesAsked = false

    fun loadNarrationBytes() {
        val d = detail ?: return
        val info = d.readAlong ?: return
        // issue #529 — a book's own narration needs no server playlist to size "Book only".
        if (info.embedded) return
        if (narrationBytesAsked) return
        narrationBytesAsked = true
        scope.launch {
            narrationBytes = container.readAlongRepository
                .audioBytes(d.summary.serverId, d.summary.id, info.fileId)
        }
    }

    /**
     * issue #495 — keeps the read-along EPUB: all of it, or ([withNarration] false) BookOrbit's
     * copy without the audio, whose narration then streams while online.
     */
    fun onDownloadReadAlong(withNarration: Boolean) {
        val d = detail ?: return
        val info = d.readAlong ?: return
        val href = if (withNarration) info.href else info.textOnlyHref
        val size = if (withNarration) info.sizeBytes else bookOnlyBytes(info, narrationBytes)
        val acquisition = Acquisition(
            href = href,
            mediaType = ContentFormat.EPUB.name,
            format = ContentFormat.EPUB,
            relation = AcquisitionRelation.ACQUIRE,
            sizeBytes = size,
        )
        scope.launch {
            container.downloadRepository.enqueue(d.copy(acquisitions = listOf(acquisition), fileSizeBytes = size))
        }
    }

    /** issue #495 — "Read along": opens the reader on the narrated EPUB, narration starting. */
    fun readAlong(detail: BookDetail, onOpenReader: OnOpenReader) {
        PendingReadAlong.set(detail.summary.serverId, detail.summary.id)
        resolveReaderLaunch(detail, detail.summary.serverId, detail.summary.id, onOpenReader)
    }

    fun onRemoveDownload() {
        scope.launch { container.downloadRepository.remove(serverId, shownId) }
    }

    /** issue #259 — whether this device can save a copy of a book file for use outside the
     *  app (Android; see [net.dexxicon.reader.shared.di.BookFileWriter]). */
    val canSaveCopy: Boolean get() = container.bookFileWriter != null

    var savingCopy by mutableStateOf(false)
        private set

    /** issue #259 — a one-off result for Book Detail's snackbar; cleared once shown. */
    var message by mutableStateOf<String?>(null)
        private set

    fun messageShown() {
        message = null
    }

    /** Where the copy button saves to, for its label — "Downloads" or the picked folder's name. */
    val saveCopyDestination: StateFlow<String> = container.appPreferences.preferences
        .map { it.saveCopiesFolderName ?: "Downloads" }
        .stateIn(scope, SharingStarted.WhileSubscribed(5_000), "Downloads")

    /** issue #259 — saves a copy of the book file to Downloads (or the folder chosen in
     *  Settings). Separate from [onDownload], which keeps the app's own offline copy. */
    fun saveCopy() {
        val d = detail ?: return
        if (savingCopy) return
        savingCopy = true
        scope.launch {
            message = when (val result = container.saveBookToDevice(d, serverId, shownId)) {
                is Outcome.Success -> "Saved “${result.value.fileName}” to ${result.value.location}"
                is Outcome.Failure -> result.error.message ?: "Couldn't save a copy"
            }
            savingCopy = false
        }
    }

    fun setReadingStatus(status: ReadingStatus) {
        val pairs = shownCopies()
        container.bookActions.setReadingStatus(pairs, status)
        detail = detail?.copy(readingStatus = status)
    }

    /** Sets the current user's own 1–5 star rating (issue #264) — same optimistic-update
     *  shape as [setReadingStatus]. */
    fun setRating(rating: Int) {
        val pairs = shownCopies()
        container.bookActions.setRating(pairs, rating)
        detail = detail?.copy(rating = rating)
    }

    /** Whether the offline/download button should show at all — [DownloadRepository
     * .supportsDownloads][net.dexxicon.reader.core.data.download.DownloadRepository.supportsDownloads],
     * not "which app launched this screen" (native `:app` and `:shared` resolve to the same
     * real implementation on Android). */
    val supportsDownloads: Boolean get() = container.downloadRepository.supportsDownloads

    /** Resolves [detail] into an [OnOpenReader] call for [serverId]/[bookId] — see
     * [net.dexxicon.reader.shared.openReader]'s own doc comment (shared with Home's
     * "Continue reading/listening" shelves, issue #130). */
    fun resolveReaderLaunch(
        detail: BookDetail,
        serverId: String,
        bookId: String,
        onOpenReader: OnOpenReader,
    ) {
        // issue #250: openReader() became a suspend fun (it now checks
        // DownloadRepository.localFile()) -- this UI click callback isn't itself a coroutine.
        val id = if (serverId == this.serverId && bookId == this.bookId) shownId else bookId
        scope.launch { container.openReader(detail, serverId, id, onOpenReader) }
    }
}

/**
 * issue #642 — whether pulling down to try again could fix a book page's error. A WebDAV folder
 * found to hold separate books can't: its files are listed one by one from now on.
 */
internal fun retryHelps(error: DexxiconError): Boolean = error.message != WebDavCatalogSource.SEPARATE_BOOKS

/** issue #784 — an issue's "More issues" shelf: [issues] in shelf order, [next] the one after it, [total] in the magazine. */
data class MoreIssues(val issues: List<IssueEntry>, val next: IssueEntry?, val total: Int)

/** issue #784 — the shelf for [bookId] among [all] (date order): the next issue, then the earlier ones newest first, then later ones. */
internal fun moreIssuesOf(all: List<IssueEntry>, bookId: String, shown: Int = 10): MoreIssues? {
    val at = all.indexOfFirst { it.bookId == bookId }
    if (at < 0 || all.size < 2) return null
    // As at the end of an issue: after a dated one, the next is the next dated one.
    val current = all[at]
    val sequence = if (current.issue.date != null) all.filter { it.issue.date != null } else all
    val next = sequence.getOrNull(sequence.indexOf(current) + 1)
    val earlier = all.take(at).asReversed()
    val later = all.drop(at + 1).filter { it != next }
    return MoreIssues((listOfNotNull(next) + earlier + later).take(shown), next, all.size)
}

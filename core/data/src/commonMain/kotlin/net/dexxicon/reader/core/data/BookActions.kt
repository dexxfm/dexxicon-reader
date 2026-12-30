package net.dexxicon.reader.core.data

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import net.dexxicon.reader.core.common.Logger
import net.dexxicon.reader.core.common.Outcome
import net.dexxicon.reader.core.data.download.DownloadRepository
import net.dexxicon.reader.core.data.hardcover.HardcoverSync
import net.dexxicon.reader.core.data.sites.SiteListener
import net.dexxicon.reader.core.data.sync.NativeProgressSync
import net.dexxicon.reader.core.model.BookDetail
import net.dexxicon.reader.core.model.BookReview
import net.dexxicon.reader.core.model.ContentFormat
import net.dexxicon.reader.core.model.DownloadStatus
import net.dexxicon.reader.core.model.ReadingProgress
import net.dexxicon.reader.core.model.ReadingStatus

/**
 * The item-level actions offered by the long-press menu on a book: set reading status,
 * mark read/unread and download/remove. Runs on the application scope so an action started
 * from a card that the user then navigates away from still completes.
 *
 * Phase 4 restructure (issue #126) — moved to commonMain; see
 * [net.dexxicon.reader.core.data.sync.NativeProgressSync]'s doc comment for the
 * `@Inject`/`@Singleton` -> `:app`-hosted `@Provides` reasoning.
 */
class BookActions(
    private val catalogRepository: CatalogRepository,
    private val downloadRepository: DownloadRepository,
    private val progressRepository: ReadingProgressRepository,
    private val serverRepository: ServerRepository,
    private val nativeProgressSync: NativeProgressSync,
    private val scope: CoroutineScope,
    /** issue #551 — the time a review is saved at, in epoch milliseconds. */
    private val now: () -> Long = ::nowMillis,
    /** issue #568 — sends the same changes on to Hardcover, when connected. */
    private val hardcover: HardcoverSync? = null,
    /** issues #585, #587 — MyAnimeList and Metron hear the same changes. */
    private val sites: List<SiteListener> = emptyList(),
    /** issue #932 — the format a book opens in. */
    private val formats: BookFormatChoices? = null,
) {
    /** issue #551 — see [ReviewEdit]; keyed by "serverId::bookId". */
    private val reviewEdits = MutableStateFlow<Map<String, ReviewEdit>>(emptyMap())

    /** issue #551 — the review and rating last saved here for this book, if any. */
    fun reviewEdit(serverId: String, bookId: String): Flow<ReviewEdit?> =
        reviewEdits.map { it[reviewKey(serverId, bookId)] }.distinctUntilChanged()

    /**
     * issue #551 — saves your review of a book ([text] null deletes it) and, when [rating] isn't
     * null, your rating with it, behind the editor's one Save. The review goes first: if the
     * server turns it down, nothing else is sent and the failure comes back. Runs on the
     * application scope, so leaving the editor mid-save doesn't cut it off.
     */
    suspend fun saveReview(serverId: String, bookId: String, text: String?, rating: Int?): Result<Unit> =
        scope.async {
            val server = serverRepository.get(serverId)
                ?: return@async Result.failure(IllegalStateException("This server isn't set up any more"))
            nativeProgressSync.pushReview(server, bookId, text).onSuccess {
                if (rating != null) nativeProgressSync.pushRating(server, bookId, rating)
                val edit = ReviewEdit(review = text?.let { BookReview(it, now()) }, rating = rating)
                reviewEdits.update { it + (reviewKey(serverId, bookId) to edit) }
                hardcover?.onReview(serverId, bookId, text, rating)
            }
        }.await()

    /**
     * Set the server's per-user reading status. **Read** / **Unread** also nudge the
     * reading percentage to 100 % / 0 % so the position and the status attribute agree.
     */
    fun setReadingStatus(serverId: String, bookId: String, status: ReadingStatus) =
        setReadingStatus(listOf(serverId to bookId), status)

    /**
     * Set the status on **every** copy of a book — for the merged Browse entry, where the
     * same title lives on more than one server, so the servers don't disagree.
     * [copies] is `(serverId, bookId)` pairs.
     */
    fun setReadingStatus(copies: List<Pair<String, String>>, status: ReadingStatus, toSites: Boolean = true) {
        hardcover?.onStatus(copies, status)
        if (toSites) sites.forEach { it.onStatus(copies, status) }
        scope.launch {
            copies.distinct().forEach { (serverId, bookId) ->
                val server = serverRepository.get(serverId) ?: return@forEach
                runCatching { nativeProgressSync.pushStatus(server, bookId, status) }
                    .onFailure { Logger.w("BookActions", "set status failed: ${it.message}") }
                when (status) {
                    ReadingStatus.READ -> pushProgress(serverId, bookId, 1.0)
                    ReadingStatus.UNREAD -> pushProgress(serverId, bookId, 0.0)
                    else -> {}
                }
            }
        }
    }

    /** Set the server's per-user 1–5 star rating (issue #264). */
    fun setRating(serverId: String, bookId: String, rating: Int) =
        setRating(listOf(serverId to bookId), rating)

    /** Set the rating on **every** copy of a book — same reasoning as [setReadingStatus]'s
     *  multi-copy overload: a merged Browse entry shouldn't have servers disagree. */
    fun setRating(copies: List<Pair<String, String>>, rating: Int, toSites: Boolean = true) {
        hardcover?.onRating(copies, rating)
        if (toSites) sites.forEach { it.onRating(copies, rating) }
        scope.launch {
            copies.distinct().forEach { (serverId, bookId) ->
                val server = serverRepository.get(serverId) ?: return@forEach
                runCatching { nativeProgressSync.pushRating(server, bookId, rating) }
                    .onFailure { Logger.w("BookActions", "set rating failed: ${it.message}") }
            }
        }
    }

    /**
     * issue #783 — stars the server set itself (from CAWPILE scores): Hardcover and the reading
     * sites hear them as they would a tap on the stars; the server isn't sent them again.
     */
    fun ratedOnServer(copies: List<Pair<String, String>>, rating: Int) {
        hardcover?.onRating(copies, rating)
        sites.forEach { it.onRating(copies, rating) }
    }

    /** "Mark as finished" / "Mark as unread" — the quick toggle; also sets the status. */
    fun markFinished(serverId: String, bookId: String, finished: Boolean, toSites: Boolean = true) =
        setReadingStatus(listOf(serverId to bookId), if (finished) ReadingStatus.READ else ReadingStatus.UNREAD, toSites)

    /**
     * issues #585, #587 — the reading sites (MyAnimeList, Metron) that hear about changes here;
     * the end-of-book page holds its own changes back and tells the ones left switched on.
     */
    val readingSites: List<SiteListener> get() = sites

    fun markFinished(copies: List<Pair<String, String>>, finished: Boolean) =
        setReadingStatus(copies, if (finished) ReadingStatus.READ else ReadingStatus.UNREAD)

    /**
     * issue #583 — Undo for "Marked as Read" at the end of a book: puts back the [status] the
     * book had (Reading when the server had none) and the [percent] it was at.
     */
    fun undoFinished(serverId: String, bookId: String, status: ReadingStatus?, percent: Double?) {
        val before = status ?: ReadingStatus.READING
        hardcover?.onStatus(listOf(serverId to bookId), before)
        scope.launch {
            val server = serverRepository.get(serverId) ?: return@launch
            runCatching { nativeProgressSync.pushStatus(server, bookId, before) }
                .onFailure { Logger.w("BookActions", "undo finished failed: ${it.message}") }
            if (percent != null) pushProgress(serverId, bookId, percent)
        }
    }

    /**
     * issue #784 — the end of a magazine issue: its [status] (Read, or what Undo puts back) and
     * [percent] go to its own server only. Hardcover and the reading sites don't list magazines,
     * so they're told nothing.
     */
    fun setIssueStatus(serverId: String, bookId: String, status: ReadingStatus, percent: Double?) {
        scope.launch {
            val server = serverRepository.get(serverId) ?: return@launch
            runCatching { nativeProgressSync.pushStatus(server, bookId, status) }
                .onFailure { Logger.w("BookActions", "issue status failed: ${it.message}") }
            if (percent != null) pushProgress(serverId, bookId, percent)
        }
    }

    /** issue #784 — an issue's optional stars, kept on its own server only (see [setIssueStatus]). */
    fun rateIssue(serverId: String, bookId: String, rating: Int) {
        scope.launch {
            val server = serverRepository.get(serverId) ?: return@launch
            runCatching { nativeProgressSync.pushRating(server, bookId, rating) }
                .onFailure { Logger.w("BookActions", "issue rating failed: ${it.message}") }
        }
    }

    private val lastPageFinishes = LastPageFinishes(scope)

    /** issue #792 — books opened in a reader that are magazine issues (BookOrbit 3.13.0), by "serverId::bookId". */
    private val openedIssues = MutableStateFlow<Set<String>>(emptySet())

    /**
     * issue #792 — whether the book open in a reader is a magazine issue, known from its opening
     * ([noteOpened]): its last page then leads to its own What's next, not the page between issues.
     */
    fun isMagazineIssue(serverId: String, bookId: String): Boolean = reviewKey(serverId, bookId) in openedIssues.value

    /**
     * issue #656 — reaching a comic's last page marks it Read, on both platforms. The reader
     * saves the place itself (the last page, as finished); this sends the status, held back from
     * the reading sites as the end pages do. [place] is where Undo puts it back: the start of the
     * last page. Nothing when the server keeps no status or the comic is Read already.
     */
    fun finishAtLastPage(serverId: String, bookId: String, place: Double) =
        lastPageFinishes.start(reviewKey(serverId, bookId)) {
            val server = serverRepository.get(serverId) ?: return@start null
            if (ReadingStatus.READ !in server.type.readingStatuses) return@start null
            val detail = detailOf(serverId, bookId) ?: return@start null
            if (detail.readingStatus == ReadingStatus.READ) return@start null
            // issue #792 — a magazine issue's Read stays on its own server (as at its end page, #784).
            if (tellsOthersOfFinish(detail, isMagazineIssue(serverId, bookId))) {
                hardcover?.onStatus(listOf(serverId to bookId), ReadingStatus.READ)
            }
            runCatching { nativeProgressSync.pushStatus(server, bookId, ReadingStatus.READ) }
                .onFailure { Logger.w("BookActions", "last page read failed: ${it.message}") }
            FinishedBefore(detail.readingStatus, place, detail)
        }

    /**
     * issue #656 — the mark [finishAtLastPage] made, once: the page between issues and the
     * end-of-book page show it as theirs (Marked as Read, with Undo) instead of marking again.
     */
    suspend fun takeLastPageFinish(serverId: String, bookId: String): FinishedBefore? =
        lastPageFinishes.take(reviewKey(serverId, bookId))

    /**
     * issue #656 — swiped past a comic's last page: the page between issues or the end-of-book
     * page follows and takes the mark, so closing the reader doesn't tell the reading sites too.
     */
    fun lastPageHandedOver(serverId: String, bookId: String) =
        lastPageFinishes.handOver(reviewKey(serverId, bookId))

    /**
     * issue #656 — a comic's reader closed. When it marked the comic Read on the last page and no
     * end page follows, the reading sites (MyAnimeList, AniList, Metron) hear it now, the way those
     * pages tell them on leaving; once, and never on top of a page that took the mark.
     */
    fun comicReaderClosed(serverId: String, bookId: String) {
        scope.launch { lastPageFinishes.tellSitesOnClose(serverId, bookId, sites) }
    }

    /**
     * issue #656 — once, after the update: comics saved as 100% at their last page before both
     * platforms counted pages the same, and not marked Read, go back to the start of their last
     * page, and servers that keep a percent are sent the corrected place, as any saved place is
     * (see [sendsCorrectedComicEnd]). True when every such comic was settled (a server that
     * couldn't be asked leaves its comics for the next time).
     */
    suspend fun correctOldComicEnds(): Boolean =
        correctComicEnds(
            rows = progressRepository.observeAll().first().values,
            serverOf = { serverRepository.get(it) },
            detailOf = { serverId, bookId -> detailOf(serverId, bookId) },
        ) { row, place, lastPage, send -> progressRepository.correctComicPlace(row.serverId, row.bookId, place, lastPage, send) }

    /**
     * Queue an offline copy, or remove one — [currentStatus] `null` means not downloaded.
     *
     * issue #932 — a book in several formats is kept in the one it opens in. A list that shows a
     * book once whatever its format ([everyFormat]) removes all that are kept.
     */
    fun downloadOrRemove(serverId: String, bookId: String, currentStatus: DownloadStatus?, everyFormat: Boolean = false) {
        scope.launch {
            if (currentStatus == null) {
                detailOf(serverId, bookId)?.let { downloadRepository.enqueue(formats?.open(it) ?: it) }
            } else if (everyFormat && formats != null) {
                formats.downloadIds(serverId, bookId).forEach { downloadRepository.remove(serverId, it) }
            } else {
                downloadRepository.remove(serverId, bookId)
            }
        }
    }

    /**
     * Records a metadata snapshot (title/author/cover) for [serverId]/[bookId] right as a
     * reader opens it, so the book can show up on the Library's "Continue" shelves even
     * before any real position is saved. Fire-and-forget, same shape as every other public
     * method here — called once from [net.dexxicon.reader.shared.openReader] (issue #183) so
     * every platform/format gets this for free, instead of each native reader recording it
     * itself (Android's EPUB reader already does via `ReaderLocatorStore.noteOpened`; this
     * is what lets iOS's readers, which have no equivalent of their own yet, get it too).
     */
    fun noteOpened(serverId: String, bookId: String, detail: BookDetail): Job {
        val key = reviewKey(serverId, bookId)
        openedIssues.update { if (detail.summary.issue != null) it + key else it - key }
        return scope.launch {
            val s = detail.summary
            progressRepository.save(
                ReadingProgress(
                    serverId = serverId,
                    bookId = bookId,
                    format = s.format,
                    title = s.title,
                    author = s.authorLine.takeIf { it.isNotBlank() },
                    coverUrl = s.coverUrl,
                    digestUrl = detail.primaryAcquisition?.href,
                    series = s.series,
                    seriesIndex = s.seriesIndex,
                ),
            )
        }
    }

    private suspend fun pushProgress(serverId: String, bookId: String, percent: Double) {
        val detail = detailOf(serverId, bookId) ?: return
        val s = detail.summary
        progressRepository.save(
            ReadingProgress(
                serverId = serverId,
                bookId = bookId,
                percent = percent,
                // issue #216 follow-up — save() merges a null locator with whatever the row
                // already had, so a bare percent=0.0 here left the *position* untouched: for
                // BookOrbit audiobooks specifically, whose playback-state API has no
                // percentage field at all, positionMs is the only thing that actually reaches
                // the server — meaning "mark as unread" silently did nothing server-side for
                // any book that already had real progress (the normal case). Explicitly
                // zeroing the locator only for that reset case (format+percent both known,
                // narrowly scoped rather than reworking save()'s merge semantics generally).
                locator = "{\"position\":0}".takeIf { s.format == ContentFormat.AUDIOBOOK && percent == 0.0 },
                format = s.format,
                title = s.title,
                author = s.authorLine.takeIf { it.isNotBlank() },
                coverUrl = s.coverUrl,
                digestUrl = detail.primaryAcquisition?.href,
                series = s.series,
                seriesIndex = s.seriesIndex,
            ),
            // issue #822 — set by hand, so it's saved on a book on Peek too.
            chosenByHand = true,
        )
    }

    private suspend fun detailOf(serverId: String, bookId: String): BookDetail? =
        (catalogRepository.detail(serverId, bookId) as? Outcome.Success)?.value
}

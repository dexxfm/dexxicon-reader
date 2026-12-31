package net.dexxicon.reader.shared

import net.dexxicon.reader.core.common.currentTimeMillis
import net.dexxicon.reader.core.model.AudioTrack
import net.dexxicon.reader.core.model.DownloadStatus
import net.dexxicon.reader.core.common.Outcome
import net.dexxicon.reader.core.data.PendingBookDetail
import net.dexxicon.reader.core.common.trace.OpenBookTrace
import net.dexxicon.reader.core.common.DexxiconError
import kotlinx.coroutines.withTimeoutOrNull
import io.ktor.http.Url
import net.dexxicon.reader.core.model.Acquisition
import net.dexxicon.reader.core.model.AcquisitionRelation
import net.dexxicon.reader.core.model.AudiobookInfo
import net.dexxicon.reader.core.model.BookDetail
import net.dexxicon.reader.core.model.BookSummary
import net.dexxicon.reader.core.model.Chapter
import net.dexxicon.reader.core.model.ContentFormat
import net.dexxicon.reader.core.model.Download
import net.dexxicon.reader.core.model.FormatCopy
import net.dexxicon.reader.core.model.fileExtension
import net.dexxicon.reader.core.data.PendingReadAlong
import net.dexxicon.reader.core.data.canonicalBookFileUrl
import net.dexxicon.reader.shared.di.AppContainer

/**
 * Hand-off point from `:shared`'s Compose UI to a genuinely native, per-platform reading
 * screen (issue #99 — see the "iOS Reading Support" proposal for why: no KMP reading engine
 * fits what this app already depends on, so reading is native Swift on iOS, using Readium's
 * own Swift Toolkit, while Android keeps its existing, untouched native reader stack).
 *
 * Plain data crosses this boundary — [url] and [authHeader] are already resolved (via
 * [net.dexxicon.reader.shared.di.AppContainer.authHeaderProvider]) by the caller, so the
 * platform side never needs to reach back into `:shared`'s auth/network layer just to open a
 * book. [authHeader] is null when the acquisition needs no `Authorization` header at all (an
 * open-access acquisition, or a server type
 * [net.dexxicon.reader.core.network.AuthHeaderProvider] doesn't recognize).
 *
 * This is a plain Kotlin function type, not an interop object, and deliberately so: Kotlin/
 * Native can't call arbitrary third-party Swift code directly — only Objective-C/C, per
 * Kotlin's own interop docs — so a Swift-side reader can't be instantiated *from* Kotlin
 * without a real `@objc` + cinterop bridge. The natural, already-supported direction is the
 * other way: Swift implements this closure when it constructs `MainViewController`, exactly
 * like every other callback (`onOpenBook`, `onBack`, …) already crossing into this shared UI
 * — and, once invoked, Swift's own `UINavigationController` pushes a fully native screen,
 * entirely outside Compose's render tree.
 *
 * [isManga] (issue #108) mirrors Android's `ComicReaderViewModel.mangaGenre`: true when the
 * book's own genre/category tags mention "manga", so the platform reader can pick the right
 * reading direction (and, on iOS, which edge means "next page") without needing its own path
 * back into `:shared`'s catalog data just to check a genre tag.
 *
 * [title] (issue #183 Phase 4) exists only because the comic reader's chrome needs *some*
 * title to put in its top bar and, unlike EPUB/PDF, a CBZ has no embedded metadata of its own
 * to read it from (Readium's `Publication.metadata.title` is what those two use instead) —
 * every other format already gets a title from the file it opens, so this is otherwise unused.
 *
 * [audiobook] (issue #114) is non-null only for [ContentFormat.AUDIOBOOK] — bundled into one
 * small data class rather than four more positional parameters most other formats would never
 * use, the same reasoning [AudiobookLaunchInfo] itself documents.
 */
typealias OnOpenReader = (
    serverId: String,
    bookId: String,
    format: ContentFormat,
    url: String,
    authHeader: String?,
    isManga: Boolean,
    title: String,
    audiobook: AudiobookLaunchInfo?,
) -> Unit

/**
 * Metadata iOS's native audiobook player needs that no other reader does — Now Playing
 * info (title/author/cover) and chapter navigation — grouped here instead of growing
 * [OnOpenReader]'s own parameter list with fields only one format ever reads. Mirrors exactly
 * what Android's `PlayerViewModel.load()` already resolves from the same `BookDetail`/
 * `BookDetail.audio`, so both platforms start a book with identical metadata.
 */
data class AudiobookLaunchInfo(
    val title: String,
    val author: String?,
    val narrator: String?,
    val coverUrl: String?,
    val durationMs: Long,
    val chapters: List<Chapter>,
    /** issue #352 — the files of a multi-file book, in order; empty for a single file. */
    val tracks: List<AudioTrack> = emptyList(),
)

/**
 * Resolves [detail] into an [OnOpenReader] call — the acquisition URL, a fresh auth header
 * (via [AppContainer.authHeaderProvider]), the manga-genre check, and (audiobooks only) the
 * launch metadata [AudiobookLaunchInfo] needs. One implementation shared by every tap-to-read
 * site (Stage B's Book Detail "Read"/"Play" button, Stage C's Home "Continue reading/listening"
 * shelves) rather than each resolving the same three things inline — [serverId]/[bookId] are
 * taken separately from [detail] since a merged-copies tap (Book Detail's multi-server picker)
 * launches a specific copy while [detail]'s own acquisition/category/audio data is shared
 * across every copy of the same title.
 */
suspend fun AppContainer.openReader(
    detail: BookDetail,
    serverId: String,
    bookId: String,
    onOpenReader: OnOpenReader,
) {
    val acquisition = detail.acquisitions.firstOrNull { it.format == detail.summary.format }
        ?: detail.primaryAcquisition
        ?: return
    OpenBookTrace.opening()
    // Saved before the reader opens: it compares the server's place with this row (issue #707).
    bookActions.noteOpened(serverId, bookId, detail).join()
    PendingBookDetail.set(serverId, bookId, detail)
    // issue #408 — towards asking for a store rating.
    appPreferences.noteBookOpened("$serverId::$bookId", currentTimeMillis())
    // issue #349 — iOS's comic pager asks for this by book (see comicPageStreamTemplate).
    rememberPageStream(serverId, bookId, detail.pageStream)
    // issue #250: prefer a downloaded copy's local file over the remote acquisition URL —
    // unlike Android (whose native reader ViewModels ignore this [url] entirely and always
    // re-resolve their own local-vs-remote source independently — see PlayerViewModel's own
    // doc comment on why #246/#247 needed a Kotlin-side fix there instead), iOS's Swift
    // readers (EpubReaderViewController/PdfReaderViewController/ComicPagerViewController/
    // AudiobookPlaybackController) all use exactly the [url] this function hands them, with
    // no independent local-file check of their own — so *this* is the one place that needs
    // to prefer local for iOS to ever play/read offline at all. A `file://` URL is the
    // portable way to say "local" across this boundary: Readium's streamer already accepts
    // one transparently for EPUB/PDF/comic; AudiobookPlaybackController needed a matching
    // Swift-side fix (skip the remote-only AudiobookStreamLoader for a file:// digestUrl).
    val keptFile = downloadRepository.localFile(serverId, bookId)
    // issue #495 — "Read along" reads the EPUB that has the narration: a kept copy of another
    // of the book's files is passed over for it. iOS reads a whole EPUB before showing it, so
    // it fetches the narrated EPUB without its audio, which streams from the server instead.
    val readAlong = detail.readAlong?.takeIf { detail.summary.format == ContentFormat.EPUB }
    val wantsReadAlong = readAlong != null && PendingReadAlong.isSet(serverId, bookId)
    val localFile = keptFile?.takeUnless {
        wantsReadAlong && canonicalBookFileUrl(downloadRepository.get(serverId, bookId)?.sourceUrl) != readAlong.href
    }
    val remoteHref = when {
        // issue #529 — a book's own narration is inside the read-along EPUB: that file it is.
        readAlong != null && readAlong.embedded && wantsReadAlong -> readAlong.href
        readAlong != null && !readAlong.embedded && (wantsReadAlong || acquisition.href == readAlong.href) -> readAlong.textOnlyHref
        else -> acquisition.href
    }
    // issue #674 — a downloaded audiobook kept as several files plays from them.
    val keptTracks = if (detail.summary.format == ContentFormat.AUDIOBOOK) downloadRepository.localTracks(serverId, bookId) else null
    val keptChapters = keptTracks?.let { downloadRepository.get(serverId, bookId)?.chapters }.orEmpty()
    val url = keptTracks?.first()?.url ?: localFile?.let { "file://$it" } ?: remoteHref
    val header = if (localFile != null || keptTracks != null) null else authHeaderProvider.freshAuthHeader(Url(remoteHref))
    // issue #108 — same genre-tag check as Android's ComicReaderViewModel.mangaGenre.
    val isManga = detail.categories.any { it.contains("manga", ignoreCase = true) }
    // issue #114 — same metadata Android's PlayerViewModel.load() resolves from this exact
    // BookDetail/BookDetail.audio.
    val audiobook = audiobookLaunchInfo(detail, localFile != null, keptTracks, keptChapters)
    onOpenReader(serverId, bookId, detail.summary.format, url, header, isManga, detail.summary.title, audiobook)
}

/** [detail] as iOS's player takes it, for a copy kept as one file ([hasLocalFile]), as several
 *  ([keptTracks], with their [keptChapters]), or not at all. Null when it isn't an audiobook. */
private fun audiobookLaunchInfo(
    detail: BookDetail,
    hasLocalFile: Boolean,
    keptTracks: List<AudioTrack>?,
    keptChapters: List<Chapter>,
): AudiobookLaunchInfo? = detail.audio
    ?.takeIf { detail.summary.format == ContentFormat.AUDIOBOOK }
    ?.let {
        AudiobookLaunchInfo(
            title = detail.summary.title,
            author = detail.summary.authorLine.takeIf { it.isNotBlank() },
            narrator = detail.narratorLine.takeIf { it.isNotBlank() },
            coverUrl = detail.summary.coverUrl,
            durationMs = keptTracks?.sumOf { t -> t.durationMs }?.takeIf { ms -> ms > 0 } ?: it.durationMs,
            chapters = keptChapters.ifEmpty { it.chapters },
            tracks = keptTracks ?: if (hasLocalFile) emptyList() else it.tracks,
        )
    }

/**
 * issue #738 — the server's details (chapters, narrator) for a downloaded audiobook that
 * [openReader] has just opened from what its download remembers. Null when it was opened with them
 * already, or the server can't give them.
 */
suspend fun AppContainer.lateAudiobookInfo(serverId: String, bookId: String): AudiobookLaunchInfo? {
    if (PendingBookDetail.take(serverId, bookId)?.detail != null) return null
    val detail = (catalogRepository.detail(serverId, bookId) as? Outcome.Success)?.value ?: return null
    return audiobookLaunchInfo(
        detail,
        hasLocalFile = downloadRepository.localFile(serverId, bookId) != null,
        keptTracks = downloadRepository.localTracks(serverId, bookId),
        keptChapters = downloadRepository.get(serverId, bookId)?.chapters.orEmpty(),
    )
}

/** What [detailForOpening] found: the server's answer, and the detail to open the book with. */
data class DetailForOpening(
    /** The server's own answer — a Network failure if it didn't answer in time. */
    val result: Outcome<BookDetail>,
    /** The server's detail, else the downloaded copy's; null when neither is available. */
    val detail: BookDetail?,
)

/**
 * A book's detail for opening it: the server's when it answers, else what a downloaded copy
 * remembers ([toBookDetail]). Issue #337 — a downloaded book used to wait for the server
 * request to fail first, which against an unreachable server meant every network timeout in
 * the chain (a re-auth attempt, then the request itself) before anything played. With a local
 * copy on hand, the server gets [LOCAL_COPY_PATIENCE_MS]; without one there's nothing else to
 * open, so it gets as long as it takes.
 */
suspend fun AppContainer.detailForOpening(serverId: String, bookId: String): DetailForOpening {
    val local = downloadRepository.get(serverId, bookId)?.takeIf { it.status == DownloadStatus.DONE }
    val result = OpenBookTrace.step(OpenBookTrace.DETAIL) {
        if (local == null) {
            catalogRepository.detail(serverId, bookId)
        } else {
            withTimeoutOrNull(LOCAL_COPY_PATIENCE_MS) { catalogRepository.detail(serverId, bookId) }
                ?: Outcome.Failure(DexxiconError.Network("The server didn't answer"))
        }
    }
    return DetailForOpening(result, (result as? Outcome.Success)?.value ?: local?.toBookDetail())
}

/**
 * issue #707 — the detail to start reading a book with. A downloaded EPUB or PDF opens from what
 * the download remembers, at once: the server has nothing to add that can't come once the book is
 * up. So does an audiobook (issue #738): its player asks for the chapters once it plays. A comic
 * still asks first (which way it reads depends on its genres), within [LOCAL_COPY_PATIENCE_MS].
 */
suspend fun AppContainer.detailForReading(serverId: String, bookId: String): DetailForOpening {
    val local = downloadRepository.get(serverId, bookId)
    if (local?.opensWithoutServer() != true) return detailForOpening(serverId, bookId)
    if (downloadRepository.localFile(serverId, bookId) == null && downloadRepository.localTracks(serverId, bookId) == null) {
        return detailForOpening(serverId, bookId)
    }
    val detail = local.toBookDetail()
    return DetailForOpening(Outcome.Success(detail), detail)
}

/**
 * issue #932 — [bookId]'s detail in the format it opens in (see
 * [net.dexxicon.reader.core.data.BookFormatChoices]), fetched with [open]. [askedId], when given, is
 * the format asked for. The detail's own id names the format: its download and place are kept
 * under it (see [openedId]).
 */
private suspend fun AppContainer.inItsFormat(
    serverId: String,
    bookId: String,
    askedId: String?,
    open: suspend (id: String) -> DetailForOpening,
): DetailForOpening {
    val known = askedId ?: bookFormats.knownId(serverId, bookId)
    var opened = open(known ?: bookId)
    if (known != null && known != bookId && (opened.result as? Outcome.Failure)?.error is DexxiconError.NotFound && opened.detail == null) {
        // The server doesn't have that format any more: the book as it has it.
        opened = open(bookId)
    }
    opened.detail?.let { detail ->
        if (known != null || opened.result !is Outcome.Success) return opened
        val chosen = bookFormats.open(detail)
        return DetailForOpening(Outcome.Success(chosen), chosen)
    }
    // Offline, and that format isn't kept here: another one may be.
    val kept = bookFormats.downloaded(serverId, bookId) ?: return opened
    return DetailForOpening(opened.result, kept.toBookDetail())
}

/** [detailForOpening], in the format the book opens in, or the one [askedId] names (issue #932). */
suspend fun AppContainer.detailInItsFormat(serverId: String, bookId: String, askedId: String? = null): DetailForOpening =
    inItsFormat(serverId, bookId, askedId) { detailForOpening(serverId, it) }

/** Opens [bookId] to read from a list, in the format it opens in (issue #932). */
suspend fun AppContainer.openToRead(serverId: String, bookId: String, onOpenReader: OnOpenReader) {
    val detail = inItsFormat(serverId, bookId, bookId.takeIf(FormatCopy::isCopy)) { detailForReading(serverId, it) }.detail ?: return
    openReader(detail, serverId, openedId(detail, bookId), onOpenReader)
}

/** issue #932 — the id [detail] is read and kept under: its format's, else [bookId]. */
internal fun openedId(detail: BookDetail, bookId: String): String =
    detail.summary.id.takeIf(FormatCopy::isCopy) ?: FormatCopy.wholeId(bookId)

internal fun Download.opensWithoutServer(): Boolean = isComplete && when (format) {
    ContentFormat.EPUB, ContentFormat.PDF -> true
    // issue #620 — converted from the downloaded copy.
    ContentFormat.MOBI, ContentFormat.AZW3, ContentFormat.FB2 -> true
    // The player needs the book's length; the oldest downloads didn't keep it.
    ContentFormat.AUDIOBOOK -> toBookDetail().audio?.durationMs?.let { it > 0L } == true
    else -> false
}

/** How long a downloaded book waits on its server before opening from the local copy. */
const val LOCAL_COPY_PATIENCE_MS = 4_000L

/**
 * Reconstructs a degraded [BookDetail] from a completed [Download] — the offline fallback
 * every tap-to-read site (Home's Continue reading/listening shelves, Library/Books grids,
 * Book Detail's own init) falls back to when a fresh `catalogRepository.detail()` fetch fails.
 * One implementation shared by all of them (issue #250 follow-up — these used to each build a
 * partial [OnOpenReader] call by hand, skipping this and always passing a null `audiobook`,
 * which quietly undid the duration fix below for every entry point except Book Detail's own
 * Play button) rather than each hand-rolling the same mapping and drifting out of sync.
 */
fun Download.toBookDetail(): BookDetail = BookDetail(
    summary = BookSummary(
        id = bookId,
        serverId = serverId,
        title = title,
        authors = authors,
        series = series,
        seriesIndex = seriesIndex,
        coverUrl = coverUrl,
        format = format,
    ),
    fileExtension = parts.firstOrNull()?.fileExtension
        ?: localPath?.takeIf { !isMultiFile }?.substringAfterLast('.', "")?.lowercase()?.takeIf { it.isNotBlank() }
        ?: format.fileExtension,
    fileSizeBytes = totalBytes,
    savedCopy = true,
    // issue #707 — the address it was downloaded from, which is what the server's reading
    // position goes by; the file itself is found by [AppContainer.openReader].
    acquisitions = (canonicalBookFileUrl(sourceUrl) ?: localPath)?.let {
        listOf(
            Acquisition(
                href = it,
                mediaType = format.name,
                format = format,
                relation = AcquisitionRelation.OPEN_ACCESS,
            ),
        )
    } ?: emptyList(),
    // issue #250: without this, iOS's shared player screen refuses to show a resumed
    // position against an unknown (zero) duration — see PlayerScreen.kt's own
    // durationKnown guard — so a downloaded audiobook looked stuck at 0:00 even while
    // genuinely playing. Chapters aren't captured for a download of one file, so chapter
    // navigation stays unavailable offline for it; only duration is needed to unblock the
    // position display. issue #674 — a download of several files keeps its chapters (the
    // files themselves are found by [AppContainer.openReader]).
    audio = (durationMs ?: parts.sumOf { it.durationMs }.takeIf { isMultiFile })
        ?.takeIf { format == ContentFormat.AUDIOBOOK }
        ?.let { AudiobookInfo(durationMs = it, chapters = chapters) },
)

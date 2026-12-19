package net.dexxicon.reader.feature.reader.comic

import net.dexxicon.reader.core.model.AcquisitionRelation
import net.dexxicon.reader.core.reader.RemoteBookCache
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.navigation.toRoute
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import net.dexxicon.reader.core.common.Outcome
import net.dexxicon.reader.core.common.trace.OpenBookTrace
import net.dexxicon.reader.core.data.CatalogRepository
import net.dexxicon.reader.core.data.PeekBooks
import net.dexxicon.reader.shared.reader.ReaderPeek
import net.dexxicon.reader.core.data.aheadOf
import net.dexxicon.reader.core.data.canonicalBookFileUrl
import net.dexxicon.reader.core.data.detailForReader
import net.dexxicon.reader.core.data.OpeningPositionHold
import net.dexxicon.reader.core.data.ReadingProgressRepository
import net.dexxicon.reader.core.data.sync.sessions.ReadingSessions
import net.dexxicon.reader.core.data.sync.sessions.SessionBook
import net.dexxicon.reader.core.data.sync.sessions.SessionPoint
import net.dexxicon.reader.core.data.sync.sessions.pageFraction
import net.dexxicon.reader.core.data.pagePercent
import net.dexxicon.reader.core.data.resumePage
import net.dexxicon.reader.core.data.series.PendingFirstPage
import net.dexxicon.reader.core.data.download.DownloadRepository
import net.dexxicon.reader.core.model.ContentFormat
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import net.dexxicon.reader.core.datastore.ComicPicture
import net.dexxicon.reader.core.datastore.ComicPictureChoice
import net.dexxicon.reader.core.datastore.ComicPictureScope
import kotlinx.coroutines.flow.stateIn
import net.dexxicon.reader.core.reader.ComicArchiveNormalizer
import net.dexxicon.reader.core.reader.PublicationStreamer
import java.io.File
import net.dexxicon.reader.core.reader.ReaderLocatorStore
import net.dexxicon.reader.core.datastore.ReaderDisplayPreferences
import net.dexxicon.reader.core.datastore.ReaderPreferencesStore
import net.dexxicon.reader.feature.reader.comic.navigation.ComicReaderRoute
import org.readium.r2.shared.publication.Locator
import org.readium.r2.shared.publication.Publication
import org.readium.r2.shared.publication.services.positions
import org.readium.r2.shared.util.mediatype.MediaType
import javax.inject.Inject

sealed interface ComicReaderState {
    data object Loading : ComicReaderState
    data class Error(val message: String) : ComicReaderState
    data class Ready(
        val publication: Publication,
        val initialLocator: Locator?,
        /** 1-based resume page, known up front from progress resolution — [initialLocator],
         *  when resuming to a specific page, is built via `Publication.locatorFromLink` from
         *  a bare `Link` and never gets its own `Locator.locations.position` set, so anything
         *  needing the actual page number (issue #188's double-spread pairing) must use this
         *  instead of trying to re-derive it from the locator. */
        val initialPage: Int?,
        val title: String,
        val pageCount: Int,
        val authors: List<String> = emptyList(),
        val series: String? = null,
    ) : ComicReaderState
}

@OptIn(FlowPreview::class)
@HiltViewModel
class ComicReaderViewModel @Inject constructor(
    private val catalogRepository: CatalogRepository,
    private val locatorStore: ReaderLocatorStore,
    private val downloadRepository: DownloadRepository,
    private val streamer: PublicationStreamer,
    private val archiveNormalizer: ComicArchiveNormalizer,
    private val remoteBookCache: RemoteBookCache,
    private val preferencesStore: ReaderPreferencesStore,
    private val progressRepository: ReadingProgressRepository,
    private val readingSessions: ReadingSessions,
    peekBooks: PeekBooks,
    savedStateHandle: SavedStateHandle,
) : ViewModel() {

    private val route = savedStateHandle.toRoute<ComicReaderRoute>()

    /** issue #822 — Peek for this comic. */
    val peek = ReaderPeek.of(route.serverId, route.bookId, audiobook = false, peekBooks, progressRepository, viewModelScope)

    private val _state = MutableStateFlow<ComicReaderState>(ComicReaderState.Loading)
    val state: StateFlow<ComicReaderState> = _state.asStateFlow()

    /** Whether this book's genres/categories (from [load]'s server detail) mention "manga" —
     *  false until detail arrives, and for a fully offline book with no server round-trip. */
    private val mangaGenre = MutableStateFlow(false)

    /** Flipped by [setRightToLeft] for *this* reading session only — takes priority over
     *  genre detection (e.g. a mistagged book) without touching the shared default other
     *  comics fall back on. Cleared on the next book (a new ViewModel), so it can't leak. */
    private val sessionOverride = MutableStateFlow<Boolean?>(null)

    /**
     * Manga (by genre/category tag) reads right-to-left automatically; everything else
     * follows the shared "Right-to-left" default from Settings — unless overridden for this
     * session via [setRightToLeft].
     */
    private val rightToLeft: StateFlow<Boolean> = combine(
        preferencesStore.preferences.map { it.comicRightToLeft },
        mangaGenre,
        sessionOverride,
    ) { globalDefault, isManga, override ->
        override ?: (isManga || globalDefault)
    }.stateIn(viewModelScope, SharingStarted.Eagerly, false)

    /** The persisted preferences, with [comicRightToLeft][ReaderDisplayPreferences
     *  .comicRightToLeft] replaced by [rightToLeft]'s own genre/session-aware computation —
     *  everything the shared chrome's settings sheet needs from one place, mirroring PDF's own
     *  `readerPreferences.preferences` shape one level up (this ViewModel already existed
     *  before Phase 4 and owns its own store access, unlike the two Phase 2/3 readers, which
     *  read `AppContainer.readerPreferences` directly). */
    val preferences: StateFlow<ReaderDisplayPreferences> = combine(
        preferencesStore.preferences,
        rightToLeft,
    ) { stored, effectiveRtl -> stored.copy(comicRightToLeft = effectiveRtl) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, ReaderDisplayPreferences())

    /** The shared chrome's settings sheet calls this for every option — [comicRightToLeft]
     *  needs [setRightToLeft]'s special session-override handling; everything else persists
     *  directly. Assumes one field changes per call, same as every other reader's settings
     *  sheet already does (`it.copy(oneField = newValue)`). */
    fun updatePreferences(transform: (ReaderDisplayPreferences) -> ReaderDisplayPreferences) {
        val current = preferences.value
        val updated = transform(current)
        if (updated.comicRightToLeft != current.comicRightToLeft) {
            setRightToLeft(updated.comicRightToLeft)
        } else {
            viewModelScope.launch { preferencesStore.update(transform) }
        }
    }

    /**
     * issue #622 — this comic's picture settings (its own, its series' or all comics'), null
     * until the book has opened and they've been read.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    val picture: StateFlow<ComicPictureChoice?> = _state
        .map { (it as? ComicReaderState.Ready)?.let { ready -> ready.series.orEmpty() } }
        .distinctUntilChanged()
        .flatMapLatest { series ->
            if (series == null) flowOf(null) else preferencesStore.comicPicture(route.serverId, route.bookId, series)
        }
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    fun setPicture(picture: ComicPicture, scope: ComicPictureScope) {
        val series = (state.value as? ComicReaderState.Ready)?.series
        viewModelScope.launch { preferencesStore.setComicPicture(route.serverId, route.bookId, series, picture, scope) }
    }

    fun setRightToLeft(enabled: Boolean) {
        sessionOverride.value = enabled
        // Also persists as the shared default, same as before — the fallback other
        // (non-manga-tagged) comics use when their own genres don't say either way.
        viewModelScope.launch { preferencesStore.update { it.copy(comicRightToLeft = enabled) } }
    }

    private val locatorUpdates = MutableSharedFlow<Locator>(extraBufferCapacity = 1)
    private var publication: Publication? = null

    /** issue #404 — the page this reader opened at isn't saved until the user moves. */
    private val positionHold = OpeningPositionHold()

    init {
        viewModelScope.launch { load() }
        viewModelScope.launch {
            locatorUpdates.debounce(1_000).collect { locator ->
                val page = locator.locations.position?.toDouble()
                    ?: locator.locations.totalProgression ?: 0.0
                if (!positionHold.shouldSave(locator.href.toString(), page)) return@collect
                locatorStore.save(route.serverId, route.bookId, locator)
            }
        }
    }

    private suspend fun load() {
        // DownloadRepository.localFile returns a plain path (issue #126 — java.io.File isn't
        // portable), so this Android-only caller wraps it back into a File itself.
        val localFile = downloadRepository.localFile(route.serverId, route.bookId)?.let(::File)
        val download = downloadRepository.get(route.serverId, route.bookId)
        val downloadTitle = download?.title
        val detail = catalogRepository.detailForReader(route.serverId, route.bookId, downloaded = localFile != null)
        mangaGenre.value = detail?.categories.orEmpty().any { it.contains("manga", ignoreCase = true) }

        if (localFile == null && detail == null) {
            _state.value = ComicReaderState.Error(
                "Couldn't reach this comic — download it for offline reading",
            )
            return
        }

        val remoteHref: String? = detail?.acquisitions?.firstOrNull { it.format == ContentFormat.COMIC }?.href
            ?: detail?.primaryAcquisition?.href
            ?: canonicalBookFileUrl(download?.sourceUrl)
        // issue #636 — the series stream continued into this issue: page 1, wherever it was left.
        val fromStart = PendingFirstPage.take(route.serverId, route.bookId)
        // issue #707 — the server's place is asked for while the file opens, not after.
        val serverPlace = viewModelScope.async {
            if (fromStart) null else runCatching {
                progressRepository.nativePosition(route.serverId, route.bookId, ContentFormat.COMIC, remoteHref)
            }.getOrNull()
        }
        val pageStream = detail?.pageStream
        val fileTrace = OpenBookTrace.cookieForStep(OpenBookTrace.FILE)
        val opened = if (localFile == null && pageStream != null) {
            // issue #349 — read page by page from the server: there's no single file to open.
            streamer.openPages(pageStream, detail.summary.title)
        } else if (localFile != null) {
            // A downloaded .cbr is repacked to CBZ on first open (no-op for real ZIPs).
            val normalized = runCatching { archiveNormalizer.fromFile(localFile) }.getOrDefault(localFile)
            streamer.open(normalized, MediaType.CBZ)
        } else {
            val acquisition = detail!!.acquisitions.firstOrNull { it.format == ContentFormat.COMIC }
                ?: detail.primaryAcquisition
            if (acquisition == null || acquisition.format != ContentFormat.COMIC) {
                _state.value = ComicReaderState.Error("This book isn't a comic")
                return
            }
            val isRar = detail.fileExtension?.lowercase() in setOf("cbr", "rar") ||
                archiveNormalizer.looksLikeRar(acquisition.href, acquisition.mediaType)
            if (acquisition.relation == AcquisitionRelation.OPEN_ACCESS) {
                // issue #327 — a whole-file source (Komga, which ignores range requests; an OPDS
                // catalog's file): fetch it in full, then open the copy (repacked if it's a CBR).
                val file = runCatching { remoteBookCache.fetch(acquisition.href, if (isRar) "cbr" else "cbz") }.getOrNull()
                    ?.let { runCatching { archiveNormalizer.fromFile(it) }.getOrDefault(it) }
                if (file == null) {
                    _state.value = ComicReaderState.Error("Couldn't download this comic from the server")
                    return
                }
                streamer.open(file, MediaType.CBZ)
            } else if (isRar) {
                // RAR can't be range-streamed — fetch in full, then repack to CBZ.
                val cbz = runCatching { archiveNormalizer.fromUrl(acquisition.href) }.getOrNull()
                if (cbz == null) {
                    _state.value = ComicReaderState.Error("Couldn't unpack this .cbr comic")
                    return
                }
                streamer.open(cbz, MediaType.CBZ)
            } else {
                streamer.open(acquisition.href, MediaType.CBZ)
            }
        }

        OpenBookTrace.endStep(OpenBookTrace.FILE, fileTrace)
        when (opened) {
            is Outcome.Success -> {
                val whereTrace = OpenBookTrace.cookieForStep(OpenBookTrace.POSITION)
                publication = opened.value
                positions = runCatching { opened.value.positions() }.getOrDefault(emptyList())
                val local = locatorStore.initialLocator(route.serverId, route.bookId)
                // If the server (web reader / another device) is further along, open there.
                val remote = serverPlace.await()?.aheadOf(local?.locations?.totalProgression)
                // Resolve whichever page we should resume on to the right image resource — a
                // page-only locator (from a cross-device sync) has no usable href otherwise.
                // issue #521 — the saved page only while it agrees with the row's percent:
                // marked unread, the row is 0% beside its last page, and opens at the first.
                val targetPage = PendingFirstPage.openingPage(
                    continued = fromStart,
                    resumed = remote?.page
                        ?: progressRepository.get(route.serverId, route.bookId).resumePage(opened.value.readingOrder.size),
                )
                val resumeLocator = targetPage
                    ?.let { pg -> opened.value.readingOrder.getOrNull(pg - 1)?.let(opened.value::locatorFromLink) }
                OpenBookTrace.endStep(OpenBookTrace.POSITION, whereTrace)
                OpenBookTrace.fileReady()
                _state.value = ComicReaderState.Ready(
                    publication = opened.value,
                    initialLocator = resumeLocator,
                    initialPage = targetPage,
                    title = detail?.summary?.title ?: downloadTitle ?: "",
                    pageCount = opened.value.readingOrder.size,
                    authors = detail?.summary?.authors ?: download?.authors.orEmpty(),
                    series = detail?.summary?.series ?: download?.series,
                )
                // issue #534 — the reading session starts with the book on screen.
                readingSessions.bookOpened(
                    SessionBook(route.serverId, route.bookId, ContentFormat.COMIC, remoteHref),
                    SessionPoint(targetPage?.let { pageFraction(it, opened.value.readingOrder.size) }, targetPage?.toString()),
                )
                locatorStore.noteOpened(
                    serverId = route.serverId,
                    bookId = route.bookId,
                    title = detail?.summary?.title ?: downloadTitle,
                    author = detail?.summary?.authorLine ?: download?.authorLine,
                    coverUrl = detail?.summary?.coverUrl ?: download?.coverUrl,
                    format = ContentFormat.COMIC,
                    digestUrl = remoteHref,
                )
            }
            is Outcome.Failure ->
                _state.value = ComicReaderState.Error(opened.error.message ?: "Couldn't open this comic")
        }
    }

    /** Readium's position list for the book: one locator per page, the same ones its own image
     *  navigator used to report, so saved positions keep their exact shape (issue #464). */
    private var positions: List<Locator> = emptyList()

    /** issue #307 — the last page the reader reported. This ViewModel outlives an Activity
     *  recreation (e.g. a system dark-mode change), so a re-created reader starts here rather
     *  than back where the book was opened. */
    private var lastPage: Int? = null

    /** Readium's resources aren't read concurrently: page loads take turns. */
    private val readLock = Mutex()

    /** Where a (re-)created reader should start: the last page read, else the book's resume
     *  page. */
    fun resumePage(): Int = lastPage ?: (state.value as? ComicReaderState.Ready)?.initialPage ?: 1

    /** One page's encoded image (1-based), straight from the publication, or null if it can't
     *  be read. */
    suspend fun pageBytes(page: Int): ByteArray? {
        val pub = publication ?: return null
        val link = pub.readingOrder.getOrNull(page - 1) ?: return null
        return withContext(Dispatchers.IO) {
            readLock.withLock {
                val resource = pub.get(link) ?: return@withLock null
                try {
                    resource.read().getOrNull()
                } finally {
                    resource.close()
                }
            }
        }
    }

    /** The reader settled on [page] (1-based): saved, debounced, as that page's locator. */
    fun onPageChanged(page: Int) {
        lastPage = page
        val pub = publication ?: return
        readingSessions.pageTurned(
            route.serverId,
            route.bookId,
            SessionPoint(pageFraction(page, pub.readingOrder.size), page.toString()),
        )
        val locator = positions.getOrNull(page - 1)
            ?: pub.readingOrder.getOrNull(page - 1)?.let(pub::locatorFromLink)?.copyWithLocations(
                position = page,
                totalProgression = pagePercent(page, pub.readingOrder.size),
            )
            ?: return
        locatorUpdates.tryEmit(locator)
    }

    /**
     * issue #656 — the last page reached after moving there: saved at once as the end of the
     * comic, at [page] (the leading page of its spread), so it reopens there. The app marks it
     * Read. Sent through the debounced save too, so an earlier page waiting there can't follow it.
     */
    fun onLastPage(page: Int) {
        lastPage = page
        val pub = publication ?: return
        readingSessions.pageTurned(route.serverId, route.bookId, SessionPoint(pageFraction(page, pub.readingOrder.size), page.toString()))
        val base = positions.getOrNull(page - 1) ?: pub.readingOrder.getOrNull(page - 1)?.let(pub::locatorFromLink) ?: return
        val locator = base.copyWithLocations(position = page, totalProgression = 1.0)
        locatorUpdates.tryEmit(locator)
        viewModelScope.launch { locatorStore.save(route.serverId, route.bookId, locator) }
    }

    override fun onCleared() {
        readingSessions.bookClosed(route.serverId, route.bookId)
        runCatching { publication?.close() }
        publication = null
    }
}

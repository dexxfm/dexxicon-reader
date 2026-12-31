package net.dexxicon.reader.feature.reader.pdf

import net.dexxicon.reader.core.reader.RemoteBookCache
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.navigation.toRoute
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import net.dexxicon.reader.core.common.Outcome
import net.dexxicon.reader.core.common.trace.OpenBookTrace
import net.dexxicon.reader.core.data.BookmarkRepository
import net.dexxicon.reader.core.data.CatalogRepository
import net.dexxicon.reader.core.data.PendingBookDetail
import net.dexxicon.reader.core.data.aheadOf
import net.dexxicon.reader.core.data.canonicalBookFileUrl
import net.dexxicon.reader.core.data.detailForReader
import net.dexxicon.reader.core.data.OpeningPositionHold
import net.dexxicon.reader.core.data.PeekBooks
import net.dexxicon.reader.core.data.ReadingProgressRepository
import net.dexxicon.reader.shared.reader.ReaderPeek
import net.dexxicon.reader.core.data.sync.sessions.ReadingSessions
import net.dexxicon.reader.core.data.sync.sessions.SessionBook
import net.dexxicon.reader.core.data.sync.sessions.SessionPoint
import net.dexxicon.reader.core.data.sync.sessions.pageFraction
import net.dexxicon.reader.core.data.resumePage
import net.dexxicon.reader.core.data.download.DownloadRepository
import net.dexxicon.reader.core.model.Bookmark
import net.dexxicon.reader.core.model.ContentFormat
import net.dexxicon.reader.core.reader.PublicationStreamer
import net.dexxicon.reader.core.datastore.ReaderDisplayPreferences
import java.io.File
import net.dexxicon.reader.core.reader.ReaderLocatorStore
import net.dexxicon.reader.core.datastore.ReaderPreferencesStore
import net.dexxicon.reader.feature.reader.pdf.navigation.PdfReaderRoute
import org.readium.r2.shared.publication.Locator
import org.readium.r2.shared.publication.Publication
import org.readium.r2.shared.util.mediatype.MediaType
import javax.inject.Inject
import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withTimeoutOrNull
import net.dexxicon.reader.core.data.lookup.LanguageChoice
import net.dexxicon.reader.shared.reader.lookup.LookUpBook
import net.dexxicon.reader.shared.reader.lookup.LookUpController
import net.dexxicon.reader.shared.reader.lookup.LookUpPorts
import net.dexxicon.reader.shared.reader.xray.GeminiNano
import net.dexxicon.reader.shared.reader.xray.XRayBuiltIn
import net.dexxicon.reader.shared.reader.xray.XRayController
import net.dexxicon.reader.shared.reader.xray.XRayEngine
import net.dexxicon.reader.shared.reader.xray.XRayLocalAi
import net.dexxicon.reader.shared.reader.xray.XRayPdfText
import net.dexxicon.reader.shared.reader.xray.XRayStore

sealed interface PdfReaderState {
    data object Loading : PdfReaderState
    data class Error(val message: String) : PdfReaderState
    data class Ready(
        val publication: Publication,
        val initialLocator: Locator?,
        val title: String,
        val pageCount: Int,
        val authors: List<String> = emptyList(),
        val series: String? = null,
        /** issue #811, part 4 — the Look up sheet, where an X-Ray card shows. */
        val lookUp: LookUpController? = null,
    ) : PdfReaderState
}

@OptIn(FlowPreview::class)
@HiltViewModel
class PdfReaderViewModel @Inject constructor(
    private val catalogRepository: CatalogRepository,
    private val locatorStore: ReaderLocatorStore,
    private val downloadRepository: DownloadRepository,
    private val streamer: PublicationStreamer,
    private val remoteBookCache: RemoteBookCache,
    private val progressRepository: ReadingProgressRepository,
    private val bookmarkRepository: BookmarkRepository,
    private val readingSessions: ReadingSessions,
    private val lookUpPorts: LookUpPorts,
    @ApplicationContext private val appContext: Context,
    preferencesStore: ReaderPreferencesStore,
    peekBooks: PeekBooks,
    savedStateHandle: SavedStateHandle,
) : ViewModel() {

    private val route = savedStateHandle.toRoute<PdfReaderRoute>()

    /** issue #822 — Peek for this book. */
    val peek = ReaderPeek.of(route.serverId, route.bookId, audiobook = false, peekBooks, progressRepository, viewModelScope)

    /** issue #828 — the server and the book, so the reader remembers which tab its sheet was on. */
    val bookKey: String get() = "${route.serverId}/${route.bookId}"

    private val _state = MutableStateFlow<PdfReaderState>(PdfReaderState.Loading)
    val state: StateFlow<PdfReaderState> = _state.asStateFlow()

    val preferences: StateFlow<ReaderDisplayPreferences> = preferencesStore.preferences
        .stateIn(viewModelScope, SharingStarted.Eagerly, ReaderDisplayPreferences())

    val updatePreferences: (suspend ((ReaderDisplayPreferences) -> ReaderDisplayPreferences) -> Unit) =
        preferencesStore::update

    val bookmarks: StateFlow<List<Bookmark>> =
        bookmarkRepository.observe(route.serverId, route.bookId)
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private val locatorUpdates = MutableSharedFlow<Locator>(extraBufferCapacity = 1)
    private var publication: Publication? = null

    private val _xray = MutableStateFlow<XRayController?>(null)

    /** issue #811, part 4 — X-Ray, once the PDF is known to have text this phone can read; null otherwise. */
    val xray: StateFlow<XRayController?> = _xray.asStateFlow()
    private var pageText: PdfPageText? = null

    /** issue #404 — the page this reader opened at isn't saved until the user moves. */
    private val positionHold = OpeningPositionHold()

    init {
        viewModelScope.launch { load() }
        viewModelScope.launch {
            locatorUpdates.debounce(1_000).collect { locator ->
                val page = locator.locations.position?.toDouble()
                    ?: locator.locations.totalProgression ?: 0.0
                if (!positionHold.shouldSave(locator.href.toString(), page)) return@collect
                locatorStore.save(route.serverId, route.bookId, locator.stampedFixedPdfium())
            }
        }
        viewModelScope.launch {
            runCatching { bookmarkRepository.syncFromServer(route.serverId, route.bookId, ContentFormat.PDF) }
        }
    }

    fun addBookmark(locator: Locator) {
        val page = locator.locations.position
        viewModelScope.launch {
            bookmarkRepository.add(
                serverId = route.serverId,
                bookId = route.bookId,
                locatorJson = locator.stampedFixedPdfium().toJSON().toString(),
                progression = locator.locations.totalProgression
                    ?: locator.locations.progression ?: 0.0,
                title = page?.let { "Page $it" } ?: "Bookmark",
            )
        }
    }

    fun deleteBookmark(id: String) {
        viewModelScope.launch { bookmarkRepository.delete(id) }
    }

    private suspend fun load() {
        // DownloadRepository.localFile returns a plain path (issue #126 — java.io.File isn't
        // portable), so this Android-only caller wraps it back into a File itself.
        val localFile = downloadRepository.localFile(route.serverId, route.bookId)?.let(::File)
        val download = downloadRepository.get(route.serverId, route.bookId)
        val downloadTitle = download?.title
        // issue #707 — a downloaded PDF opens from its copy; nothing it shows needs the server.
        val detail = if (localFile != null) {
            PendingBookDetail.take(route.serverId, route.bookId)?.detail
        } else {
            catalogRepository.detailForReader(route.serverId, route.bookId, downloaded = false)
        }

        if (localFile == null && detail == null) {
            _state.value = PdfReaderState.Error("Couldn't reach this PDF — download it for offline reading")
            return
        }

        val remoteHref: String? = detail?.acquisitions?.firstOrNull { it.format == ContentFormat.PDF }?.href
            ?: detail?.primaryAcquisition?.href
            ?: canonicalBookFileUrl(download?.sourceUrl)
        // issue #707 — the server's place is asked for while the file opens, not after.
        val serverPlace = viewModelScope.async {
            runCatching {
                progressRepository.nativePosition(route.serverId, route.bookId, ContentFormat.PDF, remoteHref)
            }.getOrNull()
        }
        val fileTrace = OpenBookTrace.cookieForStep(OpenBookTrace.FILE)
        var pdfFile: File? = localFile
        val opened = if (localFile != null) {
            streamer.open(localFile, MediaType.PDF)
        } else {
            val acquisition = detail!!.acquisitions.firstOrNull { it.format == ContentFormat.PDF }
                ?: detail.primaryAcquisition
            if (acquisition == null || acquisition.format != ContentFormat.PDF) {
                _state.value = PdfReaderState.Error("This book isn't a PDF")
                return
            }
            // A PDF is read whole before its first page shows. issue #707 — streamed, it was read
            // twice (once to open it, once to draw it), and again at every opening: fetched
            // once into the cache instead, as issue #327 already did for Komga.
            val file = runCatching {
                remoteBookCache.fetch(acquisition.href, "pdf", detail.fileSizeBytes?.takeIf { detail.summary.format == ContentFormat.PDF })
            }.onFailure { if (it is CancellationException) throw it }.getOrNull()
            if (file == null) {
                _state.value = PdfReaderState.Error("Couldn't download this PDF from the server")
                return
            }
            pdfFile = file
            streamer.open(file, MediaType.PDF)
        }

        OpenBookTrace.endStep(OpenBookTrace.FILE, fileTrace)
        when (opened) {
            is Outcome.Success -> {
                val whereTrace = OpenBookTrace.cookieForStep(OpenBookTrace.POSITION)
                publication = opened.value
                // issue #502 — positions and bookmarks saved before Readium 3.4.0 are a page high.
                runCatching {
                    migrateLegacyPdfiumLocators(opened.value, route.serverId, route.bookId, progressRepository, bookmarkRepository)
                }
                val local = locatorStore.initialLocator(route.serverId, route.bookId)
                // If the server (web reader / another device) is further along, open there.
                val remote = serverPlace.await()?.aheadOf(local?.locations?.totalProgression)
                val pageCount = (opened.value.metadata.numberOfPages ?: opened.value.readingOrder.size).coerceAtLeast(1)
                // issue #521 — the saved page only while it agrees with the row's percent:
                // marked unread, the row is 0% beside its last page, and opens at the first.
                val targetPage = remote?.page
                    ?: progressRepository.get(route.serverId, route.bookId).resumePage(pageCount)
                val resumeLocator = targetPage?.let { pg ->
                    opened.value.readingOrder.firstOrNull()?.let(opened.value::locatorFromLink)
                        ?.copyWithLocations(
                            position = pg,
                            totalProgression = remote?.percent ?: ((pg - 1).toDouble() / pageCount),
                        )
                }
                OpenBookTrace.endStep(OpenBookTrace.POSITION, whereTrace)
                OpenBookTrace.fileReady()
                val title = detail?.summary?.title ?: downloadTitle ?: ""
                val lookUp = LookUpController(
                    scope = viewModelScope,
                    ports = lookUpPorts,
                    book = LookUpBook(route.serverId, route.bookId, title, LanguageChoice.base(opened.value.metadata.language?.code)),
                )
                _state.value = PdfReaderState.Ready(
                    publication = opened.value,
                    initialLocator = resumeLocator,
                    title = title,
                    pageCount = pageCount,
                    authors = detail?.summary?.authors ?: download?.authors.orEmpty(),
                    series = detail?.summary?.series ?: download?.series,
                    lookUp = lookUp,
                )
                pdfFile?.let { startXRay(it, opened.value, title, pageCount, lookUp) }
                // issue #534 — the reading session starts with the book on screen.
                readingSessions.bookOpened(
                    SessionBook(route.serverId, route.bookId, ContentFormat.PDF, remoteHref),
                    SessionPoint(targetPage?.let { pageFraction(it, pageCount) }, targetPage?.toString()),
                )
                locatorStore.noteOpened(
                    serverId = route.serverId,
                    bookId = route.bookId,
                    title = detail?.summary?.title ?: downloadTitle,
                    author = detail?.summary?.authorLine ?: download?.authorLine,
                    coverUrl = detail?.summary?.coverUrl ?: download?.coverUrl,
                    format = ContentFormat.PDF,
                    digestUrl = remoteHref,
                )
            }
            is Outcome.Failure ->
                _state.value = PdfReaderState.Error(opened.error.message ?: "Couldn't open this PDF")
        }
    }

    /**
     * issue #811, part 4 — X-Ray for this PDF, when this phone can read its text and it has some:
     * a scanned PDF (pictures of pages, no text) gets no X-Ray button. Worked out after the book
     * shows, so it doesn't open any slower. Reads like an EPUB's: Gemini Nano where the phone has
     * it, else the downloaded model, else the plain way.
     */
    private fun startXRay(file: File, publication: Publication, title: String, pageCount: Int, lookUp: LookUpController) {
        viewModelScope.launch {
            val pages = PdfPageText.open(file) ?: return@launch
            pageText = pages
            val outline = flatten(publication.tableOfContents).mapNotNull { (_, link) ->
                pageFromTocHref(link.href.toString())?.let { page -> (link.title ?: "Page $page") to page }
            }
            val text = XRayPdfText(pageCount, outline, pages::text)
            if (!text.hasText()) {
                pages.close()
                return@launch
            }
            val store = XRayStore(appContext.noBackupFilesDir.resolve("xray").absolutePath, Dispatchers.IO)
            val setup = XRayLocalAi.setup(withTimeoutOrNull(NANO_CHECK_MS) { GeminiNano.builtIn(appContext) } ?: XRayBuiltIn.None)
            val engine = XRayEngine(setup.brain, text, store, route.serverId, route.bookId)
            _xray.value = XRayController(
                viewModelScope, engine, store, setup.brain, title, setup.download, setup.noSummary, setup.onClose, underlines = false,
                builtInDownload = setup.builtInDownload,
            ).also { it.lookUp = lookUp }
        }
    }

    /** issue #307 — the last position the reader reported. This ViewModel outlives an
     *  Activity recreation (e.g. a system dark-mode change), so a re-created navigator starts
     *  here rather than back where the book was opened. */
    private var lastLocator: Locator? = null

    /** Where a (re-)created navigator should start: the last position read, else the book's
     *  resume point. */
    fun resumeLocator(): Locator? = lastLocator ?: (state.value as? PdfReaderState.Ready)?.initialLocator

    fun onLocatorChanged(locator: Locator) {
        lastLocator = locator
        locatorUpdates.tryEmit(locator)
        val page = locator.locations.position
        val pageCount = (state.value as? PdfReaderState.Ready)?.pageCount
        readingSessions.pageTurned(
            route.serverId,
            route.bookId,
            SessionPoint(
                if (page != null && pageCount != null) pageFraction(page, pageCount) else locator.locations.totalProgression,
                page?.toString(),
            ),
        )
    }

    override fun onCleared() {
        readingSessions.bookClosed(route.serverId, route.bookId)
        (_state.value as? PdfReaderState.Ready)?.lookUp?.device?.stopSpeaking()
        _xray.value?.close()
        pageText?.close()
        runCatching { publication?.close() }
        publication = null
    }
}

/** issue #811 — how long a PDF's X-Ray waits to hear whether the phone has Gemini Nano. */
private const val NANO_CHECK_MS = 2_000L

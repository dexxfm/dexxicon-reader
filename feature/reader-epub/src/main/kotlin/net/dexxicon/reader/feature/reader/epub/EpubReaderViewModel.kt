package net.dexxicon.reader.feature.reader.epub

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.navigation.toRoute
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import android.app.Application
import org.readium.r2.shared.publication.Layout
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.async
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.first
import net.dexxicon.reader.core.common.Outcome
import net.dexxicon.reader.core.common.Logger
import net.dexxicon.reader.core.common.trace.OpenBookTrace
import net.dexxicon.reader.core.data.BookmarkRepository
import net.dexxicon.reader.core.data.CatalogRepository
import net.dexxicon.reader.core.data.PendingBookDetail
import net.dexxicon.reader.core.data.detailForReader
import net.dexxicon.reader.core.data.HighlightRepository
import net.dexxicon.reader.core.data.OpeningPositionHold
import net.dexxicon.reader.core.data.pairing.chapterIndexMatching
import net.dexxicon.reader.core.data.PeekBooks
import net.dexxicon.reader.core.data.PendingReaderJump
import net.dexxicon.reader.shared.reader.ReaderPeek
import net.dexxicon.reader.core.data.ReaderStart
import net.dexxicon.reader.core.data.PendingReadAlong
import net.dexxicon.reader.core.data.ReadAlongRepository
import net.dexxicon.reader.core.common.currentTimeMillis
import net.dexxicon.reader.core.datastore.PlayerPreferencesStore
import net.dexxicon.reader.core.datastore.ReadAlongSentence
import net.dexxicon.reader.core.model.NarrationClip
import net.dexxicon.reader.core.model.BookDetail
import net.dexxicon.reader.core.model.ReadAlongInfo
import net.dexxicon.reader.core.network.DexxiconHttpClient
import net.dexxicon.reader.shared.reader.readalong.ReadAlongController
import net.dexxicon.reader.shared.reader.readalong.ReadAlongPage
import net.dexxicon.reader.shared.reader.readaloud.ReadAloudBook
import net.dexxicon.reader.shared.reader.readaloud.ReadAloudController
import net.dexxicon.reader.shared.reader.readaloud.ReadAloudPage
import net.dexxicon.reader.shared.reader.readalong.ai.AiReadAlongController
import net.dexxicon.reader.shared.reader.readalong.ai.ReadAlongAi
import net.dexxicon.reader.shared.reader.readalong.ai.ReadAlongAiBooks
import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import okhttp3.OkHttpClient
import net.dexxicon.reader.core.data.canonicalBookFileUrl
import net.dexxicon.reader.core.data.resumeStart
import net.dexxicon.reader.core.data.syncNoticeText
import net.dexxicon.reader.core.data.toStart
import net.dexxicon.reader.core.data.ReadingProgressRepository
import net.dexxicon.reader.core.data.sync.sessions.ReadingSessions
import net.dexxicon.reader.core.data.sync.sessions.SessionBook
import net.dexxicon.reader.core.data.sync.sessions.SessionPoint
import net.dexxicon.reader.core.data.download.ConvertedBooks
import net.dexxicon.reader.core.data.download.DownloadRepository
import net.dexxicon.reader.core.data.download.conversionErrorMessage
import net.dexxicon.reader.core.data.font.BookOrbitFontLibrary
import net.dexxicon.reader.core.data.font.DownloadedFontFamily
import net.dexxicon.reader.core.data.lookup.LanguageChoice
import net.dexxicon.reader.core.data.sync.DigestSource
import net.dexxicon.reader.core.model.Bookmark
import net.dexxicon.reader.core.model.ContentFormat
import net.dexxicon.reader.core.model.fileExtension
import net.dexxicon.reader.core.model.AcquisitionRelation
import java.io.File
import java.lang.ref.WeakReference
import net.dexxicon.reader.core.model.Highlight
import net.dexxicon.reader.core.model.HighlightColor
import net.dexxicon.reader.core.reader.PublicationStreamer
import net.dexxicon.reader.core.datastore.ReaderDisplayPreferences
import net.dexxicon.reader.core.reader.ReaderLocatorStore
import net.dexxicon.reader.core.reader.RemoteBookCache
import net.dexxicon.reader.core.datastore.ReaderPreferencesStore

import net.dexxicon.reader.feature.reader.epub.navigation.EpubReaderRoute
import net.dexxicon.reader.shared.reader.lookup.LookUpBook
import net.dexxicon.reader.shared.reader.lookup.LookUpController
import net.dexxicon.reader.shared.reader.xray.XRayController
import net.dexxicon.reader.shared.reader.xray.XRayEngine
import net.dexxicon.reader.shared.reader.xray.GeminiNano
import net.dexxicon.reader.shared.reader.xray.XRayBuiltIn
import net.dexxicon.reader.shared.reader.xray.XRayLocalAi
import net.dexxicon.reader.shared.reader.xray.XRayStore
import net.dexxicon.reader.shared.reader.lookup.LookUpPorts
import org.readium.r2.shared.publication.Link
import org.readium.r2.shared.publication.Locator
import org.readium.r2.navigator.epub.EpubNavigatorFragment
import org.readium.r2.shared.publication.Publication
import org.readium.r2.shared.publication.services.locateProgression
import org.readium.r2.shared.publication.services.positions
import org.json.JSONObject
import org.readium.r2.shared.util.mediatype.MediaType
import kotlin.math.abs
import javax.inject.Inject
import kotlinx.coroutines.flow.flow

sealed interface EpubReaderState {
    data object Loading : EpubReaderState
    data class Error(val message: String) : EpubReaderState
    data class Ready(
        val publication: Publication,
        val initialLocator: Locator?,
        val title: String,
        val fonts: List<DownloadedFontFamily>,
        val authors: List<String> = emptyList(),
        val series: String? = null,
        /** A newer position from KOReader sync / another device, if any (0.0–1.0). */
        val remoteResumePercent: Double? = null,
        val remoteResumeLocator: Locator? = null,
        /** issue #462 — "Jumping from A% to B% due to position sync.", shown once on opening. */
        val syncNotice: String? = null,
        /** issue #495 — the narration bar's colour comes from the cover. */
        val coverUrl: String? = null,
        /** issue #619 — the dictionary and translation sheet for this book. */
        val lookUp: LookUpController,
        /** issue #811 — X-Ray for this book; null for a fixed-layout one. */
        val xray: XRayController? = null,
    ) : EpubReaderState
}

@OptIn(FlowPreview::class)
@HiltViewModel
class EpubReaderViewModel @Inject constructor(
    private val catalogRepository: CatalogRepository,
    private val locatorStore: ReaderLocatorStore,
    private val downloadRepository: DownloadRepository,
    private val streamer: PublicationStreamer,
    private val progressRepository: ReadingProgressRepository,
    private val highlightRepository: HighlightRepository,
    private val bookmarkRepository: BookmarkRepository,
    private val remoteBookCache: RemoteBookCache,
    private val fontLibrary: BookOrbitFontLibrary,
    private val lookUpPorts: LookUpPorts,
    preferencesStore: ReaderPreferencesStore,
    private val playerPreferencesStore: PlayerPreferencesStore,
    private val readAlongRepository: ReadAlongRepository,
    private val readingSessions: ReadingSessions,
    private val readAloudSession: ReadAloudSession,
    private val readAlongAiBooks: ReadAlongAiBooks,
    peekBooks: PeekBooks,
    @ApplicationContext private val appContext: Context,
    @DexxiconHttpClient private val okHttpClient: OkHttpClient,
    savedStateHandle: SavedStateHandle,
) : ViewModel() {

    private val route = savedStateHandle.toRoute<EpubReaderRoute>()

    /** issue #828 — the server and the book, so the reader remembers which tab its sheet was on. */
    val bookKey: String get() = "${route.serverId}/${route.bookId}"

    /** issue #822 — Peek for this book. */
    val peek = ReaderPeek.of(route.serverId, route.bookId, audiobook = false, peekBooks, progressRepository, viewModelScope)
    private var digestSource: DigestSource? = null
    private var highlightSourceUrl: String? = null

    val highlights: StateFlow<List<Highlight>> =
        highlightRepository.observe(route.serverId, route.bookId)
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val bookmarks: StateFlow<List<Bookmark>> =
        bookmarkRepository.observe(route.serverId, route.bookId)
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** The colours the highlight editor offers: BookOrbit's own palette on a BookOrbit book. */
    val highlightColors: StateFlow<List<HighlightColor>> =
        flow { emit(highlightRepository.colorChoices(route.serverId)) }
            .stateIn(viewModelScope, SharingStarted.Eagerly, HighlightColor.palette(null))

    private val _state = MutableStateFlow<EpubReaderState>(EpubReaderState.Loading)
    val state: StateFlow<EpubReaderState> = _state.asStateFlow()

    val preferences: StateFlow<ReaderDisplayPreferences> = preferencesStore.preferences
        .stateIn(viewModelScope, SharingStarted.Eagerly, ReaderDisplayPreferences())

    private val locatorUpdates = MutableSharedFlow<Locator>(extraBufferCapacity = 1)
    /** The navigator a position is captured from — weak, as it belongs to the screen, which a
     *  rotation replaces while this ViewModel lives on. */
    private var navigatorRef: WeakReference<EpubNavigatorFragment>? = null
    private var publication: Publication? = null
    private var positionMapper: EpubPosition? = null
    private var captureBookOrbitPosition = false

    /** issue #620 — the MOBI, AZW3 or FB2 this book's EPUB was made from; null for an EPUB. */
    private var convertedFrom: ContentFormat? = null

    /** issues #266/#275 — the spot this reader opened at isn't saved until the user moves. */
    private var positionHold = OpeningPositionHold()

    val updatePreferences: (suspend ((ReaderDisplayPreferences) -> ReaderDisplayPreferences) -> Unit) =
        preferencesStore::update

    fun barFontPath(familyId: String): String? {
        val family = (_state.value as? EpubReaderState.Ready)?.fonts?.firstOrNull { it.id == familyId } ?: return null
        val face = family.faces.filter { it.style.equals("normal", ignoreCase = true) }
            .minByOrNull { kotlin.math.abs(it.weight - 400) } ?: family.faces.firstOrNull() ?: return null
        return fontLibrary.filePath(family, face)
    }

    /** issue #495 — the book's narration, once its playlist has loaded; null for none. */
    private val _readAlong = MutableStateFlow<ReadAlongController?>(null)
    val readAlong: StateFlow<ReadAlongController?> = _readAlong.asStateFlow()
    private var readAlongPlayer: ReadAlongPlayer? = null

    /** issue #495 — opened with "Read along": narration starts from the page once it shows. */
    private var startReadAlongOnOpen = false

    /** The screen's page, while it's there: the controller marks and follows sentences on it. */
    private var readAlongPage: ReadAlongPage? = null
    private var shownSentence: Pair<NarrationClip?, ReadAlongSentence>? = null
    /** issue #811 — whether the phone has Gemini Nano (#844: or has it still to download), asked while the book opens. */
    private val nano = viewModelScope.async { GeminiNano.builtIn(appContext) }

    private val pagePort = ReadAlongPage(
        showSentence = { clip, style ->
            shownSentence = clip to style
            readAlongPage?.showSentence?.invoke(clip, style)
        },
        followSentence = { clip -> readAlongPage?.followSentence?.invoke(clip) },
    )

    /** The screen's page comes and goes with rotations; the sentence is marked again on it. */
    fun attachReadAlongPage(page: ReadAlongPage?) {
        readAlongPage = page
        val shown = shownSentence ?: return
        page?.showSentence?.invoke(shown.first, shown.second)
    }

    /** Whether narration should start now the page is up; true once, after "Read along". */
    fun takeReadAlongStart(): Boolean = startReadAlongOnOpen.also { startReadAlongOnOpen = false }

    /** issue #611 — the phone's voice reading this book aloud; null for a book it can't read (fixed layout). */
    private val _readAloud = MutableStateFlow<ReadAloudController?>(null)
    val readAloud: StateFlow<ReadAloudController?> = _readAloud.asStateFlow()
    private var readAloudPlayer: ReadAloudPlayer? = null

    /** The screen's navigator, for where "from the page on screen" is. */
    private var readAloudHere: (suspend () -> Locator?)? = null

    /** issue #611 — the end of the book was read aloud: the reader goes on to the end-of-book page. */
    private val _readAloudFinished = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    val readAloudFinished: SharedFlow<Unit> = _readAloudFinished.asSharedFlow()

    /** The screen's page, and where reading starts on it; both come and go with rotations. */
    fun attachReadAloudPage(page: ReadAloudPage?, here: (suspend () -> Locator?)?) {
        readAloudHere = here
        _readAloud.value?.attachPage(page)
    }

    /** issue #870 — Read Along (AI) with the book's paired audiobook; null when it has none (or it's off). */
    private val _readAlongAi = MutableStateFlow<AiReadAlongController?>(null)
    val readAlongAi: StateFlow<AiReadAlongController?> = _readAlongAi.asStateFlow()

    /** issue #870 — Read Along (AI) is in the Listen menu (greyed out while [readAlongAi] is null: no paired audiobook). */
    private val _readAlongAiOffered = MutableStateFlow(false)
    val readAlongAiOffered: StateFlow<Boolean> = _readAlongAiOffered.asStateFlow()
    private var readAlongAiPlayer: ReadAlongPlayer? = null
    private var readAlongAiHere: (suspend () -> Locator?)? = null

    /** whisper.cpp's calls block for a long time: one thread of their own. */
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    private val whisperThread = Dispatchers.IO.limitedParallelism(1)

    /** The screen's page, and where Read Along (AI) starts on it; both come and go with rotations. */
    fun attachReadAlongAiPage(page: ReadAloudPage?, here: (suspend () -> Locator?)?) {
        readAlongAiHere = here
        _readAlongAi.value?.attachPage(page)
    }

    /** issue #870 — Listen › Read Along (AI): the audiobook from the page on screen. */
    fun startReadAlongAiHere() {
        val controller = _readAlongAi.value ?: return
        val book = publication ?: return
        viewModelScope.launch {
            val locator = readAlongAiHere?.invoke() ?: lastLocator ?: (state.value as? EpubReaderState.Ready)?.initialLocator
            controller.startHere(book.readAlongPlace(locator))
        }
    }

    /**
     * issue #870 — Read Along (AI), for a book whose text flows and that has no narration of its
     * own: offered when it's on in Settings and this phone can run the listening model, and set up
     * once the book's paired audiobook is found.
     */
    private fun prepareReadAlongAi(detail: BookDetail, book: Publication) {
        if (book.metadata.layout == Layout.FIXED || narrationIn(detail) != null) return
        viewModelScope.launch {
            val engine = withContext(Dispatchers.IO) { ReadAlongAi.speech }
            if (engine == null || !readAlongAiBooks.enabled.first()) return@launch
            _readAlongAiOffered.value = true
            val audiobook = try {
                readAlongAiBooks.audiobookFor(detail)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                Logger.w("EpubReader", "Couldn't find this book's audiobook: ${e.message}")
                null
            } ?: return@launch
            val key = "${route.serverId}::${route.bookId}"
            val player = ReadAlongPlayer(appContext, okHttpClient, viewModelScope, aiAudiobook = true)
            val controller = AiReadAlongController(
                bookKey = key,
                bookLanguage = book.metadata.language?.code,
                audiobook = audiobook,
                loadSentences = { book.readAlongSentences(readAlongAiBooks.store, key) },
                audio = player.audio,
                scope = viewModelScope,
                preferences = playerPreferencesStore.readAlong,
                updatePreferences = playerPreferencesStore::updateReadAlong,
                model = readAlongAiBooks.model,
                speech = engine,
                pcm = ReadAlongAiPcm(audiobook.tracks, okHttpClient),
                store = readAlongAiBooks.store,
                worker = whisperThread,
                now = ::currentTimeMillis,
            )
            player.controller = controller
            readAlongAiPlayer = player
            _readAlongAi.value = controller
        }
    }

    private fun prepareReadAloud(book: Publication, chapters: List<Pair<String, String>>) {
        if (book.metadata.layout == Layout.FIXED) return
        val player = ReadAloudPlayer(
            application = appContext.applicationContext as Application,
            publication = book,
            session = readAloudSession.voices,
            scope = viewModelScope,
            locateHere = { readAloudHere?.invoke() ?: lastLocator ?: (state.value as? EpubReaderState.Ready)?.initialLocator },
        )
        val controller = ReadAloudController(
            book = ReadAloudBook(language = book.metadata.language?.code, chapters = chapters),
            engine = player.engine,
            scope = viewModelScope,
            preferences = playerPreferencesStore.readAloud,
            updatePreferences = playerPreferencesStore::updateReadAloud,
            onFinished = { _readAloudFinished.tryEmit(Unit) },
            now = ::currentTimeMillis,
        )
        player.controller = controller
        readAloudPlayer = player
        _readAloud.value = controller
        viewModelScope.launch {
            val positions = runCatching { book.positions() }.getOrDefault(emptyList())
            controller.onPositions(positions.map { it.href.toString() })
        }
    }

    init {
        viewModelScope.launch { load() }
        viewModelScope.launch {
            runCatching { highlightRepository.syncFromServer(route.serverId, route.bookId) }
        }
        viewModelScope.launch {
            runCatching { bookmarkRepository.syncFromServer(route.serverId, route.bookId, ContentFormat.EPUB) }
        }
        viewModelScope.launch {
            // locatorStore.save persists the position and pushes it to KOReader sync.
            locatorUpdates.debounce(1_500).collectLatest { locator ->
                if (!positionHold.shouldSave(locator.href.toString(), locator.locations.progression ?: 0.0)) {
                    return@collectLatest
                }
                val navigator = navigatorRef?.get()
                val cfi = if (captureBookOrbitPosition && navigator != null) positionMapper?.capture(navigator, locator) else null
                if (captureBookOrbitPosition && cfi == null) {
                    Logger.w("EpubReader", "Could not verify the visible EPUB position; syncing percentage")
                }
                // Not when the reader has already moved on: that newer spot gets its own save.
                if (navigator == null || navigator.currentLocator.value == locator) {
                    locatorStore.save(route.serverId, route.bookId, locator, cfi)
                }
            }
        }
    }

    /**
     * issue #620 — the EPUB made from the MOBI, AZW3 or FB2 at [original] (made now the first
     * time, off the main thread, while the reader shows it's loading). Null, with the reason
     * shown, when it can't be: a copy-protected book is refused, never unlocked.
     */
    private suspend fun convertedCopy(original: String): String? = try {
        ConvertedBooks.epubFor(original)
    } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
    } catch (e: Exception) {
        Logger.w("EpubReader", "Couldn't convert ${route.bookId}: ${e.message}")
        _state.value = EpubReaderState.Error(conversionErrorMessage(e))
        null
    }

    private suspend fun load() {
        // PR #374 — downloaded fonts are extras: if they can't be read, the book opens with its
        // own fonts (Settings › Fonts offers the reset) rather than not at all.
        val fonts = try {
            fontLibrary.load()
            fontLibrary.families.value.filter { it.enabled && it.id !in fontLibrary.missingFamilies.value }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            emptyList()
        }
        val overlay = fontOverlay(fontLibrary, fonts)
        // Prefer a downloaded copy — this is also what makes the reader work offline, so
        // don't gate it on the (network) catalog detail call.
        val keptFile = downloadRepository.localFile(route.serverId, route.bookId)
        val download = downloadRepository.get(route.serverId, route.bookId)
        val downloadTitle = download?.title
        // issue #495 — "Read along" on the book's screen.
        val wantsReadAlong = PendingReadAlong.take(route.serverId, route.bookId)

        // issue #707 — a downloaded book opens from its copy; only "Read along" has to know first
        // which file has the narration. Otherwise the server is asked once the book is up.
        val detail = if (keptFile != null && !wantsReadAlong) {
            PendingBookDetail.take(route.serverId, route.bookId)?.detail
        } else {
            catalogRepository.detailForReader(route.serverId, route.bookId, downloaded = keptFile != null)
        }
        // issue #495 — "Read along" opens the EPUB that has the narration, when that isn't the
        // book's main file.
        val readAlongHref = detail?.readAlong?.href?.takeIf { wantsReadAlong }
        // A kept copy of another of the book's files has no narration: "Read along" streams.
        val localFile = keptFile?.takeUnless {
            readAlongHref != null && canonicalBookFileUrl(download?.sourceUrl) != readAlongHref
        }

        if (localFile == null && detail == null) {
            _state.value = EpubReaderState.Error("Couldn't reach this book — download it for offline reading")
            return
        }

        // The remote acquisition href — kept even when opening a downloaded copy, so native
        // (web-reader) progress sync still has the file reference.
        val remoteHref = readAlongHref
            ?: detail?.acquisitions?.firstOrNull { it.format == ContentFormat.EPUB }?.href
            ?: detail?.primaryAcquisition?.href
            ?: canonicalBookFileUrl(download?.sourceUrl)
        highlightSourceUrl = canonicalBookFileUrl(if (localFile != null) download?.sourceUrl else remoteHref)
        // issue #620 — a MOBI, AZW3 or FB2 opens as an EPUB made from it. Its place is kept, and
        // sent to its server, as that format's: a percentage, never an EPUB CFI.
        val convertedFrom = (
            if (localFile != null) download?.format
            else (detail?.acquisitions?.firstOrNull { it.format == ContentFormat.EPUB } ?: detail?.primaryAcquisition)?.format
            )?.takeIf { it.needsConversion && readAlongHref == null }
        this.convertedFrom = convertedFrom

        // issue #266 — opened from a tapped highlight: go there instead of the saved
        // position, and skip the "continue from NN% (synced)" offer — the user asked
        // for this exact spot.
        val jumpTarget = PendingReaderJump.take(route.serverId, route.bookId)
        // issue #462 — one request to the book's server, any type: a clean local row takes its
        // position (the reader opens there and says so); otherwise it's offered. issue #707 —
        // made while the file opens, not after.
        val serverPlace = if (jumpTarget != null) null else viewModelScope.async {
            progressRepository.syncEpubOnOpen(
                route.serverId, route.bookId, highlightSourceUrl ?: remoteHref, convertedFrom ?: ContentFormat.EPUB,
            )
        }

        val opened = OpenBookTrace.step(OpenBookTrace.FILE) { try {
            if (localFile != null) {
                // DownloadRepository.localFile returns a plain path (issue #126 — java.io.File
                // isn't portable): DigestSource.LocalFile takes that path directly, while
                // streamer.open (Readium, Android-only) still needs a real File.
                digestSource = DigestSource.LocalFile(localFile)
                val epub = if (convertedFrom != null) convertedCopy(localFile) ?: return else localFile
                streamer.open(File(epub), MediaType.EPUB, overlay)
            } else {
                val acquisition = detail!!.acquisitions.firstOrNull { it.format == ContentFormat.EPUB }
                    ?: detail.primaryAcquisition
                if (acquisition == null || (acquisition.format != ContentFormat.EPUB && convertedFrom == null)) {
                    _state.value = EpubReaderState.Error("This book isn't an EPUB")
                    return
                }
                if (convertedFrom != null) {
                    // issue #620 — fetched whole, then converted. The original is what KOReader
                    // sync fingerprints, as a downloaded copy would be.
                    val file = try {
                        remoteBookCache.fetch(acquisition.href, convertedFrom.fileExtension, acquisition.sizeBytes)
                    } catch (e: kotlinx.coroutines.CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        _state.value = EpubReaderState.Error("Couldn't download this book from the server")
                        return
                    }
                    digestSource = DigestSource.LocalFile(file.path)
                    streamer.open(File(convertedCopy(file.path) ?: return), MediaType.EPUB, overlay)
                } else if (acquisition.relation == AcquisitionRelation.OPEN_ACCESS) {
                    // Only OPDS marks acquisitions OPEN_ACCESS — BookOrbit/Grimmory stream.
                    val file = try {
                        remoteBookCache.fetch(acquisition.href, "epub")
                    } catch (e: kotlinx.coroutines.CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        _state.value = EpubReaderState.Error("Couldn't download this book from the catalog")
                        return
                    }
                    digestSource = DigestSource.LocalFile(file.path)
                    streamer.open(file, MediaType.EPUB, overlay)
                } else {
                    val href = readAlongHref ?: acquisition.href
                    digestSource = DigestSource.Remote(href)
                    streamer.open(href, MediaType.EPUB, overlay)
                }
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            _state.value = EpubReaderState.Error("Couldn't open this EPUB: ${e.message ?: "unknown error"}")
            return
        } }

        when (opened) {
            is Outcome.Success -> {
                val whereTrace = OpenBookTrace.cookieForStep(OpenBookTrace.POSITION)
                publication = opened.value
                positionMapper = EpubPosition(opened.value)
                captureBookOrbitPosition = highlightSourceUrl != null && convertedFrom == null &&
                    progressRepository.usesBookOrbitEpubCfi(route.serverId)
                // issue #617 — picked up from the book's audiobook: the landing spot is the new place.
                if (jumpTarget?.keepPlace == true) positionHold = OpeningPositionHold(active = false)
                val jump = jumpTarget?.let { opened.value.locate(it.toStart()) }
                // issue #275 — else resume: the saved locator, or the row's percent when that's
                // newer (seeded/synced from the server, or reset) — see [resumeStart].
                // A highlight that isn't in this book's file opens it where it was left.
                val opening = serverPlace?.await() ?: if (jump == null) {
                    progressRepository.syncEpubOnOpen(
                        route.serverId, route.bookId, highlightSourceUrl ?: remoteHref, convertedFrom ?: ContentFormat.EPUB,
                    )
                } else null
                val progress = opening?.progress ?: progressRepository.get(route.serverId, route.bookId)
                // A BookOrbit position belongs to one file; another file's isn't announced or used.
                val otherFile = captureBookOrbitPosition && progress?.digestUrl != null &&
                    progress.digestUrl != highlightSourceUrl
                val start = progress.resumeStart().let {
                    if (!captureBookOrbitPosition || progress?.digestUrl != highlightSourceUrl) {
                        it.copy(epubCfi = null)
                    } else it
                }
                val initial = jump ?: opened.value.locate(start)
                val remote = opening?.resumeOffer(initial?.locations?.totalProgression)
                val remoteLocator = remote?.let { target ->
                    target.epubCfi?.takeIf { captureBookOrbitPosition }?.let { cfi ->
                        positionMapper?.locate(cfi).also {
                            if (it == null) Logger.w("EpubReader", "Could not resolve remote EPUB CFI; using percentage")
                        }
                    }?.let {
                        it.copy(locations = it.locations.copy(totalProgression = target.percent))
                    } ?: runCatching {
                        opened.value.positions().minByOrNull {
                            abs((it.locations.totalProgression ?: 0.0) - target.percent)
                        }
                    }.getOrNull()
                }
                val noticed = progress?.takeIf { jump == null && !otherFile && it.syncFromPercent != null }
                if (noticed != null) {
                    // Shown once: the row forgets it now, unless a newer position has arrived since.
                    viewModelScope.launch { progressRepository.consumeSyncNotice(noticed) }
                }
                OpenBookTrace.endStep(OpenBookTrace.POSITION, whereTrace)
                OpenBookTrace.fileReady()
                val title = detail?.summary?.title ?: downloadTitle ?: ""
                val lookUp = LookUpController(
                    scope = viewModelScope,
                    ports = lookUpPorts,
                    book = LookUpBook(
                        route.serverId, route.bookId, title, LanguageChoice.base(opened.value.metadata.language?.code),
                    ),
                )
                _state.value = EpubReaderState.Ready(
                    publication = opened.value,
                    initialLocator = initial,
                    title = title,
                    fonts = fonts,
                    authors = detail?.summary?.authors ?: download?.authors.orEmpty(),
                    series = detail?.summary?.series ?: download?.series,
                    remoteResumePercent = remote?.percent,
                    remoteResumeLocator = remoteLocator,
                    syncNotice = syncNoticeText(noticed),
                    coverUrl = detail?.summary?.coverUrl ?: download?.coverUrl,
                    lookUp = lookUp,
                    xray = xrayFor(opened.value, title, lookUp),
                )
                // issue #534 — the reading session starts with the book on screen.
                readingSessions.bookOpened(
                    SessionBook(
                        route.serverId,
                        route.bookId,
                        convertedFrom ?: ContentFormat.EPUB,
                        highlightSourceUrl ?: remoteHref,
                    ),
                    SessionPoint(initial?.locations?.totalProgression ?: progress?.percent, initial?.href?.toString()),
                )
                // issue #611 — reading aloud by the phone's voice.
                prepareReadAloud(opened.value, flattenToc(opened.value))
                // issue #495 — narration, when the file open is the one that has it.
                if (detail != null) {
                    narrationIn(detail)?.let { prepareReadAlong(it, autoStart = wantsReadAlong, book = opened.value) }
                    // issue #870 — or the paired audiobook, matched on the phone.
                    prepareReadAlongAi(detail, opened.value)
                } else {
                    // issue #707 — not asked before opening the downloaded copy.
                    viewModelScope.launch {
                        val late = (catalogRepository.detail(route.serverId, route.bookId) as? Outcome.Success)?.value
                        late?.let(::narrationIn)?.let { prepareReadAlong(it, autoStart = wantsReadAlong, book = opened.value) }
                        late?.let { prepareReadAlongAi(it, opened.value) }
                    }
                }
                locatorStore.noteOpened(
                    serverId = route.serverId,
                    bookId = route.bookId,
                    title = detail?.summary?.title ?: downloadTitle,
                    author = detail?.summary?.authorLine ?: download?.authorLine,
                    coverUrl = detail?.summary?.coverUrl ?: download?.coverUrl,
                    format = convertedFrom ?: ContentFormat.EPUB,
                    digestUrl = highlightSourceUrl ?: remoteHref ?: (digestSource as? DigestSource.Remote)?.url,
                )
            }
            is Outcome.Failure ->
                _state.value = EpubReaderState.Error(opened.error.message ?: "Couldn't open this EPUB")
        }
    }

    /**
     * issue #811 — X-Ray for a book whose text flows (not fixed layout): off until it's turned on,
     * reading only while the book is open and on screen. With Gemini Nano on the phone, its AI reads
     * the book and writes the card's summaries; without, the names are found the plain way.
     */
    private suspend fun xrayFor(publication: Publication, title: String, lookUp: LookUpController): XRayController? {
        if (publication.metadata.layout == Layout.FIXED) return null
        val store = XRayStore(appContext.noBackupFilesDir.resolve("xray").absolutePath, Dispatchers.IO)
        // Not worth holding the book for: a phone that doesn't answer quickly reads the plain way.
        // Part 3: without Nano, the downloaded model (llama.cpp) on a phone with the memory for it.
        val setup = XRayLocalAi.setup(withTimeoutOrNull(NANO_CHECK_MS) { nano.await() } ?: XRayBuiltIn.None)
        val brain = setup.brain
        val engine = XRayEngine(brain, PublicationXRayText(publication), store, route.serverId, route.bookId)
        return XRayController(
            viewModelScope, engine, store, brain, title, setup.download, setup.noSummary, setup.onClose,
            builtInDownload = setup.builtInDownload,
        )
            .also { it.lookUp = lookUp }
    }

    /** The narration to read along with, when the file that's open is the one that has it. */
    private fun narrationIn(detail: BookDetail): ReadAlongInfo? = detail.readAlong?.takeIf { it.href == highlightSourceUrl }

    /**
     * issue #495 — loads the narration's playlist from BookOrbit and sets up its player; issue
     * #529 — or, for a book that carries its own narration, reads both from the EPUB itself.
     */
    private fun prepareReadAlong(info: ReadAlongInfo, autoStart: Boolean, book: Publication) {
        viewModelScope.launch {
            val playlist = if (info.embedded) {
                book.mediaOverlayPlaylist()
            } else {
                readAlongRepository.playlist(route.serverId, route.bookId, info.fileId)
            }
            if (playlist == null) {
                Logger.w("EpubReader", "This book's narration couldn't be loaded")
                return@launch
            }
            val urls = if (info.embedded) {
                playlist.audioHrefs.map(EpubAudioDataSource::uriFor)
            } else {
                playlist.audioHrefs.map { href ->
                    readAlongRepository.audioUrl(route.serverId, route.bookId, info.fileId, href) ?: return@launch
                }
            }
            val player = ReadAlongPlayer(appContext, okHttpClient, viewModelScope, bookAudio = book.takeIf { info.embedded })
            val controller = ReadAlongController(
                playlist = playlist,
                audioUrls = urls,
                audio = player.audio,
                page = pagePort,
                scope = viewModelScope,
                preferences = playerPreferencesStore.readAlong,
                updatePreferences = playerPreferencesStore::updateReadAlong,
                // A book's own narration keeps its place through the text position, which follows it.
                save = { position, clip ->
                    if (!info.embedded) readAlongRepository.saveNarration(route.serverId, info.fileId, position, clip)
                },
                now = ::currentTimeMillis,
            )
            player.controller = controller
            readAlongPlayer = player
            startReadAlongOnOpen = autoStart
            _readAlong.value = controller
        }
    }

    /** issues #266/#275 — see [ReaderStart] for the order these are tried in. */
    private suspend fun Publication.locate(start: ReaderStart): Locator? =
        start.locatorJson?.let { json -> runCatching { Locator.fromJSON(JSONObject(json)) }.getOrNull() }
            ?: start.epubCfi?.let { cfi ->
                positionMapper?.locate(cfi)?.let {
                    it.copy(locations = it.locations.copy(totalProgression = start.progression))
                }.also {
                    if (it == null) Logger.w("EpubReader", "Could not resolve synced EPUB CFI; using percentage")
                }
            }
            ?: start.spineIndex?.let { chapterLocator(it, start.text) }
            ?: start.chapterTitle?.let { contentsLocator(it) }
            ?: start.progression?.let { locateProgression(it) }

    /** issue #617 — the start of the chapter called [title] in the book's contents, if it has one. */
    private suspend fun Publication.contentsLocator(title: String): Locator? {
        val links = tableOfContents.flattenContents()
        val index = chapterIndexMatching(links.map { it.title.orEmpty() }, title) ?: return null
        return locatorFromLink(links[index])
    }

    private fun List<Link>.flattenContents(): List<Link> = flatMap { listOf(it) + it.children.flattenContents() }

    /** issue #307 — the last position the reader reported. This ViewModel outlives an
     *  Activity recreation (e.g. a system dark-mode change), so a re-created navigator starts
     *  here rather than back where the book was opened. */
    private var lastLocator: Locator? = null

    /** Where a (re-)created navigator should start: the last position read, else the book's
     *  resume point. */
    fun resumeLocator(): Locator? = lastLocator ?: (state.value as? EpubReaderState.Ready)?.initialLocator

    fun onLocatorChanged(locator: Locator, navigator: EpubNavigatorFragment) {
        lastLocator = locator
        if (navigatorRef?.get() !== navigator) navigatorRef = WeakReference(navigator)
        locatorUpdates.tryEmit(locator)
        readingSessions.pageTurned(
            route.serverId,
            route.bookId,
            SessionPoint(locator.locations.totalProgression, locator.href.toString()),
        )
    }

    fun addHighlight(locator: Locator, cfi: String?, note: String?) {
        val text = locator.text.highlight ?: return
        if (text.isBlank()) return
        viewModelScope.launch {
            highlightRepository.add(
                serverId = route.serverId,
                bookId = route.bookId,
                locatorJson = locator.toJSON().toString(),
                progression = locator.locations.totalProgression ?: 0.0,
                text = text.trim(),
                color = HighlightColor.YELLOW,
                chapterTitle = locator.title,
                // issue #620 — an EPUB CFI means nothing for the server's MOBI, AZW3 or FB2 file.
                cfi = cfi.takeIf { convertedFrom == null },
                sourceUrl = highlightSourceUrl,
                note = note,
            )
        }
    }

    fun setNote(id: String, note: String?) {
        viewModelScope.launch { highlightRepository.updateNote(id, note?.takeIf { it.isNotBlank() }) }
    }

    fun setColor(id: String, color: HighlightColor) {
        viewModelScope.launch { highlightRepository.updateColor(id, color) }
    }

    fun setStyle(id: String, style: net.dexxicon.reader.core.model.HighlightStyle) {
        viewModelScope.launch { highlightRepository.updateStyle(id, style) }
    }

    fun deleteHighlight(id: String, localOnly: Boolean) {
        viewModelScope.launch { highlightRepository.delete(id, localOnly) }
    }

    fun retryHighlightUpload(id: String) {
        viewModelScope.launch { highlightRepository.retryBookOrbitCreate(id) }
    }

    fun addBookmark(locator: Locator) {
        viewModelScope.launch {
            bookmarkRepository.add(
                serverId = route.serverId,
                bookId = route.bookId,
                locatorJson = locator.toJSON().toString(),
                progression = locator.locations.totalProgression ?: 0.0,
                title = locator.title.orEmpty(),
            )
        }
    }

    fun deleteBookmark(id: String) {
        viewModelScope.launch { bookmarkRepository.delete(id) }
    }

    override fun onCleared() {
        readingSessions.bookClosed(route.serverId, route.bookId)
        _readAlong.value?.release()
        readAlongPlayer?.release()
        _readAloud.value?.release()
        readAloudPlayer?.release()
        _readAlongAi.value?.release()
        readAlongAiPlayer?.release()
        (_state.value as? EpubReaderState.Ready)?.lookUp?.device?.stopSpeaking()
        (_state.value as? EpubReaderState.Ready)?.xray?.close()
        runCatching { publication?.close() }
        publication = null
    }
}

/** issue #811 — how long the book waits to hear whether the phone has Gemini Nano. */
private const val NANO_CHECK_MS = 2_000L

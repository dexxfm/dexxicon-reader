package net.dexxicon.reader.feature.reader.epub

import android.content.Context
import android.content.res.Configuration
import android.graphics.Typeface
import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import net.dexxicon.reader.shared.reader.readalong.ReadAlongController
import net.dexxicon.reader.shared.reader.readalong.ReadAlongPage
import net.dexxicon.reader.shared.reader.readaloud.PendingListen
import net.dexxicon.reader.shared.reader.readaloud.ReadAloudController
import net.dexxicon.reader.shared.reader.readaloud.ReadAloudPage
import net.dexxicon.reader.shared.reader.readalong.ai.AiReadAlongController
import net.dexxicon.reader.shared.reader.xray.XRayPage
import net.dexxicon.reader.shared.reader.xray.XRayPlace
import net.dexxicon.reader.shared.reader.xray.XRayUnderline
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.fragment.app.FragmentActivity
import androidx.fragment.app.FragmentContainerView
import androidx.fragment.app.commit
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import net.dexxicon.reader.core.reader.EdgeTapNavigator
import net.dexxicon.reader.core.designsystem.theme.ReaderSystemBars
import net.dexxicon.reader.core.designsystem.component.rememberReduceMotion
import org.readium.r2.navigator.preferences.ReadingProgression
import net.dexxicon.reader.shared.reader.epub.EpubReaderScreen as SharedEpubReaderScreen
import net.dexxicon.reader.shared.reader.epub.EpubMarginGeometry
import net.dexxicon.reader.shared.reader.epub.EpubPageZoom
import net.dexxicon.reader.shared.reader.epub.epubTapPosition
import net.dexxicon.reader.shared.reader.epub.EpubScrub
import net.dexxicon.reader.shared.reader.epub.EpubReaderUiState
import net.dexxicon.reader.shared.reader.epub.epubAtEnd
import net.dexxicon.reader.shared.reader.epub.epubChapterBarScript
import net.dexxicon.reader.shared.reader.epub.epubChapterPositionStarts
import net.dexxicon.reader.shared.reader.epub.epubLastPageScript
import net.dexxicon.reader.shared.reader.epub.needsEpubChapterBar
import net.dexxicon.reader.shared.reader.epub.EpubVisibleChapter
import net.dexxicon.reader.shared.reader.epub.keptFor
import net.dexxicon.reader.shared.reader.epub.TocEntry
import net.dexxicon.reader.shared.reader.ReaderBarValues
import net.dexxicon.reader.shared.reader.ReaderChrome
import net.dexxicon.reader.shared.reader.ReaderPeek
import net.dexxicon.reader.shared.reader.withChapterPositions
import net.dexxicon.reader.shared.reader.windowIsLandscape
import net.dexxicon.reader.shared.reader.chapterIndexAtPosition
import org.readium.r2.shared.publication.services.positionsByReadingOrder
import net.dexxicon.reader.core.common.Logger
import net.dexxicon.reader.core.common.trace.OpenBookTrace
import net.dexxicon.reader.core.datastore.ReaderTapZone
import net.dexxicon.reader.core.datastore.ReaderFontFamily
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.compose.runtime.produceState
import java.io.File
import org.readium.r2.navigator.Decoration
import org.readium.r2.navigator.DecorableNavigator
import org.readium.r2.navigator.epub.EpubNavigatorFactory
import org.readium.r2.navigator.epub.EpubNavigatorFragment
import org.readium.r2.navigator.epub.css.RsProperties
import org.readium.r2.shared.ExperimentalReadiumApi
import org.readium.r2.shared.publication.Layout
import org.readium.r2.shared.publication.Link
import org.readium.r2.shared.publication.Locator

private const val NAV_FRAGMENT_TAG = "dexxicon.epub.navigator"

/** issue #583 — how long a forward turn gets to move the page before the reader counts it as past the end. */
private const val PAST_END_SETTLE_MS = 600L

/** issue #908 — how long after a page turn the page is asked again whether it's the last. */
private const val LAST_PAGE_SETTLE_MS = 400L

/**
 * The EPUB reader's native embed point (Phase 2 of #183) — everything genuinely tied to
 * Readium's Android Toolkit (the navigator fragment itself, decoration rendering, edge-tap
 * navigation, the text-selection "Highlight" menu item, and translating a portable
 * [TocEntry]/[net.dexxicon.reader.core.model.Bookmark]/[net.dexxicon.reader.core.model.Highlight]
 * into a real [Locator]/[Link] jump) lives here; the chrome itself (top bar, TOC/bookmarks/
 * highlights/display-settings sheets) is the shared `EpubReaderScreen` this composable wraps.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EpubReaderScreen(
    onBack: () -> Unit,
    /** issue #583 — going on past the last page: the reader closes and the end of the book shows. */
    onFinished: (() -> Unit)? = null,
    viewModel: EpubReaderViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val prefs by viewModel.preferences.collectAsStateWithLifecycle()
    val highlights by viewModel.highlights.collectAsStateWithLifecycle()
    val bookmarks by viewModel.bookmarks.collectAsStateWithLifecycle()
    val highlightColors by viewModel.highlightColors.collectAsStateWithLifecycle()
    val readAlong by viewModel.readAlong.collectAsStateWithLifecycle()
    val readAloud by viewModel.readAloud.collectAsStateWithLifecycle()
    val readAlongAi by viewModel.readAlongAi.collectAsStateWithLifecycle()
    val readAlongAiOffered by viewModel.readAlongAiOffered.collectAsStateWithLifecycle()
    // issue #822 — a book read on Peek isn't finished by reading (or hearing) it to its end.
    val peeking by viewModel.peek.peeking.collectAsStateWithLifecycle()
    val finishes = onFinished.takeUnless { peeking }
    // issue #611 — the end of the book read aloud: on to the end-of-book page, as a last page turn does.
    val currentOnFinished by rememberUpdatedState(finishes)
    LaunchedEffect(viewModel) { viewModel.readAloudFinished.collect { currentOnFinished?.invoke() } }

    when (val s = state) {
        is EpubReaderState.Loading -> SharedEpubReaderScreen(EpubReaderUiState.Loading, onBack)
        is EpubReaderState.Error -> SharedEpubReaderScreen(EpubReaderUiState.Error(s.message), onBack)
        is EpubReaderState.Ready -> ReaderContent(
            // issue #307 — after an Activity recreation, start where the reader left off.
            state = remember(s) {
                val resume = viewModel.resumeLocator()
                s.copy(initialLocator = resume)
            },
            bookKey = viewModel.bookKey,
            preferences = prefs,
            barFontPath = viewModel::barFontPath,
            highlights = highlights,
            bookmarks = bookmarks,
            onBack = onBack,
            onLocator = viewModel::onLocatorChanged,
            onUpdatePreferences = viewModel.updatePreferences,
            onAddHighlight = viewModel::addHighlight,
            onSetNote = viewModel::setNote,
            onSetColor = viewModel::setColor,
            onSetStyle = viewModel::setStyle,
            highlightColors = highlightColors,
            onDeleteHighlight = viewModel::deleteHighlight,
            onRetryHighlightUpload = viewModel::retryHighlightUpload,
            onAddBookmark = viewModel::addBookmark,
            onDeleteBookmark = viewModel::deleteBookmark,
            readAlong = readAlong,
            onAttachReadAlongPage = viewModel::attachReadAlongPage,
            takeReadAlongStart = viewModel::takeReadAlongStart,
            readAloud = readAloud,
            onAttachReadAloudPage = viewModel::attachReadAloudPage,
            readAlongAi = readAlongAi,
            readAlongAiOffered = readAlongAiOffered,
            onAttachReadAlongAiPage = viewModel::attachReadAlongAiPage,
            onReadAlongAiHere = viewModel::startReadAlongAiHere,
            onFinished = finishes,
            peek = viewModel.peek,
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalReadiumApi::class)
@Composable
private fun ReaderContent(
    state: EpubReaderState.Ready,
    bookKey: String,
    preferences: net.dexxicon.reader.core.datastore.ReaderDisplayPreferences,
    barFontPath: (String) -> String?,
    highlights: List<net.dexxicon.reader.core.model.Highlight>,
    bookmarks: List<net.dexxicon.reader.core.model.Bookmark>,
    onBack: () -> Unit,
    onLocator: (Locator, EpubNavigatorFragment) -> Unit,
    onUpdatePreferences: suspend ((net.dexxicon.reader.core.datastore.ReaderDisplayPreferences) -> net.dexxicon.reader.core.datastore.ReaderDisplayPreferences) -> Unit,
    onAddHighlight: (Locator, String?, String?) -> Unit,
    onSetNote: (String, String?) -> Unit,
    onSetColor: (String, net.dexxicon.reader.core.model.HighlightColor) -> Unit,
    onSetStyle: (String, net.dexxicon.reader.core.model.HighlightStyle) -> Unit,
    highlightColors: List<net.dexxicon.reader.core.model.HighlightColor>,
    onDeleteHighlight: (String, Boolean) -> Unit,
    onRetryHighlightUpload: (String) -> Unit,
    onAddBookmark: (Locator) -> Unit,
    onDeleteBookmark: (String) -> Unit,
    readAlong: ReadAlongController?,
    onAttachReadAlongPage: (ReadAlongPage?) -> Unit,
    takeReadAlongStart: () -> Boolean,
    readAloud: ReadAloudController?,
    onAttachReadAloudPage: (ReadAloudPage?, (suspend () -> Locator?)?) -> Unit,
    readAlongAi: AiReadAlongController?,
    readAlongAiOffered: Boolean,
    onAttachReadAlongAiPage: (ReadAloudPage?, (suspend () -> Locator?)?) -> Unit,
    onReadAlongAiHere: () -> Unit,
    onFinished: (() -> Unit)?,
    peek: ReaderPeek,
) {
    val activity = LocalActivity.current as? FragmentActivity
    val darkTheme = (LocalConfiguration.current.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
        Configuration.UI_MODE_NIGHT_YES
    // Auto page layout: two pages in landscape, one in portrait.
    val context = LocalContext.current
    val wideViewport = windowIsLandscape()
    val isReflowable = state.publication.metadata.layout != Layout.FIXED
    // The font file is read off the main thread.
    val barFontFamily by produceState<FontFamily?>(
        null, preferences.fontFamily, preferences.customFontFamilyId, preferences.barItems, state.fonts,
    ) {
        if (preferences.barItems.isEmpty()) {
            value = null
            return@produceState
        }
        val custom = preferences.customFontFamilyId
        val asset = when (preferences.fontFamily) {
            ReaderFontFamily.ACCESSIBLE_DFA -> "readium/readium-css/fonts/AccessibleDfA.otf"
            ReaderFontFamily.IA_WRITER_DUOSPACE -> "readium/readium-css/fonts/iAWriterDuospace-Regular.ttf"
            ReaderFontFamily.OPEN_DYSLEXIC -> "readium/fonts/OpenDyslexic-Regular.otf"
            else -> null
        }
        val customPath = custom?.let(barFontPath)
        value = withContext(Dispatchers.IO) {
            try {
                val typeface = when {
                    custom != null -> customPath?.let { Typeface.createFromFile(File(it)) }
                    asset != null -> Typeface.createFromAsset(context.assets, asset)
                    preferences.fontFamily == ReaderFontFamily.FANTASY -> Typeface.create("fantasy", Typeface.NORMAL)
                    else -> null
                }
                if (custom != null && typeface == null) Logger.w("EpubReader", "Bar font not found: $custom")
                typeface?.let { FontFamily(it) }
            } catch (e: RuntimeException) {
                Logger.w("EpubReader", "Could not load the bar font: ${e.message}")
                null
            }
        }
    }

    if (activity == null) {
        Surface(Modifier.fillMaxSize()) {
            androidx.compose.foundation.layout.Box(Modifier.fillMaxSize(), Alignment.Center) {
                Text("The reader needs a FragmentActivity host")
            }
        }
        return
    }

    val fragmentManager = activity.supportFragmentManager
    var navigator by remember { mutableStateOf<EpubNavigatorFragment?>(null) }
    var activeHighlightId by remember { mutableStateOf<String?>(null) }
    var currentLocator by remember { mutableStateOf<Locator?>(null) }
    // issue #686 — a tap in the middle hides the controls, the status and navigation bars and
    // (unless always shown) the header and footer; kept across a rotation.
    var chromeVisible by rememberSaveable { mutableStateOf(true) }
    // issue #726 — Android places the selection's handles as if the page weren't drawn smaller
    // (#699), so while text is selected the controls step aside and the page has its full size.
    // It waits for the finger to lift: the text must not move under a press that is still selecting.
    var textSelected by remember { mutableStateOf(false) }
    var fingerDown by remember { mutableStateOf(false) }
    var selecting by remember { mutableStateOf(false) }
    LaunchedEffect(textSelected, fingerDown) { selecting = selectionHasPage(selecting, textSelected, fingerDown) }
    // issue #840 — and while the settings panel is open, so the page shows at its full size.
    var settingsShown by remember { mutableStateOf(false) }
    val controlsVisible = chromeVisible && !selecting && !settingsShown
    ReaderSystemBars(hidden = ReaderChrome.systemBarsHidden(controlsVisible))
    val tapNavEnabled by rememberUpdatedState(preferences.tapNavigation)
    // issue #613 — "Instant" turns pages without Readium's slide (its own swipe still slides).
    val slideTurns by rememberUpdatedState(!preferences.turnsInstantly)
    val navHolder = remember { arrayOfNulls<EpubNavigatorFragment?>(1) }
    val selectionMenu = remember { arrayOfNulls<HighlightSelectionCallback?>(1) }
    // issue #619 — with the setting on, a selected word opens the sheet once the finger lifts.
    LaunchedEffect(selecting) { if (selecting) selectionMenu[0]?.openLookUp(whenWord = true) }
    val addHighlight by rememberUpdatedState(onAddHighlight)
    val currentReadAlong by rememberUpdatedState(readAlong)
    val currentReadAloud by rememberUpdatedState(readAloud)
    // issue #611 — "Read from here" in a narrated book: which to start is asked first.
    var pendingListen by remember { mutableStateOf<PendingListen?>(null) }
    val scope = rememberCoroutineScope()
    // issue #805 — Curl, unless the system asks for less motion (then it slides).
    val curlSetting = preferences.curls(reduceMotion = rememberReduceMotion())
    val curlTurns = remember { EpubCurlTurns(scope) }
    DisposableEffect(curlTurns) { onDispose { curlTurns.release() } }

    // The same flattened order backs both the shared TOC sheet (as portable TocEntry rows,
    // ref = index into this list as a string) and this embed's own "go to ref" resolution —
    // built once per publication so both stay in lockstep.
    val flatToc = remember(state.publication) { flatten(state.publication.tableOfContents) }
    val fixedLayout = state.publication.metadata.layout == Layout.FIXED
    // issue #809 — what's on screen after each turn, for when one page becomes two or back.
    val spreadKeeper = remember(state.publication) { EpubSpreadKeeper(state.publication, fixedLayout) }
    LaunchedEffect(navigator, currentLocator) {
        val nav = navigator ?: return@LaunchedEffect
        delay(SPREAD_MEASURE_DELAY_MS)
        spreadKeeper.measure(nav, byLayout = false)
    }
    val tocEntries = remember(flatToc) {
        flatToc.mapIndexed { index, (depth, link) -> TocEntry(depth, link.title ?: link.href.toString(), index.toString()) }
    }
    val currentTocRef = remember(flatToc, currentLocator) {
        val locator = currentLocator ?: return@remember null
        val currentHref = locator.href.toString().substringBefore('#')
        val matches = flatToc.withIndex().filter { (_, entry) ->
            entry.second.href.toString().substringBefore('#') == currentHref
        }
        val fragments = locator.locations.fragments
        matches.firstOrNull { (_, entry) ->
            val fragment = entry.second.href.toString().substringAfter('#', "")
            fragment.isNotEmpty() && fragment in fragments
        }?.index?.toString()
            ?: matches.firstOrNull { (_, entry) ->
                entry.second.href.toString().substringAfter('#', "").isEmpty()
            }?.index?.toString()
            ?: matches.firstOrNull()?.index?.toString()
    }

    // Build the navigator fragment once per opened publication and set it as the factory
    // the FragmentManager will use to instantiate EpubNavigatorFragment by class.
    val fontIds = remember(state.fonts) { state.fonts.map { it.id }.toSet() }
    val initialPrefs = remember(state.publication) { preferences.toEpubPreferences(darkTheme, wideViewport, availableFontIds = fontIds) }
    val verticalText = remember(state.publication) {
        EpubNavigatorFactory(state.publication).createPreferencesEditor(initialPrefs).verticalText.effectiveValue
    }
    DisposableEffect(state.publication) {
        fragmentManager.fragmentFactory = EpubNavigatorFactory(state.publication)
            .createFragmentFactory(
                initialLocator = state.initialLocator,
                initialPreferences = initialPrefs,
                paginationListener = object : EpubNavigatorFragment.PaginationListener {
                    // issue #707 — the book counts as open once its first page is drawn.
                    override fun onPageLoaded() {
                        activity.window.decorView.postOnAnimation { OpenBookTrace.firstPage() }
                    }
                },
                configuration = EpubNavigatorFragment.Configuration().apply {
                    addDownloadedFonts(state.fonts)
                    // The shared app scaffold already keeps the reader within the safe area.
                    shouldApplyInsetsPadding = false
                    if (isReflowable && !verticalText) {
                        readiumCssRsProperties = RsProperties(
                            overrides = mapOf(
                                "--RS__pageGutter" to "1px",
                                "--RS__colGap" to "0px",
                                "--RS__colWidth" to "auto",
                                "--RS__colCount" to "var(--USER__colCount, 1)",
                                // issue #839 — the page margins alone set how wide the text is:
                                // Readium otherwise caps a line at 40rem, which grows and shrinks
                                // with the font size, so a tablet or small text left wide gaps
                                // whatever the margins. Its single-column rule sets the cap with
                                // !important; Readium writes these overrides with !important
                                // too, so this one wins.
                                "--RS__maxLineLength" to "none",
                            ),
                        )
                    }
                    decorationTemplates = highlightDecorationTemplates()
                    selectionActionModeCallback = HighlightSelectionCallback(
                        activity = activity,
                        navigator = { navHolder[0] },
                        publication = state.publication,
                        onHighlight = { locator, cfi, note -> addHighlight(locator, cfi, note) },
                        lookUp = state.lookUp,
                        onSelectingChange = { textSelected = it },
                        // issue #495, #611 — the narration, or the phone's voice, from the selection.
                        readFromHere = {
                            val along = currentReadAlong
                            val aloud = currentReadAloud
                            if (along == null && aloud == null) {
                                null
                            } else {
                                { nav: EpubNavigatorFragment ->
                                    val alongAt = along?.let { nav.narrationAtSelection(it) }
                                    val aloudAt = aloud?.let { nav.readAloudAtSelection() }?.toJSON()?.toString()
                                    val alongActive = along?.state?.value?.active == true
                                    val aloudActive = aloud?.state?.value?.active == true
                                    when {
                                        alongAt != null && aloudAt != null && !alongActive && !aloudActive ->
                                            pendingListen = PendingListen(
                                                readAlong = { along.playFrom(alongAt.first, alongAt.second) },
                                                readAloud = { aloud.startAt(aloudAt) },
                                            )
                                        alongAt != null && !aloudActive -> along.playFrom(alongAt.first, alongAt.second)
                                        aloudAt != null && !alongActive -> aloud.startAt(aloudAt)
                                    }
                                }
                            }
                        },
                    ).also { selectionMenu[0] = it }
                },
            )
        onDispose {
            if (!fragmentManager.isStateSaved) {
                fragmentManager.findFragmentByTag(NAV_FRAGMENT_TAG)?.let { frag ->
                    fragmentManager.commit(allowStateLoss = true) { remove(frag) }
                }
            }
            navigator = null
        }
    }

    // Grab the fragment instance once it has been created so the chrome can drive it.
    LaunchedEffect(state.publication) {
        while (navigator == null) {
            navigator = fragmentManager.findFragmentByTag(NAV_FRAGMENT_TAG) as? EpubNavigatorFragment
            if (navigator == null) kotlinx.coroutines.delay(50)
        }
        navHolder[0] = navigator
    }

    LaunchedEffect(navigator) {
        val nav = navigator ?: return@LaunchedEffect
        nav.currentLocator.collect {
            currentLocator = it
            curlTurns.readerChanged()
            onLocator(it, nav)
        }
    }

    // issue #583 — on the last page: the end-of-book pill shows, and a forward turn goes on to it.
    // issue #615 — the positions also back the scrub bar's jumps.
    var positions by remember(state.publication) { mutableStateOf<List<Locator>>(emptyList()) }
    val lastPosition = positions.size
    var chapterStarts by remember(state.publication) { mutableStateOf<List<Int?>>(emptyList()) }
    LaunchedEffect(state.publication) {
        val groups = try {
            state.publication.positionsByReadingOrder()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Logger.w("EpubReader", "Could not load reader positions: ${e.message}")
            return@LaunchedEffect
        }
        positions = groups.flatten()
        chapterStarts = epubChapterPositionStarts(
            tocHrefs = flatToc.map { it.second.href.toString() },
            resourceHrefs = state.publication.readingOrder.map { it.href.toString() },
            resourceStarts = groups.map { it.firstOrNull()?.locations?.position },
        )
    }
    val chapterMarks = remember(tocEntries, positions) {
        EpubScrub.chapterMarks(tocEntries, flatToc.map { it.second.href.toString() }, positions.map { it.href.toString() })
    }
    var fragmentChapter by remember(state.publication) { mutableStateOf<EpubVisibleChapter?>(null) }
    val fragmentScript = remember(flatToc, currentLocator, fixedLayout, preferences.barItems) {
        if (fixedLayout || !preferences.needsEpubChapterBar()) null else currentLocator?.let { locator ->
            epubChapterBarScript(flatToc.map { it.second.href.toString() }, locator.href.toString())
        }
    }
    LaunchedEffect(navigator, currentLocator, preferences) {
        // The last answer stays up while this page's is pending, unless the resource changed.
        fragmentChapter = fragmentChapter.keptFor(currentLocator?.href?.toString())
        val nav = navigator ?: return@LaunchedEffect
        val locator = currentLocator ?: return@LaunchedEffect
        if (fixedLayout || !preferences.needsEpubChapterBar()) return@LaunchedEffect
        val script = fragmentScript ?: return@LaunchedEffect
        val index = try {
            nav.evaluateJavascript(script)?.toIntOrNull()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Logger.w("EpubReader", "Could not resolve the visible chapter: ${e.message}")
            null
        }
        fragmentChapter = EpubVisibleChapter(locator.href.toString(), index)
    }
    val barChapterIndex = if (fragmentScript != null) {
        fragmentChapter.keptFor(currentLocator?.href?.toString())?.index
    } else {
        chapterIndexAtPosition(chapterStarts, currentLocator?.locations?.position)
    }
    // issues #904/#908 — in the book's last file, whether its last page shows; null until it's known.
    val inLastFile = remember(currentLocator) {
        val here = currentLocator?.href?.toString()
        here != null && here == state.publication.readingOrder.lastOrNull()?.url()?.toString()
    }
    var lastPageOfFile by remember(currentLocator) { mutableStateOf<Boolean?>(null) }
    LaunchedEffect(navigator, currentLocator, preferences) {
        val nav = navigator ?: return@LaunchedEffect
        if (fixedLayout) return@LaunchedEffect
        if (!inLastFile) {
            lastPageOfFile = false
            return@LaunchedEffect
        }
        // Asked again once a slide, or a change of the text's size, has settled.
        repeat(2) { again ->
            if (again > 0) delay(LAST_PAGE_SETTLE_MS)
            val answer = try {
                nav.evaluateJavascript(epubLastPageScript(nav.overflow.value.scroll))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Logger.w("EpubReader", "Could not tell whether the last page shows: ${e.message}")
                null
            }
            lastPageOfFile = answer?.toBooleanStrictOrNull()
        }
    }
    val atEnd = remember(currentLocator, lastPosition, lastPageOfFile) {
        val locations = currentLocator?.locations ?: return@remember false
        epubAtEnd(inLastFile, lastPageOfFile, locations.position, lastPosition, locations.totalProgression, fixedLayout)
    }
    val finished by rememberUpdatedState(onFinished)
    val atEndNow by rememberUpdatedState(atEnd)
    // A forward turn on the last page that leaves the page where it was. Readium's reflowable
    // goForward says true even with nowhere to go, so the page is checked once the turn settles;
    // a turn refused mid-book (one already under way) isn't the end either.
    val forwardTurn: (Boolean) -> Unit = { turned ->
        if (atEndNow) {
            val before = currentLocator
            scope.launch {
                if (turned) delay(PAST_END_SETTLE_MS)
                if (atEndNow && currentLocator == before) finished?.invoke()
            }
        }
    }

    // Whether the current reading position is already bookmarked (our own bookmarks only —
    // foreign ones from a web reader don't carry a precise enough position to toggle).
    val currentBookmark = remember(bookmarks, currentLocator) {
        val here = currentLocator?.locations?.totalProgression ?: return@remember null
        bookmarks.filter { !it.isForeign }
            .minByOrNull { kotlin.math.abs(it.progression - here) }
            ?.takeIf { kotlin.math.abs(it.progression - here) < 0.001 }
    }

    fun goToBookmark(b: net.dexxicon.reader.core.model.Bookmark) {
        val nav = navigator ?: return
        if (b.isForeign) {
            // Chapter-level jump: match the label to a table-of-contents entry.
            flatToc.firstOrNull { (_, link) -> link.title?.equals(b.title, ignoreCase = true) == true }
                ?.let { (_, link) -> nav.go(link, true) }
        } else {
            runCatching { Locator.fromJSON(org.json.JSONObject(b.locatorJson)) }
                .getOrNull()?.let { nav.go(it, true) }
        }
    }

    // Render highlight decorations and react to taps on them.
    // issue #279 — a stronger tint on a dark page; re-applied when the theme changes.
    val darkPage = preferences.hasDarkPage(darkTheme)
    LaunchedEffect(navigator, highlights, darkPage) {
        val nav = navigator ?: return@LaunchedEffect
        val decorations = highlights.mapNotNull { h ->
            val locator = state.publication.locatorOf(h) ?: return@mapNotNull null
            Decoration(
                id = h.id,
                locator = locator,
                style = highlightStyle(h.color.argb, darkPage, h.style),
            )
        }
        runCatching { nav.applyDecorations(decorations, "highlights") }
    }

    DisposableEffect(navigator) {
        val nav = navigator
        val listener = object : DecorableNavigator.Listener {
            override fun onDecorationActivated(event: DecorableNavigator.OnActivatedEvent): Boolean {
                activeHighlightId = event.decoration.id
                return true
            }
        }
        nav?.addDecorationListener("highlights", listener)
        onDispose { nav?.removeDecorationListener(listener) }
    }

    // issue #811 — X-Ray: names underlined on this page, a tap opens the name's card, and X-Ray's
    // jumps go through the navigator. It reads only while the reader is on screen.
    val xray = state.xray
    if (xray != null) {
        LaunchedEffect(xray, currentLocator) {
            val here = currentLocator ?: return@LaunchedEffect
            xray.atPlace(
                XRayPlace(
                    href = here.href.toString(),
                    progression = here.locations.progression ?: 0.0,
                    page = here.locations.position,
                    locatorJson = here.toJSON().toString(),
                ),
            )
        }
        val marks by xray.marks.collectAsStateWithLifecycle()
        LaunchedEffect(navigator, marks, darkPage) {
            val nav = navigator ?: return@LaunchedEffect
            val tint = XRayUnderline.argb(darkPage)
            val decorations = marks.mapNotNull { mark ->
                val locator = runCatching { Locator.fromJSON(org.json.JSONObject(mark.locatorJson)) }.getOrNull()
                    ?: return@mapNotNull null
                Decoration(id = mark.id, locator = locator, style = XRayUnderlineStyle(tint))
            }
            runCatching { nav.applyDecorations(decorations, XRayUnderline.GROUP) }
        }
        DisposableEffect(navigator, xray) {
            val nav = navigator
            val listener = object : DecorableNavigator.Listener {
                override fun onDecorationActivated(event: DecorableNavigator.OnActivatedEvent): Boolean {
                    xray.tapped(event.decoration.id)
                    return true
                }
            }
            nav?.addDecorationListener(XRayUnderline.GROUP, listener)
            xray.attachPage(
                XRayPage { json ->
                    val locator = runCatching { Locator.fromJSON(org.json.JSONObject(json)) }.getOrNull()
                    if (nav != null && locator != null) scope.launch { nav.go(locator, true) }
                },
            )
            onDispose {
                nav?.removeDecorationListener(listener)
                xray.attachPage(null)
            }
        }
        LifecycleStartEffect(xray) {
            xray.foreground(true)
            onStopOrDispose { xray.foreground(false) }
        }
    }

    // issue #495 — the sentence being read, marked and followed on this page.
    DisposableEffect(navigator, readAlong, darkPage) {
        val nav = navigator
        if (nav != null && readAlong != null) {
            onAttachReadAlongPage(
                ReadAlongPage(
                    showSentence = { clip, style ->
                        scope.launch {
                            runCatching {
                                nav.applyDecorations(state.publication.narrationDecorations(clip, style, darkPage), READ_ALONG_GROUP)
                            }
                        }
                    },
                    // issue #805 — a page change curls, when page turns curl.
                    followSentence = { clip ->
                        scope.launch { runCatching { nav.followNarration(state.publication, clip) { move -> curlTurns.follow(move) } } }
                    },
                ),
            )
        }
        onDispose { onAttachReadAlongPage(null) }
    }

    // issue #611 — the sentence read aloud, marked and followed on this page.
    DisposableEffect(navigator, readAloud, darkPage) {
        val nav = navigator
        if (nav != null && readAloud != null) {
            onAttachReadAloudPage(
                ReadAloudPage(
                    showSentence = { json, style ->
                        scope.launch {
                            runCatching { nav.applyDecorations(readAloudDecorations(json, style, darkPage), READ_ALOUD_GROUP) }
                        }
                    },
                    followSentence = { json ->
                        readAloudLocator(json)?.let { locator ->
                            scope.launch {
                                runCatching {
                                    // issue #805 — with Curl, a sentence on the next page turns it with a
                                    // curl; when that can't be told, the page changes as before.
                                    val onScreen = if (curlTurns.curls()) nav.readAloudOnScreen(locator) else null
                                    when (onScreen) {
                                        true -> Unit
                                        false -> curlTurns.follow { nav.go(locator, animated = false) }
                                        null -> nav.go(locator, animated = false)
                                    }
                                }
                            }
                        }
                    },
                ),
                { nav.readAloudStart() },
            )
        }
        onDispose { onAttachReadAloudPage(null, null) }
    }

    // issue #870 — the sentence Read Along (AI) hears, shaded and followed on this page, as read aloud's is.
    DisposableEffect(navigator, readAlongAi, darkPage) {
        val nav = navigator
        if (nav != null && readAlongAi != null) {
            onAttachReadAlongAiPage(
                ReadAloudPage(
                    showSentence = { json, style ->
                        scope.launch {
                            runCatching { nav.applyDecorations(readAloudDecorations(json, style, darkPage), READ_ALONG_AI_GROUP) }
                        }
                    },
                    followSentence = { json ->
                        readAloudLocator(json)?.let { locator ->
                            scope.launch {
                                runCatching {
                                    when (nav.readAloudOnScreen(locator)) {
                                        true -> Unit
                                        false -> curlTurns.follow { nav.go(locator, animated = false) }
                                        null -> nav.go(locator, animated = false)
                                    }
                                }
                            }
                        }
                    },
                ),
                { nav.readAloudStart() },
            )
        }
        onDispose { onAttachReadAlongAiPage(null, null) }
    }

    // issue #495 — opened with "Read along": start from this page once it has laid out.
    LaunchedEffect(navigator, readAlong) {
        val nav = navigator ?: return@LaunchedEffect
        val controller = readAlong ?: return@LaunchedEffect
        if (!takeReadAlongStart()) return@LaunchedEffect
        kotlinx.coroutines.delay(400)
        nav.startNarrationHere(state.publication, controller)
    }

    // issue #699 — how the page is drawn while the controls show, for the tap zones.
    var pageZoom by remember { mutableStateOf(EpubPageZoom.None) }
    var pageGeometry by remember { mutableStateOf(EpubMarginGeometry(0f, 0f, 0f, 0f, 0.0, spread = false)) }
    val density = LocalDensity.current.density

    // issue #805 — what the curl needs to know of the reader, kept up to date.
    val curlOn by rememberUpdatedState(curlSetting)
    val textSelectedNow by rememberUpdatedState(textSelected)
    SideEffect {
        curlTurns.window = activity.window
        curlTurns.navigator = navigator
        curlTurns.paper = Color(preferences.epubBackgroundColor(darkTheme, wideViewport))
    }
    curlTurns.curls = {
        val nav = navHolder[0]
        epubCurls(curlOn, scroll = nav == null || nav.overflow.value.scroll, verticalText = verticalText)
    }
    // An Arabic or Hebrew book, or a manga: its next page is on the left.
    val rightToLeft = { navHolder[0]?.overflow?.value?.readingProgression == ReadingProgression.RTL }
    curlTurns.rightToLeft = rightToLeft
    curlTurns.spread = { pageGeometry.spread }
    curlTurns.atEnd = { atEndNow }
    curlTurns.inEdgeFile = { forward ->
        val order = state.publication.readingOrder
        val edge = if (forward) order.lastOrNull() else order.firstOrNull()
        currentLocator?.href?.toString() == edge?.url()?.toString()
    }
    curlTurns.atStart = {
        val here = currentLocator
        here == null || (
            here.href.toString() == state.publication.readingOrder.firstOrNull()?.url()?.toString() &&
                (here.locations.progression ?: 0.0) <= 0.0
            )
    }
    curlTurns.textSelected = { textSelectedNow }
    // The paper round the page turns with it, unless the controls (or the narration bar) lie
    // over it and the page is drawn smaller.
    curlTurns.zoomed = { controlsVisible || pageZoom != EpubPageZoom.None }
    // Anything that changes how the page looks makes a still taken before it stale.
    LaunchedEffect(highlights, pageZoom, preferences, darkTheme) { curlTurns.readerChanged() }

    DisposableEffect(navigator, density) {
        val nav = navigator
        val listener = nav?.let {
            EdgeTapNavigator(
                navigator = it,
                viewWidth = { it.publicationView.width },
                onCenterTap = { chromeVisible = !chromeVisible },
                enabled = { tapNavEnabled },
                rightToLeft = rightToLeft,
                onForward = forwardTurn,
                animated = { slideTurns },
                tapPosition = { x, width ->
                    epubTapPosition(pageGeometry, pageZoom, x, width.toFloat(), density)
                },
                curlTurn = { forward -> curlTurns.tap(forward) },
            ).also { l -> it.addInputListener(l) }
        }
        onDispose { if (nav != null && listener != null) nav.removeInputListener(listener) }
    }

    SharedEpubReaderScreen(
        state = EpubReaderUiState.Ready(
            title = state.title,
            toc = tocEntries,
            currentTocRef = currentTocRef,
            remoteResumePercent = state.remoteResumePercent,
            syncNotice = state.syncNotice,
            isReflowable = isReflowable,
            isVerticalText = verticalText,
        ),
        bookKey = bookKey,
        onBack = onBack,
        preferences = preferences,
        downloadedFonts = state.fonts,
        bookmarks = bookmarks,
        highlights = highlights,
        currentBookmark = currentBookmark,
        chromeVisible = controlsVisible,
        onSettingsShown = { settingsShown = it },
        selecting = selecting,
        pageBackground = Color(preferences.epubBackgroundColor(darkTheme, wideViewport)),
        activeHighlightId = activeHighlightId,
        onActiveHighlightChange = { activeHighlightId = it },
        onAddBookmark = { currentLocator?.let(onAddBookmark) },
        onDeleteBookmark = onDeleteBookmark,
        onGoToBookmark = ::goToBookmark,
        onGoToToc = { entry -> flatToc.getOrNull(entry.ref.toIntOrNull() ?: -1)?.let { (_, link) -> navigator?.go(link, true) } },
        onGoToHighlight = { h -> state.publication.locatorOf(h)?.let { navigator?.go(it, true) } },
        onSetNote = onSetNote,
        onSetColor = onSetColor,
        onSetStyle = onSetStyle,
        highlightColors = highlightColors,
        onDeleteHighlight = onDeleteHighlight,
        onRetryHighlightUpload = onRetryHighlightUpload,
        onJumpToRemoteResume = { state.remoteResumeLocator?.let { navigator?.go(it, true) } },
        onDismissRemoteResume = {},
        onUpdatePreferences = onUpdatePreferences,
        onMarginTap = { position ->
            val nav = navigator
            when ((if (tapNavEnabled) ReaderTapZone.at(position) else ReaderTapZone.MIDDLE).turnsForward(rightToLeft())) {
                true -> if (!curlTurns.tap(true)) nav?.goForward(slideTurns)?.let(forwardTurn)
                false -> if (!curlTurns.tap(false)) nav?.goBackward(slideTurns)
                null -> chromeVisible = !chromeVisible
            }
        },
        onMarginSwipe = { leftwards ->
            val forward = leftwards != rightToLeft()
            if (curlTurns.tap(forward)) {
                Unit
            } else if (forward) {
                navigator?.goForward(slideTurns)?.let(forwardTurn)
            } else {
                navigator?.goBackward(slideTurns)
            }
        },
        readAlong = readAlong,
        onReadAlongHere = {
            val nav = navigator
            if (nav != null && readAlong != null) scope.launch { nav.startNarrationHere(state.publication, readAlong) }
        },
        readAloud = readAloud,
        readAlongAi = readAlongAi,
        readAlongAiOffered = readAlongAiOffered,
        onReadAlongAiHere = onReadAlongAiHere,
        pendingListen = pendingListen,
        onPendingListenHandled = { pendingListen = null },
        coverUrl = state.coverUrl,
        bookTitle = state.title,
        lookUp = state.lookUp,
        xray = state.xray,
        barValues = ReaderBarValues(
            bookTitle = state.title,
            bookSeries = state.series,
            authors = state.authors,
            chapterTitle = barChapterIndex?.let { tocEntries.getOrNull(it)?.title },
            chapterNumber = barChapterIndex?.plus(1),
            bookPage = currentLocator?.locations?.position,
            bookPages = lastPosition.takeIf { it > 0 },
            bookProgress = currentLocator?.locations?.totalProgression,
        ).withChapterPositions(barChapterIndex, chapterStarts, currentLocator?.locations?.position, lastPosition),
        barFontFamily = barFontFamily,
        onEndOfBook = onFinished,
        atEnd = atEnd,
        peek = peek,
        position = currentLocator?.locations?.position,
        positionCount = lastPosition,
        pageKey = currentLocator,
        chapters = chapterMarks,
        onGoToPosition = { p -> positions.getOrNull(p - 1)?.let { navigator?.go(it, false) } },
        // issue #805 — curl drags start anywhere on the page, its margins too.
        pageGestures = Modifier.epubCurlDrags(curlTurns),
        readerContent = { geometry, zoom ->
            var nudge by remember { mutableStateOf(false) }
            SideEffect {
                pageZoom = zoom
                pageGeometry = geometry
            }
            LaunchedEffect(preferences, darkTheme, geometry, navigator) {
                val nav = navigator ?: return@LaunchedEffect
                // issue #809 — two pages becoming one show the furthest; see EpubSpreadKeeper.
                // (A newer change restarts this, and clears `changing` once it's done.)
                val keep = spreadKeeper.target(geometry.spread, nav.currentLocator.value)
                curlTurns.cancel()
                spreadKeeper.changing = true
                nav.submitPreferences(
                    preferences.toEpubPreferences(
                        darkTheme, geometry.spread, geometry.spreadPageMargin, availableFontIds = fontIds,
                    ),
                )
                // Readium keeps column offsets from the old viewport size, which truncates text or
                // shows the next page. Hiding the toolbar fixes it because the WebView is resized,
                // so resize it by 1dp after changes settle (debounced while a slider moves).
                kotlinx.coroutines.delay(300)
                nudge = true
                kotlinx.coroutines.delay(150)
                nudge = false
                kotlinx.coroutines.delay(150)
                nav.go(keep ?: nav.currentLocator.value, false)
                kotlinx.coroutines.delay(SPREAD_MEASURE_DELAY_MS)
                spreadKeeper.measure(nav, byLayout = true)
                spreadKeeper.changing = false
            }
            androidx.compose.foundation.layout.Box(
                // issue #805 — draws the curl over the reader.
                Modifier.fillMaxSize().padding(bottom = if (nudge) 1.dp else 0.dp).epubCurl(curlTurns),
            ) {
                AndroidView(
                    factory = { ctx ->
                        val container = FragmentContainerView(ctx).apply {
                            id = View.generateViewId()
                            layoutParams = FrameLayout.LayoutParams(
                                FrameLayout.LayoutParams.MATCH_PARENT,
                                FrameLayout.LayoutParams.MATCH_PARENT,
                            )
                        }
                        curlTurns.pageView = container
                        // issue #479 — fixed-layout pages narrowed to fit their slot's height.
                        if (fixedLayout) {
                            container.viewTreeObserver.addOnGlobalLayoutListener { fitFixedLayoutPages(container) }
                        }
                        if (fragmentManager.findFragmentByTag(NAV_FRAGMENT_TAG) == null &&
                            !fragmentManager.isStateSaved
                        ) {
                            fragmentManager.commit {
                                setReorderingAllowed(true)
                                add(container.id, EpubNavigatorFragment::class.java, null, NAV_FRAGMENT_TAG)
                            }
                        }
                        // issue #699 — the view itself is zoomed, inside a frame that isn't, so
                        // touches and text selection land where the page is drawn.
                        TouchedFrame(ctx, onTouch = { fingerDown = it }).apply {
                            clipChildren = false
                            addView(container)
                        }
                    },
                    update = { frame ->
                        frame.getChildAt(0).apply {
                            pivotX = 0f
                            pivotY = 0f
                            scaleX = zoom.scale
                            scaleY = zoom.scale
                            translationX = zoom.left * density
                            translationY = zoom.top * density
                        }
                    },
                    modifier = Modifier.fillMaxSize(),
                )
            }
        },
    )
}

/** Says when a finger goes down on what it holds, and when the last one lifts. */
private class TouchedFrame(context: Context, private val onTouch: (Boolean) -> Unit) : FrameLayout(context) {
    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> onTouch(true)
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> onTouch(false)
        }
        return super.dispatchTouchEvent(event)
    }
}

private fun flatten(links: List<Link>, depth: Int = 0): List<Pair<Int, Link>> =
    links.flatMap { link -> listOf(depth to link) + flatten(link.children, depth + 1) }

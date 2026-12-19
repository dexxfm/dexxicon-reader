package net.dexxicon.reader.shared.reader.pdf

import net.dexxicon.reader.shared.reader.ScreenRefreshFlash
import net.dexxicon.reader.shared.reader.PageTurnQuestionHost
import net.dexxicon.reader.shared.reader.PageTurnSettings
import net.dexxicon.reader.shared.reader.EndOfBookPill

import net.dexxicon.reader.shared.reader.ReaderChoice
import net.dexxicon.reader.shared.reader.ReaderBars
import net.dexxicon.reader.shared.reader.ReaderBarSettings
import net.dexxicon.reader.shared.reader.ReaderBarValues
import net.dexxicon.reader.shared.reader.ReaderBarSettingsContent
import net.dexxicon.reader.shared.reader.ReaderSettings
import net.dexxicon.reader.shared.reader.ReaderSettingsNav
import net.dexxicon.reader.shared.reader.ReaderSettingsPanel
import net.dexxicon.reader.shared.reader.ReaderSettingsSubPage
import net.dexxicon.reader.shared.reader.ReaderSettingsTab
import net.dexxicon.reader.shared.reader.ReaderScreenOnSetting
import net.dexxicon.reader.shared.reader.TocList
import net.dexxicon.reader.shared.reader.ReaderNav
import net.dexxicon.reader.shared.reader.ReaderNavSheet
import net.dexxicon.reader.shared.reader.ReaderNavTab
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import net.dexxicon.reader.shared.sideControls
import net.dexxicon.reader.shared.SideColumnGap
import net.dexxicon.reader.shared.SideColumnControls
import net.dexxicon.reader.shared.SideColumnButton
import androidx.compose.ui.graphics.luminance
import net.dexxicon.reader.core.designsystem.theme.LocalDarkTheme
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.MenuBook
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.BookmarkBorder
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.ScaffoldDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import net.dexxicon.reader.core.designsystem.component.BackPill
import net.dexxicon.reader.core.designsystem.component.PillTopBarHeight
import net.dexxicon.reader.core.designsystem.component.ToolPill
import net.dexxicon.reader.core.datastore.ReaderDisplayPreferences
import net.dexxicon.reader.core.datastore.ReaderFitMode
import net.dexxicon.reader.core.datastore.ReaderScrollMode
import net.dexxicon.reader.core.datastore.ReaderSwipeSensitivity
import net.dexxicon.reader.core.datastore.ReaderTheme
import net.dexxicon.reader.core.model.Bookmark
import net.dexxicon.reader.shared.reader.epub.TocEntry
import net.dexxicon.reader.shared.reader.ReaderChrome
import net.dexxicon.reader.shared.reader.PeekQuestion
import net.dexxicon.reader.shared.reader.PeekRules
import net.dexxicon.reader.shared.reader.PeekSwitch
import net.dexxicon.reader.shared.reader.ReaderPeek
import net.dexxicon.reader.shared.reader.ReaderBrightness
import net.dexxicon.reader.shared.reader.ReaderBrightnessSetting
import net.dexxicon.reader.shared.reader.rememberReaderBrightness
import net.dexxicon.reader.shared.reader.readerBrightnessGesture
import net.dexxicon.reader.shared.reader.lookup.LookUpController
import net.dexxicon.reader.shared.reader.lookup.LookUpSheet
import net.dexxicon.reader.shared.reader.xray.XRayButton
import net.dexxicon.reader.shared.reader.xray.XRayController
import net.dexxicon.reader.shared.reader.xray.XRayOverlay
import net.dexxicon.reader.shared.reader.xray.XRaySheets
import net.dexxicon.reader.shared.reader.xray.XRaySideButton
import androidx.compose.material.icons.filled.PersonSearch

/**
 * Phase 3 of the shared-reader-chrome redesign (issue #183) — the PDF reader's chrome, ported
 * from `feature/reader-pdf`'s original `PdfReaderScreen.kt`/`ReaderContent`. Simpler than
 * EPUB's: no highlights (PDF bookmarks only) and no remote-resume banner (see
 * [PdfProgressBridge]'s own doc comment for why). Native centre taps toggle [chromeVisible].
 *
 * The page-turn drag gesture (Android's `pageTurnGesture`, built on `PDFView
 * .canScrollHorizontally`) stays entirely native — like EPUB's edge-tap navigation, it has no
 * portable equivalent and doesn't need one; [readerContent] is just the raw page surface.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PdfReaderScreen(
    state: PdfReaderUiState,
    onBack: () -> Unit,
    /** issue #828 — the server and the book, so the reader remembers which tab its sheet was on. */
    bookKey: String = "",
    preferences: ReaderDisplayPreferences = ReaderDisplayPreferences(),
    bookmarks: List<Bookmark> = emptyList(),
    currentBookmark: Bookmark? = null,
    currentPage: Int = 1,
    barValues: ReaderBarValues = ReaderBarValues(),
    chromeVisible: Boolean = true,
    onAddBookmark: () -> Unit = {},
    onDeleteBookmark: (String) -> Unit = {},
    onGoToBookmark: (Bookmark) -> Unit = {},
    onGoToToc: (TocEntry) -> Unit = {},
    onGoToPage: (Int) -> Unit = {},
    onUpdatePreferences: suspend ((ReaderDisplayPreferences) -> ReaderDisplayPreferences) -> Unit = {},
    /** issue #583 — the way on to the end of the book, shown on the last page; null when it isn't offered. */
    onEndOfBook: (() -> Unit)? = null,
    /** issue #822 — Peek for this book: the switch, the footer's "Peeking" and the Track question. */
    peek: ReaderPeek? = null,
    /** issue #811, part 4 — the Look up sheet, where an X-Ray card shows. */
    lookUp: LookUpController? = null,
    /** issue #811, part 4 — X-Ray, for a PDF with text to read; null for one without (scanned pages). */
    xray: XRayController? = null,
    /**
     * issue #840 — whether the settings panel is open. The reader's controls (and the status bar)
     * step aside while it is, so the page shows at its full size: the platform hides its bars.
     */
    onSettingsShown: (Boolean) -> Unit = {},
    readerContent: @Composable () -> Unit = {},
) {
    val brightness = rememberReaderBrightness(preferences.brightnessGesture)
    val peeking = peek?.peeking?.collectAsState()?.value == true
    when (state) {
        is PdfReaderUiState.Loading -> Center { CircularProgressIndicator() }
        is PdfReaderUiState.Error -> Center {
            Text(
                state.message,
                color = MaterialTheme.colorScheme.error,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(32.dp),
            )
        }
        is PdfReaderUiState.Ready -> ReaderContent(
            state = state,
            bookKey = bookKey,
            onBack = onBack,
            preferences = preferences,
            bookmarks = bookmarks,
            currentBookmark = currentBookmark,
            currentPage = currentPage,
            barValues = barValues.copy(
                bookTitle = barValues.bookTitle.ifBlank { state.title },
                bookPage = currentPage.takeIf { state.pageCount > 0 },
                bookPages = state.pageCount.takeIf { it > 0 },
                bookProgress = currentPage.toDouble().div(state.pageCount).takeIf { state.pageCount > 0 },
            ),
            controlsShown = chromeVisible,
            onAddBookmark = onAddBookmark,
            onDeleteBookmark = onDeleteBookmark,
            onGoToBookmark = onGoToBookmark,
            onGoToToc = onGoToToc,
            onGoToPage = onGoToPage,
            onUpdatePreferences = onUpdatePreferences,
            // issue #822 — a book read on Peek isn't finished by reading to its end.
            onEndOfBook = onEndOfBook?.takeIf { state.pageCount > 0 && currentPage >= state.pageCount && !peeking },
            brightness = brightness,
            peek = peek?.takeIf { peeking },
            xray = xray,
            onSettingsShown = onSettingsShown,
            readerContent = readerContent,
        )
    }
    // issue #811, part 4 — an X-Ray card (the Look up sheet's X-Ray tab) and X-Ray's own sheets.
    lookUp?.let { LookUpSheet(it) }
    xray?.let { XRaySheets(it) }
    // issue #822 — Go back to the saved page.
    peek?.let { p ->
        PeekQuestion(p) { saved ->
            val pageCount = (state as? PdfReaderUiState.Ready)?.pageCount ?: 0
            val page = PeekRules.placeOf(saved, audiobook = false)?.let { place ->
                place.page ?: place.percent?.let { (it * pageCount).toInt() + 1 }
            }
            if (page != null && pageCount > 0) onGoToPage(page.coerceIn(1, pageCount))
        }
    }
    // issue #817 — the one-time Curl question, in a PDF read in pages.
    if (state is PdfReaderUiState.Ready) PageTurnQuestionHost(preferences, turnsPages = !preferences.scroll, onUpdatePreferences)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ReaderContent(
    state: PdfReaderUiState.Ready,
    bookKey: String,
    brightness: ReaderBrightness,
    onBack: () -> Unit,
    preferences: ReaderDisplayPreferences,
    bookmarks: List<Bookmark>,
    currentBookmark: Bookmark?,
    currentPage: Int,
    barValues: ReaderBarValues,
    controlsShown: Boolean,
    onAddBookmark: () -> Unit,
    onDeleteBookmark: (String) -> Unit,
    onGoToBookmark: (Bookmark) -> Unit,
    onGoToToc: (TocEntry) -> Unit,
    onGoToPage: (Int) -> Unit,
    onUpdatePreferences: suspend ((ReaderDisplayPreferences) -> ReaderDisplayPreferences) -> Unit,
    onEndOfBook: (() -> Unit)?,
    peek: ReaderPeek?,
    xray: XRayController?,
    onSettingsShown: (Boolean) -> Unit,
    readerContent: @Composable () -> Unit,
) {
    val scope = rememberCoroutineScope()
    // issue #828 — Chapters and Bookmarks share one sheet.
    var showNav by remember { mutableStateOf(false) }
    var showSettings by remember { mutableStateOf(false) }
    // issue #840 — the controls step aside while the settings are open, so the page shows at its full size.
    val chromeVisible = controlsShown && !showSettings
    LaunchedEffect(showSettings) { onSettingsShown(showSettings) }
    // issue #308 — the app's theme, not the phone's.
    val darkTheme = LocalDarkTheme.current
    val surface = preferences.theme.pdfSurfaceColor(darkTheme, preferences)
    // Issue #355 — on the iPhone Duo the toolbar stands in the side column or the status band.
    val sideControls = sideControls()
    val toggleBookmark = { currentBookmark?.let { onDeleteBookmark(it.id) } ?: onAddBookmark() }

    Box(Modifier.fillMaxSize()) {
    ReaderBars(
        preferences = preferences,
        values = barValues,
        background = surface,
        foreground = preferences.paintedColors?.let { Color(it.text) }
            ?: if (surface.luminance() < 0.5f) Color(0xFFE6E7EA) else Color(0xFF1B1C1F),
        visible = ReaderChrome.barsVisible(chromeVisible, preferences.alwaysShowBars),
        peeking = peek != null,
    ) {
    Scaffold(
        containerColor = surface,
        // issue #686 — while a middle tap has hidden the status bar, the page runs to the bottom edge.
        contentWindowInsets = if (ReaderChrome.systemBarsHidden(chromeVisible)) {
            WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Top)
        } else {
            ScaffoldDefaults.contentWindowInsets
        },
        // issue #308 — the page-count label sits straight on the reading background, which can be
        // dark even in a light app (Grey, Black), so pick its colour from the background itself.
        contentColor = if (surface.luminance() < 0.5f) Color(0xFFE6E7EA) else Color(0xFF1B1C1F),
        topBar = {
            if (chromeVisible && sideControls == null) TopAppBar(
                // issue #496 — as tall as the pills' tap rows, so they sit close under the status bar.
                expandedHeight = PillTopBarHeight,
                // issue #488 — clear of the Back pill, and cut short with an ellipsis.
                title = { Text(state.title, Modifier.padding(start = 8.dp), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = { BackPill(onBack) },
                actions = {
                    ToolPill {
                        IconButton(onClick = toggleBookmark) {
                            Icon(
                                if (currentBookmark != null) Icons.Filled.Bookmark else Icons.Filled.BookmarkBorder,
                                contentDescription = if (currentBookmark != null) "Remove bookmark" else "Add bookmark",
                            )
                        }
                        // issue #811 — X-Ray, right after Add bookmark, as in an EPUB.
                        xray?.let { XRayButton(it) }
                        // issue #828 — Chapters and Bookmarks, as tabs of one sheet.
                        IconButton(onClick = { showNav = true }) {
                            Icon(Icons.AutoMirrored.Filled.MenuBook, contentDescription = NAV_DESCRIPTION)
                        }
                        IconButton(onClick = { showSettings = true }) {
                            Icon(Icons.Filled.Tune, contentDescription = "Display settings")
                        }
                    }
                },
            )
        },
        bottomBar = {
            if (chromeVisible && state.pageCount > 1) {
                // issue #306 — clear of the navigation bar (3-button nav drew over the slider) and,
                // in landscape, the camera cutout.
                Column(
                    Modifier
                        .fillMaxWidth()
                        .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom))
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                ) {
                    // issue #687 — no page-number text: the footer bar shows the page. The
                    // slider still says it for screen readers.
                    Slider(
                        value = currentPage.coerceIn(1, state.pageCount).toFloat(),
                        onValueChange = { v -> onGoToPage(v.toInt().coerceIn(1, state.pageCount)) },
                        valueRange = 1f..state.pageCount.toFloat(),
                        modifier = Modifier.semantics {
                            contentDescription = "Page slider"
                            stateDescription = "Page $currentPage of ${state.pageCount}"
                        },
                    )
                }
            }
        },
    ) { padding ->
        Box(
            Modifier.fillMaxSize()
                .padding(padding)
                .consumeWindowInsets(padding)
                .windowInsetsPadding(WindowInsets.displayCutout)
                .readerBrightnessGesture(brightness, preferences.brightnessGesture),
        ) {
            readerContent()
            // issue #811 — X-Ray's progress and the way back after a jump.
            xray?.let { XRayOverlay(it) }
            EndOfBookPill(onEndOfBook, Modifier.align(Alignment.BottomCenter))
            // issue #822 — Peeking / Track over the bottom of the page.
            if (peek != null && chromeVisible) {
                PeekSwitch(peek, Modifier.align(Alignment.BottomCenter).padding(bottom = 16.dp))
            }
            // issue #613 — E-ink's "Screen refresh" flash.
            ScreenRefreshFlash(currentPage, preferences)
        }
    }
    }
    if (chromeVisible && sideControls != null) {
        SideColumnControls(sideControls) {
            SideColumnButton("chevron.left", Icons.AutoMirrored.Filled.ArrowBack, "Back", onBack)
            SideColumnGap()
            SideColumnButton(
                symbol = if (currentBookmark != null) "bookmark.fill" else "bookmark",
                fallback = if (currentBookmark != null) Icons.Filled.Bookmark else Icons.Filled.BookmarkBorder,
                contentDescription = if (currentBookmark != null) "Remove bookmark" else "Add bookmark",
                onClick = toggleBookmark,
                active = currentBookmark != null,
            )
            xray?.let {
                XRaySideButton(it) { active, onClick -> SideColumnButton("person.crop.circle.badge.magnifyingglass", Icons.Filled.PersonSearch, "X-Ray", onClick, active = active) }
            }
            SideColumnButton("book", Icons.AutoMirrored.Filled.MenuBook, NAV_DESCRIPTION, { showNav = true })
            SideColumnButton("slider.horizontal.3", Icons.Filled.Tune, "Display settings", { showSettings = true })
        }
    }
    // issue #840, #857 — the settings, in the bottom 40%, over the page at its full size.
    val changeSettings: ((ReaderDisplayPreferences) -> ReaderDisplayPreferences) -> Unit =
        { transform -> scope.launch { onUpdatePreferences(transform) } }
    ReaderSettingsPanel(
        open = showSettings,
        tabs = ReaderSettings.PAGE_TABS,
        preferences = preferences,
        onChange = changeSettings,
        onClose = { showSettings = false },
        themeNote = "The page colour applies to the margins and spacing — the PDF engine can't recolour " +
            "the page content itself.",
    ) { nav ->
        PdfDisplaySettings(nav, preferences, changeSettings)
    }
    }

    if (showNav) {
        ReaderNavSheet(
            book = bookKey,
            tabs = ReaderNav.PDF_TABS,
            hasChapters = state.toc.isNotEmpty(),
            bookmarkCount = bookmarks.size,
            onDismiss = { showNav = false },
        ) { tab ->
            when (tab) {
                ReaderNavTab.BOOKMARKS -> BookmarkList(
                    bookmarks = bookmarks,
                    onOpen = { b -> onGoToBookmark(b); showNav = false },
                    onDelete = { b -> onDeleteBookmark(b.id) },
                )
                // A PDF has no highlights: only Chapters and Bookmarks are offered.
                ReaderNavTab.CHAPTERS, ReaderNavTab.HIGHLIGHTS -> TocList(
                    entries = state.toc,
                    currentRef = state.currentTocRef,
                    onSelect = { entry -> onGoToToc(entry); showNav = false },
                )
            }
        }
    }

}

/** The PDF's bookmarks in page order, or the hint for how to add one. */
@Composable
private fun BookmarkList(
    bookmarks: List<Bookmark>,
    onOpen: (Bookmark) -> Unit,
    onDelete: (Bookmark) -> Unit,
) {
    if (bookmarks.isEmpty()) {
        Box(Modifier.fillMaxWidth().padding(24.dp), Alignment.Center) {
            Text("Tap the bookmark icon to save your place")
        }
        return
    }
    LazyColumn(Modifier.fillMaxWidth().padding(bottom = 24.dp)) {
        items(bookmarks.sortedBy { it.pageNumber() ?: Int.MAX_VALUE }, key = { it.id }) { b ->
            BookmarkRow(
                bookmark = b,
                onOpen = { onOpen(b) },
                onDelete = { onDelete(b) },
            )
        }
    }
}

/** issue #828 — what the button for the Chapters and Bookmarks sheet says to a screen reader (a PDF has no highlights). */
private const val NAV_DESCRIPTION = "Chapters and bookmarks"

@Composable
private fun BookmarkRow(
    bookmark: Bookmark,
    onOpen: () -> Unit,
    onDelete: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            Icons.Filled.Bookmark,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(18.dp),
        )
        Text(
            bookmark.title,
            style = MaterialTheme.typography.bodyMedium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f).padding(start = 12.dp).clickable(onClick = onOpen),
        )
        IconButton(onClick = onDelete) {
            Icon(Icons.Filled.Close, contentDescription = "Remove bookmark")
        }
    }
}

/** issue #840 — the settings panel's Page tab, and Header and footer bars inside it. */
@Composable
private fun PdfDisplaySettings(
    nav: ReaderSettingsNav,
    preferences: ReaderDisplayPreferences,
    onChange: ((ReaderDisplayPreferences) -> ReaderDisplayPreferences) -> Unit,
) {
    if (nav.subPage == ReaderSettingsSubPage.BARS) {
        ReaderBarSettingsContent(preferences, onChange)
        return
    }
    if (nav.tab != ReaderSettingsTab.PAGE) return
    ReaderChoice(
        title = "Page fit",
        // The engine only distinguishes fit-page from fit-width.
        entries = listOf(ReaderFitMode.PAGE_FIT, ReaderFitMode.PAGE_WIDTH),
        selected = if (preferences.pdfFitMode == ReaderFitMode.PAGE_WIDTH) {
            ReaderFitMode.PAGE_WIDTH
        } else {
            ReaderFitMode.PAGE_FIT
        },
        label = ::readerFitLabel,
        onSelect = { fit -> onChange { it.copy(pdfFitMode = fit) } },
    )
    ReaderChoice(
        title = "Reading mode",
        entries = listOf(ReaderScrollMode.PAGED, ReaderScrollMode.SCROLL),
        selected = if (preferences.scrollMode == ReaderScrollMode.PAGED) {
            ReaderScrollMode.PAGED
        } else {
            ReaderScrollMode.SCROLL
        },
        label = ::readerScrollModeLabel,
        onSelect = { mode -> onChange { it.copy(scrollMode = mode) } },
    )
    if (preferences.scrollMode == ReaderScrollMode.PAGED) {
        ReaderChoice(
            title = "Page-turn swipe",
            entries = ReaderSwipeSensitivity.entries,
            selected = preferences.swipeSensitivity,
            label = { it.label },
            onSelect = { s -> onChange { it.copy(swipeSensitivity = s) } },
        )
    }
    // issue #613
    PageTurnSettings(preferences, onChange)
    ReaderBrightnessSetting(preferences, onChange)
    ReaderScreenOnSetting(preferences, onChange)
    ReaderBarSettings(preferences, onChange, onOpen = { nav.open(ReaderSettingsSubPage.BARS) })
}

private fun readerFitLabel(fit: ReaderFitMode): String = when (fit) {
    ReaderFitMode.PAGE_FIT -> "Fit"
    ReaderFitMode.PAGE_WIDTH -> "Width"
    ReaderFitMode.PAGE_HEIGHT -> "Height"
    ReaderFitMode.ACTUAL_SIZE -> "Actual size"
}

private fun readerScrollModeLabel(mode: ReaderScrollMode): String = when (mode) {
    ReaderScrollMode.PAGED -> "Paged"
    ReaderScrollMode.SCROLL -> "Scroll"
    ReaderScrollMode.CONTINUOUS -> "Continuous"
}

/** The page a bookmark points at, from its stored Readium locator. Null for foreign ones. */
private fun Bookmark.pageNumber(): Int? = pageFromLocatorJson(locatorJson)

/**
 * The colour behind the pages — pure Compose, no Readium dependency, so (unlike EPUB's own
 * preferences mapping) this lives here instead of being duplicated per native embed. PDFium/
 * PDFKit both render page content as opaque bitmaps, so this only shows in the page spacing,
 * the margins and when zoomed out — not on the page itself.
 */
private fun ReaderTheme.pdfSurfaceColor(appInDark: Boolean, preferences: ReaderDisplayPreferences): Color = when (this) {
    ReaderTheme.SYSTEM -> if (appInDark) Color(0xFF101114) else Color(0xFFF6F6F6)
    ReaderTheme.LIGHT -> Color(0xFFF6F6F6)
    ReaderTheme.SEPIA -> Color(0xFFEFE6D3)
    ReaderTheme.GREY -> Color(0xFF3A3D42)
    ReaderTheme.DARK -> Color(0xFF101114)
    // issue #261 — the painted palettes, from the one place they're defined.
    ReaderTheme.SEPIA_DARK, ReaderTheme.FERN, ReaderTheme.ARCTIC, ReaderTheme.MIDNIGHT, ReaderTheme.NORD,
    ReaderTheme.AMBER_NIGHT, ReaderTheme.DARK_MOSS, ReaderTheme.EINK, ReaderTheme.CUSTOM_1, ReaderTheme.CUSTOM_2 ->
        Color(preferences.copy(theme = this).paintedColors!!.background)
}

@Composable
private fun Center(content: @Composable () -> Unit) {
    Surface(Modifier.fillMaxSize()) {
        Box(Modifier.fillMaxSize(), Alignment.Center) { content() }
    }
}

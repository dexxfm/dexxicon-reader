package net.dexxicon.reader.shared.reader.comic

import net.dexxicon.reader.shared.reader.PeekQuestion
import net.dexxicon.reader.shared.reader.PeekRules
import net.dexxicon.reader.shared.reader.PeekSwitch
import net.dexxicon.reader.shared.reader.ReaderPeek
import net.dexxicon.reader.shared.reader.ScreenRefreshFlash
import net.dexxicon.reader.shared.reader.PageTurnQuestionHost
import net.dexxicon.reader.shared.reader.PageTurnSettings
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
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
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
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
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
import net.dexxicon.reader.core.datastore.ComicPicture
import net.dexxicon.reader.core.datastore.ComicPictureChoice
import net.dexxicon.reader.core.datastore.ComicPictureScope
import net.dexxicon.reader.core.datastore.ReaderDisplayPreferences
import net.dexxicon.reader.core.datastore.ReaderFitMode
import net.dexxicon.reader.core.datastore.ReaderPageLayout
import net.dexxicon.reader.core.datastore.ReaderSwipeSensitivity
import net.dexxicon.reader.core.datastore.ReaderTheme
import net.dexxicon.reader.core.designsystem.component.BackPill
import net.dexxicon.reader.core.designsystem.component.LocalReaderBackdrop
import net.dexxicon.reader.core.designsystem.component.PillTopBarHeight
import net.dexxicon.reader.core.designsystem.component.ToolPill
import net.dexxicon.reader.shared.reader.ReaderChrome
import net.dexxicon.reader.shared.reader.ReaderBrightness
import net.dexxicon.reader.shared.reader.ReaderBrightnessSetting
import net.dexxicon.reader.shared.reader.rememberReaderBrightness
import net.dexxicon.reader.shared.reader.readerBrightnessGesture

/**
 * Phase 4 of the shared-reader-chrome redesign (issue #183) — the comic reader's chrome,
 * ported from `feature/reader-comic`'s original `ComicReaderScreen.kt`/`ReaderContent`.
 * Narrower than EPUB/PDF's: no bookmarks/TOC at all — just a title bar, a page slider, and a
 * settings sheet (swipe sensitivity, tap-navigation, right-to-left, page fit, background).
 *
 * [preferences]/[onUpdatePreferences] follow [net.dexxicon.reader.shared.reader.pdf
 * .PdfReaderScreen]'s own shape exactly — [ReaderFitMode]/[ReaderTheme] mean the same thing
 * they do there (fit-page vs. fit-width; a background colour that only shows in the letterbox
 * margins, since neither engine can recolour an opaque bitmap page) rather than anything
 * comic-specific, so the settings sheet reuses PDF's own two-option "Fit"/"Width" reduction.
 *
 * Guided view (issue #621) is a setting here on both platforms, as the pages themselves are drawn
 * in shared code ([ComicSpreadPager]); while it's on, edge taps and swipes step through the panels.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ComicReaderScreen(
    state: ComicReaderUiState,
    onBack: () -> Unit,
    chromeVisible: Boolean = true,
    preferences: ReaderDisplayPreferences = ReaderDisplayPreferences(),
    pageBackground: Color? = null,
    /** Whether the native embed is *actually* showing two pages side by side right now —
     *  resolved from [ReaderDisplayPreferences.pageLayout] plus (for [ReaderPageLayout.AUTO])
     *  its own viewport-width check, the same `>= 720dp/pt` threshold EPUB's own "Page layout"
     *  setting already uses. Affects the bottom bar's label and greys out "Page fit" (double-
     *  spread always fills height edge-to-edge, no seam — see the native embed's own
     *  `setPagePhotoViewsFitHeight`) here; pairing pages, syncing two navigators, and stepping
     *  by a whole spread are all native-embed concerns. */
    isDoubleSpread: Boolean = false,
    /** issue #204 — whether the viewport is wide enough to *offer* "Two-page" at all (the
     *  same `>= 720dp/pt` check as [isDoubleSpread]'s own AUTO resolution), independent of
     *  whether double-spread is showing right now — SINGLE can be explicitly selected on a
     *  wide screen too, and the chip still needs to know width to grey out DOUBLE correctly.
     *  Defaults `true` (permissive) so callers that don't care about this gating don't have to. */
    canUseDoubleSpread: Boolean = true,
    currentPage: Int = 1,
    barValues: ReaderBarValues = ReaderBarValues(),
    /** The last page on screen — [currentPage] itself unless a two-page spread is showing. */
    lastVisiblePage: Int = currentPage,
    onGoToPage: (Int) -> Unit = {},
    onUpdatePreferences: suspend ((ReaderDisplayPreferences) -> ReaderDisplayPreferences) -> Unit = {},
    /** Whether the Reading settings sheet is open, so a message can wait until it closes. */
    onSettingsShown: (Boolean) -> Unit = {},
    /** issue #622 — this comic's picture settings (no Picture row while null), and saving a change. */
    picture: ComicPictureChoice? = null,
    onPictureChange: (ComicPicture, ComicPictureScope) -> Unit = { _, _ -> },
    /** issue #622 — whether the Picture panel is open, and Hold to compare. */
    onPictureShown: (Boolean) -> Unit = {},
    comparing: Boolean = false,
    onCompare: (Boolean) -> Unit = {},
    /** issue #822 — Peek for this book: the switch, the footer's "Peeking" and the Track question. */
    peek: ReaderPeek? = null,
    readerContent: @Composable () -> Unit = {},
) {
    val brightness = rememberReaderBrightness(preferences.brightnessGesture)
    val peeking = peek?.peeking?.collectAsState()?.value == true
    when (state) {
        is ComicReaderUiState.Loading -> Center { CircularProgressIndicator() }
        is ComicReaderUiState.Error -> Center {
            Text(
                state.message,
                color = MaterialTheme.colorScheme.error,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(32.dp),
            )
        }
        is ComicReaderUiState.Ready -> ReaderContent(
            state = state,
            onBack = onBack,
            controlsShown = chromeVisible,
            preferences = preferences,
            pageBackground = pageBackground,
            isDoubleSpread = isDoubleSpread,
            canUseDoubleSpread = canUseDoubleSpread,
            currentPage = currentPage,
            barValues = barValues.copy(
                bookTitle = barValues.bookTitle.ifBlank { state.title },
                bookPage = currentPage.takeIf { state.pageCount > 0 },
                bookPages = state.pageCount.takeIf { it > 0 },
                bookProgress = currentPage.toDouble().div(state.pageCount).takeIf { state.pageCount > 0 },
            ),
            lastVisiblePage = lastVisiblePage,
            onGoToPage = onGoToPage,
            onUpdatePreferences = onUpdatePreferences,
            brightness = brightness,
            onSettingsShown = onSettingsShown,
            picture = picture,
            onPictureChange = onPictureChange,
            onPictureShown = onPictureShown,
            comparing = comparing,
            onCompare = onCompare,
            peek = peek?.takeIf { peeking },
            readerContent = readerContent,
        )
    }
    // issue #822 — Go back to the saved page.
    peek?.let { p ->
        PeekQuestion(p) { saved ->
            val pageCount = (state as? ComicReaderUiState.Ready)?.pageCount ?: 0
            val page = PeekRules.placeOf(saved, audiobook = false)?.let { place ->
                place.page ?: place.percent?.let { (it * pageCount).toInt() + 1 }
            }
            if (page != null && pageCount > 0) onGoToPage(page.coerceIn(1, pageCount))
        }
    }
    // issue #817 — the one-time Curl question; comics always turn page by page.
    if (state is ComicReaderUiState.Ready) PageTurnQuestionHost(preferences, turnsPages = true, onUpdatePreferences)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ReaderContent(
    state: ComicReaderUiState.Ready,
    brightness: ReaderBrightness,
    onBack: () -> Unit,
    controlsShown: Boolean,
    preferences: ReaderDisplayPreferences,
    pageBackground: Color?,
    isDoubleSpread: Boolean,
    canUseDoubleSpread: Boolean,
    currentPage: Int,
    barValues: ReaderBarValues,
    lastVisiblePage: Int,
    onGoToPage: (Int) -> Unit,
    onUpdatePreferences: suspend ((ReaderDisplayPreferences) -> ReaderDisplayPreferences) -> Unit,
    onSettingsShown: (Boolean) -> Unit,
    picture: ComicPictureChoice?,
    onPictureChange: (ComicPicture, ComicPictureScope) -> Unit,
    onPictureShown: (Boolean) -> Unit,
    comparing: Boolean,
    onCompare: (Boolean) -> Unit,
    peek: ReaderPeek?,
    readerContent: @Composable () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var showSettings by remember { mutableStateOf(false) }
    // issue #622 — the Picture settings (issue #840: inside the settings panel, in place of its tabs).
    var showPicture by remember { mutableStateOf(false) }
    // issue #840 — the controls step aside while the settings are open, so the page shows at its full size.
    val chromeVisible = controlsShown && !showSettings
    LaunchedEffect(showSettings) { onSettingsShown(showSettings) }
    LaunchedEffect(showPicture) { onPictureShown(showPicture) }
    // issue #308 — the app's theme, not the phone's.
    val darkTheme = LocalDarkTheme.current
    val surface = pageBackground ?: preferences.theme.comicSurfaceColor(darkTheme, preferences)
    val barBackground = preferences.theme.comicSurfaceColor(darkTheme, preferences)
    // Issue #355 — on the iPhone Duo the toolbar stands in the side column or the status band.
    val sideControls = sideControls()

    Box(Modifier.fillMaxSize()) {
    ReaderBars(
        preferences = preferences,
        values = barValues,
        background = barBackground,
        foreground = preferences.paintedColors?.let { Color(it.text) }
            ?: if (barBackground.luminance() < 0.5f) Color(0xFFE6E7EA) else Color(0xFF1B1C1F),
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
            if (chromeVisible && sideControls == null) {
                TopAppBar(
                    // issue #496 — as tall as the pills' tap rows, so they sit close under the status bar.
                    expandedHeight = PillTopBarHeight,
                    // issue #488 — clear of the Back pill, and cut short with an ellipsis.
                    title = { Text(state.title, Modifier.padding(start = 8.dp), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    navigationIcon = { BackPill(onBack) },
                    actions = {
                        ToolPill {
                            IconButton(onClick = { showSettings = true }) {
                                Icon(Icons.Filled.Tune, contentDescription = "Reading settings")
                            }
                        }
                    },
                )
            }
        },
        bottomBar = {
            if (chromeVisible && state.pageCount > 1) {
                val pageLabel = if (lastVisiblePage > currentPage) {
                    "Page $currentPage–$lastVisiblePage of ${state.pageCount}"
                } else {
                    "Page $currentPage of ${state.pageCount}"
                }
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
                            stateDescription = pageLabel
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
            // issue #805 — the colour round the pages, for the curl to draw on.
            CompositionLocalProvider(LocalReaderBackdrop provides surface) { readerContent() }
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
            SideColumnButton("slider.horizontal.3", Icons.Filled.Tune, "Reading settings", { showSettings = true })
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
        themeNote = "Only shows around the page — comic art can't be recoloured.",
        onSubPage = { showPicture = it == ReaderSettingsSubPage.PICTURE },
        subPageActions = { page ->
            if (page == ReaderSettingsSubPage.PICTURE && picture != null) {
                ComicPictureActions(picture, onPictureChange, comparing, onCompare)
            }
        },
    ) { nav ->
        ComicSettings(
            nav = nav,
            preferences = preferences,
            onChange = changeSettings,
            isDoubleSpread = isDoubleSpread,
            canUseDoubleSpread = canUseDoubleSpread,
            picture = picture,
            onPictureChange = onPictureChange,
        )
    }
    }

}

/**
 * issue #840 — the settings panel's Page tab, and the Picture and Header and footer bars settings
 * inside it. The Theme tab is the panel's own (the theme list).
 */
@Composable
private fun ComicSettings(
    nav: ReaderSettingsNav,
    preferences: ReaderDisplayPreferences,
    onChange: ((ReaderDisplayPreferences) -> ReaderDisplayPreferences) -> Unit,
    isDoubleSpread: Boolean,
    canUseDoubleSpread: Boolean,
    picture: ComicPictureChoice?,
    onPictureChange: (ComicPicture, ComicPictureScope) -> Unit,
) {
    when (nav.subPage) {
        ReaderSettingsSubPage.BARS -> {
            ReaderBarSettingsContent(preferences, onChange)
            return
        }
        ReaderSettingsSubPage.PICTURE -> {
            if (picture != null) ComicPictureBody(picture, onPictureChange)
            return
        }
        ReaderSettingsSubPage.CUSTOM_MARGINS -> return
        null -> if (nav.tab != ReaderSettingsTab.PAGE) return
    }
    Column(Modifier.fillMaxWidth()) {
        // Same two-option reduction as PDF's own "Page fit" — the underlying engines don't
        // distinguish anything finer than fit-page vs. fit-width.
        ReaderChoice(
            title = "Page fit",
            entries = listOf(ReaderFitMode.PAGE_FIT, ReaderFitMode.PAGE_WIDTH),
            selected = if (preferences.comicFitMode == ReaderFitMode.PAGE_WIDTH) ReaderFitMode.PAGE_WIDTH else ReaderFitMode.PAGE_FIT,
            label = { if (it == ReaderFitMode.PAGE_WIDTH) "Width" else "Fit" },
            onSelect = { fit -> onChange { it.copy(comicFitMode = fit) } },
            enabled = !isDoubleSpread && !preferences.comicGuidedView,
        )
        if (isDoubleSpread || preferences.comicGuidedView) {
            Text(
                if (preferences.comicGuidedView) {
                    "Guided view always fits the whole page."
                } else {
                    "Two-page layout always fits the whole spread — pinch or double-tap to zoom in."
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        ReaderChoice(
            title = "Page layout",
            entries = ReaderPageLayout.entries,
            selected = preferences.pageLayout,
            label = ::comicPageLayoutLabel,
            onSelect = { layout -> onChange { it.copy(pageLayout = layout) } },
            optionEnabled = { it != ReaderPageLayout.DOUBLE || canUseDoubleSpread },
        )
        if (preferences.pageLayout == ReaderPageLayout.DOUBLE && !canUseDoubleSpread) {
            Text(
                "Screen is too narrow for Two-page — showing Single instead.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        // issue #622
        if (picture != null) {
            ComicPictureRow(picture.picture, { nav.open(ReaderSettingsSubPage.PICTURE) }, Modifier.padding(top = 12.dp))
        }

        ReaderChoice(
            title = "Page-turn swipe",
            entries = net.dexxicon.reader.core.datastore.ReaderSwipeSensitivity.entries,
            selected = preferences.swipeSensitivity,
            label = { it.label },
            onSelect = { s -> onChange { it.copy(swipeSensitivity = s) } },
        )
        // issue #613
        PageTurnSettings(preferences, onChange)
        Row(
            Modifier.fillMaxWidth().padding(top = 20.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    "Tap edges to turn pages",
                    style = MaterialTheme.typography.titleMedium,
                )
                if (preferences.comicGuidedView) {
                    Text(
                        "In guided view, taps on the edges go to the next or previous panel.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            Switch(
                checked = preferences.tapNavigation,
                onCheckedChange = { enabled -> onChange { it.copy(tapNavigation = enabled) } },
            )
        }
        ReaderBrightnessSetting(preferences, onChange)
        Row(
            Modifier.fillMaxWidth().padding(top = 20.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text("Right-to-left (manga)", style = MaterialTheme.typography.titleMedium)
                Text(
                    "On automatically for this book's genre — override just for now",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Switch(
                checked = preferences.comicRightToLeft,
                onCheckedChange = { enabled -> onChange { it.copy(comicRightToLeft = enabled) } },
            )
        }
        Row(
            Modifier.fillMaxWidth().padding(top = 20.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text("Guided view", style = MaterialTheme.typography.titleMedium)
                Text(
                    "Shows one panel at a time, in reading order. Pages without separate panels are shown whole.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Switch(
                checked = preferences.comicGuidedView,
                onCheckedChange = { enabled -> onChange { it.copy(comicGuidedView = enabled) } },
            )
        }
        ReaderScreenOnSetting(preferences, onChange)
        ReaderBarSettings(preferences, onChange, onOpen = { nav.open(ReaderSettingsSubPage.BARS) })
    }
}

/** Same labels as EPUB's own `readerPageLayoutLabel` — duplicated per this file's own
 * established convention (see [comicSurfaceColor]'s doc comment) rather than shared. */
private fun comicPageLayoutLabel(layout: ReaderPageLayout): String = when (layout) {
    ReaderPageLayout.AUTO -> "Auto"
    ReaderPageLayout.SINGLE -> "Single"
    ReaderPageLayout.DOUBLE -> "Two-page"
}

/** Same shape as [net.dexxicon.reader.shared.reader.pdf.PdfReaderScreen]'s own
 * `pdfSurfaceColor` — duplicated per that function's own doc comment (a pure Compose mapping
 * with no engine dependency belongs beside its own reader, not in a shared-utilities file). */
private fun ReaderTheme.comicSurfaceColor(
    appInDark: Boolean,
    preferences: ReaderDisplayPreferences,
): Color = when (this) {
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

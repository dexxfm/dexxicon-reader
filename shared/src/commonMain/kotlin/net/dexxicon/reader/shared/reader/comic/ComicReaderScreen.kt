package net.dexxicon.reader.shared.reader.comic

import net.dexxicon.reader.core.designsystem.theme.einkSheetScrim
import net.dexxicon.reader.core.designsystem.theme.EinkAwareSheetHandle
import net.dexxicon.reader.shared.reader.ScreenRefreshFlash
import net.dexxicon.reader.shared.reader.PageTurnSettings
import net.dexxicon.reader.shared.reader.ReaderChoice
import net.dexxicon.reader.shared.reader.ReaderBars
import net.dexxicon.reader.shared.reader.ReaderBarSettings
import net.dexxicon.reader.shared.reader.ReaderBarValues
import net.dexxicon.reader.shared.reader.ReaderThemeSetting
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
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.FullscreenExit
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Scaffold
import androidx.compose.material3.ScaffoldDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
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
import net.dexxicon.reader.core.datastore.ReaderDisplayPreferences
import net.dexxicon.reader.core.datastore.ReaderFitMode
import net.dexxicon.reader.core.datastore.ReaderPageLayout
import net.dexxicon.reader.core.datastore.ReaderSwipeSensitivity
import net.dexxicon.reader.core.datastore.ReaderTheme
import net.dexxicon.reader.core.designsystem.component.BackPill
import net.dexxicon.reader.core.designsystem.component.PillTopBarHeight
import net.dexxicon.reader.core.designsystem.component.ToolPill
import net.dexxicon.reader.shared.reader.ReaderFullscreenButton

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
 * Smart zoom (issue #465) is a setting here on both platforms now that the pages themselves
 * are drawn in shared code ([ComicSpreadPager]); while it's on, edge taps are off (a swipe
 * steps through the panels instead).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ComicReaderScreen(
    state: ComicReaderUiState,
    onBack: () -> Unit,
    chromeVisible: Boolean = true,
    fullscreen: Boolean = false,
    onToggleFullscreen: (() -> Unit)? = null,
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
    readerContent: @Composable () -> Unit = {},
) {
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
            chromeVisible = chromeVisible,
            fullscreen = fullscreen,
            onToggleFullscreen = onToggleFullscreen,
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
            readerContent = readerContent,
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ReaderContent(
    state: ComicReaderUiState.Ready,
    onBack: () -> Unit,
    chromeVisible: Boolean,
    fullscreen: Boolean,
    onToggleFullscreen: (() -> Unit)?,
    preferences: ReaderDisplayPreferences,
    pageBackground: Color?,
    isDoubleSpread: Boolean,
    canUseDoubleSpread: Boolean,
    currentPage: Int,
    barValues: ReaderBarValues,
    lastVisiblePage: Int,
    onGoToPage: (Int) -> Unit,
    onUpdatePreferences: suspend ((ReaderDisplayPreferences) -> ReaderDisplayPreferences) -> Unit,
    readerContent: @Composable () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var showSettings by remember { mutableStateOf(false) }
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
        fullscreen = fullscreen,
    ) {
    Scaffold(
        containerColor = surface,
        contentWindowInsets = if (fullscreen) {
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
                            if (onToggleFullscreen != null) {
                                ReaderFullscreenButton(fullscreen, onToggleFullscreen)
                            }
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
                .windowInsetsPadding(WindowInsets.displayCutout),
        ) {
            readerContent()
            // issue #613 — E-ink's "Screen refresh" flash.
            ScreenRefreshFlash(currentPage, preferences)
        }
    }
    }
    if (chromeVisible && sideControls != null) {
        SideColumnControls(sideControls) {
            SideColumnButton("chevron.left", Icons.AutoMirrored.Filled.ArrowBack, "Back", onBack)
            SideColumnGap()
            if (onToggleFullscreen != null) {
                SideColumnButton(
                    symbol = if (fullscreen) "arrow.down.right.and.arrow.up.left" else "arrow.up.left.and.arrow.down.right",
                    fallback = if (fullscreen) Icons.Filled.FullscreenExit else Icons.Filled.Fullscreen,
                    contentDescription = if (fullscreen) "Exit fullscreen" else "Enter fullscreen",
                    onClick = onToggleFullscreen,
                )
            }
            SideColumnButton("slider.horizontal.3", Icons.Filled.Tune, "Reading settings", { showSettings = true })
        }
    }
    }

    if (showSettings) {
        ModalBottomSheet(scrimColor = einkSheetScrim(), dragHandle = EinkAwareSheetHandle, onDismissRequest = { showSettings = false }) {
            ComicSettings(
                preferences = preferences,
                onChange = { transform -> scope.launch { onUpdatePreferences(transform) } },
                isDoubleSpread = isDoubleSpread,
                canUseDoubleSpread = canUseDoubleSpread,
            )
        }
    }
}

@Composable
private fun ComicSettings(
    preferences: ReaderDisplayPreferences,
    onChange: ((ReaderDisplayPreferences) -> ReaderDisplayPreferences) -> Unit,
    isDoubleSpread: Boolean,
    canUseDoubleSpread: Boolean,
) {
    val tapNavigationEnabled = !preferences.comicSmartZoom
    val tapNavigationDisabledReason =
        if (preferences.comicSmartZoom) "Off while Smart zoom is on — swipe to step through panels instead." else null
    Column(
        Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(24.dp)
            .navigationBarsPadding(),
    ) {
        // issue #261 — the theme picker shared by every reader (and Book defaults).
        ReaderThemeSetting(preferences, onChange)
        Text(
            "Only shows around the page — comic art can't be recoloured.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        // Same two-option reduction as PDF's own "Page fit" — the underlying engines don't
        // distinguish anything finer than fit-page vs. fit-width.
        ReaderChoice(
            title = "Page fit",
            entries = listOf(ReaderFitMode.PAGE_FIT, ReaderFitMode.PAGE_WIDTH),
            selected = if (preferences.comicFitMode == ReaderFitMode.PAGE_WIDTH) ReaderFitMode.PAGE_WIDTH else ReaderFitMode.PAGE_FIT,
            label = { if (it == ReaderFitMode.PAGE_WIDTH) "Width" else "Fit" },
            onSelect = { fit -> onChange { it.copy(comicFitMode = fit) } },
            enabled = !isDoubleSpread,
        )
        if (isDoubleSpread) {
            Text(
                "Two-page layout always fits the whole spread — pinch or double-tap to zoom in.",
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
                    color = if (tapNavigationEnabled) {
                        MaterialTheme.colorScheme.onSurface
                    } else {
                        MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f)
                    },
                )
                if (tapNavigationDisabledReason != null) {
                    Text(
                        tapNavigationDisabledReason,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            Switch(
                checked = preferences.tapNavigation && tapNavigationEnabled,
                onCheckedChange = { enabled -> onChange { it.copy(tapNavigation = enabled) } },
                enabled = tapNavigationEnabled,
            )
        }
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
                Text("Smart zoom", style = MaterialTheme.typography.titleMedium)
                Text(
                    "Step through each panel in order, across both pages in Two-page layout, or " +
                        "double-tap a panel to zoom to it. Falls back to the full page when panels " +
                        "can't be detected.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Switch(
                checked = preferences.comicSmartZoom,
                onCheckedChange = { enabled -> onChange { it.copy(comicSmartZoom = enabled) } },
            )
        }
        ReaderBarSettings(preferences, onChange)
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
    ReaderTheme.SEPIA_DARK, ReaderTheme.MIDNIGHT, ReaderTheme.NORD, ReaderTheme.EINK, ReaderTheme.CUSTOM_1,
    ReaderTheme.CUSTOM_2 ->
        Color(preferences.copy(theme = this).paintedColors!!.background)
}

@Composable
private fun Center(content: @Composable () -> Unit) {
    Surface(Modifier.fillMaxSize()) {
        Box(Modifier.fillMaxSize(), Alignment.Center) { content() }
    }
}

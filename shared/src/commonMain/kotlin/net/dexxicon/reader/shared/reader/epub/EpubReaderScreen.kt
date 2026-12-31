package net.dexxicon.reader.shared.reader.epub

import net.dexxicon.reader.core.common.alphabetically
import net.dexxicon.reader.core.designsystem.theme.einkSheetScrim
import net.dexxicon.reader.core.designsystem.theme.EinkAwareSheetHandle
import net.dexxicon.reader.core.designsystem.theme.passage
import net.dexxicon.reader.shared.reader.ScreenRefreshFlash
import net.dexxicon.reader.shared.reader.PageTurnQuestionHost
import net.dexxicon.reader.shared.reader.PageTurnSettings
import net.dexxicon.reader.core.designsystem.theme.einkBorder
import net.dexxicon.reader.core.designsystem.theme.einkShadow
import net.dexxicon.reader.shared.reader.EndOfBookPill

import net.dexxicon.reader.shared.reader.ReaderChoice
import net.dexxicon.reader.shared.reader.ReaderBars
import net.dexxicon.reader.shared.reader.ReaderBrightness
import net.dexxicon.reader.shared.reader.ReaderBrightnessSetting
import net.dexxicon.reader.shared.reader.rememberReaderBrightness
import net.dexxicon.reader.shared.reader.readerBrightnessGesture
import net.dexxicon.reader.shared.reader.coversPage
import net.dexxicon.reader.shared.reader.rememberSteadyInsets
import net.dexxicon.reader.shared.reader.ReaderBarSettings
import net.dexxicon.reader.shared.reader.ReaderBarValues
import net.dexxicon.reader.shared.reader.ResetTextButton
import net.dexxicon.reader.shared.reader.textDefaultLabel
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
import net.dexxicon.reader.shared.reader.ReaderToolFit
import net.dexxicon.reader.shared.reader.windowIsLandscape
import net.dexxicon.reader.shared.SideColumnGap
import net.dexxicon.reader.shared.SideColumnControls
import net.dexxicon.reader.shared.SideColumnButton
import net.dexxicon.reader.shared.sideControls
import net.dexxicon.reader.shared.reader.xray.XRayButton
import net.dexxicon.reader.shared.reader.xray.XRayController
import net.dexxicon.reader.shared.reader.xray.XRayOverlay
import net.dexxicon.reader.shared.reader.xray.XRaySheets
import net.dexxicon.reader.shared.reader.xray.XRaySideButton
import androidx.compose.material.icons.filled.PersonSearch
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.absolutePadding
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.MenuBook
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.BookmarkBorder
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Headphones
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.filled.TextFields
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuAnchorType
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.FilledIconToggleButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.double
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import net.dexxicon.reader.core.designsystem.component.BackPill
import net.dexxicon.reader.core.designsystem.component.PillTopBarHeight
import net.dexxicon.reader.core.designsystem.component.ToolPill
import net.dexxicon.reader.core.designsystem.theme.Pill
import net.dexxicon.reader.core.datastore.ReaderDisplayPreferences
import net.dexxicon.reader.core.datastore.ReaderFontFamily
import net.dexxicon.reader.core.datastore.ReaderPageLayout
import net.dexxicon.reader.core.datastore.ReaderScrollMode
import net.dexxicon.reader.core.datastore.ReaderTheme
import net.dexxicon.reader.core.data.font.DownloadedFontFamily
import net.dexxicon.reader.core.data.font.FontScope
import net.dexxicon.reader.core.model.Bookmark
import net.dexxicon.reader.core.model.Highlight
import net.dexxicon.reader.core.model.HighlightColor
import net.dexxicon.reader.core.model.HighlightStyle
import net.dexxicon.reader.shared.reader.proportionalScaleLabel
import net.dexxicon.reader.shared.reader.ReaderProportionalScaleControl
import net.dexxicon.reader.shared.reader.PeekQuestion
import net.dexxicon.reader.shared.reader.PeekSwitch
import net.dexxicon.reader.shared.reader.ReaderPeek
import net.dexxicon.reader.shared.reader.lookup.LookUpController
import net.dexxicon.reader.shared.reader.lookup.LookUpSheet
import net.dexxicon.reader.shared.reader.readalong.ReadAlongController
import net.dexxicon.reader.shared.reader.readalong.NarrationPlace
import net.dexxicon.reader.shared.reader.readalong.ReadAlongOverlay
import net.dexxicon.reader.shared.reader.readaloud.Listen
import net.dexxicon.reader.shared.reader.readaloud.ListenAction
import net.dexxicon.reader.shared.reader.readaloud.ListenMenu
import net.dexxicon.reader.shared.reader.readaloud.ListenReadAlong
import net.dexxicon.reader.shared.reader.readalong.ai.AiReadAlongController
import net.dexxicon.reader.shared.reader.readalong.ai.AiReadAlongOverlay
import net.dexxicon.reader.shared.reader.readalong.ai.AiReadAlongSheets
import net.dexxicon.reader.shared.reader.readaloud.PendingListen
import net.dexxicon.reader.shared.reader.readaloud.ReadAloudController
import net.dexxicon.reader.shared.reader.readaloud.ReadAloudOverlay
import net.dexxicon.reader.shared.settings.SettingRow

/**
 * Phase 2 of the shared-reader-chrome redesign (issue #183) — the EPUB reader's chrome,
 * ported from `feature/reader-epub`'s original `EpubReaderScreen.kt`/`ReaderContent`. The
 * genuinely native pieces (the Readium navigator fragment/view controller itself, decoration
 * rendering, edge-tap navigation, the text-selection "Highlight" menu item, and translating a
 * [TocEntry.ref]/[Bookmark.locatorJson]/[Highlight.locatorJson] into a real jump) all stay
 * behind each platform's own embed point — [readerContent] renders that surface, and every
 * `onGoTo*` callback here is answered by native code holding the real navigator.
 *
 * [currentBookmark] is the bookmark (if any) whose position matches the current reading
 * location closely enough to be "here" — the native embed computes this the same way the
 * original screen did (closest [Bookmark.progression] within a small tolerance), since only
 * it tracks the live reading position.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EpubReaderScreen(
    state: EpubReaderUiState,
    onBack: () -> Unit,
    /** issue #828 — the server and the book, so the reader remembers which tab its sheet was on. */
    bookKey: String = "",
    preferences: ReaderDisplayPreferences = ReaderDisplayPreferences(),
    downloadedFonts: List<DownloadedFontFamily> = emptyList(),
    bookmarks: List<Bookmark> = emptyList(),
    highlights: List<Highlight> = emptyList(),
    currentBookmark: Bookmark? = null,
    chromeVisible: Boolean = true,
    /** issue #726 — text is being selected and needs the page at its full size: nothing lies over it. */
    selecting: Boolean = false,
    pageBackground: Color = Color.White,
    /** The highlight (if any) whose editor sheet is open — hoisted rather than owned
     * internally so a native decoration-tap listener (only it hears about a tap on a
     * rendered highlight) can open the editor too, the same way [chromeVisible] is hoisted
     * for the native edge-tap navigator to flip. */
    activeHighlightId: String? = null,
    onActiveHighlightChange: (String?) -> Unit = {},
    onAddBookmark: () -> Unit = {},
    onDeleteBookmark: (String) -> Unit = {},
    onGoToBookmark: (Bookmark) -> Unit = {},
    onGoToToc: (TocEntry) -> Unit = {},
    onGoToHighlight: (Highlight) -> Unit = {},
    onSetNote: (String, String?) -> Unit = { _, _ -> },
    onSetColor: (String, HighlightColor) -> Unit = { _, _ -> },
    onSetStyle: (String, HighlightStyle) -> Unit = { _, _ -> },
    /** The colours the highlight editor offers ([HighlightColor.palette]). */
    highlightColors: List<HighlightColor> = HighlightColor.palette(null),
    onDeleteHighlight: (String, Boolean) -> Unit = { _, _ -> },
    onRetryHighlightUpload: (String) -> Unit = {},
    onJumpToRemoteResume: () -> Unit = {},
    onDismissRemoteResume: () -> Unit = {},
    onUpdatePreferences: suspend ((ReaderDisplayPreferences) -> ReaderDisplayPreferences) -> Unit = {},
    onMarginTap: (Float) -> Unit = {},
    onMarginSwipe: (Boolean) -> Unit = {},
    /**
     * issue #856 — a finger came down on the page's margins (true), or lifted or was taken away
     * (false): there, and not on a control drawn over them, the iPhone's curl may take hold.
     */
    onMarginHold: (Boolean) -> Unit = {},
    /** issue #495 — the book's narration, once there is some to play; null for none. */
    readAlong: ReadAlongController? = null,
    /** issue #495 — starts the book's narration from the page on screen (the platform finds where). */
    onReadAlongHere: () -> Unit = {},
    /** issue #611 — the device's voice reading the book aloud; null where it can't (fixed layout). */
    readAloud: ReadAloudController? = null,
    /** issue #870 — Read Along (AI) with the book's paired audiobook; null when it has none. */
    readAlongAi: AiReadAlongController? = null,
    /** issue #870 — Read Along (AI) is in the Listen menu: with [readAlongAi] null, greyed out (no paired audiobook). */
    readAlongAiOffered: Boolean = false,
    /** issue #870 — starts Read Along (AI) from the page on screen (the platform finds where). */
    onReadAlongAiHere: () -> Unit = {},
    /** issue #611 — "Read from here" on a narrated book, waiting for the choice of voice. */
    pendingListen: PendingListen? = null,
    onPendingListenHandled: () -> Unit = {},
    /** issue #619 — the dictionary and translation sheet, opened from the selection menu. */
    lookUp: LookUpController? = null,
    /** issue #811 — X-Ray for this book; null where it can't read the text (fixed layout). */
    xray: XRayController? = null,
    /** issue #495 — the narration bar takes its colour from the cover, like the mini player. */
    coverUrl: String? = null,
    bookTitle: String = "",
    barValues: ReaderBarValues = ReaderBarValues(),
    barFontFamily: FontFamily? = null,
    /** issue #583 — on the last page, the way on to the end of the book; null when it isn't offered. */
    onEndOfBook: (() -> Unit)? = null,
    /** issue #583 — the reader is on the book's last page. */
    atEnd: Boolean = false,
    /** issue #615 — the reader's Readium position (1-based) and how many the book has, for the scrub bar. */
    position: Int? = null,
    positionCount: Int = 0,
    /** issue #615 — where each contents entry starts, for the scrub bar's label and marks. */
    chapters: List<EpubChapterMark> = emptyList(),
    onGoToPosition: (Int) -> Unit = {},
    /** issue #613 — changes with every page shown (the current locator), for the ghosting flash. */
    pageKey: Any? = null,
    /** issue #805 — gestures over the whole page, margins included (Android's curl drags). */
    pageGestures: Modifier = Modifier,
    /** issue #822 — Peek for this book: the switch, the footer's "Peeking" and the Track question. */
    peek: ReaderPeek? = null,
    /**
     * issue #840 — whether the settings panel is open. The reader's controls (and the status bar)
     * step aside while it is, so the page shows at its full size: the platform hides its bars.
     */
    onSettingsShown: (Boolean) -> Unit = {},
    readerContent: @Composable (EpubMarginGeometry, EpubPageZoom) -> Unit = { _, _ -> },
) {
    val brightness = rememberReaderBrightness(preferences.brightnessGesture)
    val peeking = peek?.peeking?.collectAsState()?.value == true
    when (state) {
        is EpubReaderUiState.Loading -> Center { CircularProgressIndicator() }
        is EpubReaderUiState.Error -> Center {
            Text(
                state.message,
                color = MaterialTheme.colorScheme.error,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(32.dp),
            )
        }
        is EpubReaderUiState.Ready -> ReaderContent(
            state = state,
            bookKey = bookKey,
            preferences = preferences,
            downloadedFonts = downloadedFonts,
            bookmarks = bookmarks,
            highlights = highlights,
            currentBookmark = currentBookmark,
            controlsShown = chromeVisible,
            selecting = selecting,
            pageBackground = pageBackground,
            activeHighlightId = activeHighlightId,
            onActiveHighlightChange = onActiveHighlightChange,
            onBack = onBack,
            onAddBookmark = onAddBookmark,
            onDeleteBookmark = onDeleteBookmark,
            onGoToBookmark = onGoToBookmark,
            onGoToToc = onGoToToc,
            onGoToHighlight = onGoToHighlight,
            onSetNote = onSetNote,
            onSetColor = onSetColor,
            onSetStyle = onSetStyle,
            highlightColors = highlightColors,
            onDeleteHighlight = onDeleteHighlight,
            onRetryHighlightUpload = onRetryHighlightUpload,
            onJumpToRemoteResume = onJumpToRemoteResume,
            onDismissRemoteResume = onDismissRemoteResume,
            onUpdatePreferences = onUpdatePreferences,
            onMarginTap = onMarginTap,
            onMarginSwipe = onMarginSwipe,
            onMarginHold = onMarginHold,
            readAlong = readAlong,
            onReadAlongHere = onReadAlongHere,
            readAloud = readAloud,
            readAlongAi = readAlongAi,
            readAlongAiOffered = readAlongAiOffered,
            onReadAlongAiHere = onReadAlongAiHere,
            pendingListen = pendingListen,
            onPendingListenHandled = onPendingListenHandled,
            xray = xray?.takeIf { state.isReflowable },
            coverUrl = coverUrl,
            bookTitle = bookTitle.ifBlank { state.title },
            barValues = barValues.copy(bookTitle = barValues.bookTitle.ifBlank { state.title }),
            barFontFamily = barFontFamily,
            // issue #822 — a book read on Peek isn't finished by reading to its end.
            onEndOfBook = onEndOfBook?.takeIf { atEnd && !peeking },
            position = position,
            positionCount = positionCount,
            chapters = chapters,
            onGoToPosition = onGoToPosition,
            pageKey = pageKey,
            brightness = brightness,
            pageGestures = pageGestures,
            peek = peek?.takeIf { peeking },
            onSettingsShown = onSettingsShown,
            readerContent = readerContent,
        )
    }
    // issue #822 — Go back to the saved place: its locator, else how far in it is.
    peek?.let { p ->
        PeekQuestion(p) { saved ->
            val locator = saved.locator
            val percent = saved.percent
            if (locator != null) {
                onGoToBookmark(
                    Bookmark(id = "", serverId = p.serverId, bookId = p.bookId, locatorJson = locator, progression = percent ?: 0.0, title = ""),
                )
            } else if (percent != null && positionCount > 0) {
                onGoToPosition((percent * positionCount).toInt().coerceIn(1, positionCount))
            }
        }
    }
    // issue #817 — the one-time Curl question, in a book read in pages.
    if (state is EpubReaderUiState.Ready) PageTurnQuestionHost(preferences, turnsPages = !preferences.scroll, onUpdatePreferences)
    lookUp?.let { LookUpSheet(it) }
    xray?.let { XRaySheets(it) }
    // issue #870 — the listening model's download, asked the first time.
    readAlongAi?.let { AiReadAlongSheets(it) }
}

/**
 * issue #462 — "Jumping from A% to B% due to position sync.": a pill in the app's own pill grey
 * (as the Back and tool pills), shown for a few seconds when the reader opens at a position a
 * sync brought in. Tapping it puts it away. Once per notice, even if the screen is recreated.
 */
@Composable
private fun SyncNotice(text: String?, modifier: Modifier = Modifier) {
    var shown by rememberSaveable { mutableStateOf<String?>(null) }
    var visible by remember { mutableStateOf(false) }
    LaunchedEffect(text) {
        if (text == null || text == shown) return@LaunchedEffect
        shown = text
        visible = true
        delay(SYNC_NOTICE_MS)
        visible = false
    }
    AnimatedVisibility(
        visible = visible && text != null,
        enter = fadeIn(),
        exit = fadeOut(),
        modifier = modifier.padding(start = 16.dp, end = 16.dp, bottom = 24.dp),
    ) {
        Surface(
            shape = Pill,
            color = MaterialTheme.colorScheme.surfaceVariant,
            contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
            shadowElevation = einkShadow(6.dp),
            border = einkBorder(),
            modifier = Modifier
                .clickable(onClickLabel = "Dismiss") { visible = false }
                .semantics { liveRegion = LiveRegionMode.Polite },
        ) {
            Row(
                Modifier.padding(start = 14.dp, end = 18.dp, top = 10.dp, bottom = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Filled.Sync, contentDescription = null, modifier = Modifier.size(18.dp))
                Text(
                    text.orEmpty(),
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(start = 10.dp),
                )
            }
        }
    }
}

private const val SYNC_NOTICE_MS = 4_000L

/** issue #828 — the top bar's tools every EPUB has: Add bookmark, the one for chapters, bookmarks and highlights, Display settings. */
private const val EPUB_FIXED_TOOLS = 3

/** issue #828 — what the button for the Chapters, Bookmarks and Highlights sheet says to a screen reader. */
private const val NAV_DESCRIPTION = "Chapters, bookmarks and highlights"

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ReaderContent(
    state: EpubReaderUiState.Ready,
    bookKey: String,
    brightness: ReaderBrightness,
    preferences: ReaderDisplayPreferences,
    downloadedFonts: List<DownloadedFontFamily>,
    bookmarks: List<Bookmark>,
    highlights: List<Highlight>,
    currentBookmark: Bookmark?,
    controlsShown: Boolean,
    selecting: Boolean,
    pageBackground: Color,
    activeHighlightId: String?,
    onActiveHighlightChange: (String?) -> Unit,
    onBack: () -> Unit,
    onAddBookmark: () -> Unit,
    onDeleteBookmark: (String) -> Unit,
    onGoToBookmark: (Bookmark) -> Unit,
    onGoToToc: (TocEntry) -> Unit,
    onGoToHighlight: (Highlight) -> Unit,
    onSetNote: (String, String?) -> Unit,
    onSetColor: (String, HighlightColor) -> Unit,
    onSetStyle: (String, HighlightStyle) -> Unit,
    highlightColors: List<HighlightColor>,
    onDeleteHighlight: (String, Boolean) -> Unit,
    onRetryHighlightUpload: (String) -> Unit,
    onJumpToRemoteResume: () -> Unit,
    onDismissRemoteResume: () -> Unit,
    onUpdatePreferences: suspend ((ReaderDisplayPreferences) -> ReaderDisplayPreferences) -> Unit,
    onMarginTap: (Float) -> Unit,
    onMarginSwipe: (Boolean) -> Unit,
    onMarginHold: (Boolean) -> Unit,
    readAlong: ReadAlongController?,
    onReadAlongHere: () -> Unit,
    readAloud: ReadAloudController?,
    readAlongAi: AiReadAlongController?,
    readAlongAiOffered: Boolean,
    onReadAlongAiHere: () -> Unit,
    pendingListen: PendingListen?,
    onPendingListenHandled: () -> Unit,
    xray: XRayController?,
    coverUrl: String?,
    bookTitle: String,
    barValues: ReaderBarValues,
    barFontFamily: FontFamily?,
    onEndOfBook: (() -> Unit)?,
    position: Int?,
    positionCount: Int,
    chapters: List<EpubChapterMark>,
    onGoToPosition: (Int) -> Unit,
    pageKey: Any?,
    pageGestures: Modifier,
    /** issue #822 — set while the book is on Peek. */
    peek: ReaderPeek?,
    onSettingsShown: (Boolean) -> Unit,
    readerContent: @Composable (EpubMarginGeometry, EpubPageZoom) -> Unit,
) {
    val scope = rememberCoroutineScope()
    // issue #615 — the narration bar has the bottom while it plays, with its own progress.
    val readingAlong = readAlong?.let { it.state.collectAsState().value.active } == true
    // issue #611 — or read aloud's, by the device's voice.
    val readingAloud = readAloud?.let { it.state.collectAsState().value.active } == true
    // issue #870 — or Read Along (AI)'s, with the paired audiobook.
    val readingAlongAi = readAlongAi?.let { it.state.collectAsState().value.active } == true
    val narrating = readingAlong || readingAloud || readingAlongAi
    // A book with its own narration reads along with that, even when an audiobook is paired too.
    val aiOffered = readAlong == null && (readAlongAi != null || readAlongAiOffered)
    val listenAction = Listen.action(readAlong, readAloud, narrating, aiOffered)
    val listenReadAlong = when {
        readAlong != null -> ListenReadAlong.NARRATION
        readAlongAi != null -> ListenReadAlong.AI
        else -> ListenReadAlong.AI_NEEDS_AUDIOBOOK
    }
    val readAlongChosen = { pendingListen?.readAlong?.invoke() ?: if (readAlong != null) onReadAlongHere() else onReadAlongAiHere() }
    var listenMenu by remember { mutableStateOf(false) }
    val listen = {
        when (listenAction) {
            ListenAction.NONE -> Unit
            ListenAction.READ_ALOUD -> readAloud?.startHere()
            ListenAction.READ_ALONG -> onReadAlongHere()
            ListenAction.ASK -> listenMenu = true
            ListenAction.STOP -> {
                readAlong?.stop()
                readAloud?.stop()
                readAlongAi?.stop()
            }
        }
    }
    // issue #828 — Chapters, Bookmarks and Highlights share one sheet.
    var showNav by remember { mutableStateOf(false) }
    var showSettings by remember { mutableStateOf(false) }
    // issue #840 — the controls step aside while the settings are open, so the page shows at its full size.
    val chromeVisible = controlsShown && !showSettings
    LaunchedEffect(showSettings) { onSettingsShown(showSettings) }
    var resumeDismissed by remember { mutableStateOf(false) }
    // issue #692 — the slider's chapter label has the space above the slider while it's dragged.
    var scrubbing by remember { mutableStateOf(false) }
    // Issue #343 — on the iPhone Duo the toolbar stands in the side column instead.
    // Issue #355 — held upright, the Duo puts them in the status band across the top instead.
    val sideColumn = sideControls()
    val toggleBookmark = { currentBookmark?.let { onDeleteBookmark(it.id) } ?: onAddBookmark() }

    val barForeground = preferences.paintedColors?.let { Color(it.text) }
        ?: when {
            preferences.theme == ReaderTheme.GREY -> Color(0xFF17181A)
            pageBackground == Color.Black -> Color(0xFFFEFEFE)
            else -> Color(0xFF121212)
        }
    val barFont = barFontFamily ?: when (preferences.fontFamily) {
        ReaderFontFamily.SERIF -> FontFamily.Serif
        ReaderFontFamily.SANS_SERIF -> FontFamily.SansSerif
        ReaderFontFamily.CURSIVE -> FontFamily.Cursive
        ReaderFontFamily.MONOSPACE -> FontFamily.Monospace
        else -> null
    }
    val barFontSize = (12 * preferences.fontScale).sp
    // issue #699 — the page is laid out at one size, whether or not the controls show: a page that
    // changed height would be split up again, and a middle tap would land the reader on other text.
    // While the controls show, that page is drawn smaller, between them ([epubPageZoom]); with
    // them hidden, its text stays clear of the small narration player (issue #715).
    // Only bars that always show take space from it.
    val steady = rememberSteadyInsets()
    val density = LocalDensity.current
    // Where the page is, and the part of it the controls leave free, in px from the window's top.
    var pageSpan by remember { mutableStateOf<Span?>(null) }
    var freeSpan by remember { mutableStateOf<Span?>(null) }
    val narrationPlace = remember { NarrationPlace() }

    Box(Modifier.fillMaxSize()) {
    ReaderBars(
        preferences = preferences,
        values = barValues,
        background = pageBackground,
        foreground = barForeground,
        visible = preferences.alwaysShowBars,
        fontFamily = barFont,
        fontSize = barFontSize,
        safeArea = steady.shown,
        systemBars = WindowInsets.safeDrawing,
        // issue #822 — on Peek the footer always shows, under the page, so the page keeps one size.
        peeking = peek != null,
    ) {
        BoxWithConstraints(
            Modifier.fillMaxSize().windowInsetsPadding(steady.hidden).onGloballyPositioned { pageSpan = it.span() }
                .readerBrightnessGesture(brightness, preferences.brightnessGesture),
        ) {
            val geometry = epubMarginGeometry(
                preferences, maxWidth.value, maxHeight.value, state.isReflowable, state.isVerticalText, windowIsLandscape(),
            )
            val viewportWidth = with(density) { maxWidth.toPx() }
            val page = pageSpan
            val free = freeSpan
            val zoom = with(density) {
                val pill = narrationPlace.pill
                when {
                    page == null -> EpubPageZoom.None
                    chromeVisible && free != null -> {
                        val freeBottom = minOf(free.bottom, narrationPlace.bar?.takeIf { narrating } ?: free.bottom)
                        epubPageZoom(
                            geometry, maxWidth.value, maxHeight.value,
                            coveredTop = (free.top - page.top).toDp().value,
                            coveredBottom = (page.bottom - freeBottom).toDp().value,
                        )
                    }
                    !chromeVisible && !selecting && narrating && pill != null ->
                        epubPageZoomAbovePill(
                            geometry, maxWidth.value, maxHeight.value,
                            pillTop = (pill - page.top).toDp().value,
                            underText = if (state.isReflowable) steady.underText.toDp().value else 0f,
                        )
                    else -> EpubPageZoom.None
                }
            }
            val around = geometry.zoomed(zoom, maxWidth.value, maxHeight.value)
            Box(Modifier.fillMaxSize().background(epubMarginBackground(preferences)).then(pageGestures)) {
                Box(
                    Modifier.fillMaxSize().absolutePadding(
                        left = geometry.left.dp,
                        top = geometry.top.dp,
                        right = geometry.right.dp,
                        bottom = geometry.bottom.dp,
                    ),
                ) {
                    readerContent(geometry, zoom)
                }
                MarginTapTargets(around, viewportWidth, onMarginTap, onMarginSwipe, onMarginHold)
                // issue #613 — E-ink's "Screen refresh" flash, over the whole page.
                ScreenRefreshFlash(pageKey, preferences)
            }
        }
    ReaderBars(
        preferences = preferences,
        values = barValues,
        background = pageBackground,
        foreground = barForeground,
        visible = chromeVisible && !preferences.alwaysShowBars,
        fontFamily = barFont,
        fontSize = barFontSize,
        overPage = true,
        footer = peek == null,
    ) {
        val scrubber = chromeVisible && !narrating && position != null && EpubScrub.shown(position, positionCount)
        Column(Modifier.fillMaxSize()) {
            if (chromeVisible && sideColumn == null) {
                BoxWithConstraints {
                    // Add bookmark, Chapters/bookmarks/highlights and Display settings, and Listen
                    // where the book can be read aloud. A new tool counts itself in here.
                    // issue #811 — and X-Ray, for a book whose text flows.
                    val tools = EPUB_FIXED_TOOLS + (if (listenAction != ListenAction.NONE) 1 else 0) + (if (xray != null) 1 else 0)
                    val actionModifier = if (ReaderToolFit.smallTools(tools, maxWidth.value)) {
                        Modifier.size(40.dp)
                    } else {
                        Modifier
                    }
                    TopAppBar(
                        // issue #496 — as tall as the pills' tap rows, so they sit close under the status bar.
                        expandedHeight = PillTopBarHeight,
                        title = {},
                        navigationIcon = {
                            // issue #488 — round, with the arrow alone, when the tools leave no
                            // room for the word (issue #828: only on very narrow screens now).
                            BackPill(onBack, compact = ReaderToolFit.compactBack(tools, maxWidth.value))
                        },
                        actions = {
                            ToolPill {
                                IconButton(onClick = toggleBookmark, modifier = actionModifier) {
                                    Icon(
                                        if (currentBookmark != null) Icons.Filled.Bookmark else Icons.Filled.BookmarkBorder,
                                        contentDescription = if (currentBookmark != null) "Remove bookmark" else "Add bookmark",
                                    )
                                }
                                // issue #811 — X-Ray, right after Add bookmark.
                                xray?.let { XRayButton(it, actionModifier) }
                                // issue #828 — Chapters, Bookmarks and Highlights, as tabs of one sheet.
                                IconButton(onClick = { showNav = true }, modifier = actionModifier) {
                                    Icon(Icons.AutoMirrored.Filled.MenuBook, contentDescription = NAV_DESCRIPTION)
                                }
                                if (listenAction != ListenAction.NONE) {
                                    // issue #611 — pressed while a voice reads; the narrated book's menu hangs off it.
                                    Box {
                                        FilledIconToggleButton(
                                            checked = narrating,
                                            onCheckedChange = { listen() },
                                            modifier = actionModifier.semantics { contentDescription = "Listen" },
                                            colors = IconButtonDefaults.filledIconToggleButtonColors(
                                                containerColor = Color.Transparent,
                                                contentColor = LocalContentColor.current,
                                                checkedContainerColor = MaterialTheme.colorScheme.primary,
                                                checkedContentColor = MaterialTheme.colorScheme.onPrimary,
                                            ),
                                        ) {
                                            Icon(Icons.Filled.Headphones, contentDescription = null)
                                        }
                                        ListenMenu(
                                            expanded = listenMenu || pendingListen != null,
                                            readAlong = listenReadAlong,
                                            onDismiss = {
                                                listenMenu = false
                                                onPendingListenHandled()
                                            },
                                            onReadAlong = readAlongChosen,
                                            onReadAloud = { pendingListen?.readAloud?.invoke() ?: readAloud?.startHere() },
                                        )
                                    }
                                }
                                IconButton(onClick = { showSettings = true }, modifier = actionModifier) {
                                    Icon(Icons.Filled.TextFields, contentDescription = "Display settings")
                                }
                            }
                        },
                    )
                }
            }
            // The toolbar above and the slider below keep clear of the screen's edges themselves.
            var edges = WindowInsetsSides.Horizontal
            if (sideColumn != null) edges += WindowInsetsSides.Top
            if (!scrubber) edges += WindowInsetsSides.Bottom
            Box(
                Modifier.weight(1f).fillMaxWidth()
                    .windowInsetsPadding(if (chromeVisible) WindowInsets.safeDrawing.only(edges) else steady.hidden)
                    .onGloballyPositioned { if (chromeVisible) freeSpan = it.span() },
            ) {
            if (state.hasRemoteResume && !resumeDismissed) {
                Surface(
                    tonalElevation = 3.dp,
                    shadowElevation = einkShadow(4.dp),
                    border = einkBorder(),
                    color = MaterialTheme.colorScheme.secondaryContainer,
                    modifier = Modifier.align(Alignment.TopCenter).fillMaxWidth(),
                ) {
                    Row(
                        Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            "Continue from ${((state.remoteResumePercent ?: 0.0) * 100).toInt()}% (synced)",
                            Modifier.weight(1f),
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        TextButton(onClick = {
                            onJumpToRemoteResume()
                            resumeDismissed = true
                        }) { Text("Jump") }
                        IconButton(onClick = {
                            resumeDismissed = true
                            onDismissRemoteResume()
                        }) {
                            Icon(Icons.Filled.Close, contentDescription = "Dismiss")
                        }
                    }
                }
            }

            // issue #811 — X-Ray's progress and the way back after a jump.
            xray?.let { XRayOverlay(it) }
            SyncNotice(state.syncNotice, Modifier.align(Alignment.BottomCenter))
            // issue #583 — not over the narration bar, which has its own place at the bottom.
            // issue #692 — nor under the slider's chapter label while the slider is dragged.
            EndOfBookPill(
                onEndOfBook?.takeIf { readAlong == null && !readingAloud && !readingAlongAi && !scrubbing },
                Modifier.align(Alignment.BottomCenter),
            )
            // issue #822 — Peeking / Track over the bottom of the page; the narration bar has it while it plays.
            if (peek != null && chromeVisible && !narrating && !scrubbing) {
                PeekSwitch(peek, Modifier.align(Alignment.BottomCenter).padding(bottom = 16.dp))
            }
            }
            // issue #615 — as at the bottom of the PDF and comic readers.
            if (scrubber) {
                Box(Modifier.coversPage(pageBackground)) {
                    EpubScrubBar(position, positionCount, chapters, onGoToPosition, onDraggingChange = { scrubbing = it })
                }
            }
        }
    // issue #607 — between the bars, so the narration bar sits above the footer, not on it.
    if (readAloud != null && !selecting) {
        ReadAloudOverlay(
            controller = readAloud,
            chromeVisible = chromeVisible,
            coverUrl = coverUrl,
            bookTitle = bookTitle,
            place = narrationPlace,
            modifier = Modifier.align(Alignment.BottomCenter),
        )
    }
    if (readAlong != null && !selecting) {
        ReadAlongOverlay(
            controller = readAlong,
            chromeVisible = chromeVisible,
            coverUrl = coverUrl,
            bookTitle = bookTitle,
            place = narrationPlace,
            modifier = Modifier.align(Alignment.BottomCenter),
        )
    }
    if (readAlongAi != null && !selecting) {
        AiReadAlongOverlay(
            controller = readAlongAi,
            chromeVisible = chromeVisible,
            coverUrl = coverUrl,
            bookTitle = bookTitle,
            place = narrationPlace,
            modifier = Modifier.align(Alignment.BottomCenter),
        )
    }
    }
    }
    // Issue #343 — the toolbar as round buttons in the side column: Back, then the actions.
    if (chromeVisible && sideColumn != null) {
        SideColumnControls(sideColumn) {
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
            if (listenAction != ListenAction.NONE) {
                Box {
                    SideColumnButton("headphones", Icons.Filled.Headphones, "Listen", { listen() }, active = narrating)
                    ListenMenu(
                        expanded = listenMenu || pendingListen != null,
                        readAlong = listenReadAlong,
                        onDismiss = {
                            listenMenu = false
                            onPendingListenHandled()
                        },
                        onReadAlong = readAlongChosen,
                        onReadAloud = { pendingListen?.readAloud?.invoke() ?: readAloud?.startHere() },
                    )
                }
            }
            SideColumnButton("textformat.size", Icons.Filled.TextFields, "Display settings", { showSettings = true })
        }
    }
    // issue #840, #857 — the settings, in the bottom 40%, over the page at its full size.
    val changeSettings: ((ReaderDisplayPreferences) -> ReaderDisplayPreferences) -> Unit =
        { transform -> scope.launch { onUpdatePreferences(transform) } }
    ReaderSettingsPanel(
        open = showSettings,
        tabs = ReaderSettings.EPUB_TABS,
        preferences = preferences,
        onChange = changeSettings,
        onClose = { showSettings = false },
        subPageActions = { page -> if (page == ReaderSettingsSubPage.CUSTOM_MARGINS) ResetMarginsButton(changeSettings) },
    ) { nav ->
        DisplaySettings(nav, preferences, downloadedFonts, changeSettings)
    }
    }

    if (showNav) {
        ReaderNavSheet(
            book = bookKey,
            tabs = ReaderNav.EPUB_TABS,
            hasChapters = state.toc.isNotEmpty(),
            bookmarkCount = bookmarks.size,
            highlightCount = highlights.size,
            onDismiss = { showNav = false },
        ) { tab ->
            when (tab) {
                ReaderNavTab.CHAPTERS -> TocList(
                    entries = state.toc,
                    currentRef = state.currentTocRef,
                    onSelect = { entry -> onGoToToc(entry); showNav = false },
                )
                ReaderNavTab.BOOKMARKS -> BookmarkList(
                    bookmarks = bookmarks,
                    onOpen = { b -> onGoToBookmark(b); showNav = false },
                    onDelete = { b -> onDeleteBookmark(b.id) },
                )
                ReaderNavTab.HIGHLIGHTS -> HighlightList(
                    highlights = highlights,
                    onSelect = { h -> onGoToHighlight(h); showNav = false },
                    onEdit = { onActiveHighlightChange(it.id); showNav = false },
                )
            }
        }
    }

    val active = highlights.firstOrNull { it.id == activeHighlightId }
    if (active != null) {
        ModalBottomSheet(scrimColor = einkSheetScrim(), dragHandle = EinkAwareSheetHandle, onDismissRequest = { onActiveHighlightChange(null) }) {
            HighlightEditor(
                highlight = active,
                onNote = { onSetNote(active.id, it) },
                onColor = { onSetColor(active.id, it) },
                onStyle = { onSetStyle(active.id, it) },
                colors = HighlightColor.choices(highlightColors, active.color),
                onDelete = { localOnly -> onDeleteHighlight(active.id, localOnly); onActiveHighlightChange(null) },
                onRetryUpload = { onRetryHighlightUpload(active.id) },
            )
        }
    }
}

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
        items(bookmarks, key = { it.id }) { b ->
            BookmarkRow(
                bookmark = b,
                onOpen = { onOpen(b) },
                onDelete = { onDelete(b) },
            )
        }
    }
}

@Composable
private fun BookmarkRow(
    bookmark: Bookmark,
    onOpen: () -> Unit,
    onDelete: () -> Unit,
) {
    val subtitle = remember(bookmark.id) { bookmarkLocationLabel(bookmark) }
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
        Column(
            Modifier.weight(1f).padding(start = 12.dp).clickableText(onOpen),
        ) {
            Text(
                bookmark.title,
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (subtitle != null) {
                Text(
                    subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        IconButton(onClick = onDelete) {
            Icon(Icons.Filled.Close, contentDescription = "Remove bookmark")
        }
    }
}

/**
 * A "where in the book" hint for a bookmark row: how far through the chapter, then Readium's
 * page number when the publication has a position list — e.g. "43% – Page 87". Null for
 * bookmarks made in a server's web reader (they carry no precise position). Parses
 * [Bookmark.locatorJson] with `kotlinx.serialization.json` rather than Android's
 * `org.json.JSONObject` (issue #183) so this, like the repositories themselves, is portable.
 */
private fun bookmarkLocationLabel(bookmark: Bookmark): String? {
    if (bookmark.isForeign) return null
    return runCatching {
        val locations = Json.parseToJsonElement(bookmark.locatorJson).jsonObject["locations"]?.jsonObject
        val chapterProgression = locations?.get("progression")?.jsonPrimitive?.double
        val percent = ((chapterProgression ?: bookmark.progression) * 100).toInt()
        val page = locations?.get("position")?.jsonPrimitive?.int ?: -1
        if (page > 0) "$percent% – Page $page" else "$percent%"
    }.getOrNull()
}

@Composable
private fun HighlightList(
    highlights: List<Highlight>,
    onSelect: (Highlight) -> Unit,
    onEdit: (Highlight) -> Unit,
) {
    if (highlights.isEmpty()) {
        Box(Modifier.fillMaxWidth().padding(24.dp), Alignment.Center) {
            Text("Select text in the book to add a highlight")
        }
        return
    }
    LazyColumn(Modifier.fillMaxWidth().padding(bottom = 24.dp)) {
        items(highlights, key = { it.id }) { h ->
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    Modifier
                        .size(10.dp)
                        .clip(CircleShape)
                        .background(Color(h.color.argb)),
                )
                Column(
                    Modifier.weight(1f).padding(start = 12.dp).clickableText { onSelect(h) },
                ) {
                    Text(
                        h.text,
                        style = MaterialTheme.typography.bodyMedium,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    val note = h.note
                    if (!note.isNullOrBlank()) {
                        Text(
                            note,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    if (h.bookOrbitCreatePending) {
                        Text(
                            "BookOrbit upload needs confirmation",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                    if (h.bookOrbitUploadUnavailable) {
                        Text(
                            "Saved on this device only",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                }
                IconButton(onClick = { onEdit(h) }) {
                    Icon(Icons.Filled.Edit, contentDescription = "Edit highlight")
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun HighlightEditor(
    highlight: Highlight,
    onNote: (String?) -> Unit,
    onColor: (HighlightColor) -> Unit,
    onStyle: (HighlightStyle) -> Unit,
    colors: List<HighlightColor>,
    onDelete: (Boolean) -> Unit,
    onRetryUpload: () -> Unit,
) {
    var note by remember(highlight.id) { mutableStateOf(highlight.note.orEmpty()) }
    var savedNote by remember(highlight.id) { mutableStateOf(highlight.note.orEmpty()) }
    val latestNote by rememberUpdatedState(note)
    val latestSavedNote by rememberUpdatedState(savedNote)
    var confirmRetry by remember(highlight.id) { mutableStateOf(false) }
    var confirmDelete by remember(highlight.id) { mutableStateOf(false) }

    if (confirmRetry) {
        AlertDialog(
            onDismissRequest = { confirmRetry = false },
            title = { Text("Retry BookOrbit upload?") },
            text = { Text("The previous upload may have succeeded. Check BookOrbit first; retrying can create a duplicate.") },
            confirmButton = { TextButton(onClick = { confirmRetry = false; onRetryUpload() }) { Text("Retry") } },
            dismissButton = { TextButton(onClick = { confirmRetry = false }) { Text("Cancel") } },
        )
    }
    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("Delete local highlight?") },
            text = { Text("The upload may have succeeded. This only deletes the local copy; check BookOrbit for a server copy.") },
            confirmButton = { TextButton(onClick = { confirmDelete = false; onDelete(true) }) { Text("Delete") } },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Cancel") } },
        )
    }

    // Persist the note when the sheet goes away (or the highlight changes) so an edit is
    // never lost just because the user dismissed without tapping "Save".
    androidx.compose.runtime.DisposableEffect(highlight.id) {
        onDispose {
            if (latestNote != latestSavedNote) onNote(latestNote)
        }
    }

    Column(
        Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(20.dp)
            .imePadding()
            .navigationBarsPadding(),
    ) {
        Text(highlight.text, Modifier.fillMaxWidth(), style = MaterialTheme.typography.bodyMedium.passage(), maxLines = 4, overflow = TextOverflow.Ellipsis)
        if (highlight.bookOrbitCreatePending) {
            Text(
                "The BookOrbit upload could not be confirmed. Check the server before retrying.",
                color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(top = 12.dp),
            )
            TextButton(onClick = { confirmRetry = true }) { Text("Retry upload") }
        }
        if (highlight.bookOrbitUploadUnavailable) {
            Text(
                "This highlight stays on this device because its exact EPUB position or source file could not be verified.",
                color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(top = 12.dp),
            )
        }
        FlowRow(Modifier.padding(top = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            colors.forEach { c ->
                val selected = c == highlight.color
                Box(
                    Modifier
                        .padding(end = 10.dp)
                        .size(30.dp)
                        .clip(CircleShape)
                        .background(Color(c.argb))
                        .semantics { contentDescription = c.label }
                        .then(
                            if (selected) {
                                Modifier.border(3.dp, MaterialTheme.colorScheme.onSurface, CircleShape)
                            } else {
                                Modifier
                            },
                        )
                        .clickableText {
                            onColor(c)
                        },
                )
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                HighlightStyle.entries.forEach { style ->
                    FilterChip(
                        selected = highlight.style == style,
                        onClick = { onStyle(style) },
                        label = { Text(style.label) },
                    )
                }
            }
        }
        OutlinedTextField(
            value = note,
            onValueChange = { note = it },
            label = { Text("Note") },
            modifier = Modifier.fillMaxWidth().padding(top = 16.dp),
        )
        Row(Modifier.fillMaxWidth().padding(top = 12.dp), horizontalArrangement = Arrangement.SpaceBetween) {
            TextButton(onClick = { if (highlight.bookOrbitCreatePending) confirmDelete = true else onDelete(false) }) {
                Icon(Icons.Filled.Delete, contentDescription = null)
                Text("  Delete")
            }
            TextButton(onClick = { savedNote = note; onNote(note) }) { Text("Save note") }
        }
    }
}

@Composable
private fun epubMarginBackground(preferences: ReaderDisplayPreferences): Color {
    val painted = preferences.paintedColors
    if (painted != null) return Color(painted.background)
    return when (preferences.theme) {
        ReaderTheme.SYSTEM -> if (isSystemInDarkTheme()) Color.Black else Color.White
        ReaderTheme.LIGHT -> Color.White
        ReaderTheme.SEPIA -> Color(0xFFFAF4E8)
        ReaderTheme.GREY -> Color(0xFFC8CBCF)
        ReaderTheme.DARK -> Color.Black
        else -> Color.White
    }
}

/** A stretch of the window from [top] to [bottom], in px. */
private data class Span(val top: Float, val bottom: Float)

private fun LayoutCoordinates.span(): Span {
    val top = positionInWindow().y
    return Span(top, top + size.height)
}

@Composable
private fun BoxScope.MarginTapTargets(
    geometry: EpubMarginGeometry,
    viewportWidth: Float,
    onTap: (Float) -> Unit,
    onSwipe: (Boolean) -> Unit,
    onHold: (Boolean) -> Unit,
) {
    if (geometry.top > 0f) {
        Box(
            Modifier.align(Alignment.TopCenter).fillMaxWidth().height(geometry.top.dp)
                .marginTapTarget(viewportWidth, onSwipe, onHold) { point, width -> onTap(point.x / width) },
        )
    }
    if (geometry.bottom > 0f) {
        Box(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(geometry.bottom.dp)
                .marginTapTarget(viewportWidth, onSwipe, onHold) { point, width -> onTap(point.x / width) },
        )
    }
    if (geometry.left > 0f) {
        Box(
            Modifier.align(AbsoluteAlignment.CenterLeft).fillMaxHeight().width(geometry.left.dp)
                .marginTapTarget(viewportWidth, onSwipe, onHold) { point, _ -> onTap(point.x / viewportWidth) },
        )
    }
    if (geometry.right > 0f) {
        Box(
            Modifier.align(AbsoluteAlignment.CenterRight).fillMaxHeight().width(geometry.right.dp)
                .marginTapTarget(viewportWidth, onSwipe, onHold) { point, width ->
                    onTap((viewportWidth - width + point.x) / viewportWidth)
                },
        )
    }
}

private fun Modifier.marginTapTarget(
    viewportWidth: Float,
    onSwipe: (Boolean) -> Unit,
    onHold: (Boolean) -> Unit,
    onTap: (Offset, Int) -> Unit,
): Modifier = pointerInput(viewportWidth, onSwipe, onHold, onTap) {
    awaitEachGesture {
        val down = awaitFirstDown()
        // issue #856 — the finger is on the margins, not on a control over them, until it lifts.
        onHold(true)
        try {
            followMarginGesture(down, viewportWidth, onSwipe, onTap)
        } finally {
            onHold(false)
        }
    }
}

private suspend fun AwaitPointerEventScope.followMarginGesture(
    down: PointerInputChange,
    viewportWidth: Float,
    onSwipe: (Boolean) -> Unit,
    onTap: (Offset, Int) -> Unit,
) {
    var maxDistance = 0f
    var consumed = false
    while (true) {
        val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
        val delta = change.position - down.position
        maxDistance = maxOf(maxDistance, delta.getDistance())
        consumed = consumed || change.isConsumed
        if (!change.pressed) {
            if (!consumed && size.width > 0) {
                when (classifyMarginGesture(delta.x, delta.y, maxDistance, viewConfiguration.touchSlop, viewportWidth)) {
                    EpubMarginGesture.TAP -> onTap(down.position, size.width)
                    EpubMarginGesture.FORWARD -> onSwipe(true)
                    EpubMarginGesture.BACKWARD -> onSwipe(false)
                    EpubMarginGesture.NONE -> Unit
                }
            }
            break
        }
    }
}

private fun Modifier.clickableText(onClick: () -> Unit): Modifier = this.clickable(onClick = onClick)

/**
 * issue #840 — the settings panel's Page and Text tabs, and the sub-pages they open. The Theme tab
 * is the panel's own (the theme list). Keep screen on is in Page, with the other screen settings.
 */
@Composable
private fun DisplaySettings(
    nav: ReaderSettingsNav,
    preferences: ReaderDisplayPreferences,
    downloadedFonts: List<DownloadedFontFamily>,
    onChange: ((ReaderDisplayPreferences) -> ReaderDisplayPreferences) -> Unit,
) {
    when (nav.subPage) {
        ReaderSettingsSubPage.CUSTOM_MARGINS -> CustomMarginsControls(preferences, onChange, oneLine = true)
        ReaderSettingsSubPage.BARS -> ReaderBarSettingsContent(preferences, onChange)
        ReaderSettingsSubPage.PICTURE -> Unit
        null -> when (nav.tab) {
            ReaderSettingsTab.PAGE -> PageSettings(nav, preferences, onChange)
            ReaderSettingsTab.TEXT -> TextSettings(preferences, downloadedFonts, onChange)
            ReaderSettingsTab.THEME -> Unit
        }
    }
}

@Composable
private fun PageSettings(
    nav: ReaderSettingsNav,
    preferences: ReaderDisplayPreferences,
    onChange: ((ReaderDisplayPreferences) -> ReaderDisplayPreferences) -> Unit,
) {
    EpubMarginSettings(preferences, onChange, onOpenCustomMargins = { nav.open(ReaderSettingsSubPage.CUSTOM_MARGINS) })
    ReaderChoice(
        title = "Page layout",
        entries = ReaderPageLayout.entries,
        selected = preferences.pageLayout,
        label = ::readerPageLayoutLabel,
        onSelect = { layout -> onChange { it.copy(pageLayout = layout) } },
    )

    ReaderChoice(
        title = "Reading mode",
        // CONTINUOUS is scaffolding — kept out of the picker until a navigator honours it.
        entries = listOf(ReaderScrollMode.PAGED, ReaderScrollMode.SCROLL),
        selected = if (preferences.scrollMode == ReaderScrollMode.PAGED) {
            ReaderScrollMode.PAGED
        } else {
            ReaderScrollMode.SCROLL
        },
        label = ::readerScrollModeLabel,
        onSelect = { mode -> onChange { it.copy(scrollMode = mode) } },
    )
    // issue #613
    PageTurnSettings(preferences, onChange)

    Row(
        Modifier.fillMaxWidth().padding(top = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text("Tap edges to turn pages", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
        Switch(
            checked = preferences.tapNavigation,
            onCheckedChange = { on -> onChange { it.copy(tapNavigation = on) } },
        )
    }
    ReaderBrightnessSetting(preferences, onChange)
    ReaderScreenOnSetting(preferences, onChange)
    ReaderBarSettings(preferences, onChange, onOpen = { nav.open(ReaderSettingsSubPage.BARS) })
}

@Composable
private fun TextSettings(
    preferences: ReaderDisplayPreferences,
    downloadedFonts: List<DownloadedFontFamily>,
    onChange: ((ReaderDisplayPreferences) -> ReaderDisplayPreferences) -> Unit,
) {
    FontFamilySelector(
        selected = preferences.fontFamily,
        customSelected = preferences.customFontFamilyId,
        downloadedFonts = downloadedFonts,
        onSelect = { family -> onChange { it.copy(fontFamily = family, customFontFamilyId = null) } },
        onSelectCustom = { id -> onChange { it.copy(fontFamily = null, customFontFamilyId = id) } },
    )
    ReaderProportionalScaleControl(
        title = "Font size",
        scale = preferences.fontScale,
        min = ReaderDisplayPreferences.MIN_FONT_SCALE,
        max = ReaderDisplayPreferences.MAX_FONT_SCALE,
        onDecreaseDescription = "Decrease font size",
        onIncreaseDescription = "Increase font size",
        oneLine = true,
        onScaleChange = { scale -> onChange { it.copy(fontScale = scale) } },
    )
    ReaderProportionalScaleControl(
        title = "Line spacing",
        scale = preferences.lineSpacing ?: ReaderDisplayPreferences.DEFAULT_LINE_SPACING,
        min = ReaderDisplayPreferences.MIN_LINE_SPACING,
        max = ReaderDisplayPreferences.MAX_LINE_SPACING,
        onDecreaseDescription = "Decrease line spacing",
        onIncreaseDescription = "Increase line spacing",
        valueLabel = preferences.lineSpacing?.let { "${proportionalScaleLabel(it)}×" } ?: "Default",
        oneLine = true,
        onScaleChange = { spacing -> onChange { it.copy(lineSpacing = spacing) } },
    )
    ReaderProportionalScaleControl(
        title = "Paragraph spacing",
        scale = preferences.paragraphSpacing ?: ReaderDisplayPreferences.DEFAULT_PARAGRAPH_SPACING,
        min = ReaderDisplayPreferences.MIN_PARAGRAPH_SPACING,
        max = ReaderDisplayPreferences.MAX_PARAGRAPH_SPACING,
        onDecreaseDescription = "Decrease paragraph spacing",
        onIncreaseDescription = "Increase paragraph spacing",
        valueLabel = preferences.paragraphSpacing?.let { "${proportionalScaleLabel(it)} rem" }
            ?: "Default",
        oneLine = true,
        onScaleChange = { spacing -> onChange { it.copy(paragraphSpacing = spacing) } },
    )
    SettingRow(
        title = "Paragraph indent",
        subtitle = if (preferences.paragraphIndent == null) "Readium default" else null,
    ) {
        Switch(
            checked = preferences.paragraphIndent ?: false,
            onCheckedChange = { enabled -> onChange { it.copy(paragraphIndent = enabled) } },
        )
    }
    SettingRow(
        title = "Justification",
        subtitle = if (preferences.justification == null) textDefaultLabel(preferences) else null,
    ) {
        Switch(
            checked = preferences.effectiveJustification ?: false,
            onCheckedChange = { enabled -> onChange { it.copy(justification = enabled) } },
        )
    }
    SettingRow(
        title = "Hyphenation",
        subtitle = if (preferences.hyphenation == null) textDefaultLabel(preferences) else null,
    ) {
        Switch(
            checked = preferences.effectiveHyphenation ?: false,
            onCheckedChange = { enabled -> onChange { it.copy(hyphenation = enabled) } },
        )
    }
    ResetTextButton(preferences) { onChange(it) }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun FontFamilySelector(
    selected: ReaderFontFamily?,
    customSelected: String?,
    downloadedFonts: List<DownloadedFontFamily>,
    onSelect: (ReaderFontFamily?) -> Unit,
    onSelectCustom: (String) -> Unit,
) {
    val availableFonts = downloadedFonts.filter { it.enabled }.sortedWith(alphabetically { it.name })
    fun fontLabel(font: DownloadedFontFamily): String =
        "${font.name} — ${font.serverName} (${if (font.scope == FontScope.SERVER) "Server" else "Personal"})"
    var expanded by remember { mutableStateOf(false) }
    ExposedDropdownMenuBox(
        expanded = expanded,
        onExpandedChange = { expanded = it },
        modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
    ) {
        OutlinedTextField(
            value = availableFonts.firstOrNull { it.id == customSelected }?.let(::fontLabel) ?: selected?.label ?: "Publisher default",
            onValueChange = {},
            readOnly = true,
            label = { Text("Font family") },
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = expanded) },
            singleLine = true,
            modifier = Modifier
                .fillMaxWidth()
                .menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable),
        )
        ExposedDropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
        ) {
            DropdownMenuItem(
                text = { Text("Publisher default") },
                onClick = {
                    expanded = false
                    onSelect(null)
                },
                contentPadding = ExposedDropdownMenuDefaults.ItemContentPadding,
            )
            ReaderFontFamily.entries.forEach { family ->
                DropdownMenuItem(
                    text = { Text(family.label) },
                    onClick = {
                        expanded = false
                        onSelect(family)
                    },
                    contentPadding = ExposedDropdownMenuDefaults.ItemContentPadding,
                )
            }
            if (availableFonts.isNotEmpty()) {
                HorizontalDivider()
                availableFonts.forEach { family ->
                    DropdownMenuItem(
                        text = { Text(fontLabel(family)) },
                        onClick = {
                            expanded = false
                            onSelectCustom(family.id)
                        },
                        contentPadding = ExposedDropdownMenuDefaults.ItemContentPadding,
                    )
                }
            }
        }
    }
}

private fun readerPageLayoutLabel(layout: ReaderPageLayout): String = when (layout) {
    ReaderPageLayout.AUTO -> "Auto"
    ReaderPageLayout.SINGLE -> "Single"
    ReaderPageLayout.DOUBLE -> "Two-page"
}

private fun readerScrollModeLabel(mode: ReaderScrollMode): String = when (mode) {
    ReaderScrollMode.PAGED -> "Paged"
    ReaderScrollMode.SCROLL -> "Scroll"
    ReaderScrollMode.CONTINUOUS -> "Continuous"
}

@Composable
private fun Center(content: @Composable () -> Unit) {
    Surface(Modifier.fillMaxSize()) {
        Box(Modifier.fillMaxSize(), Alignment.Center) { content() }
    }
}

package net.dexxicon.reader.shared.reader.comic

import net.dexxicon.reader.shared.reader.ReaderPeek
import net.dexxicon.reader.core.common.trace.OpenBookTrace
import androidx.compose.runtime.withFrameNanos
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import net.dexxicon.reader.core.data.reachesLastPage
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import net.dexxicon.reader.core.designsystem.component.PillTopBarHeight
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import net.dexxicon.reader.core.datastore.ComicPicture
import net.dexxicon.reader.core.datastore.ComicPictureChoice
import net.dexxicon.reader.core.datastore.ComicPictureScope
import net.dexxicon.reader.core.datastore.ReaderDisplayPreferences
import net.dexxicon.reader.core.datastore.ReaderPageLayout
import net.dexxicon.reader.shared.reader.ReaderBarValues
import net.dexxicon.reader.shared.reader.windowIsLandscape

/** Two-page layout needs at least this much width (dp on Android, points on iOS). */
const val TWO_PAGE_MIN_WIDTH_DP = 720

/** Whether [layout] shows two pages side by side at a viewport [widthDp] wide: Two-page does once
 * it's wide enough (issue #204 — never on a phone-narrow screen, even when it's the saved choice),
 * Auto when the window is [landscape] too (issue #706 — one page on a tablet held upright), and
 * Single never does. */
fun comicTwoPage(layout: ReaderPageLayout, widthDp: Float, landscape: Boolean): Boolean = when (layout) {
    ReaderPageLayout.SINGLE -> false
    ReaderPageLayout.AUTO -> landscape && widthDp >= TWO_PAGE_MIN_WIDTH_DP
    ReaderPageLayout.DOUBLE -> widthDp >= TWO_PAGE_MIN_WIDTH_DP
}

/**
 * The whole comic reader (issue #464), shared by Android and iOS: the chrome
 * ([ComicReaderScreen]) around the pages ([ComicSpreadPager]). Each platform only opens the
 * book and hands over [loadPage] — a page's encoded image (1-based page number), or null if
 * it can't be read — and saves the position it gets from [onPageChanged] (the leading page of
 * each spread the reader settles on). The window's shape and width decide whether Auto
 * shows two pages ([comicTwoPage]).
 */
@Composable
fun ComicReader(
    title: String,
    pageCount: Int,
    initialPage: Int,
    loadPage: suspend (page: Int) -> ByteArray?,
    preferences: ReaderDisplayPreferences,
    onUpdatePreferences: suspend ((ReaderDisplayPreferences) -> ReaderDisplayPreferences) -> Unit,
    onPageChanged: (Int) -> Unit,
    onBack: () -> Unit,
    /**
     * issue #686 — the controls, hoisted so the platform can hide the status bar with them
     * ([ReaderChrome]); a tap in the middle of the page calls [onToggleChrome].
     */
    chromeVisible: Boolean,
    onToggleChrome: () -> Unit,
    /** issue #840 — the settings panel is open: the platform hides the status bar with the controls. */
    onSettingsShown: (Boolean) -> Unit = {},
    pageBackground: Color? = null,
    barValues: ReaderBarValues = ReaderBarValues(),
    /** issue #583 — set when the end of the book is offered: a page after the last goes on to it. */
    onFinished: (() -> Unit)? = null,
    /**
     * issue #656 — the last page shows after the reader moved there: the comic is finished. Gets
     * the spread's leading page, in place of [onPageChanged] (the platform saves it as finished).
     */
    onLastPage: ((Int) -> Unit)? = null,
    /** issue #612 — Continue directly: "Saga #12 was marked as Read on Tidebank.", with Undo. */
    notice: String? = null,
    onNoticeUndo: () -> Unit = {},
    onNoticeDone: () -> Unit = {},
    /**
     * issue #622 — this comic's picture settings, or null while they're being read (pages wait
     * for them, so they aren't shown unfiltered first); [onPictureChange] saves a change.
     */
    picture: ComicPictureChoice? = ComicPictureChoice(hasSeries = false),
    onPictureChange: (ComicPicture, ComicPictureScope) -> Unit = { _, _ -> },
    /**
     * issue #822 — Peek for this comic. While it's on Peek, its last page doesn't finish it and a
     * page after the last doesn't go on (to the end of the book or the next issue).
     */
    peek: ReaderPeek? = null,
) = BoxWithConstraints(Modifier.fillMaxSize()) {
    val widthDp = maxWidth.value
    val peeking = peek?.peeking?.collectAsState()?.value == true
    val lastPage = onLastPage.takeUnless { peeking }
    val end = onFinished.takeUnless { peeking }
    val scope = rememberCoroutineScope()
    val cache = remember { ComicPageCache(scope, loadPage, picture = picture?.picture) }
    val filters = picture?.picture
    LaunchedEffect(filters) { filters?.let(cache::updatePicture) }
    // issue #707 — the book counts as open once its first page is drawn.
    LaunchedEffect(cache) {
        cache.awaitImage(initialPage.coerceIn(1, maxOf(pageCount, 1)))
        withFrameNanos { }
        OpenBookTrace.firstPage()
    }
    var currentPage by remember { mutableIntStateOf(initialPage.coerceIn(1, maxOf(pageCount, 1))) }
    var lastVisiblePage by remember { mutableIntStateOf(currentPage) }
    var jumpRequest by remember { mutableStateOf<Int?>(null) }
    // issue #656 — the spread it opened at, and whether the reader has moved off it since.
    var openedAt by remember { mutableStateOf<Int?>(null) }
    var moved by remember { mutableStateOf(false) }
    // issue #621 — guided view: the panel showing, and its short messages (how to step when it's
    // turned on here, and once per comic that a page has no panels to show).
    var panel by remember { mutableStateOf<Int?>(null) }
    var panels by remember { mutableIntStateOf(0) }
    var guidedMessage by remember { mutableStateOf<String?>(null) }
    var toldNoPanels by remember { mutableStateOf(false) }
    var settingsShown by remember { mutableStateOf(false) }
    val twoPage = comicTwoPage(preferences.pageLayout, widthDp, windowIsLandscape())

    ComicReaderScreen(
        state = ComicReaderUiState.Ready(title = title, pageCount = pageCount),
        onBack = onBack,
        chromeVisible = chromeVisible,
        preferences = preferences,
        pageBackground = pageBackground,
        isDoubleSpread = twoPage,
        canUseDoubleSpread = widthDp >= TWO_PAGE_MIN_WIDTH_DP,
        currentPage = currentPage,
        barValues = barValues.copy(panel = panel, panels = panels),
        lastVisiblePage = lastVisiblePage,
        onGoToPage = { page ->
            currentPage = page
            lastVisiblePage = page
            jumpRequest = page
        },
        onUpdatePreferences = { transform ->
            var turnedOn = false
            onUpdatePreferences { before ->
                transform(before).also { turnedOn = it.comicGuidedView && !before.comicGuidedView }
            }
            if (turnedOn && guidedMessage == null) guidedMessage = guidedViewHint(preferences)
        },
        onSettingsShown = {
            settingsShown = it
            onSettingsShown(it)
        },
        picture = picture,
        onPictureChange = onPictureChange,
        onPictureShown = cache::updateEditing,
        comparing = cache.comparing,
        onCompare = { cache.comparing = it },
        peek = peek,
        readerContent = {
            ComicSpreadPager(
                pageCount = pageCount,
                cache = cache,
                initialPage = initialPage,
                twoPage = twoPage,
                preferences = preferences,
                jumpRequest = jumpRequest,
                onJumpHandled = { jumpRequest = null },
                onSpreadChanged = { spread, byLayout ->
                    currentPage = spread.first
                    lastVisiblePage = spread.pages.max()
                    // issue #809 — turning the device isn't moving through the book.
                    if (openedAt == null) openedAt = spread.first else if (!byLayout && spread.first != openedAt) moved = true
                    val finish = lastPage
                    if (finish != null && reachesLastPage(lastVisiblePage, pageCount, moved)) finish(spread.first) else onPageChanged(spread.first)
                },
                onToggleChrome = onToggleChrome,
                onEnd = end,
                onPanelChanged = { current, count ->
                    panel = current
                    panels = count
                    if (current != null || (count > 0 && guidedMessage == NO_PANELS_MESSAGE)) guidedMessage = null
                },
                onNoPanels = {
                    if (!toldNoPanels) guidedMessage = NO_PANELS_MESSAGE
                    toldNoPanels = true
                },
            )
        },
    )
    // issue #622 — Hold to compare: says the page is the original.
    if (cache.comparing) {
        Surface(
            shape = RoundedCornerShape(50),
            color = MaterialTheme.colorScheme.inverseSurface,
            contentColor = MaterialTheme.colorScheme.inverseOnSurface,
            // Just under the reader's top bar, over the page.
            modifier = Modifier
                .align(Alignment.TopCenter)
                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top))
                .padding(top = PillTopBarHeight + 12.dp),
        ) {
            Text(
                "Original",
                style = MaterialTheme.typography.labelLarge,
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp),
            )
        }
    }
    if (notice != null) {
        val done by rememberUpdatedState(onNoticeDone)
        LaunchedEffect(notice) {
            delay(NOTICE_MILLIS)
            done()
        }
        Snackbar(
            // issue #646 — the action colour of the app's other Undo messages (SnackbarHost's own),
            // not the TextButton's primary, which was hard to read on the message's dark grey.
            action = {
                TextButton(
                    onClick = onNoticeUndo,
                    colors = ButtonDefaults.textButtonColors(contentColor = SnackbarDefaults.actionColor),
                ) { Text("Undo", fontWeight = FontWeight.Bold) }
            },
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(start = 12.dp, end = 12.dp, bottom = if (chromeVisible) 104.dp else 24.dp),
        ) { Text(notice) }
    } else if (guidedMessage != null && preferences.comicGuidedView && !settingsShown) {
        LaunchedEffect(guidedMessage) {
            delay(GUIDED_MESSAGE_MILLIS)
            guidedMessage = null
        }
        Snackbar(
            Modifier
                .align(Alignment.BottomCenter)
                .padding(start = 12.dp, end = 12.dp, bottom = if (chromeVisible) 104.dp else 24.dp),
        ) { Text(guidedMessage.orEmpty()) }
    }
}

private const val NO_PANELS_MESSAGE = "This page has no separate panels, so it is shown whole."

/** issue #621 — how to step, shown when guided view is turned on while reading. */
internal fun guidedViewHint(preferences: ReaderDisplayPreferences): String = when {
    !preferences.tapNavigation -> "Guided view is on. Swipe to go to the next panel."
    preferences.comicRightToLeft -> "Guided view is on. Tap the left side of the page to go to the next panel."
    else -> "Guided view is on. Tap the right side of the page to go to the next panel."
}

/** issue #612 — how long Continue directly's message (and its Undo) stays. */
private const val NOTICE_MILLIS = 8_000L

private const val GUIDED_MESSAGE_MILLIS = 5_000L

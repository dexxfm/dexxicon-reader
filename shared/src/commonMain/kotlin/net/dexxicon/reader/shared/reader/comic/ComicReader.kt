package net.dexxicon.reader.shared.reader.comic

import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import net.dexxicon.reader.core.datastore.ReaderDisplayPreferences
import net.dexxicon.reader.core.datastore.ReaderPageLayout

/** Two-page layout needs at least this much width (dp on Android, points on iOS). */
const val TWO_PAGE_MIN_WIDTH_DP = 720

/** Whether [layout] shows two pages side by side at a viewport [widthDp] wide: Auto and
 * Two-page do once it's wide enough (issue #204 — never on a phone-narrow screen, even when
 * Two-page is the saved choice); Single never does. */
fun comicTwoPage(layout: ReaderPageLayout, widthDp: Float): Boolean = when (layout) {
    ReaderPageLayout.SINGLE -> false
    ReaderPageLayout.AUTO, ReaderPageLayout.DOUBLE -> widthDp >= TWO_PAGE_MIN_WIDTH_DP
}

/**
 * The whole comic reader (issue #464), shared by Android and iOS: the chrome
 * ([ComicReaderScreen]) around the pages ([ComicSpreadPager]). Each platform only opens the
 * book and hands over [loadPage] — a page's encoded image (1-based page number), or null if
 * it can't be read — and saves the position it gets from [onPageChanged] (the leading page of
 * each spread the reader settles on). The reader's own width decides whether Auto shows two
 * pages ([comicTwoPage]).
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
    fullscreen: Boolean = false,
    onToggleFullscreen: (() -> Unit)? = null,
    pageBackground: Color? = null,
    /** issue #583 — set when the end of the book is offered: a page after the last goes on to it. */
    onFinished: (() -> Unit)? = null,
) = BoxWithConstraints(Modifier.fillMaxSize()) {
    val widthDp = maxWidth.value
    val scope = rememberCoroutineScope()
    val cache = remember { ComicPageCache(scope, loadPage) }
    var chromeVisible by remember { mutableStateOf(true) }
    var currentPage by remember { mutableIntStateOf(initialPage.coerceIn(1, maxOf(pageCount, 1))) }
    var lastVisiblePage by remember { mutableIntStateOf(currentPage) }
    var jumpRequest by remember { mutableStateOf<Int?>(null) }
    val twoPage = comicTwoPage(preferences.pageLayout, widthDp)

    ComicReaderScreen(
        state = ComicReaderUiState.Ready(title = title, pageCount = pageCount),
        onBack = onBack,
        chromeVisible = chromeVisible,
        fullscreen = fullscreen,
        onToggleFullscreen = onToggleFullscreen,
        preferences = preferences,
        pageBackground = pageBackground,
        isDoubleSpread = twoPage,
        canUseDoubleSpread = widthDp >= TWO_PAGE_MIN_WIDTH_DP,
        currentPage = currentPage,
        lastVisiblePage = lastVisiblePage,
        onGoToPage = { page ->
            currentPage = page
            lastVisiblePage = page
            jumpRequest = page
        },
        onUpdatePreferences = onUpdatePreferences,
        readerContent = {
            ComicSpreadPager(
                pageCount = pageCount,
                cache = cache,
                initialPage = initialPage,
                twoPage = twoPage,
                preferences = preferences,
                jumpRequest = jumpRequest,
                onJumpHandled = { jumpRequest = null },
                onSpreadChanged = { spread ->
                    currentPage = spread.first
                    lastVisiblePage = spread.pages.max()
                    onPageChanged(spread.first)
                },
                onToggleChrome = { chromeVisible = !chromeVisible },
                onEnd = onFinished,
            )
        },
    )
}

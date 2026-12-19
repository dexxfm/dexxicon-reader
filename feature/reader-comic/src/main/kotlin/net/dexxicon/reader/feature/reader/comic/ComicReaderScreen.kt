package net.dexxicon.reader.feature.reader.comic

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import net.dexxicon.reader.core.designsystem.theme.ReaderSystemBars
import net.dexxicon.reader.shared.reader.comic.ComicReader
import net.dexxicon.reader.shared.reader.comic.ComicReaderScreen as SharedComicReaderScreen
import net.dexxicon.reader.shared.reader.comic.ComicReaderUiState
import net.dexxicon.reader.shared.reader.ReaderBarValues
import net.dexxicon.reader.shared.reader.ReaderChrome

/**
 * The Android comic reader. Since issue #464 the pages themselves are drawn by the shared
 * [ComicReader] (one zoomable surface per spread, guided view included, the same code iOS
 * runs); this side only opens the book with Readium ([ComicReaderViewModel]), feeds it each
 * page's bytes, and saves the position it reports.
 */
@Composable
fun ComicReaderScreen(
    onBack: () -> Unit,
    /** issue #583 — on past the last page: the reader closes and the end of the book shows. */
    onFinished: (() -> Unit)? = null,
    /** issue #656 — the last page reached: the comic of that many pages is finished (marked Read). */
    onLastPage: ((pageCount: Int) -> Unit)? = null,
    /** issue #612 — Continue directly: the issue before was marked Read, with Undo. */
    notice: String? = null,
    onNoticeUndo: () -> Unit = {},
    onNoticeDone: () -> Unit = {},
    viewModel: ComicReaderViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val preferences by viewModel.preferences.collectAsStateWithLifecycle()
    val picture by viewModel.picture.collectAsStateWithLifecycle()

    when (val s = state) {
        is ComicReaderState.Loading -> SharedComicReaderScreen(ComicReaderUiState.Loading, onBack)
        is ComicReaderState.Error -> SharedComicReaderScreen(ComicReaderUiState.Error(s.message), onBack)
        is ComicReaderState.Ready -> {
            // issue #686 — a tap in the middle hides the controls, the status and navigation bars
            // and (unless always shown) the header and footer; kept across a rotation.
            var chromeVisible by rememberSaveable { mutableStateOf(true) }
            // issue #840 — the controls and bars step aside while the settings panel is open.
            var settingsShown by remember { mutableStateOf(false) }
            ReaderSystemBars(hidden = ReaderChrome.systemBarsHidden(chromeVisible && !settingsShown))
            // issue #307 — after an Activity recreation, start where the reader left off.
            val initialPage = remember(s) { viewModel.resumePage() }
            ComicReader(
                title = s.title,
                pageCount = s.pageCount,
                initialPage = initialPage,
                loadPage = viewModel::pageBytes,
                preferences = preferences,
                barValues = ReaderBarValues(bookTitle = s.title, bookSeries = s.series, authors = s.authors),
                onUpdatePreferences = { transform -> viewModel.updatePreferences(transform) },
                onPageChanged = viewModel::onPageChanged,
                onBack = onBack,
                chromeVisible = chromeVisible && !settingsShown,
                onToggleChrome = { chromeVisible = !chromeVisible },
                onSettingsShown = { settingsShown = it },
                onFinished = onFinished,
                onLastPage = { page ->
                    viewModel.onLastPage(page)
                    onLastPage?.invoke(s.pageCount)
                },
                notice = notice,
                onNoticeUndo = onNoticeUndo,
                onNoticeDone = onNoticeDone,
                picture = picture,
                onPictureChange = viewModel::setPicture,
                peek = viewModel.peek,
            )
        }
    }
}

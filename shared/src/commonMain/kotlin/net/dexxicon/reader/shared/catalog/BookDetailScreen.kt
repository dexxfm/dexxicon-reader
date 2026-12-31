package net.dexxicon.reader.shared.catalog

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import kotlinx.datetime.TimeZone
import net.dexxicon.reader.core.designsystem.theme.CoverTheme
import net.dexxicon.reader.shared.OnOpenReader
import net.dexxicon.reader.shared.collections.AddToCollectionSheet
import net.dexxicon.reader.shared.collections.BookCollectionsState
import net.dexxicon.reader.shared.collections.LocalCollections
import net.dexxicon.reader.shared.di.AppContainer
import net.dexxicon.reader.shared.share.ShareSheet
import net.dexxicon.reader.shared.share.bookShareSubject

/**
 * Phase 4 restructure (issue #126) — a thin platform entry point now: [BookDetailState] +
 * [BookDetailContent] hold the real logic and render, shared with native's identical wrapper
 * (`feature/catalog/BookDetailScreen.kt`). `:shared`'s own nav graph has no merged-copies
 * concept, so `copyIds` is always empty here — [BookDetailState] falls back to the single
 * `serverId`/`bookId` pair, same as native's own empty-copies fallback.
 */
@Composable
fun BookDetailScreen(
    container: AppContainer,
    serverId: String,
    bookId: String,
    onBack: () -> Unit,
    onOpenReader: OnOpenReader,
    /** issue #256 — a series by name (its series line, or the shelf's "See all"). */
    onOpenSeries: (String) -> Unit = {},
    /** issue #256 — another book from the series shelf. */
    onOpenBook: (serverId: String, bookId: String) -> Unit = { _, _ -> },
    /** issue #266 — this book's Highlights list. */
    onOpenHighlights: (bookId: String, title: String) -> Unit = { _, _ -> },
    /** issue #535 — this book's Sessions list. */
    onOpenSessions: (title: String) -> Unit = {},
    /** issue #551 — your review of this book, and the editor for a first one. */
    onOpenReview: () -> Unit = {},
    onWriteReview: () -> Unit = {},
    /** issue #639 — the series review of a Kavita book that is its series' only book, and its editor. */
    onOpenSeriesReview: (ReviewTarget.Series) -> Unit = {},
    onWriteSeriesReview: (ReviewTarget.Series) -> Unit = {},
    /** issue #586 — a Comic Vine story arc, from the issue's Comic Vine part. */
    onOpenArc: (id: Int, name: String) -> Unit = { _, _ -> },
    /** issue #783 — the CAWPILE editor for this book. */
    onOpenCawpile: () -> Unit = {},
    /** issue #784 — an issue's magazine. */
    onOpenMagazine: (net.dexxicon.reader.shared.library.MagazineRef) -> Unit = {},
) {
    val scope = rememberCoroutineScope()
    val state = remember(serverId, bookId) {
        BookDetailState(container, serverId, bookId, copyIds = emptyList(), scope)
    }
    var sharing by remember { mutableStateOf(false) }
    // issue #732 — the count on the chip loads behind the page; the sheet starts from it.
    val offered = serverId in LocalCollections.current?.serverIds?.collectAsState()?.value.orEmpty()
    val title = state.detail?.summary?.title
    val collections = remember(state, title, offered) {
        title?.takeIf { offered }?.let { BookCollectionsState(container.collections, it, listOf(serverId to state.bookId), scope) }
    }
    LaunchedEffect(collections) { collections?.load() }
    var addingToCollection by remember { mutableStateOf(false) }
    BookDetailContent(
        state = state,
        onBack = onBack,
        onOpenReader = onOpenReader,
        onOpenSeries = onOpenSeries,
        onOpenBook = onOpenBook,
        onOpenHighlights = { title -> onOpenHighlights(state.shownId, title) },
        onOpenSessions = onOpenSessions,
        onOpenReview = onOpenReview,
        onWriteReview = onWriteReview,
        onOpenSeriesReview = onOpenSeriesReview,
        onWriteSeriesReview = onWriteSeriesReview,
        onOpenCawpile = onOpenCawpile,
        onOpenMagazine = onOpenMagazine,
        onShare = { sharing = true },
        collections = collections?.let { CollectionsSlot(it.count) { addingToCollection = true } },
        siteArea = { detail ->
            net.dexxicon.reader.shared.sites.ReadingSitesBookArea(container, serverId, detail, onOpenArc)
        },
    )
    if (addingToCollection && collections != null) {
        // In the page's own colours.
        CoverTheme(state.detail?.summary?.coverUrl) {
            AddToCollectionSheet(container.collections, collections, container.isOffline, onDismiss = { addingToCollection = false })
        }
    }
    // issue #567 — what's shared is read when the sheet opens, so it's the page as it is now.
    if (sharing) {
        ShareSheet(
            container = container,
            load = {
                state.detail?.let { bookShareSubject(it, state.progress.value, state.reading, TimeZone.currentSystemDefault()) }
            },
            onDismiss = { sharing = false },
        )
    }
}

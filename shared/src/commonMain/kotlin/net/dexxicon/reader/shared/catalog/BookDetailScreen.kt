package net.dexxicon.reader.shared.catalog

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import kotlinx.datetime.TimeZone
import net.dexxicon.reader.shared.OnOpenReader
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
    onOpenHighlights: (title: String) -> Unit = {},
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
) {
    val scope = rememberCoroutineScope()
    val state = remember(serverId, bookId) {
        BookDetailState(container, serverId, bookId, copyIds = emptyList(), scope)
    }
    var sharing by remember { mutableStateOf(false) }
    BookDetailContent(
        state = state,
        onBack = onBack,
        onOpenReader = onOpenReader,
        onOpenSeries = onOpenSeries,
        onOpenBook = onOpenBook,
        onOpenHighlights = onOpenHighlights,
        onOpenSessions = onOpenSessions,
        onOpenReview = onOpenReview,
        onWriteReview = onWriteReview,
        onOpenSeriesReview = onOpenSeriesReview,
        onWriteSeriesReview = onWriteSeriesReview,
        onShare = { sharing = true },
        siteArea = { detail ->
            net.dexxicon.reader.shared.sites.ReadingSitesBookArea(container, serverId, detail, onOpenArc)
        },
    )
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

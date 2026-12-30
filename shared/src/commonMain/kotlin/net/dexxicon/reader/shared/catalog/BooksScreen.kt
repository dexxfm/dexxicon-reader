package net.dexxicon.reader.shared.catalog

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.Info
import androidx.compose.ui.semantics.liveRegion

import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.backhandler.BackHandler
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import net.dexxicon.reader.core.datastore.CoverTapAction
import net.dexxicon.reader.core.designsystem.component.BackPill
import net.dexxicon.reader.core.designsystem.component.BookContextMenu
import net.dexxicon.reader.core.designsystem.component.ContentFilterChips
import net.dexxicon.reader.core.designsystem.component.CoverAspects
import net.dexxicon.reader.core.designsystem.component.CoverImage
import net.dexxicon.reader.core.designsystem.component.FolderViewToggle
import net.dexxicon.reader.core.designsystem.component.LocalCoverBadges
import net.dexxicon.reader.core.model.seriesPositionText
import net.dexxicon.reader.core.designsystem.component.ViewModeToggle
import net.dexxicon.reader.core.designsystem.component.clearSearchIcon
import net.dexxicon.reader.core.designsystem.nav.FloatingNavClearance
import net.dexxicon.reader.core.model.BookSort
import net.dexxicon.reader.core.model.BookSummary
import net.dexxicon.reader.core.model.BookViewMode
import net.dexxicon.reader.core.model.CatalogFolderLink
import net.dexxicon.reader.core.model.DownloadStatus
import net.dexxicon.reader.core.model.ReadingStatus
import net.dexxicon.reader.shared.OnOpenReader
import net.dexxicon.reader.shared.collections.LocalCollections
import net.dexxicon.reader.shared.di.AppContainer
import net.dexxicon.reader.shared.library.BookOverlays

/** What the long-press menu on a Server Browser card needs. */
private data class BooksItemActions(
    val downloadStatus: DownloadStatus?,
    val onMarkRead: () -> Unit,
    val onMarkUnread: () -> Unit,
    val onSetStatus: (ReadingStatus) -> Unit,
    val onDetails: () -> Unit,
    val onDownloadOrRemove: () -> Unit,
    val catalogOnly: Boolean = false,
    /** issue #732 */
    val onAddToCollection: (() -> Unit)? = null,
)

/**
 * A single server's book catalog (issue #80) — search, sort, content-format filter, grid/list
 * toggle, "Load more" pagination, and the same long-press context menu (mark read/status/
 * download) and progress/download cover overlays [net.dexxicon.reader.shared.library.LibraryContent]
 * has, per the user's "Server Browser should have the same options as Library" request — see
 * [BooksState]'s doc comment for why this is its own implementation rather than literally
 * sharing `LibraryState`/`LibraryContent` (different
 * [net.dexxicon.reader.core.data.CatalogRepository] method, different result type). Covers
 * load through [AppContainer.imageLoader] via [CoverImage] — the same authenticated Ktor
 * client every other call uses.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalComposeUiApi::class)
@Composable
fun BooksScreen(
    container: AppContainer,
    serverId: String,
    onBack: () -> Unit,
    onOpenBook: (bookId: String) -> Unit,
    onOpenReader: OnOpenReader,
) {
    val scope = rememberCoroutineScope()
    val state = remember(serverId) { BooksState(container, serverId, scope) }
    val serverName by state.serverName.collectAsState()
    // issue #543 — in a folder, back goes up one folder; at the root it leaves as usual.
    val inSubfolder = state.inFolders && state.trail.depth > 0
    BackHandler(enabled = inSubfolder) { state.goUp() }

    Scaffold { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            Row(
                Modifier.padding(horizontal = 20.dp, vertical = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                BackPill(onBack = { if (!state.goUpIfInFolder()) onBack() })
                Spacer(Modifier.width(12.dp))
                Text(serverName, style = MaterialTheme.typography.headlineSmall)
            }
            BooksBody(state = state, serverName = serverName, onOpenBook = onOpenBook, onOpenReader = onOpenReader)
        }
    }
}

@Composable
private fun BooksBody(
    state: BooksState,
    serverName: String,
    onOpenBook: (bookId: String) -> Unit,
    onOpenReader: OnOpenReader,
) {
    val overlays by state.overlays.collectAsState()
    val isCatalog by state.isCatalog.collectAsState()

    fun onTapCover(book: BookSummary) = when (state.coverTapAction) {
        CoverTapAction.OPEN_DETAILS -> onOpenBook(book.id)
        CoverTapAction.OPEN_BOOK -> state.openBook(book, onOpenReader)
    }

    val collections = LocalCollections.current
    val collectionServers = collections?.serverIds?.collectAsState()?.value.orEmpty()

    fun actionsFor(book: BookSummary): BooksItemActions {
        val key = "${book.serverId}::${book.id}"
        return BooksItemActions(
            catalogOnly = isCatalog,
            onAddToCollection = collections?.takeIf { book.serverId in collectionServers }
                ?.let { host -> { host.add(book.title, listOf(book.serverId to book.id)) } },
            downloadStatus = if (key in overlays.downloaded) DownloadStatus.DONE else null,
            onMarkRead = { state.markRead(book.id) },
            onMarkUnread = { state.markUnread(book.id) },
            onSetStatus = { state.setReadingStatus(book.id, it) },
            onDetails = { onOpenBook(book.id) },
            onDownloadOrRemove = {
                state.downloadOrRemove(book.id, if (key in overlays.downloaded) DownloadStatus.DONE else null)
            },
        )
    }

    Column(Modifier.fillMaxWidth().padding(horizontal = 4.dp)) {
        OutlinedTextField(
            value = state.queryDraft,
            onValueChange = { state.queryDraft = it },
            label = {
                Text(
                    when {
                        state.isWebDav -> "Search this library"
                        state.folderView -> "Search the whole catalog"
                        else -> "Search"
                    },
                )
            },
            // Clearing also ends the search it had run.
            trailingIcon = clearSearchIcon(state.queryDraft) {
                state.queryDraft = ""
                state.search()
            },
            singleLine = true,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { state.search() }),
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
        )

        if (state.folderView) {
            // issue #543 — the catalog's own folders: where you are, then what's in it.
            if (state.inFolders) FolderBreadcrumbs(state.trail, serverName, state::jumpTo)
            Row(
                Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val count = folderCountText(state.folders.size, state.books.size, state.hasMore)
                Text(
                    when {
                        state.loading || state.error != null -> ""
                        state.searching -> "Search results · $count"
                        else -> count
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    FolderViewToggle(on = true, onToggle = state::toggleFolderView)
                    if (state.books.isNotEmpty()) ViewModeToggle(state.viewMode, state::toggleViewMode)
                }
            }
        } else {
            ContentFilterChips(state.filter, state::onFilterSelected)

            Row(
                Modifier.fillMaxWidth().padding(start = 12.dp, end = 4.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val next = BookSort.entries[(state.sort.ordinal + 1) % BookSort.entries.size]
                FilterChip(
                    selected = false,
                    onClick = { state.onSortChange(next) },
                    label = { Text("Sort: ${state.sort.name.lowercase()}") },
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (state.hasFolders) FolderViewToggle(on = false, onToggle = state::toggleFolderView)
                    ViewModeToggle(state.viewMode, state::toggleViewMode)
                }
            }
        }
        // issue #616 — a WebDAV server off Wi-Fi: books show their file names for now.
        if (state.detailsWaitForWifi && !state.loading) DetailsOnWifiNotice()

    }

    BooksGrid(
        state = state,
        overlays = overlays,
        onTapCover = ::onTapCover,
        actionsFor = ::actionsFor,
    )
}

private fun AggregatedProgress(book: BookSummary, overlays: BookOverlays): Float? =
    overlays.progress["${book.serverId}::${book.id}"]

@Composable
private fun BooksGrid(
    state: BooksState,
    overlays: BookOverlays,
    onTapCover: (BookSummary) -> Unit,
    actionsFor: (BookSummary) -> BooksItemActions,
) {
    when {
        state.error != null -> CenterMessage {
            Text(state.error ?: "", color = MaterialTheme.colorScheme.error)
            TextButton(onClick = state::retry) { Text("Retry") }
        }
        state.loading -> CenterMessage { CircularProgressIndicator() }
        state.books.isEmpty() && state.folders.isEmpty() -> CenterMessage {
            Text(
                when {
                    state.inFolders -> "This folder is empty."
                    state.searching -> "No books found."
                    else -> "No books match this filter."
                },
                style = MaterialTheme.typography.bodyMedium,
            )
        }
        state.viewMode == BookViewMode.GRID -> BoxWithConstraints(Modifier.fillMaxSize()) {
        val columns = CoverAspects.gridColumns(maxWidth)
        LazyVerticalGrid(
            columns = GridCells.Fixed(columns),
            modifier = Modifier.fillMaxSize(),
            // issue #132 — clears the floating mini-player, which can overlay any screen
            // (not just the top-level ones with the full nav pill) while a book is playing.
            contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 12.dp, bottom = FloatingNavClearance),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            folderItems(state)
            itemsIndexed(state.books, key = { _, it -> it.id }) { index, book ->
                BookGridCard(
                    book = book,
                    slotAspect = CoverAspects.rowSlotOf(state.books.size, index, columns) {
                        state.books[it].let { b -> b.coverAspect ?: CoverAspects.shapeOf(b.coverUrl) }
                    },
                    progress = AggregatedProgress(book, overlays),
                    downloaded = "${book.serverId}::${book.id}" in overlays.downloaded,
                    onClick = { onTapCover(book) },
                    actions = actionsFor(book),
                )
            }
            loadMoreItem(state)
        }
        }
        else -> LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(top = 4.dp, bottom = FloatingNavClearance),
        ) {
            folderItems(state)
            items(state.books, key = { it.id }) { book ->
                BookRow(
                    book = book,
                    progress = AggregatedProgress(book, overlays),
                    downloaded = "${book.serverId}::${book.id}" in overlays.downloaded,
                    onClick = { onTapCover(book) },
                    actions = actionsFor(book),
                )
                HorizontalDivider()
            }
            loadMoreItem(state)
        }
    }
}

/** issue #543 — a folder's own folders, above its books (full width in the grid). */
private fun LazyGridScope.folderItems(state: BooksState) {
    if (!state.inFolders) return
    state.folders.forEach { link ->
        item(key = "folder:${link.url}", span = { GridItemSpan(maxLineSpan) }) {
            FolderRow(link, onClick = { state.openFolder(link) }, inGrid = true)
        }
    }
}

private fun LazyListScope.folderItems(state: BooksState) {
    if (!state.inFolders) return
    state.folders.forEach { link ->
        item(key = "folder:${link.url}") {
            FolderRow(link, onClick = { state.openFolder(link) }, inGrid = false)
            HorizontalDivider()
        }
    }
}

@Composable
private fun FolderRow(link: CatalogFolderLink, onClick: () -> Unit, inGrid: Boolean) {
    ListItem(
        headlineContent = { Text(link.title, maxLines = 2, overflow = TextOverflow.Ellipsis) },
        supportingContent = link.subtitle?.let { { Text(it, maxLines = 1, overflow = TextOverflow.Ellipsis) } },
        leadingContent = { Icon(Icons.Outlined.Folder, contentDescription = null) },
        trailingContent = { Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null) },
        modifier = Modifier
            .fillMaxWidth()
            // The grid's own side padding already insets it; the list's rows run edge to edge.
            .padding(horizontal = if (inGrid) 0.dp else 4.dp)
            .clickable(onClick = onClick)
            .semantics(mergeDescendants = true) {
                contentDescription = listOfNotNull("Folder", link.title, link.subtitle).joinToString(", ")
            },
    )
}

/**
 * issue #543 — "Calibre-Web › Authors › Austen, Jane": each earlier step is a link back to it,
 * the last is where you are. Scrolls sideways when the path is long.
 */
@Composable
private fun FolderBreadcrumbs(trail: FolderTrail, serverName: String, onJump: (Int) -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState(), reverseScrolling = true)
            .padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        trail.crumbs.forEachIndexed { index, crumb ->
            val title = if (index == 0) serverName else crumb.title
            if (index > 0) {
                Text("›", color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 2.dp))
            }
            if (index == trail.depth) {
                Text(
                    title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp).semantics { heading() },
                )
            } else {
                TextButton(onClick = { onJump(index) }) { Text(title, maxLines = 1) }
            }
        }
    }
}

/** issue #616 — the WebDAV browse notice: off Wi-Fi, books show their file names for now. */
@Composable
private fun DetailsOnWifiNotice() {
    androidx.compose.material3.Surface(
        color = MaterialTheme.colorScheme.surfaceVariant,
        shape = MaterialTheme.shapes.medium,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
    ) {
        Row(Modifier.padding(horizontal = 12.dp, vertical = 10.dp), verticalAlignment = Alignment.Top) {
            Icon(
                androidx.compose.material.icons.Icons.Outlined.Info,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
            )
            Spacer(Modifier.width(10.dp))
            Text(
                "Book details are loaded on Wi-Fi. Until then, some books show their file names.",
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.semantics { liveRegion = androidx.compose.ui.semantics.LiveRegionMode.Polite },
            )
        }
    }
}

private fun LazyGridScope.loadMoreItem(state: BooksState) {
    if (!state.hasMore) return
    item(span = { GridItemSpan(maxLineSpan) }) { LoadMoreRow(state) }
}

private fun LazyListScope.loadMoreItem(state: BooksState) {
    if (!state.hasMore) return
    item { LoadMoreRow(state) }
}

@Composable
private fun LoadMoreRow(state: BooksState) {
    Row(Modifier.fillMaxWidth().padding(vertical = 12.dp), horizontalArrangement = Arrangement.Center) {
        if (state.loadingMore) {
            CircularProgressIndicator(Modifier.padding(8.dp))
        } else {
            TextButton(onClick = state::loadMore) { Text("Load more") }
        }
    }
}

@Composable
private fun CenterMessage(content: @Composable () -> Unit) {
    Box(Modifier.fillMaxSize(), Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) { content() }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun BookRow(
    book: BookSummary,
    progress: Float?,
    downloaded: Boolean,
    onClick: () -> Unit,
    actions: BooksItemActions,
) {
    var menuOpen by remember { mutableStateOf(false) }
    val pct = progress?.let { (it * 100).toInt() }
    val series = seriesPositionText(book.series, book.seriesIndex)
        ?.takeIf { LocalCoverBadges.current.showSeriesNumber }
    val authorLine = cardAuthorLine(book.authorLine, book.detailsPending)
    val subtitle = buildString {
        if (authorLine.isNotBlank()) append(authorLine)
        // issue #257 — list rows' covers are too small for the "#3" badge; say it here instead.
        if (series != null) append(if (isEmpty()) "" else " · ").append(series)
        append(if (isEmpty()) "" else " · ")
        append(book.format.name.lowercase())
        if (pct != null) append(" · $pct% read")
    }
    Box {
        ListItem(
            headlineContent = { Text(book.title, maxLines = 2, overflow = TextOverflow.Ellipsis) },
            supportingContent = { Text(subtitle, maxLines = 2, overflow = TextOverflow.Ellipsis) },
            leadingContent = {
                Box(Modifier.width(44.dp)) {
                    CoverImage(book.coverUrl, contentDescription = null, progress = progress, downloaded = downloaded, aspectRatio = book.coverAspect)
                }
            },
            modifier = Modifier
                .fillMaxWidth()
                .combinedClickable(onClick = onClick, onLongClick = { menuOpen = true })
                .semantics(mergeDescendants = true) {
                    contentDescription = "${book.title}, $authorLine, $subtitle"
                },
        )
        BooksMenu(menuOpen, { menuOpen = false }, actions)
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun BookGridCard(
    book: BookSummary,
    slotAspect: Float,
    progress: Float?,
    downloaded: Boolean,
    onClick: () -> Unit,
    actions: BooksItemActions,
) {
    var menuOpen by remember { mutableStateOf(false) }
    val pct = progress?.let { (it * 100).toInt() }
    val series = seriesPositionText(book.series, book.seriesIndex)
        ?.takeIf { LocalCoverBadges.current.showSeriesNumber }
    val authorLine = cardAuthorLine(book.authorLine, book.detailsPending)
    val label = buildString {
        append(book.title)
        if (authorLine.isNotBlank()) append(", $authorLine")
        if (series != null) append(", $series")
        if (pct != null) append(", $pct% read")
        if (downloaded) append(", downloaded")
    }
    Box {
        Column(
            Modifier
                .combinedClickable(onClick = onClick, onLongClick = { menuOpen = true })
                .semantics(mergeDescendants = true) { contentDescription = label },
        ) {
            CoverImage(
                coverUrl = book.coverUrl,
                contentDescription = null,
                progress = progress,
                downloaded = downloaded,
                format = book.format,
                seriesIndex = book.seriesIndex,
                aspectRatio = book.coverAspect,
                slotAspect = slotAspect,
            )
            Text(
                book.title,
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 6.dp),
            )
            if (authorLine.isNotBlank()) {
                Text(
                    authorLine,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        BooksMenu(menuOpen, { menuOpen = false }, actions)
    }
}

@Composable
private fun BooksMenu(expanded: Boolean, onDismiss: () -> Unit, actions: BooksItemActions) {
    BookContextMenu(
        expanded = expanded,
        onDismiss = onDismiss,
        downloadStatus = actions.downloadStatus,
        currentStatus = null,
        onMarkRead = actions.onMarkRead,
        onMarkUnread = actions.onMarkUnread,
        onSetStatus = actions.onSetStatus,
        onDetails = actions.onDetails,
        onDownloadOrRemove = actions.onDownloadOrRemove,
        catalogOnly = actions.catalogOnly,
        onAddToCollection = actions.onAddToCollection,
    )
}

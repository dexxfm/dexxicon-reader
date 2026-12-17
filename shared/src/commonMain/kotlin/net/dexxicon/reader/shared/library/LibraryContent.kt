package net.dexxicon.reader.shared.library

import net.dexxicon.reader.core.designsystem.theme.einkSheetScrim
import net.dexxicon.reader.core.designsystem.theme.EinkAwareSheetHandle
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.automirrored.filled.Sort
import net.dexxicon.reader.core.designsystem.component.ChoicePill
import net.dexxicon.reader.core.designsystem.component.MenuPill
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.Headphones
import androidx.compose.material3.Surface
import androidx.compose.foundation.shape.CircleShape
import net.dexxicon.reader.core.data.pairing.libraryPairs
import androidx.compose.material3.TextButton
import androidx.compose.material.icons.filled.FilterList
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExposedDropdownMenuAnchorType
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import net.dexxicon.reader.core.model.Facet
import net.dexxicon.reader.core.model.FacetGroup
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import net.dexxicon.reader.shared.collections.LocalCollections
import net.dexxicon.reader.shared.tour.LibraryTip
import net.dexxicon.reader.shared.tour.tourTarget
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import net.dexxicon.reader.core.designsystem.component.BookContextMenu
import net.dexxicon.reader.core.designsystem.component.CoverAspects
import net.dexxicon.reader.core.designsystem.component.CoverImage
import net.dexxicon.reader.core.designsystem.component.LocalCoverBadges
import net.dexxicon.reader.core.model.seriesPositionText
import net.dexxicon.reader.core.designsystem.component.ViewModeToggle
import net.dexxicon.reader.core.designsystem.nav.FloatingNavClearance
import net.dexxicon.reader.core.datastore.CoverTapAction
import net.dexxicon.reader.core.model.AggregatedBook
import net.dexxicon.reader.core.model.BookSort
import net.dexxicon.reader.core.model.BookViewMode
import net.dexxicon.reader.core.model.ContentFilter
import net.dexxicon.reader.core.model.DownloadStatus
import net.dexxicon.reader.core.model.ReadingStatus
import net.dexxicon.reader.core.model.BookGroup
import net.dexxicon.reader.core.model.SeriesEntry
import net.dexxicon.reader.shared.OnOpenReader

/** What the long-press menu on a Library card needs to act on and render. */
private data class LibraryItemActions(
    val downloadStatus: DownloadStatus?,
    val onMarkRead: () -> Unit,
    val onMarkUnread: () -> Unit,
    val onSetStatus: (ReadingStatus) -> Unit,
    val onDetails: () -> Unit,
    val onDownloadOrRemove: () -> Unit,
    val catalogOnly: Boolean = false,
    /** issue #732 */
    val onAddToCollection: (() -> Unit)? = null,
    val onRemoveFromCollection: (() -> Unit)? = null,
    val removeLabel: String = "",
)

/** issue #732 — taking books out of the collection on screen: the menu's words, and what it does. */
class CollectionRemoval(val label: String, val onRemove: (AggregatedBook) -> Unit)

/**
 * Phase 4 Stage D (issue #133) — the one Library composable, ported as-is from native's
 * `feature/catalog/BrowseScreen.kt` (same search/sort/filter/grid-list toggle/infinite
 * scroll/context menu), reading from [LibraryState] instead of a Hilt `BrowseViewModel`. A
 * cover tap resolves to either [onOpenBook] or [LibraryState.openBook] depending on
 * [LibraryUiState.coverTapAction] — see [net.dexxicon.reader.core.designsystem.component]
 * for [CoverTapAction]'s own doc comment on why Home's shelves never consult this setting.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LibraryContent(
    state: LibraryState,
    onOpenBook: (AggregatedBook) -> Unit,
    onOpenReader: OnOpenReader,
    onOpenSeries: (SeriesEntry) -> Unit,
    onOpenGroup: (BookGroup) -> Unit,
    modifier: Modifier = Modifier,
    onOpenSiteList: (net.dexxicon.reader.shared.sites.SiteListRef) -> Unit = {},
    /** issue #784 — a magazine from Library › Magazines. */
    onOpenMagazine: (net.dexxicon.reader.core.model.Magazine) -> Unit = {},
) {
    val tabs by state.tabs.collectAsState()
    // issue #405 — the choice of view opens the controls row of whichever view is showing, under
    // its search field. issue #450 — without a "Library" title; the menu pill names the screen.
    val lead: @Composable () -> Unit = {
        Box(Modifier.tourTarget(LibraryTip.VIEW)) {
            ChoicePill(tabs, state.tab, { it.label }, { state.tab = it }, name = "View")
        }
    }
    Column(modifier.fillMaxSize()) {
        // Batch B (issues #253, #254, #256) — Books keeps the merged grid (now with a
        // library picker); Series and Collections browse the servers' own groupings.
        when (state.tab) {
            LibraryTab.BOOKS -> LibraryBooksPane(
                state = state,
                onOpenBook = onOpenBook,
                onOpenReader = onOpenReader,
                lead = lead,
                trailing = { LibraryPicker(state) },
            )
            LibraryTab.SERIES -> SeriesPane(state.series, onOpenSeries, lead)
            LibraryTab.MAGAZINES -> MagazinesPane(state.magazines, onOpenMagazine, lead)
            LibraryTab.COLLECTIONS -> CollectionsPane(state.collections, onOpenGroup, lead, onOpenSiteList)
        }
    }
}

/**
 * The searchable, filterable, sortable book grid/list — the main Library's Books tab, and the
 * whole body of a library/collection/series screen ([BookGroupScreen]). Under the search field,
 * [lead] opens the controls row (the Books tab's view) and [trailing] (its library picker) sits
 * just before the grid/list toggle that closes it.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LibraryBooksPane(
    state: LibraryState,
    onOpenBook: (AggregatedBook) -> Unit,
    onOpenReader: OnOpenReader,
    modifier: Modifier = Modifier,
    lead: @Composable () -> Unit = {},
    trailing: @Composable () -> Unit = {},
    /** issue #553 — scrolls above the books (a Kavita series' About and your review). */
    header: (@Composable () -> Unit)? = null,
    /** issue #732 — set while the books are those of a collection this account can change. */
    removal: CollectionRemoval? = null,
) {
    val uiState by state.uiState.collectAsState()
    val collections = LocalCollections.current
    val collectionServers = collections?.serverIds?.collectAsState()?.value.orEmpty()
    val overlays by state.overlays.collectAsState()
    // issue #617 — books whose audiobook is here too; the audiobooks folded in, when set so.
    val pairingSettings by state.pairingSettings.collectAsState()
    val pairs = remember(uiState.books, pairingSettings) {
        libraryPairs(uiState.books, pairingSettings.byHand, pairingSettings.autoPair)
    }
    val books = remember(uiState.books, pairs, pairingSettings.audiobooksOnTheirOwn) {
        if (pairingSettings.audiobooksOnTheirOwn) uiState.books else uiState.books.filterNot { it.key in pairs.audiobooks }
    }
    val listState = rememberLazyListState()
    val gridState = rememberLazyGridState()

    fun onTapCover(book: AggregatedBook) = when {
        // issue #328 — a series card (Kavita) has no book to open: it always shows its list.
        book.opensGroup != null -> onOpenBook(book)
        uiState.coverTapAction == CoverTapAction.OPEN_DETAILS -> onOpenBook(book)
        else -> state.openBook(book, onOpenReader)
    }

    val shouldLoadMore by remember {
        derivedStateOf {
            val last = if (uiState.viewMode == BookViewMode.GRID) {
                gridState.layoutInfo.visibleItemsInfo.lastOrNull()?.index
            } else {
                listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index
            } ?: return@derivedStateOf false
            uiState.books.isNotEmpty() && last >= uiState.books.size - 6
        }
    }
    // issue #195 — keyed on `uiState.loadingMore` too, not just `shouldLoadMore` alone: a
    // content-format filter that matches only a handful of a large catalogue (Audiobooks is
    // the common case) can satisfy "near the end of the list" on page 1 and then *stay*
    // satisfied through every later page, since the filtered list never grows past the
    // viewport. `LaunchedEffect` only restarts its block on a key *change*, so keying on
    // `shouldLoadMore` alone fired loadMore() exactly once (on the false->true edge) and then
    // never again — silently stranding the rest of that format's books unfetched, since
    // nothing else was ever going to call loadMore() again. `loadingMore` flips true->false
    // once per fetch regardless of whether that page's filtered contribution was empty, so
    // including it re-evaluates `shouldLoadMore` after every single page — continuing to
    // page through until either enough results are found, or `loadMore()`'s own guards
    // (`endReached`/`error`/empty book list) stop it.
    LaunchedEffect(shouldLoadMore, uiState.loadingMore) {
        if (shouldLoadMore) state.loadMore()
    }

    fun actionsFor(book: AggregatedBook): LibraryItemActions {
        val targets = book.copies.map { it.serverId to it.bookId }
        val addToCollection = collections?.takeIf { targets.any { it.first in collectionServers } }
            ?.let { host -> { host.add(book.title, targets) } }
        val removeFromCollection = removal?.let { r -> { r.onRemove(book) } }
        if (book.opensGroup != null) {
            // A series card: nothing to mark or download as one book, only to open.
            return LibraryItemActions(
                downloadStatus = null,
                onMarkRead = {},
                onMarkUnread = {},
                onSetStatus = {},
                onDetails = { onOpenBook(book) },
                onDownloadOrRemove = {},
                catalogOnly = true,
                onAddToCollection = addToCollection,
                onRemoveFromCollection = removeFromCollection,
                removeLabel = removal?.label.orEmpty(),
            )
        }
        val c = book.primary
        // Status/mark-read applies to every copy so the servers don't disagree.
        return LibraryItemActions(
            onAddToCollection = addToCollection,
            onRemoveFromCollection = removeFromCollection,
            removeLabel = removal?.label.orEmpty(),
            catalogOnly = book.copies.isNotEmpty() && book.copies.all { it.isCatalog },
            downloadStatus = if (book.downloadedIn(overlays)) DownloadStatus.DONE else null,
            onMarkRead = { state.markRead(targets) },
            onMarkUnread = { state.markUnread(targets) },
            onSetStatus = { state.setReadingStatus(targets, it) },
            onDetails = { onOpenBook(book) },
            onDownloadOrRemove = {
                state.downloadOrRemove(
                    c.serverId,
                    c.bookId,
                    if (book.downloadedIn(overlays)) DownloadStatus.DONE else null,
                )
            },
        )
    }

    Column(modifier.fillMaxSize()) {
        if (!uiState.scope.isSeries) {
            LibrarySearchField(
                uiState.query,
                "Search titles, authors…",
                state::onQueryChange,
                modifier = Modifier.tourTarget(LibraryTip.SEARCH),
            )
        }

        LibraryControlRow {
            lead()
            Box(Modifier.tourTarget(LibraryTip.TYPE)) {
                ChoicePill(
                    ContentFilter.entries,
                    uiState.filter,
                    { it.label },
                    state::onFilterSelected,
                    name = "Type",
                    highlighted = uiState.filter != ContentFilter.ALL,
                )
            }
            Row(Modifier.tourTarget(LibraryTip.SORT), verticalAlignment = Alignment.CenterVertically) {
                val catalogSort = uiState.facets.firstOrNull { it.isSort }
                if (uiState.scope.isSeries) {
                    // A series is always shown in series order — there's nothing to sort.
                    Text(
                        "In series order",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else if (!uiState.appSortApplies) {
                    // issue #293 — an OPDS catalog sorts only its own way, if at all.
                    if (catalogSort != null) {
                        FacetSortChip(catalogSort, state::onFacetSelected)
                    } else {
                        Text(
                            "Catalog order",
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                } else {
                    ChoicePill(
                        BookSort.entries,
                        uiState.sort,
                        { it.name.lowercase().replaceFirstChar(Char::uppercase) },
                        state::onSortSelected,
                        name = "Sort",
                        icon = Icons.AutoMirrored.Filled.Sort,
                    )
                }
            }
            val filters = uiState.facets.filterNot { it.isSort }
            if (filters.isNotEmpty()) FacetFiltersChip(filters, state::onFacetSelected)
            // issue #451 — the library picker, then the grid/list toggle closing the row; the two
            // stay side by side, wrapping together if they must.
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.tourTarget(LibraryTip.LIBRARY)) { trailing() }
                ViewModeToggle(uiState.viewMode, state::toggleViewMode, Modifier.size(40.dp).tourTarget(LibraryTip.LAYOUT))
            }
        }

        if (uiState.offline) OfflineNote(uiState.error, onRetry = state::refresh)

        PullToRefreshBox(
            isRefreshing = uiState.refreshing,
            onRefresh = state::refresh,
            modifier = Modifier.fillMaxSize(),
        ) {
            when {
                uiState.loading -> CenterBox { CircularProgressIndicator() }
                uiState.error != null && uiState.books.isEmpty() && !uiState.offline -> CenterBox {
                    Box(Modifier.padding(32.dp)) { LoadFailed(uiState.error ?: "", onRetry = state::reload) }
                }
                uiState.books.isEmpty() -> CenterBox {
                    Text(
                        when {
                            uiState.offline && uiState.query.isNotBlank() -> "No downloaded books match “${uiState.query}”."
                            uiState.offline && uiState.filter != ContentFilter.ALL -> "No ${uiState.filter.label.lowercase()} downloaded."
                            uiState.offline -> "No downloaded books."
                            uiState.query.isNotBlank() -> "No books match “${uiState.query}”."
                            uiState.filter != ContentFilter.ALL -> "No ${uiState.filter.label.lowercase()} here."
                            uiState.scope != LibraryScope.All -> "Nothing here yet."
                            else -> "Add a server in Settings to start browsing."
                        },
                        textAlign = TextAlign.Center,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(32.dp),
                    )
                }
                uiState.viewMode == BookViewMode.GRID -> BoxWithConstraints(Modifier.fillMaxSize()) {
                val columns = CoverAspects.gridColumns(maxWidth)
                LazyVerticalGrid(
                    columns = GridCells.Fixed(columns),
                    state = gridState,
                    modifier = Modifier.fillMaxSize(),
                    // issue #132 — clears the floating nav (and mini-player, when
                    // showing), which now overlays content instead of reserving space.
                    contentPadding = PaddingValues(
                        start = 12.dp,
                        end = 12.dp,
                        top = 12.dp,
                        bottom = FloatingNavClearance,
                    ),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    header?.let { h ->
                        item(key = HEADER_KEY, span = { GridItemSpan(maxLineSpan) }) {
                            Box(Modifier.padding(horizontal = 4.dp)) { h() }
                        }
                    }
                    itemsIndexed(books, key = { _, it -> it.key }) { index, book ->
                        LibraryGridCard(
                            book = book,
                            slotAspect = CoverAspects.rowSlotOf(books.size, index, columns) {
                                books[it].let { b -> b.coverAspect ?: CoverAspects.shapeOf(b.coverUrl) }
                            },
                            paired = book.key in pairs.books,
                            progress = book.progressFrom(overlays),
                            downloaded = book.downloadedIn(overlays),
                            onClick = { onTapCover(book) },
                            actions = actionsFor(book),
                        )
                    }
                }
                }
                else -> LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(top = 4.dp, bottom = FloatingNavClearance),
                ) {
                    header?.let { h -> item(key = HEADER_KEY) { Box(Modifier.padding(horizontal = 16.dp)) { h() } } }
                    items(books, key = { it.key }) { book ->
                        LibraryRow(
                            book = book,
                            paired = book.key in pairs.books,
                            progress = book.progressFrom(overlays),
                            downloaded = book.downloadedIn(overlays),
                            onClick = { onTapCover(book) },
                            actions = actionsFor(book),
                        )
                        HorizontalDivider()
                    }
                }
            }
        }
    }
}

/** issue #617 — on a book whose audiobook is in Library too. */
@Composable
private fun PairedBadge(modifier: Modifier = Modifier) {
    Surface(
        shape = CircleShape,
        color = MaterialTheme.colorScheme.primaryContainer,
        contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
        modifier = modifier,
    ) {
        Icon(Icons.Filled.Headphones, contentDescription = null, modifier = Modifier.padding(4.dp).size(14.dp))
    }
}

/** issue #553 — the header's list key, apart from any book's. */
private const val HEADER_KEY = "header::series"

/** issue #448 — above the downloaded books the Books tab lists while no server answers. */
@Composable
private fun OfflineNote(error: String?, onRetry: () -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 16.dp, end = 4.dp)
            .semantics(mergeDescendants = true) {},
    ) {
        Icon(
            Icons.Filled.CloudOff,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.error,
            modifier = Modifier.size(18.dp),
        )
        Text(
            "${error ?: "Couldn't reach your server"}. Showing downloaded books.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.error,
            modifier = Modifier.weight(1f).padding(horizontal = 8.dp),
        )
        TextButton(onClick = onRetry) { Text("Try again") }
    }
}

internal fun AggregatedBook.progressFrom(overlays: BookOverlays): Float? =
    copies.mapNotNull { overlays.progress["${it.serverId}::${it.bookId}"] }.maxOrNull()

private fun AggregatedBook.downloadedIn(overlays: BookOverlays): Boolean =
    copies.any { "${it.serverId}::${it.bookId}" in overlays.downloaded }

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun LibraryRow(
    book: AggregatedBook,
    paired: Boolean,
    progress: Float?,
    downloaded: Boolean,
    onClick: () -> Unit,
    actions: LibraryItemActions,
) {
    var menuOpen by remember { mutableStateOf(false) }
    val pct = progress?.let { (it * 100).toInt() }
    val libraries = book.copies.size
    val series = seriesPositionText(book.series, book.seriesIndex)
        ?.takeIf { LocalCoverBadges.current.showSeriesNumber }
    val authorLine = net.dexxicon.reader.shared.catalog.cardAuthorLine(book.authorLine, book.detailsPending)
    val subtitle = buildString {
        if (authorLine.isNotBlank()) append(authorLine)
        // issue #257 — list rows' covers are too small for the "#3" badge; say it here instead.
        if (series != null) append(if (isEmpty()) "" else " · ").append(series)
        append(if (isEmpty()) "" else " · ")
        // issue #617 — its audiobook is in Library too.
        append(if (paired) "book + audio" else book.format.name.lowercase())
        book.opensGroup?.bookCount?.let { append(" · ").append(bookCountText(it)) }
        if (libraries > 1) append(" · On $libraries libraries")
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
        LibraryMenu(menuOpen, { menuOpen = false }, actions)
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun LibraryGridCard(
    book: AggregatedBook,
    slotAspect: Float,
    paired: Boolean,
    progress: Float?,
    downloaded: Boolean,
    onClick: () -> Unit,
    actions: LibraryItemActions,
) {
    var menuOpen by remember { mutableStateOf(false) }
    val pct = progress?.let { (it * 100).toInt() }
    val authorLine = net.dexxicon.reader.shared.catalog.cardAuthorLine(book.authorLine, book.detailsPending)
    val secondary = when {
        book.copies.size > 1 -> "On ${book.copies.size} libraries"
        // issue #617 — its audiobook is in Library too.
        paired -> "Book + audio"
        // issue #328 — a series card says how many books it opens onto.
        else -> book.opensGroup?.bookCount?.let(::bookCountText) ?: authorLine
    }
    val series = seriesPositionText(book.series, book.seriesIndex)
        ?.takeIf { LocalCoverBadges.current.showSeriesNumber }
    val label = buildString {
        append(book.title)
        if (authorLine.isNotBlank()) append(", $authorLine")
        if (series != null) append(", $series")
        if (pct != null) append(", $pct% read")
        if (downloaded) append(", downloaded")
        if (paired) append(", also an audiobook")
    }
    Box {
        Column(
            Modifier
                .combinedClickable(onClick = onClick, onLongClick = { menuOpen = true })
                .semantics(mergeDescendants = true) { contentDescription = label },
        ) {
            Box {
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
                if (paired) PairedBadge(Modifier.align(Alignment.TopEnd).padding(6.dp))
            }
            Text(
                book.title,
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 6.dp),
            )
            if (secondary.isNotBlank()) {
                Text(
                    secondary,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        LibraryMenu(menuOpen, { menuOpen = false }, actions)
    }
}

@Composable
private fun LibraryMenu(expanded: Boolean, onDismiss: () -> Unit, actions: LibraryItemActions) {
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
        onRemoveFromCollection = actions.onRemoveFromCollection,
        removeFromCollectionLabel = actions.removeLabel,
    )
}

/** issue #293 — a catalog's own sort order (an OPDS sort facet group), as a menu. */
@Composable
private fun FacetSortChip(group: FacetGroup, onSelect: (Facet) -> Unit) {
    val current = group.active?.title ?: "Catalog order"
    MenuPill(current, "Sort: $current", icon = Icons.AutoMirrored.Filled.Sort) { dismiss ->
        group.facets.forEach { facet ->
            DropdownMenuItem(
                text = { Text(facet.title) },
                leadingIcon = if (facet.active) {
                    { Icon(Icons.Filled.Check, contentDescription = "Current") }
                } else {
                    null
                },
                onClick = {
                    dismiss()
                    onSelect(facet)
                },
            )
        }
    }
}

/**
 * issue #293 — a catalog's own filters (its non-sort OPDS facet groups, e.g. Open Library's
 * Availability and Language), each a full-width dropdown in a sheet. The chip counts the groups
 * narrowed from their default.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun FacetFiltersChip(groups: List<FacetGroup>, onSelect: (Facet) -> Unit) {
    var open by remember { mutableStateOf(false) }
    val narrowed = groups.count { it.isNarrowed }
    FilterChip(
        selected = narrowed > 0,
        onClick = { open = true },
        label = { Text(if (narrowed > 0) "Filters · $narrowed" else "Filters") },
        leadingIcon = { Icon(Icons.Filled.FilterList, contentDescription = null) },
    )
    if (open) {
        ModalBottomSheet(scrimColor = einkSheetScrim(), dragHandle = EinkAwareSheetHandle, onDismissRequest = { open = false }) {
            Column(
                Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text("Filters", style = MaterialTheme.typography.titleMedium)
                groups.forEach { group ->
                    FacetDropdown(group) { facet ->
                        open = false
                        onSelect(facet)
                    }
                }
                Spacer(Modifier.height(24.dp))
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun FacetDropdown(group: FacetGroup, onSelect: (Facet) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    ExposedDropdownMenuBox(expanded = expanded, onExpandedChange = { expanded = it }) {
        OutlinedTextField(
            value = group.active?.title ?: "Any",
            onValueChange = {},
            readOnly = true,
            label = { Text(group.title) },
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = expanded) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth().menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable),
        )
        ExposedDropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            group.facets.forEach { facet ->
                DropdownMenuItem(
                    text = { Text(facet.count?.let { "${facet.title}  ($it)" } ?: facet.title) },
                    onClick = {
                        expanded = false
                        onSelect(facet)
                    },
                    contentPadding = ExposedDropdownMenuDefaults.ItemContentPadding,
                )
            }
        }
    }
}

@Composable
private fun CenterBox(content: @Composable () -> Unit) {
    // Scrollable even when it fits, so pull-to-refresh still works on the empty/error states.
    Box(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
        contentAlignment = Alignment.Center,
    ) { content() }
}

/** issue #525 — "1 book", "12 books": how many books a series, collection or library card holds. */
internal fun bookCountText(count: Int): String = if (count == 1) "1 book" else "$count books"

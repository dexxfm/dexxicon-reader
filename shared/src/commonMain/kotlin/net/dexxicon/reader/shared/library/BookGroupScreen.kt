package net.dexxicon.reader.shared.library

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import net.dexxicon.reader.core.common.Outcome
import net.dexxicon.reader.core.designsystem.component.BackPill
import net.dexxicon.reader.core.designsystem.component.LocalCoverBadges
import net.dexxicon.reader.core.model.AggregatedBook
import net.dexxicon.reader.core.model.BookGroup
import net.dexxicon.reader.core.model.BookGroupKind
import net.dexxicon.reader.core.model.CollectionHolds
import net.dexxicon.reader.shared.OnOpenReader
import net.dexxicon.reader.shared.catalog.ReviewTarget
import net.dexxicon.reader.shared.collections.LocalCollections
import net.dexxicon.reader.shared.di.AppContainer
import net.dexxicon.reader.shared.home.HomeState
import net.dexxicon.reader.shared.share.ShareButton
import net.dexxicon.reader.shared.sites.MalCopyButton
import net.dexxicon.reader.shared.sites.AniListCopyButton
import net.dexxicon.reader.shared.sites.AniListCopySheet
import net.dexxicon.reader.shared.sites.MalCopySheet
import net.dexxicon.reader.core.data.sites.summaryOn
import net.dexxicon.reader.shared.share.ShareSheet
import net.dexxicon.reader.shared.share.collectionShareSubject
import net.dexxicon.reader.shared.share.seriesShareSubject

/**
 * One library, collection, smart shelf or series as its own screen (issues #253, #254, #256):
 * the Library's books pane, fixed to [scope]. Collections and smart shelves get a pin button
 * that adds them to Home as a shelf ([pinnable]).
 */
@Composable
fun BookGroupScreen(
    container: AppContainer,
    scope: LibraryScope,
    title: String,
    subtitle: String?,
    onBack: () -> Unit,
    onOpenBook: (AggregatedBook) -> Unit,
    onOpenReader: OnOpenReader,
    /** The group Home would pin, or null where pinning isn't offered (series). */
    pinnable: BookGroup? = null,
    homeState: HomeState? = null,
    /** issue #553 — your review of this series (Kavita), on its own screen or in the editor. */
    onOpenSeriesReview: (ReviewTarget.Series) -> Unit = {},
    onWriteSeriesReview: (ReviewTarget.Series) -> Unit = {},
    /** issue #573 — Copy to Hardcover's way out: allow lists, Settings › Hardcover, Not found. */
    onAllowHardcoverLists: () -> Unit = {},
    onOpenHardcoverSettings: () -> Unit = {},
    onOpenHardcoverNotFound: () -> Unit = {},
) {
    val coroutineScope = rememberCoroutineScope()
    val state = remember(scope) { LibraryState(container, coroutineScope, initialScope = scope, homeState = homeState) }
    var series by remember(scope) { mutableStateOf<SeriesHeaderState?>(null) }
    LaunchedEffect(scope) {
        series = SeriesHeaderState.reviewableSeries(container, scope)?.let { SeriesHeaderState(container, it, coroutineScope) }
    }
    val pins = remember { HomePins(container, coroutineScope) }
    val layout by pins.layout.collectAsState()
    // issue #567 — a series or a collection (or smart shelf) can be shared; a library can't.
    val collection = scope is LibraryScope.Groups && scope.groups.isNotEmpty() &&
        scope.groups.all { it.kind == BookGroupKind.COLLECTION || it.kind == BookGroupKind.SMART }
    val shareable = scope.isSeries || collection
    var sharing by remember { mutableStateOf(false) }
    // issue #585, board 9 — a collection or smart shelf can be copied to MyAnimeList as a tag.
    val malProfile by container.malAccount.profile.collectAsState()
    val copyGroup = (scope as? LibraryScope.Groups)?.groups?.singleOrNull()?.takeIf { collection && malProfile != null }
    var copying by remember { mutableStateOf(false) }
    // issue #603 — any one group (collection, smart shelf, library or series) can be copied to
    // AniList as one of your own lists.
    val aniListProfile by container.aniListAccount.profile.collectAsState()
    val aniListGroup = (scope as? LibraryScope.Groups)?.groups?.singleOrNull()?.takeIf { aniListProfile != null }
    var copyingToAniList by remember { mutableStateOf(false) }
    // issue #573 — a collection or smart shelf (not one of series) can be copied to Hardcover as a list.
    val hardcoverProfile by container.hardcoverAccount.profile.collectAsState()
    val books = state.uiState.collectAsState().value.books
    val hardcoverGroup = (scope as? LibraryScope.Groups)?.groups?.singleOrNull()?.takeIf { g ->
        hardcoverProfile != null && books.isNotEmpty() &&
            net.dexxicon.reader.core.data.hardcover.HardcoverListRules.canCopy(g.kind, books.mapNotNull { it.summaryOn(g.serverId) })
    }
    val hardcoverCopies by container.hardcoverLists.copies.collectAsState(initial = emptyMap())
    var copyingToHardcover by remember { mutableStateOf(false) }
    if (copyingToHardcover && hardcoverGroup != null) {
        net.dexxicon.reader.shared.hardcover.HardcoverCopySheet(
            container = container,
            serverId = hardcoverGroup.serverId,
            groupId = hardcoverGroup.id,
            groupName = title,
            groupKind = hardcoverGroup.kind.name,
            books = books.mapNotNull { it.summaryOn(hardcoverGroup.serverId) },
            copied = hardcoverCopies[net.dexxicon.reader.core.data.hardcover.HardcoverLists.key(hardcoverGroup.serverId, hardcoverGroup.id)],
            onAllowLists = onAllowHardcoverLists,
            onOpenSettings = onOpenHardcoverSettings,
            onOpenNotFound = onOpenHardcoverNotFound,
            onClose = { copyingToHardcover = false },
        )
    }
    if (copyingToAniList && aniListGroup != null) {
        AniListCopySheet(
            container = container,
            serverId = aniListGroup.serverId,
            groupId = aniListGroup.id,
            groupName = title,
            groupKind = aniListGroup.kind.name,
            books = state.uiState.value.books.mapNotNull { it.summaryOn(aniListGroup.serverId) },
            onClose = { copyingToAniList = false },
        )
    }
    if (copying && copyGroup != null) {
        MalCopySheet(
            container = container,
            serverId = copyGroup.serverId,
            groupId = copyGroup.id,
            groupName = title,
            groupKind = copyGroup.kind.name,
            books = state.uiState.value.books.mapNotNull { it.summaryOn(copyGroup.serverId) },
            onClose = { copying = false },
        )
    }
    if (sharing) {
        ShareSheet(
            container = container,
            load = {
                val books = state.uiState.value.books.takeIf { it.isNotEmpty() } ?: return@ShareSheet null
                val overlays = state.overlays.value
                if (scope.isSeries) {
                    seriesShareSubject(title, books) { (it.progressFrom(overlays) ?: 0f) >= FINISHED_AT }
                } else {
                    collectionShareSubject(title, books)
                }
            },
            onDismiss = { sharing = false },
        )
    }

    // issue #732 — books can be taken out of a collection this account may change.
    val collections = LocalCollections.current
    val collectionGroup = pinnable?.takeIf { it.kind == BookGroupKind.COLLECTION }
    var holds by remember(scope) { mutableStateOf<CollectionHolds?>(null) }
    LaunchedEffect(scope, collections) {
        holds = collectionGroup?.let { (collections?.repository?.changeable(it) as? Outcome.Success)?.value }
    }
    val removal = if (holds == null || collectionGroup == null || collections == null) null else {
        // A collection of series may list single books: taking one out takes the whole series.
        fun wholeSeries(book: AggregatedBook) = holds == CollectionHolds.SERIES && book.opensGroup == null
        CollectionRemoval(if (books.any(::wholeSeries)) "Remove series from this collection" else "Remove from this collection") { book ->
            val copy = book.copies.firstOrNull { it.serverId == collectionGroup.serverId } ?: return@CollectionRemoval
            var putBack: () -> Unit = state::reload
            collections.remove(
                collection = collectionGroup,
                bookId = copy.bookId,
                onTakenOut = { if (!wholeSeries(book)) putBack = state.takeOut(book) },
                onPutBack = { putBack() },
                onRemoved = { if (wholeSeries(book)) state.reload() },
            )
        }
    }

    Scaffold { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            Row(
                Modifier.padding(start = 20.dp, end = 8.dp, top = 16.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                BackPill(onBack)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(title, style = MaterialTheme.typography.headlineSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    subtitle?.let {
                        Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                if (hardcoverGroup != null) {
                    net.dexxicon.reader.shared.hardcover.HardcoverCopyButton(onClick = { copyingToHardcover = true }, modifier = Modifier.padding(end = 4.dp))
                }
                if (copyGroup != null) MalCopyButton(onClick = { copying = true }, modifier = Modifier.padding(end = 4.dp))
                if (aniListGroup != null) AniListCopyButton(onClick = { copyingToAniList = true }, modifier = Modifier.padding(end = 4.dp))
                if (shareable) ShareButton(onClick = { sharing = true }, modifier = Modifier.padding(end = 4.dp))
                pinnable?.let { group -> PinButton(layout.isPinned(group)) { pins.toggle(group) } }
            }
            // A series screen always numbers its covers, whatever the cover-badge setting — the
            // order is the whole point of it (same as Book Detail's series shelf).
            val badges = LocalCoverBadges.current
            CompositionLocalProvider(
                LocalCoverBadges provides if (scope.isSeries) badges.copy(showSeriesNumber = true) else badges,
            ) {
                LibraryBooksPane(
                    state = state,
                    onOpenBook = onOpenBook,
                    onOpenReader = onOpenReader,
                    removal = removal,
                    header = series?.let { s ->
                        {
                            SeriesHeader(
                                s,
                                onShowReview = { onOpenSeriesReview(s.target) },
                                onWriteReview = { onWriteSeriesReview(s.target) },
                            )
                        }
                    },
                )
            }
        }
    }
}

/** issue #567 — a book counts as read in a series share from here (as the reader's own "finished"). */
private const val FINISHED_AT = 0.99f

/** "Collection · My Server" and so on — the line under a group screen's title. */
fun BookGroupKind.label(): String = when (this) {
    BookGroupKind.LIBRARY -> "Library"
    BookGroupKind.COLLECTION -> "Collection"
    BookGroupKind.SMART -> "Smart shelf"
    BookGroupKind.SERIES -> "Series"
}

package net.dexxicon.reader.shared.library

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.ui.Alignment
import net.dexxicon.reader.shared.sites.siteSections

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.CollectionsBookmark
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import net.dexxicon.reader.core.common.Outcome
import net.dexxicon.reader.core.designsystem.nav.FloatingNavClearance
import net.dexxicon.reader.core.model.BookGroup
import net.dexxicon.reader.core.model.BookGroupKind
import net.dexxicon.reader.core.model.CollectionRights
import net.dexxicon.reader.core.data.CollectionEdit
import net.dexxicon.reader.shared.collections.CollectionMenu
import net.dexxicon.reader.shared.collections.CollectionsHost
import net.dexxicon.reader.core.model.HomeLayout
import net.dexxicon.reader.shared.collections.LocalCollections
import net.dexxicon.reader.shared.collections.SheetMessage
import net.dexxicon.reader.shared.di.AppContainer
import net.dexxicon.reader.shared.home.liveHomeLayout

/**
 * issue #254 — pinning a library, collection or smart shelf to Home as its own shelf. Pins live
 * in the same [HomeLayout] preference as the built-in shelves, so they reorder and hide from
 * Settings › Arrange Home like any other.
 */
class HomePins(
    private val container: AppContainer,
    private val scope: CoroutineScope,
) {
    val layout: StateFlow<HomeLayout> = container.liveHomeLayout()
        .stateIn(scope, SharingStarted.WhileSubscribed(5_000), HomeLayout())

    fun toggle(group: BookGroup) {
        scope.launch {
            val current = container.liveHomeLayout().first()
            container.appPreferences.setHomeLayout(
                if (current.isPinned(group)) current.unpinned(group) else current.pinned(group),
            )
        }
    }
}

data class CollectionsUiState(
    val collections: List<BookGroup> = emptyList(),
    val smart: List<BookGroup> = emptyList(),
    val loading: Boolean = true,
    val refreshing: Boolean = false,
    val error: String? = null,
)

/** issue #743 — the list after a collection was renamed or deleted from the app, before it's loaded again. */
internal fun CollectionsUiState.after(edit: CollectionEdit): CollectionsUiState = when (edit) {
    is CollectionEdit.Renamed -> copy(collections = collections.map { if (it.key == edit.group.key) it.copy(name = edit.name) else it })
    is CollectionEdit.Deleted -> copy(collections = collections.filterNot { it.key == edit.group.key })
}

/** issue #254 — the Library's Collections tab: every server's collections and smart shelves. */
class CollectionsState(
    private val container: AppContainer,
    private val scope: CoroutineScope,
) {
    private val _uiState = MutableStateFlow(CollectionsUiState())
    val uiState: StateFlow<CollectionsUiState> = _uiState.asStateFlow()

    private val _rights = MutableStateFlow<Map<String, CollectionRights>>(emptyMap())

    /** issue #743 — what this account may do to each collection, by [BookGroup.key]; asked after each load. */
    val rights: StateFlow<Map<String, CollectionRights>> = _rights.asStateFlow()
    val pins = HomePins(container, scope)
    /** issues #585–#587 — the reading sites' lists, after the servers' own. */
    val sites = net.dexxicon.reader.shared.sites.SiteCollectionsState(container, scope)

    init {
        load()
        scope.launch { container.catalogRepository.serverIds.distinctUntilChanged().drop(1).collect { load() } }
        // issue #732 — a collection made, or a book put in or taken out, from the app.
        scope.launch { container.collections.changed.collect { load() } }
        // issue #743 — a rename or a delete shows at once; the load that follows confirms it.
        scope.launch { container.collections.edits.collect { edit -> _uiState.update { it.after(edit) } } }
    }

    fun refresh() {
        if (_uiState.value.refreshing) return
        _uiState.update { it.copy(refreshing = true) }
        load()
        sites.load()
    }

    /** issue #341 — after a failure, load again from scratch. */
    fun retry() {
        _uiState.update { it.copy(loading = true, error = null) }
        load()
    }

    private fun load() {
        scope.launch {
            val collections = async { container.catalogRepository.groups(BookGroupKind.COLLECTION) }
            val smart = async { container.catalogRepository.groups(BookGroupKind.SMART) }
            val c = collections.await()
            val s = smart.await()
            (c as? Outcome.Success)?.value?.let { found ->
                launch { _rights.value = container.collections.rights(found.filter { it.kind == BookGroupKind.COLLECTION }) }
            }
            _uiState.update {
                it.copy(
                    collections = (c as? Outcome.Success)?.value ?: it.collections,
                    smart = (s as? Outcome.Success)?.value ?: it.smart,
                    loading = false,
                    refreshing = false,
                    error = if (c is Outcome.Failure && s is Outcome.Failure) {
                        c.error.message ?: "Couldn't load collections"
                    } else {
                        null
                    },
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun CollectionsPane(
    state: CollectionsState,
    onOpenGroup: (BookGroup) -> Unit,
    /** The controls row at the top (issue #405); there is nothing to search here. */
    lead: @Composable () -> Unit = {},
    /** issues #585–#587 — a reading site's list. */
    onOpenSiteList: (net.dexxicon.reader.shared.sites.SiteListRef) -> Unit = {},
    /** issue #573 — "Allow lists": Hardcover's page, then back here. */
    onAllowHardcoverLists: () -> Unit = {
        onOpenSiteList(net.dexxicon.reader.shared.sites.SiteListRef(net.dexxicon.reader.shared.sites.SiteListRef.HC_ALLOW, "Allow lists"))
    },
) {
    val uiState by state.uiState.collectAsState()
    val siteSections by state.sites.sections.collectAsState()
    val copied by state.sites.copiedToAniList.collectAsState()
    val onHardcover by state.sites.copiedToHardcover.collectAsState()
    val askHardcover by state.sites.askToAllowHardcoverLists.collectAsState()
    val uriHandler = androidx.compose.ui.platform.LocalUriHandler.current
    val layout by state.pins.layout.collectAsState()
    val rights by state.rights.collectAsState()
    // issue #731 — offered while any server lets the app make one.
    val collections = LocalCollections.current
    val canCreate = collections?.serverIds?.collectAsState()?.value.orEmpty().isNotEmpty()
    val multiServer = (uiState.collections + uiState.smart).map { it.serverId }.distinct().size > 1

    Column(Modifier.fillMaxSize().padding(top = 8.dp)) {
        LibraryControlRow {
            lead()
            if (canCreate) {
                Spacer(Modifier.weight(1f))
                NewCollectionButton { collections?.create() }
            }
        }
        PullToRefreshBox(
            isRefreshing = uiState.refreshing,
            onRefresh = state::refresh,
            modifier = Modifier.fillMaxSize(),
        ) {
            when {
                uiState.loading -> PaneMessage { CircularProgressIndicator() }
                uiState.error != null -> PaneMessage {
                    LoadFailed(uiState.error ?: "", onRetry = state::retry)
                }
                uiState.collections.isEmpty() && uiState.smart.isEmpty() && siteSections.isEmpty() -> PaneMessage {
                    if (canCreate) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            SheetMessage(
                                Icons.Filled.CollectionsBookmark,
                                "No collections yet",
                                "A collection is a list of books you put together yourself. It is kept on your server.",
                            )
                            NewCollectionButton { collections?.create() }
                        }
                    } else {
                        Text(
                            "No collections or smart shelves on your servers yet. Create them in your " +
                                "server's web app and they'll show up here.",
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center,
                        )
                    }
                }
                else -> LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(top = 4.dp, bottom = FloatingNavClearance),
                ) {
                    groupSection("Collections", uiState.collections, multiServer, layout, state.pins, copied, onHardcover, rights, collections, onOpenGroup)
                    groupSection("Smart shelves", uiState.smart, multiServer, layout, state.pins, copied, onHardcover, rights, collections, onOpenGroup)
                    if (askHardcover) {
                        item(key = "hardcover-allow") {
                            AllowHardcoverListsCard(onAllow = onAllowHardcoverLists, onNotNow = state.sites::hardcoverNotNow)
                        }
                    }
                    siteSections(siteSections, onOpenSiteList) { url -> runCatching { uriHandler.openUri(url) } }
                }
            }
        }
    }
}

/** issue #731 */
@Composable
private fun NewCollectionButton(onClick: () -> Unit) {
    Button(onClick = onClick, contentPadding = ButtonDefaults.ButtonWithIconContentPadding) {
        Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(ButtonDefaults.IconSize))
        Spacer(Modifier.width(ButtonDefaults.IconSpacing))
        Text("New collection")
    }
}

private fun androidx.compose.foundation.lazy.LazyListScope.groupSection(
    title: String,
    groups: List<BookGroup>,
    multiServer: Boolean,
    layout: HomeLayout,
    pins: HomePins,
    copied: Set<String>,
    onHardcover: Set<String>,
    rights: Map<String, CollectionRights>,
    collections: CollectionsHost?,
    onOpenGroup: (BookGroup) -> Unit,
) {
    if (groups.isEmpty()) return
    item(key = "header:$title") {
        Text(
            title,
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.padding(start = 16.dp, top = 12.dp, bottom = 4.dp),
        )
    }
    items(groups, key = { it.key }) { group ->
        GroupRow(
            group = group,
            showServer = multiServer,
            pinned = layout.isPinned(group),
            tags = listOfNotNull(
                // issue #573 — copied to Hardcover as one of your lists.
                "On Hardcover".takeIf { "${group.serverId}::${group.id}" in onHardcover },
                // issue #603 — copied to AniList as one of your own lists.
                "AniList list".takeIf { "${group.serverId}::${group.id}" in copied },
            ),
            onClick = { onOpenGroup(group) },
            onTogglePin = { pins.toggle(group) },
            // issue #743 — long-press: Rename, Pin to Home, Delete collection.
            menu = CollectionMenu.of(group, rights[group.key].takeIf { collections != null }),
            onRename = { collections?.rename(group) },
            onDelete = { rights[group.key]?.let { collections?.delete(group, it) } },
        )
        HorizontalDivider()
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun GroupRow(
    group: BookGroup,
    showServer: Boolean,
    pinned: Boolean,
    tags: List<String>,
    onClick: () -> Unit,
    onTogglePin: () -> Unit,
    menu: CollectionMenu,
    onRename: () -> Unit,
    onDelete: () -> Unit,
) {
    var menuOpen by remember { mutableStateOf(false) }
    val subtitle = listOfNotNull(
        group.bookCount?.let(::bookCountText),
        group.serverName?.takeIf { showServer },
    ).joinToString(" · ")
    Box {
        ListItem(
            headlineContent = { Text(group.name, maxLines = 2, overflow = TextOverflow.Ellipsis) },
            supportingContent = if (subtitle.isEmpty() && tags.isEmpty()) null else {
                {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (subtitle.isNotEmpty()) Text(subtitle)
                        tags.forEachIndexed { i, tag ->
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = MaterialTheme.colorScheme.secondaryContainer,
                                modifier = Modifier.padding(start = if (subtitle.isEmpty() && i == 0) 0.dp else 8.dp),
                            ) {
                                Text(
                                    tag,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                                    modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
                                )
                            }
                        }
                    }
                }
            },
            leadingContent = {
                Icon(
                    if (group.kind == BookGroupKind.SMART) Icons.Filled.AutoAwesome else Icons.Filled.CollectionsBookmark,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            },
            trailingContent = { PinButton(pinned, onTogglePin) },
            // The row a menu is open for stays marked, as in a list's selection.
            colors = if (menuOpen) ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.secondaryContainer) else ListItemDefaults.colors(),
            modifier = Modifier.fillMaxWidth().combinedClickable(onClick = onClick, onLongClick = { menuOpen = true }),
        )
        GroupMenu(
            expanded = menuOpen,
            onDismiss = { menuOpen = false },
            menu = menu,
            pinned = pinned,
            onRename = onRename,
            onTogglePin = onTogglePin,
            onDelete = onDelete,
        )
    }
}

/** issue #743 — a row's long-press menu, as the Library's book rows have. */
@Composable
private fun GroupMenu(
    expanded: Boolean,
    onDismiss: () -> Unit,
    menu: CollectionMenu,
    pinned: Boolean,
    onRename: () -> Unit,
    onTogglePin: () -> Unit,
    onDelete: () -> Unit,
) {
    DropdownMenu(expanded = expanded, onDismissRequest = onDismiss) {
        menu.note?.let {
            Text(
                it,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.widthIn(max = 260.dp).padding(horizontal = 16.dp, vertical = 8.dp),
            )
        }
        if (menu.rename) {
            DropdownMenuItem(
                text = { Text("Rename") },
                leadingIcon = { Icon(Icons.Filled.Edit, contentDescription = null) },
                onClick = { onDismiss(); onRename() },
            )
        }
        DropdownMenuItem(
            text = { Text(if (pinned) "Unpin from Home" else "Pin to Home") },
            leadingIcon = { Icon(if (pinned) Icons.Filled.PushPin else Icons.Outlined.PushPin, contentDescription = null) },
            onClick = { onDismiss(); onTogglePin() },
        )
        if (menu.delete) DeleteCollectionItem { onDismiss(); onDelete() }
    }
}

/** issue #743 — the last item of a collection's menus, in the error colour. */
@Composable
internal fun DeleteCollectionItem(onClick: () -> Unit) {
    DropdownMenuItem(
        text = { Text("Delete collection", color = MaterialTheme.colorScheme.error) },
        leadingIcon = { Icon(Icons.Filled.DeleteOutline, contentDescription = null, tint = MaterialTheme.colorScheme.error) },
        onClick = onClick,
    )
}

/**
 * issue #573, board "allow" — Hardcover sign-ins from 2.0.0 didn't ask for lists, so the
 * section asks once. Not now hides it; Settings › Hardcover › Lists still offers it.
 */
@Composable
private fun AllowHardcoverListsCard(onAllow: () -> Unit, onNotNow: () -> Unit) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
    ) {
        Column(Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                net.dexxicon.reader.shared.sites.SiteBadge(net.dexxicon.reader.shared.sites.SiteBrand.HARDCOVER, 26)
                Text(
                    "Show your Hardcover lists here",
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.padding(start = 10.dp),
                )
            }
            Text(
                "Hardcover asks once before an app can read or make lists. Its page opens, you tap Allow, " +
                    "and you come back here. Nothing else changes.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 8.dp),
            )
            Row(Modifier.fillMaxWidth().padding(top = 12.dp), horizontalArrangement = androidx.compose.foundation.layout.Arrangement.End) {
                androidx.compose.material3.TextButton(onClick = onNotNow) { Text("Not now") }
                Button(onClick = onAllow, modifier = Modifier.padding(start = 8.dp)) { Text("Allow lists") }
            }
        }
    }
}

/** Pin/unpin a group as a Home shelf (issue #254). */
@Composable
internal fun PinButton(pinned: Boolean, onToggle: () -> Unit) {
    IconButton(onClick = onToggle) {
        Icon(
            if (pinned) Icons.Filled.PushPin else Icons.Outlined.PushPin,
            contentDescription = if (pinned) "Unpin from Home" else "Pin to Home",
            tint = if (pinned) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

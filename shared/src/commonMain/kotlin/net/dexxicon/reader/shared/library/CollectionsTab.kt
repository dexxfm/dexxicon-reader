package net.dexxicon.reader.shared.library

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.ui.Alignment
import net.dexxicon.reader.shared.sites.siteSections

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.clickable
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
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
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

/** issue #254 — the Library's Collections tab: every server's collections and smart shelves. */
class CollectionsState(
    private val container: AppContainer,
    private val scope: CoroutineScope,
) {
    private val _uiState = MutableStateFlow(CollectionsUiState())
    val uiState: StateFlow<CollectionsUiState> = _uiState.asStateFlow()
    val pins = HomePins(container, scope)
    /** issues #585–#587 — the reading sites' lists, after the servers' own. */
    val sites = net.dexxicon.reader.shared.sites.SiteCollectionsState(container, scope)

    init {
        load()
        scope.launch { container.catalogRepository.serverIds.distinctUntilChanged().drop(1).collect { load() } }
        // issue #732 — a collection made, or a book put in or taken out, from the app.
        scope.launch { container.collections.changed.collect { load() } }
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
                    groupSection("Collections", uiState.collections, multiServer, layout, state.pins, copied, onHardcover, onOpenGroup)
                    groupSection("Smart shelves", uiState.smart, multiServer, layout, state.pins, copied, onHardcover, onOpenGroup)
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
        )
        HorizontalDivider()
    }
}

@Composable
private fun GroupRow(
    group: BookGroup,
    showServer: Boolean,
    pinned: Boolean,
    tags: List<String>,
    onClick: () -> Unit,
    onTogglePin: () -> Unit,
) {
    val subtitle = listOfNotNull(
        group.bookCount?.let(::bookCountText),
        group.serverName?.takeIf { showServer },
    ).joinToString(" · ")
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
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick),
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

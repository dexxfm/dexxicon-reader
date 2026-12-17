package net.dexxicon.reader.shared.library

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import net.dexxicon.reader.core.designsystem.component.CoverImage
import net.dexxicon.reader.core.designsystem.nav.FloatingNavClearance
import net.dexxicon.reader.core.model.IssueText
import net.dexxicon.reader.core.model.Magazine
import net.dexxicon.reader.shared.di.AppContainer

data class MagazinesUiState(
    val query: String = "",
    val magazines: List<Magazine> = emptyList(),
    val loading: Boolean = true,
    val refreshing: Boolean = false,
    val error: String? = null,
)

/**
 * issue #784 — Library › Magazines: every magazine on the BookOrbit servers that have them, the
 * one with the newest issue first, searchable like Series.
 */
@OptIn(FlowPreview::class)
class MagazinesListState(
    private val container: AppContainer,
    private val scope: CoroutineScope,
) {
    private val _uiState = MutableStateFlow(MagazinesUiState())
    val uiState: StateFlow<MagazinesUiState> = _uiState.asStateFlow()
    private var job: Job? = null

    init {
        reload()
        scope.launch {
            _uiState.map { it.query }.distinctUntilChanged().drop(1).debounce(350).collect { reload() }
        }
        scope.launch {
            container.magazines.withMagazines.drop(1).collect { reload() }
        }
    }

    fun onQueryChange(value: String) = _uiState.update { it.copy(query = value) }

    fun reload() {
        _uiState.update { it.copy(loading = true, error = null) }
        fetch()
    }

    fun refresh() {
        if (_uiState.value.refreshing) return
        _uiState.update { it.copy(refreshing = true, error = null) }
        fetch()
    }

    private fun fetch() {
        job?.cancel()
        job = scope.launch {
            val servers = container.serverRepository.servers.first()
            val query = _uiState.value.query.takeIf { it.isNotBlank() }
            container.magazines.list(servers, query).fold(
                onSuccess = { list ->
                    _uiState.update { it.copy(magazines = list, loading = false, refreshing = false, error = null) }
                },
                onFailure = {
                    _uiState.update { it.copy(loading = false, refreshing = false, error = "Couldn't load magazines") }
                },
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun MagazinesPane(
    state: MagazinesListState,
    onOpenMagazine: (Magazine) -> Unit,
    /** Opens the controls row under the search field (issue #405). */
    lead: @Composable () -> Unit = {},
) {
    val uiState by state.uiState.collectAsState()
    // Several servers with magazines: each row says which one it's on.
    val servers = uiState.magazines.map { it.serverId }.distinct().size
    Column(Modifier.fillMaxSize()) {
        LibrarySearchField(uiState.query, "Search magazines…", state::onQueryChange)
        LibraryControlRow { lead() }
        PullToRefreshBox(
            isRefreshing = uiState.refreshing,
            onRefresh = state::refresh,
            modifier = Modifier.fillMaxSize(),
        ) {
            when {
                uiState.loading -> PaneMessage { CircularProgressIndicator() }
                uiState.error != null && uiState.magazines.isEmpty() -> PaneMessage {
                    LoadFailed(uiState.error ?: "", onRetry = state::reload)
                }
                uiState.magazines.isEmpty() -> PaneMessage {
                    Text(
                        if (uiState.query.isNotBlank()) "No magazines match “${uiState.query}”." else "No magazines on your servers yet.",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                    )
                }
                else -> LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(top = 4.dp, bottom = FloatingNavClearance),
                ) {
                    item(key = "count") {
                        Text(
                            "Newest issue first · ${magazineCountText(uiState.magazines.size)}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                        )
                    }
                    items(uiState.magazines, key = { it.key }) { magazine ->
                        MagazineRow(magazine, showServer = servers > 1, onClick = { onOpenMagazine(magazine) })
                        HorizontalDivider()
                    }
                }
            }
        }
    }
}

@Composable
private fun MagazineRow(magazine: Magazine, showServer: Boolean, onClick: () -> Unit) {
    val line = magazineLine(magazine) + if (showServer) " · ${magazine.serverName}" else ""
    ListItem(
        headlineContent = {
            Text(magazine.name, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
        },
        supportingContent = { Text(line, maxLines = 2, overflow = TextOverflow.Ellipsis) },
        leadingContent = {
            Box(Modifier.width(48.dp)) { CoverImage(magazine.coverUrl, contentDescription = null, aspectRatio = 3f / 4f) }
        },
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .semantics(mergeDescendants = true) { contentDescription = "${magazine.name}, $line" },
    )
}

/** issue #784 — a magazine's row: "Latest: March 2025 · 34 issues". */
internal fun magazineLine(magazine: Magazine): String {
    val latest = magazine.latest?.let { IssueText.name(it) }
    val count = IssueText.count(magazine.issueCount)
    return if (latest != null) "Latest: $latest · $count" else count
}

/** "1 magazine", "4 magazines". */
internal fun magazineCountText(n: Int): String = if (n == 1) "1 magazine" else "$n magazines"

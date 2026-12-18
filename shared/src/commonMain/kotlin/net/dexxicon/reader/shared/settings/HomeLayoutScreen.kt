package net.dexxicon.reader.shared.settings

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import net.dexxicon.reader.core.model.HomeLayout
import net.dexxicon.reader.core.model.HomeShelf
import net.dexxicon.reader.shared.di.AppContainer
import net.dexxicon.reader.shared.home.liveHomeLayout
import net.dexxicon.reader.shared.home.title
import net.dexxicon.reader.shared.library.label

/**
 * Settings › Arrange Home (issue #255): drag Home's shelves into any order and switch any of
 * them off. Same long-press drag handle as the Servers list (`App.kt`'s `ReorderableServers`),
 * plus "Move up"/"Move down" accessibility actions on each row, since a drag gesture alone
 * isn't reachable from a screen reader ([ReorderableRows], shared with Arrange Stats, #800).
 */
@Composable
fun HomeLayoutScreen(container: AppContainer, onBack: () -> Unit) {
    val scope = rememberCoroutineScope()
    val state = remember { SettingsState(container, scope) }
    val layout by remember { container.liveHomeLayout() }.collectAsState(initial = null)
    DefaultsScaffold("Arrange Home", onBack) {
        Text(
            "Press and hold a handle to drag a shelf. A shelf that's switched off stays off " +
                "Home until you switch it back on; an empty one never shows either way. Pin " +
                "collections and smart shelves from Library › Collections to add them here.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(bottom = 8.dp),
        )
        layout?.let { ReorderableSections(layout = it, onChange = state::setHomeLayout) }
    }
}

@Composable
private fun ReorderableSections(layout: HomeLayout, onChange: (HomeLayout) -> Unit) {
    ReorderableRows(
        items = layout.order,
        key = { it.key },
        onMoved = { from, to -> onChange(layout.moved(from, to)) },
        onDropped = { order -> onChange(layout.copy(order = order)) },
    ) { shelf, handle ->
        val shown = shelf.key !in layout.hidden
        ListItem(
            headlineContent = { Text(shelf.title) },
            supportingContent = shelf.caption(shown)?.let { caption -> { Text(caption) } },
            leadingContent = handle,
            trailingContent = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    // issue #254 — a pin can be removed from here as well as from
                    // the Library, without hunting for it there.
                    if (shelf is HomeShelf.Pinned) {
                        IconButton(onClick = { onChange(layout.unpinned(shelf.group)) }) {
                            Icon(Icons.Filled.Close, contentDescription = "Unpin ${shelf.group.name}")
                        }
                    }
                    Switch(
                        checked = shown,
                        onCheckedChange = { onChange(layout.withVisibility(shelf.key, it)) },
                    )
                }
            },
        )
    }
}

/** What a shelf's row says under its name: a pinned shelf's kind and server, and whether
 *  it's switched off. */
private fun HomeShelf.caption(shown: Boolean): String? {
    val parts = buildList {
        if (this@caption is HomeShelf.Pinned) add("Pinned ${group.kind.label().lowercase()}")
        if (!shown) add("hidden from Home")
    }
    return parts.joinToString(" · ").replaceFirstChar { it.uppercase() }.takeIf { it.isNotEmpty() }
}

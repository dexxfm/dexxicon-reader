package net.dexxicon.reader.shared.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import net.dexxicon.reader.core.designsystem.component.ChoiceRow
import net.dexxicon.reader.core.model.stats.StatsCard
import net.dexxicon.reader.core.model.stats.StatsCardOrder
import net.dexxicon.reader.core.model.stats.StatsCardTab
import net.dexxicon.reader.shared.di.AppContainer

/**
 * issue #800 — Arrange Stats: Me's and My Server's cards in any order, any of them switched off.
 * The same rows as Arrange Home ([ReorderableRows]); opened from the bottom of either Stats tab
 * and from Settings › Arrange Stats. My Server's arrangement applies to every server.
 */
@Composable
fun StatsLayoutScreen(container: AppContainer, initialTab: StatsCardTab, onBack: () -> Unit) {
    val scope = rememberCoroutineScope()
    val prefs = container.appPreferences
    var tab by rememberSaveable { mutableStateOf(initialTab) }
    val layout by remember(tab) { prefs.statsLayout(tab) }.collectAsState(initial = null)
    // Cards new since the reader last came here are marked NEW until they leave.
    val seen by remember { prefs.statsCardsSeen }.collectAsState(initial = null)
    val fresh = remember(seen) { seen?.let { s -> StatsCard.entries.filter { it !in s }.toSet() } }
    DisposableEffect(Unit) {
        onDispose { markSeen(scope, container) }
    }
    DefaultsScaffold("Arrange Stats", onBack) {
        ChoiceRow(
            options = StatsCardTab.entries,
            selected = tab,
            label = { if (it == StatsCardTab.ME) "Me" else "My Server" },
            onSelect = { tab = it },
            modifier = Modifier.fillMaxWidth().padding(bottom = 10.dp),
        )
        Text(
            "Press and hold a handle to drag a card. A card that's switched off stays off Stats " +
                "until you switch it back on; a card with nothing to show never appears either way." +
                if (tab == StatsCardTab.SERVER) " This order is used for every server." else "",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(bottom = 8.dp),
        )
        layout?.let { current ->
            ArrangedCardRows(current, fresh.orEmpty()) { changed -> scope.launch { prefs.setStatsLayout(changed) } }
        }
    }
}

/** Every card counts as seen once Arrange Stats closes, so NEW shows on one visit only. */
private fun markSeen(scope: CoroutineScope, container: AppContainer) {
    scope.launch {
        withContext(NonCancellable) { container.appPreferences.markStatsCardsSeen(StatsCard.entries.toSet()) }
    }
}

@Composable
private fun ArrangedCardRows(layout: StatsCardOrder, fresh: Set<StatsCard>, onChange: (StatsCardOrder) -> Unit) {
    ReorderableRows(
        items = layout.order,
        key = { it.name },
        onMoved = { from, to -> onChange(layout.moved(from, to)) },
        onDropped = { order -> onChange(layout.withOrder(order)) },
    ) { card, handle ->
        val shown = card !in layout.hidden
        ListItem(
            headlineContent = {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(card.title)
                    if (card in fresh) NewBadge()
                }
            },
            supportingContent = card.caption(shown)?.let { caption -> { Text(caption) } },
            leadingContent = handle,
            trailingContent = {
                Switch(checked = shown, onCheckedChange = { onChange(layout.withVisibility(card, it)) })
            },
        )
    }
}

@Composable
private fun NewBadge() {
    Surface(color = MaterialTheme.colorScheme.primaryContainer, shape = MaterialTheme.shapes.small) {
        Text(
            "NEW",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onPrimaryContainer,
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
        )
    }
}

/** What a card's row says under its name: where it comes from, and whether it's switched off. */
private fun StatsCard.caption(shown: Boolean): String? {
    val parts = buildList {
        when (this@caption) {
            StatsCard.READING_HISTORY -> add("BookOrbit")
            StatsCard.CAWPILE -> add("BookOrbit, when CAWPILE is on")
            StatsCard.LIBRARY_TOTALS -> add("Books, authors and series")
            else -> Unit
        }
        if (!shown) add("hidden from Stats")
    }
    return parts.joinToString(" · ").replaceFirstChar { it.uppercase() }.takeIf { it.isNotEmpty() }
}

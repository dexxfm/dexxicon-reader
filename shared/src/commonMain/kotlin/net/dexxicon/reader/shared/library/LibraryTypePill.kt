package net.dexxicon.reader.shared.library

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import net.dexxicon.reader.core.designsystem.component.MenuPill
import net.dexxicon.reader.core.model.ContentFilter

/**
 * The Library's Type pill (issue #405): the six types, then (issue #832) an "Unread only" switch
 * under a divider. Both narrow the list together; the pill says so ("Books · Unread").
 */
@Composable
internal fun LibraryTypePill(
    filter: ContentFilter,
    unreadOnly: Boolean,
    onFilterSelected: (ContentFilter) -> Unit,
    onUnreadOnlyChanged: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val label = typePillLabel(filter, unreadOnly)
    MenuPill(
        label = label,
        description = "Type: $label",
        modifier = modifier,
        highlighted = filter != ContentFilter.ALL || unreadOnly,
    ) { dismiss ->
        ContentFilter.entries.forEach { option ->
            DropdownMenuItem(
                text = { Text(option.label) },
                trailingIcon = if (option == filter) {
                    { Icon(Icons.Filled.Check, contentDescription = "Current") }
                } else {
                    null
                },
                onClick = {
                    dismiss()
                    onFilterSelected(option)
                },
            )
        }
        HorizontalDivider(Modifier.padding(vertical = 4.dp))
        // The menu stays open: the switch shows what it now is, and the list narrows behind it.
        DropdownMenuItem(
            text = {
                Column(Modifier.padding(vertical = 6.dp)) {
                    Text("Unread only")
                    Text(
                        "Hides finished and did-not-finish books",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            },
            trailingIcon = { Switch(checked = unreadOnly, onCheckedChange = null) },
            onClick = { onUnreadOnlyChanged(!unreadOnly) },
            modifier = Modifier.semantics {
                role = Role.Switch
                stateDescription = if (unreadOnly) "On" else "Off"
            },
        )
    }
}

/** issue #832 — what the Type pill reads: the type, "· Unread" with it, or just "Unread" for All. */
internal fun typePillLabel(filter: ContentFilter, unreadOnly: Boolean): String = when {
    !unreadOnly -> filter.label
    filter == ContentFilter.ALL -> "Unread"
    else -> "${filter.label} · Unread"
}

/** issue #832 — the type as the words of a sentence: "books", "comics", "PDFs". */
internal fun typeNoun(filter: ContentFilter): String = when (filter) {
    ContentFilter.ALL -> "books"
    ContentFilter.PDFS -> "PDFs"
    ContentFilter.OTHER -> "other books"
    else -> filter.label.lowercase()
}

/** What an empty Books list says, from what is narrowing it. */
internal fun emptyLibraryText(state: LibraryUiState): String = when {
    state.offline && state.query.isNotBlank() -> "No downloaded books match “${state.query}”."
    state.offline && state.unreadOnly -> "No unread ${typeNoun(state.filter)} downloaded."
    state.offline && state.filter != ContentFilter.ALL -> "No ${state.filter.label.lowercase()} downloaded."
    state.offline -> "No downloaded books."
    state.query.isNotBlank() -> "No books match “${state.query}”."
    state.unreadOnly -> "No unread ${typeNoun(state.filter)} here."
    state.filter != ContentFilter.ALL -> "No ${state.filter.label.lowercase()} here."
    state.scope != LibraryScope.All -> "Nothing here yet."
    else -> "Add a server in Settings to start browsing."
}

/** issue #832 — the empty list's way back: "Show all comics" turns "Unread only" off. */
internal fun showAllText(state: LibraryUiState): String? =
    if (state.unreadOnly && state.query.isBlank()) "Show all ${typeNoun(state.filter)}" else null

package net.dexxicon.reader.core.designsystem.component

import net.dexxicon.reader.core.designsystem.theme.LocalEink
import net.dexxicon.reader.core.designsystem.theme.Pill
import net.dexxicon.reader.core.designsystem.theme.einkControlBorder
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ViewList
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconToggleButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import net.dexxicon.reader.core.model.BookViewMode
import net.dexxicon.reader.core.model.ContentFilter

/** The scrollable row of format-filter chips used above Browse / Catalog lists. */
@Composable
fun ContentFilterChips(
    selected: ContentFilter,
    onSelect: (ContentFilter) -> Unit,
    modifier: Modifier = Modifier,
) {
    LazyRow(
        modifier = modifier,
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        items(ContentFilter.entries) { filter ->
            FilterChip(
                selected = selected == filter,
                onClick = { onSelect(filter) },
                label = { Text(filter.label) },
                shape = Pill,
                // issue #638 — outlined in black under E-ink, the chosen one filled black.
                border = einkControlBorder(LocalEink.current, filled = selected == filter),
                colors = pillChipColors(),
            )
        }
    }
}

/** Grid/list toggle. Shows the icon for the mode you'd switch *to*. */
@Composable
fun ViewModeToggle(
    mode: BookViewMode,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier,
) {
    IconButton(onClick = onToggle, modifier = modifier) {
        if (mode == BookViewMode.LIST) {
            Icon(Icons.Filled.GridView, contentDescription = "Grid view")
        } else {
            Icon(Icons.AutoMirrored.Filled.ViewList, contentDescription = "List view")
        }
    }
}

/**
 * issue #543 — browse an OPDS catalog by its own folders. Sits beside [ViewModeToggle]; filled
 * and tinted while on, so it reads as a pressed toggle rather than a one-off action.
 */
@Composable
fun FolderViewToggle(
    on: Boolean,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier,
) {
    IconToggleButton(
        checked = on,
        onCheckedChange = { onToggle() },
        colors = IconButtonDefaults.iconToggleButtonColors(
            checkedContainerColor = MaterialTheme.colorScheme.secondaryContainer,
            checkedContentColor = MaterialTheme.colorScheme.onSecondaryContainer,
        ),
        modifier = modifier.semantics {
            contentDescription = "Browse folders"
            stateDescription = if (on) "On" else "Off"
        },
    ) {
        Icon(if (on) Icons.Filled.Folder else Icons.Outlined.Folder, contentDescription = null)
    }
}

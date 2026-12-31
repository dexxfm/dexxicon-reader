package net.dexxicon.reader.core.designsystem.component

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.runtime.Composable

/**
 * issue #933 — a search field's trailing icon: an X that empties it. Null while [query] is empty,
 * so there's nothing to tap when there's nothing to clear.
 */
fun clearSearchIcon(query: String, onClear: () -> Unit): (@Composable () -> Unit)? {
    if (query.isEmpty()) return null
    return {
        IconButton(onClick = onClear) { Icon(Icons.Filled.Close, contentDescription = "Clear search") }
    }
}

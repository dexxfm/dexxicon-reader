package net.dexxicon.reader.shared.library

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.FlowRowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.border
import net.dexxicon.reader.core.designsystem.component.clearSearchIcon
import net.dexxicon.reader.core.designsystem.theme.LocalEink
import net.dexxicon.reader.core.designsystem.theme.Pill
import net.dexxicon.reader.core.designsystem.theme.controlContainer
import net.dexxicon.reader.core.designsystem.theme.einkControlBorder

/**
 * The search field at the top of a Library view (issue #405). Under E-ink (issue #638) it is
 * white with a black outline, as in the mockup.
 */
@Composable
internal fun LibrarySearchField(
    query: String,
    placeholder: String,
    onQueryChange: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val eink = LocalEink.current
    val ground = controlContainer(MaterialTheme.colorScheme, eink)
    TextField(
        value = query,
        onValueChange = onQueryChange,
        placeholder = { Text(placeholder) },
        leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
        trailingIcon = clearSearchIcon(query) { onQueryChange("") },
        singleLine = true,
        shape = Pill,
        colors = TextFieldDefaults.colors(
            focusedIndicatorColor = Color.Transparent,
            unfocusedIndicatorColor = Color.Transparent,
            focusedContainerColor = ground,
            unfocusedContainerColor = ground,
        ),
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 12.dp, end = 12.dp, top = 8.dp)
            .then(einkControlBorder(eink)?.let { Modifier.border(it, Pill) } ?: Modifier)
            .then(modifier),
    )
}

/**
 * issue #405 — the one row of controls under the search field. On a narrow screen what doesn't
 * fit moves down to a second line.
 */
@Composable
internal fun LibraryControlRow(content: @Composable FlowRowScope.() -> Unit) {
    FlowRow(
        Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 2.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        itemVerticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
        content = content,
    )
}

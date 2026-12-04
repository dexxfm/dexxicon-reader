package net.dexxicon.reader.shared.reader

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import net.dexxicon.reader.core.designsystem.component.ChoiceRow

/**
 * issue #485 — one choice in a reader's settings sheet: its title in Settings' type, then the
 * options on one [ChoiceRow] bar, the chosen one filled teal and ticked (they were FilterChips,
 * whose chosen colour barely showed — #477). [enabled] greys out the title and every option.
 */
@Composable
internal fun <T> ReaderChoice(
    title: String,
    entries: List<T>,
    selected: T?,
    label: (T) -> String,
    onSelect: (T) -> Unit,
    enabled: Boolean = true,
    optionEnabled: (T) -> Boolean = { true },
) {
    Column(Modifier.fillMaxWidth().padding(top = 16.dp)) {
        Text(
            title,
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurface.copy(alpha = if (enabled) 1f else 0.38f),
        )
        ChoiceRow(
            options = entries,
            selected = selected,
            label = label,
            onSelect = onSelect,
            modifier = Modifier.padding(top = 6.dp),
            enabled = { enabled && optionEnabled(it) },
        )
    }
}

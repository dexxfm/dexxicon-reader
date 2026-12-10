package net.dexxicon.reader.core.designsystem.component

import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SelectableChipColors
import androidx.compose.runtime.Composable
import net.dexxicon.reader.core.designsystem.theme.LocalEink
import net.dexxicon.reader.core.designsystem.theme.controlContainer

/**
 * issue #395 — a chosen chip is drawn in reverse: the text colour behind the ground's. Under
 * E-ink (issue #638) the others are white, and [einkControlBorder] outlines them.
 */
@Composable
fun pillChipColors(): SelectableChipColors = FilterChipDefaults.filterChipColors(
    containerColor = controlContainer(MaterialTheme.colorScheme, LocalEink.current),
    labelColor = MaterialTheme.colorScheme.onSurface,
    selectedContainerColor = MaterialTheme.colorScheme.onSurface,
    selectedLabelColor = MaterialTheme.colorScheme.surface,
    selectedLeadingIconColor = MaterialTheme.colorScheme.surface,
)

package net.dexxicon.reader.core.designsystem.component

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import net.dexxicon.reader.core.designsystem.theme.LocalEink
import net.dexxicon.reader.core.designsystem.theme.Pill
import net.dexxicon.reader.core.designsystem.theme.controlContainer
import net.dexxicon.reader.core.designsystem.theme.einkControlBorder

/**
 * issue #405 — a compact pill that opens a menu: what is chosen, and a way to change it, in the
 * room of one chip. [highlighted] draws it in reverse, for a choice that is narrowing the list.
 * [menu] gets a way to close itself.
 */
@Composable
fun MenuPill(
    label: String,
    /** Read aloud in place of [label], saying what is being chosen. */
    description: String,
    modifier: Modifier = Modifier,
    highlighted: Boolean = false,
    icon: ImageVector? = null,
    menu: @Composable ColumnScope.(dismiss: () -> Unit) -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    val scheme = MaterialTheme.colorScheme
    // issue #638 — under E-ink, white with a black outline; a highlighted one is filled black.
    val eink = LocalEink.current
    Box(modifier) {
        Surface(
            onClick = { open = true },
            shape = Pill,
            color = if (highlighted) scheme.onSurface else controlContainer(scheme, eink),
            contentColor = if (highlighted) scheme.surface else scheme.onSurface,
            border = einkControlBorder(eink, filled = highlighted),
            modifier = Modifier.semantics {
                role = Role.DropdownList
                contentDescription = description
            },
        ) {
            Row(
                Modifier.heightIn(min = 40.dp).padding(start = 12.dp, end = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (icon != null) Icon(icon, contentDescription = null, modifier = Modifier.padding(end = 4.dp).size(18.dp))
                Text(
                    label,
                    style = MaterialTheme.typography.labelLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.widthIn(max = 160.dp),
                )
                Icon(Icons.Filled.ArrowDropDown, contentDescription = null, modifier = Modifier.size(20.dp))
            }
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) { menu { open = false } }
    }
}

/** A [MenuPill] over a plain list of [options], the current one ticked. */
@Composable
fun <T> ChoicePill(
    options: List<T>,
    selected: T,
    label: (T) -> String,
    onSelect: (T) -> Unit,
    /** What is being chosen, e.g. "Sort". */
    name: String,
    modifier: Modifier = Modifier,
    highlighted: Boolean = false,
    icon: ImageVector? = null,
) {
    MenuPill(label(selected), "$name: ${label(selected)}", modifier, highlighted, icon) { dismiss ->
        options.forEach { option ->
            DropdownMenuItem(
                text = { Text(label(option)) },
                trailingIcon = if (option == selected) {
                    { Icon(Icons.Filled.Check, contentDescription = "Current") }
                } else {
                    null
                },
                onClick = {
                    dismiss()
                    onSelect(option)
                },
            )
        }
    }
}

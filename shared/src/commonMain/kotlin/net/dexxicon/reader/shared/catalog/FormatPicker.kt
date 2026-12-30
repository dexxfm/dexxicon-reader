package net.dexxicon.reader.shared.catalog

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ExpandMore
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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import net.dexxicon.reader.core.model.BookDetail
import net.dexxicon.reader.core.model.BookFormatFile
import net.dexxicon.reader.core.model.ContentFormat
import net.dexxicon.reader.core.model.FormatCopy
import net.dexxicon.reader.shared.nav.rememberFieldMenuWidth

/** issue #932 — one line of the Format list. */
internal data class FormatOption(
    val format: ContentFormat,
    val name: String,
    /** Its size and how far it was read: "2.4 MB, 25% read". */
    val line: String,
    val selected: Boolean,
)

/** The formats to pick from for [detail], with each one's place from [progress] (0–1, by id); empty for a book in one format. */
internal fun formatOptions(detail: BookDetail, progress: Map<String, Double>): List<FormatOption> {
    val bookId = FormatCopy.wholeId(detail.summary.id)
    return detail.formats.map { file ->
        val id = if (file.main) bookId else FormatCopy.idOf(bookId, file.format)
        val percent = ((progress[id] ?: 0.0).coerceIn(0.0, 1.0) * 100).toInt()
        val place = if (percent >= 1) "$percent% read" else "not started"
        FormatOption(
            format = file.format,
            name = formatName(file),
            line = file.acquisition.sizeBytes?.takeIf { it > 0 }?.let { "${formatFileSize(it)}, $place" }
                ?: place.replaceFirstChar { it.uppercase() },
            selected = file.format == detail.summary.format,
        )
    }
}

/** "EPUB", "PDF"; a comic by its file ("CBZ"). */
private fun formatName(file: BookFormatFile): String =
    if (file.format == ContentFormat.COMIC) file.fileExtension?.uppercase() ?: "Comic" else file.format.name

/** issue #932 — the Format list above Read: what the page's buttons act on. Hidden for a book in one format. */
@Composable
internal fun FormatPicker(options: List<FormatOption>, onChoose: (ContentFormat) -> Unit, modifier: Modifier = Modifier) {
    val current = options.firstOrNull { it.selected } ?: return
    var open by remember { mutableStateOf(false) }
    val menuWidth = rememberFieldMenuWidth()
    Box(modifier) {
        Surface(
            onClick = { open = true },
            shape = RoundedCornerShape(16.dp),
            color = MaterialTheme.colorScheme.surface,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
            modifier = menuWidth.field.fillMaxWidth().semantics { role = Role.DropdownList },
        ) {
            Row(
                Modifier.heightIn(min = 56.dp).padding(horizontal = 16.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text("Format", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(current.name, style = MaterialTheme.typography.bodyLarge)
                }
                Icon(Icons.Filled.ExpandMore, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }, modifier = menuWidth.menu) {
            options.forEach { option ->
                DropdownMenuItem(
                    text = {
                        Column(Modifier.padding(vertical = 6.dp)) {
                            Text(option.name, style = MaterialTheme.typography.bodyLarge)
                            Text(
                                option.line,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    },
                    trailingIcon = { if (option.selected) Icon(Icons.Filled.Check, contentDescription = "Selected") },
                    onClick = {
                        open = false
                        onChoose(option.format)
                    },
                )
            }
        }
    }
}

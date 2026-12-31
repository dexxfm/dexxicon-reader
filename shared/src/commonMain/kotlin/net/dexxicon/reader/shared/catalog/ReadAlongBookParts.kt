package net.dexxicon.reader.shared.catalog

import net.dexxicon.reader.core.designsystem.theme.einkSheetScrim
import net.dexxicon.reader.core.designsystem.theme.EinkAwareSheetHandle
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Headphones
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import net.dexxicon.reader.core.designsystem.theme.Pill
import net.dexxicon.reader.core.model.Acquisition
import net.dexxicon.reader.core.model.AcquisitionRelation
import net.dexxicon.reader.core.model.BookDetail
import net.dexxicon.reader.core.model.ContentFormat
import net.dexxicon.reader.core.model.ReadAlongInfo
import net.dexxicon.reader.shared.reader.readalong.readAlongDuration

/** issue #495 — "Read-along · narrated, 8 h 40 m" under the book's title. */
@Composable
internal fun ReadAlongBadge(info: ReadAlongInfo, modifier: Modifier = Modifier) {
    Surface(
        shape = Pill,
        color = MaterialTheme.colorScheme.secondaryContainer,
        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
        modifier = modifier,
    ) {
        Row(
            Modifier.padding(horizontal = 12.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Icon(Icons.Filled.Headphones, contentDescription = null, modifier = Modifier.size(16.dp))
            Text(readAlongBadgeLabel(info), style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
        }
    }
}

internal fun readAlongBadgeLabel(info: ReadAlongInfo): String {
    val seconds = info.durationSeconds?.takeIf { it > 0 } ?: return "Read-along · narrated"
    return "Read-along · narrated, ${readAlongDuration(seconds)}"
}

/** What "Book only" weighs: the read-along EPUB less its audio, when both sizes are known. */
internal fun bookOnlyBytes(info: ReadAlongInfo, audioBytes: Long?): Long? {
    // issue #529 — a Storyteller book's "Book only" is its plain ebook, sized on its own.
    if (info.embedded) return info.textOnlyBytes
    val whole = info.sizeBytes ?: return null
    val audio = audioBytes ?: return null
    return (whole - audio).takeIf { it > 0 }
}

/** issue #931 — the book as its narration-free file, when it has one of its own; else as it is. */
internal fun BookDetail.withoutNarration(): BookDetail {
    val info = readAlong?.takeIf { it.hasTextOnly } ?: return this
    val size = bookOnlyBytes(info, null)
    val text = Acquisition(
        href = info.textOnlyHref,
        mediaType = ContentFormat.EPUB.name,
        format = ContentFormat.EPUB,
        relation = AcquisitionRelation.ACQUIRE,
        sizeBytes = size,
    )
    return copy(acquisitions = listOf(text), fileSizeBytes = size)
}

/**
 * issue #495 — downloading a book that has narration: the whole read-along EPUB, or the book
 * without its audio (BookOrbit's audioless copy), with what each weighs.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ReadAlongDownloadSheet(
    title: String,
    info: ReadAlongInfo,
    audioBytes: Long?,
    onDismiss: () -> Unit,
    onDownload: (withNarration: Boolean) -> Unit,
) {
    var withNarration by remember { mutableStateOf(true) }
    ModalBottomSheet(scrimColor = einkSheetScrim(), dragHandle = EinkAwareSheetHandle, onDismissRequest = onDismiss) {
        Column(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp)
                .navigationBarsPadding(),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Column(Modifier.padding(horizontal = 4.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text("Download $title", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.ExtraBold)
                Text(
                    "This book has narration for read-along.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Column(Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                DownloadChoice(
                    title = "Book and narration",
                    text = "Read along with no connection.",
                    size = info.sizeBytes?.let(::formatFileSize),
                    selected = withNarration,
                    onSelect = { withNarration = true },
                )
                DownloadChoice(
                    title = "Book only",
                    text = if (info.embedded) "No narration." else "Narration plays from the server when you're online.",
                    size = bookOnlyBytes(info, audioBytes)?.let(::formatFileSize),
                    selected = !withNarration,
                    onSelect = { withNarration = false },
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedButton(
                    onClick = onDismiss,
                    shape = Pill,
                    modifier = Modifier.weight(1f).heightIn(min = 52.dp),
                ) { Text("Cancel") }
                Button(
                    onClick = { onDownload(withNarration) },
                    shape = Pill,
                    modifier = Modifier.weight(1f).heightIn(min = 52.dp),
                ) { Text("Download", fontWeight = FontWeight.ExtraBold) }
            }
        }
    }
}

@Composable
internal fun DownloadChoice(
    title: String,
    text: String,
    size: String?,
    selected: Boolean,
    onSelect: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Row(
        Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.large)
            .background(if (selected) colors.surfaceContainerHighest else colors.surfaceContainerLow)
            .then(
                if (selected) Modifier.border(2.dp, colors.primary, MaterialTheme.shapes.large) else Modifier,
            )
            .selectable(selected = selected, role = Role.RadioButton, onClick = onSelect)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Text(text, style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
        }
        size?.let { Text(it, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold) }
        RadioButton(selected = selected, onClick = null)
    }
}

/** issue #495 — the book screen's read-along actions, from [BookDetailState]. */
internal class ReadAlongActions(
    val audioBytes: Long?,
    val onRead: () -> Unit,
    val onDownload: (withNarration: Boolean) -> Unit,
    val onLoadSizes: () -> Unit,
)

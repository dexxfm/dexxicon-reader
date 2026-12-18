package net.dexxicon.reader.core.designsystem.component

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.MenuBook
import androidx.compose.material.icons.filled.BookmarkRemove
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.CollectionsBookmark
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.outlined.Circle
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import net.dexxicon.reader.core.model.DownloadStatus
import net.dexxicon.reader.core.model.ReadingStatus

/**
 * Long-press menu for a book item. Mirrors the actions on the detail screen so the common
 * ones don't need a round-trip. "Reading status" drills into the full status list, under the same title (issue #509).
 */
@Composable
fun BookContextMenu(
    expanded: Boolean,
    onDismiss: () -> Unit,
    downloadStatus: DownloadStatus?,
    currentStatus: ReadingStatus?,
    onMarkRead: () -> Unit,
    onMarkUnread: () -> Unit,
    onSetStatus: (ReadingStatus) -> Unit,
    onDetails: () -> Unit,
    onDownloadOrRemove: () -> Unit,
    /** issue #251 — only Home's Continue shelves pass this: hide the book from them. */
    onRemoveFromContinue: (() -> Unit)? = null,
    /** issue #298 — an OPDS catalog's book: no status, marking or offline copy to offer. */
    catalogOnly: Boolean = false,
    /** issue #732 — only for a book on a server whose collections the app can change. */
    onAddToCollection: (() -> Unit)? = null,
    /** issue #732 — only inside a collection that can be changed. */
    onRemoveFromCollection: (() -> Unit)? = null,
    removeFromCollectionLabel: String = "Remove from this collection",
) {
    var showStatuses by remember(expanded) { mutableStateOf(false) }

    val addToCollection: @Composable () -> Unit = {
        onAddToCollection?.let { add ->
            DropdownMenuItem(
                text = { Text("Add to collection") },
                leadingIcon = { Icon(Icons.Filled.CollectionsBookmark, contentDescription = null) },
                onClick = { onDismiss(); add() },
            )
        }
    }
    val removeFromCollection: @Composable () -> Unit = {
        onRemoveFromCollection?.let { remove ->
            DropdownMenuItem(
                text = { Text(removeFromCollectionLabel) },
                leadingIcon = { Icon(Icons.Filled.BookmarkRemove, contentDescription = null) },
                onClick = { onDismiss(); remove() },
            )
        }
    }

    DropdownMenu(expanded = expanded, onDismissRequest = onDismiss) {
        if (catalogOnly) {
            addToCollection()
            DropdownMenuItem(
                text = { Text("Book details") },
                leadingIcon = { Icon(Icons.Filled.Info, contentDescription = null) },
                onClick = { onDismiss(); onDetails() },
            )
            if (onRemoveFromContinue != null) {
                DropdownMenuItem(
                    text = { Text("Remove from Continue") },
                    leadingIcon = { Icon(Icons.Filled.VisibilityOff, contentDescription = null) },
                    onClick = { onDismiss(); onRemoveFromContinue() },
                )
            }
            removeFromCollection()
        } else if (!showStatuses) {
            DropdownMenuItem(
                text = { Text("Mark as finished") },
                leadingIcon = { Icon(Icons.Filled.CheckCircle, contentDescription = null) },
                onClick = { onDismiss(); onMarkRead() },
            )
            DropdownMenuItem(
                text = { Text("Mark as unread") },
                leadingIcon = { Icon(Icons.Outlined.Circle, contentDescription = null) },
                onClick = { onDismiss(); onMarkUnread() },
            )
            DropdownMenuItem(
                text = { Text("Reading status") },
                leadingIcon = { Icon(Icons.AutoMirrored.Filled.MenuBook, contentDescription = null) },
                trailingIcon = { Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null) },
                onClick = { showStatuses = true },
            )
            addToCollection()
            DropdownMenuItem(
                text = { Text("Book details") },
                leadingIcon = { Icon(Icons.Filled.Info, contentDescription = null) },
                onClick = { onDismiss(); onDetails() },
            )
            val (label, icon) = when (downloadStatus) {
                null -> "Make available offline" to Icons.Filled.CloudDownload
                DownloadStatus.DONE -> "Remove download" to Icons.Filled.DeleteOutline
                else -> "Cancel download" to Icons.Filled.DeleteOutline
            }
            DropdownMenuItem(
                text = { Text(label) },
                leadingIcon = { Icon(icon, contentDescription = null) },
                onClick = { onDismiss(); onDownloadOrRemove() },
            )
            if (onRemoveFromContinue != null) {
                DropdownMenuItem(
                    text = { Text("Remove from Continue") },
                    leadingIcon = { Icon(Icons.Filled.VisibilityOff, contentDescription = null) },
                    onClick = { onDismiss(); onRemoveFromContinue() },
                )
            }
            removeFromCollection()
        } else {
            DropdownMenuItem(
                text = { Text("Reading status") },
                leadingIcon = { Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, contentDescription = "Back") },
                onClick = { showStatuses = false },
            )
            ReadingStatus.entries.forEach { status ->
                DropdownMenuItem(
                    text = { Text(status.label) },
                    trailingIcon = {
                        if (status == currentStatus) Icon(Icons.Filled.Check, contentDescription = "current")
                    },
                    // setReadingStatus already nudges the % to 100/0 for Read/Unread, so
                    // this matches the top-level "Mark as finished" / "Mark as unread".
                    onClick = { onDismiss(); onSetStatus(status) },
                )
            }
        }
    }
}

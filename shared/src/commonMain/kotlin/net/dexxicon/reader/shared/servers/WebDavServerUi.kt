package net.dexxicon.reader.shared.servers

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import net.dexxicon.reader.core.data.catalog.WebDavCatalogSource.PickerFolder
import net.dexxicon.reader.core.data.webdav.WebDavConnection
import net.dexxicon.reader.core.model.SyncServer
import net.dexxicon.reader.core.serverapi.webdav.WebDavPaths

/**
 * issue #616 — the Libraries sheet's state: where it is in the server's folders, what's there, and
 * the folders ticked so far (at any depth). [load] lists a folder's folders.
 */
class WebDavLibraryPicker(
    private val scope: CoroutineScope,
    private val load: suspend (path: String) -> List<PickerFolder>,
) {
    /** The folders open, from the top ("") down. */
    var trail: List<String> by mutableStateOf(listOf(""))
        private set
    var folders: List<PickerFolder> by mutableStateOf(emptyList())
        private set
    var loading by mutableStateOf(false)
        private set
    var error: String? by mutableStateOf(null)
        private set
    var selected: Set<String> by mutableStateOf(emptySet())
        private set
    private var token = 0

    /** Opens at the top, with [chosen] ticked. */
    fun open(chosen: List<String>) {
        selected = chosen.toSet()
        trail = listOf("")
        show("")
    }

    fun enter(path: String) {
        trail = trail + path
        show(path)
    }

    /** A breadcrumb tap: back to that folder. */
    fun jumpTo(index: Int) {
        if (index >= trail.lastIndex) return
        trail = trail.take(index + 1)
        show(trail.last())
    }

    /** Up a folder; false at the top. */
    fun up(): Boolean {
        if (trail.size <= 1) return false
        jumpTo(trail.lastIndex - 1)
        return true
    }

    fun toggle(path: String) {
        selected = if (path in selected) selected - path else selected + path
    }

    private fun show(path: String) {
        val mine = ++token
        loading = true
        error = null
        folders = emptyList()
        scope.launch {
            try {
                val listed = load(path)
                if (mine == token) folders = listed
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (mine == token) error = WebDavConnection.failure(e)
            } finally {
                if (mine == token) loading = false
            }
        }
    }
}

/** issue #616 — "Books, Comics": the libraries by their folders' names. */
internal fun librariesSummary(paths: List<String>): String = paths.joinToString(", ") { WebDavPaths.name(it).ifEmpty { "All folders" } }

/** issue #616 — Add server's Libraries field: a folder list, opened as a sheet. */
@Composable
internal fun LibrariesField(paths: List<String>, enabled: Boolean, onClick: () -> Unit) {
    Box(Modifier.fillMaxWidth()) {
        OutlinedTextField(
            value = librariesSummary(paths),
            onValueChange = {},
            readOnly = true,
            enabled = enabled,
            label = { Text("Libraries") },
            placeholder = { Text("Choose folders") },
            leadingIcon = { Icon(Icons.Outlined.Folder, contentDescription = null, tint = MaterialTheme.colorScheme.primary) },
            trailingIcon = { Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        Box(
            Modifier
                .matchParentSize()
                .clickable(enabled = enabled, role = Role.Button, onClickLabel = "Choose libraries", onClick = onClick),
        )
    }
}

/** issue #616 — the Libraries sheet: tick the folders that hold books; each becomes a library. */
@Composable
internal fun LibrariesSheet(picker: WebDavLibraryPicker, hostLabel: String, onDone: (List<String>) -> Unit) {
    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp)
            .padding(bottom = 12.dp)
            .navigationBarsPadding(),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text("Libraries", style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
        Text(
            "Select the folders that contain your books. Each selected folder becomes a separate library, " +
                "and the folders inside it are included.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState(), reverseScrolling = true),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            picker.trail.forEachIndexed { index, path ->
                val title = if (index == 0) hostLabel else WebDavPaths.name(path)
                if (index > 0) Text("›", color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 2.dp))
                if (index == picker.trail.lastIndex) {
                    Text(
                        title,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        modifier = Modifier.padding(vertical = 12.dp, horizontal = if (index == 0) 0.dp else 6.dp),
                    )
                } else {
                    TextButton(onClick = { picker.jumpTo(index) }) { Text(title, maxLines = 1) }
                }
            }
        }
        when {
            picker.loading -> Box(Modifier.fillMaxWidth().padding(24.dp), Alignment.Center) { CircularProgressIndicator() }
            picker.error != null -> Text(picker.error.orEmpty(), color = MaterialTheme.colorScheme.error)
            picker.folders.isEmpty() -> Text(
                "There are no folders here.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(vertical = 16.dp),
            )
            else -> LazyColumn(Modifier.fillMaxWidth().heightIn(max = 420.dp)) {
                items(picker.folders, key = { it.path }) { folder ->
                    PickerRow(folder, checked = folder.path in picker.selected, onToggle = { picker.toggle(folder.path) }, onOpen = { picker.enter(folder.path) })
                }
            }
        }
        Spacer(Modifier.height(4.dp))
        Text(
            when (val n = picker.selected.size) {
                0 -> "No folders selected"
                1 -> "1 folder selected"
                else -> "$n folders selected"
            },
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Button(onClick = { onDone(picker.selected.toList().sorted()) }, modifier = Modifier.fillMaxWidth()) { Text("Done") }
    }
}

@Composable
private fun PickerRow(folder: PickerFolder, checked: Boolean, onToggle: () -> Unit, onOpen: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 58.dp)
            .toggleable(value = checked, role = Role.Checkbox, onValueChange = { onToggle() }),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Checkbox(checked = checked, onCheckedChange = null)
        Spacer(Modifier.width(8.dp))
        Box(
            Modifier
                .size(40.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(MaterialTheme.colorScheme.primaryContainer),
            contentAlignment = Alignment.Center,
        ) {
            Icon(Icons.Outlined.Folder, contentDescription = null, tint = MaterialTheme.colorScheme.onPrimaryContainer)
        }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(folder.name, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (folder.contents.isNotEmpty()) {
                Text(folder.contents, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        IconButton(onClick = onOpen) {
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = "Open ${folder.name}")
        }
    }
}

/** issue #616 — Add server's Reading progress row for a WebDAV server; opens [WebDavProgressSheet]. */
@Composable
internal fun WebDavProgressRow(summary: String, onClick: () -> Unit) {
    OutlinedButton(onClick = onClick, modifier = Modifier.fillMaxWidth()) {
        Icon(Icons.Filled.Sync, contentDescription = null)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text("Reading progress")
            Text(summary, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
        }
    }
}

/** The Reading progress row's second line. */
internal fun webDavProgressSummary(file: Boolean, sync: SyncServer?): String = when {
    file -> "Saved on the WebDAV server"
    sync != null -> "Saved with KOReader sync · ${hostOf(sync.url)}"
    else -> "Saved on this device only"
}

/**
 * issue #616 — where a WebDAV server's reading progress, status and highlights are kept: on the
 * server (a small file beside each book), on this device only, or a KOReader sync server.
 */
@Composable
internal fun WebDavProgressSheet(
    file: Boolean,
    syncServerId: String?,
    annotations: Boolean,
    syncs: List<SyncServer>,
    onChoice: (file: Boolean, syncServerId: String?) -> Unit,
    onAnnotationsChange: (Boolean) -> Unit,
    onAddSyncServer: () -> Unit,
    onDone: () -> Unit,
) {
    val sync = syncs.firstOrNull { it.id == syncServerId }
    Column(
        Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp)
            .padding(bottom = 12.dp)
            .navigationBarsPadding(),
    ) {
        Text("Reading progress", style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
        Text(
            "Choose where to save your reading position, reading status and highlights for books on this server.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 4.dp, bottom = 12.dp),
        )
        SyncChoice(
            "On the WebDAV server",
            "Saved in a small file next to each book. Other devices that use this app can continue where you left off.",
            file,
        ) { onChoice(true, null) }
        SyncChoice(
            "On this device only",
            "Your reading position is not shared with other devices, and it is removed if you uninstall the app.",
            !file && sync == null,
        ) { onChoice(false, null) }
        syncs.forEach { s ->
            SyncChoice(
                "KOReader sync",
                "${hostOf(s.url)} · ${s.username}. Keeps your reading position in step with KOReader on your other devices.",
                !file && sync?.id == s.id,
            ) { onChoice(false, s.id) }
        }
        if (syncs.isEmpty()) {
            TextButton(onClick = onAddSyncServer) {
                Icon(Icons.Filled.Add, contentDescription = null)
                Text("  Add a KOReader sync server")
            }
        }
        HorizontalDivider(Modifier.padding(vertical = 4.dp))
        Row(
            Modifier
                .fillMaxWidth()
                .heightIn(min = 52.dp)
                .toggleable(value = annotations && file, enabled = file, role = Role.Checkbox, onValueChange = onAnnotationsChange),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Checkbox(checked = annotations && file, onCheckedChange = null, enabled = file)
            Spacer(Modifier.width(12.dp))
            Column {
                Text("Include highlights and bookmarks", style = MaterialTheme.typography.bodyLarge)
                Text(
                    "Saved in the same file as your reading position",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        Spacer(Modifier.height(8.dp))
        Button(onClick = onDone, modifier = Modifier.fillMaxWidth()) { Text("Done") }
        Spacer(Modifier.height(8.dp))
    }
}

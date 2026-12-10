package net.dexxicon.reader.shared.servers

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import net.dexxicon.reader.core.designsystem.component.BackPill
import net.dexxicon.reader.core.network.HostHealth
import net.dexxicon.reader.core.model.Server
import net.dexxicon.reader.core.model.SyncServer
import net.dexxicon.reader.shared.di.AppContainer

/** issue #542 — a section label on the Servers screen ("LIBRARIES", "SYNC SERVERS"). */
@Composable
internal fun ServersSectionLabel(text: String, modifier: Modifier = Modifier) {
    Text(
        text.uppercase(),
        style = MaterialTheme.typography.labelMedium,
        fontWeight = FontWeight.SemiBold,
        color = MaterialTheme.colorScheme.primary,
        modifier = modifier.padding(top = 12.dp, bottom = 4.dp).semantics { heading() },
    )
}

/**
 * issue #542 — option B: sync servers in their own section under the libraries, each with what
 * uses it, and an Add sync server button.
 */
@Composable
internal fun SyncServersSection(
    syncs: List<SyncServer>,
    libraries: List<Server>,
    onAdd: () -> Unit,
    onEdit: (SyncServer) -> Unit,
    onRemove: (SyncServer) -> Unit,
) {
    ServersSectionLabel("Sync servers", Modifier.padding(top = 12.dp))
    Text(
        "Keep reading positions in step with KOReader and your other devices. Pick one on each library's Edit screen.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(bottom = 4.dp),
    )
    syncs.forEach { sync -> SyncServerRow(sync, usedByLine(sync, libraries), { onEdit(sync) }, { onRemove(sync) }) }
    OutlinedButton(onClick = onAdd, modifier = Modifier.fillMaxWidth().padding(top = 8.dp)) {
        Icon(Icons.Filled.Add, contentDescription = null)
        Text("  Add sync server")
    }
}

@Composable
private fun SyncServerRow(sync: SyncServer, usedBy: String, onEdit: () -> Unit, onRemove: () -> Unit) {
    var menuOpen by remember { mutableStateOf(false) }
    ListItem(
        headlineContent = { Text(sync.displayName) },
        supportingContent = {
            Column {
                Text(sync.url, style = MaterialTheme.typography.bodySmall)
                Text(
                    "Signed in as ${sync.username}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    usedBy,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        leadingContent = { Icon(Icons.Filled.Sync, contentDescription = null) },
        trailingContent = {
            IconButton(onClick = { menuOpen = true }) {
                Icon(Icons.Filled.MoreVert, contentDescription = "More")
                DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                    DropdownMenuItem(text = { Text("Edit") }, onClick = { menuOpen = false; onEdit() })
                    DropdownMenuItem(text = { Text("Remove") }, onClick = { menuOpen = false; onRemove() })
                }
            }
        },
        modifier = Modifier.fillMaxWidth().clickable(onClick = onEdit),
    )
}

/** issue #542 — Edit server's Reading sync row; opens [ReadingSyncSheet]. */
@Composable
internal fun ReadingSyncRow(summary: String, onClick: () -> Unit) {
    OutlinedButton(onClick = onClick, modifier = Modifier.fillMaxWidth()) {
        Icon(Icons.Filled.Sync, contentDescription = null)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text("Reading sync")
            Text(
                summary,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
            )
        }
    }
}

/**
 * issue #542 — pick where a library's reading progress is shared. A library without its own
 * sync picks one sync server or None; one with its own sync shows that as always on, and picks
 * a sync server to also send its progress to.
 */
@Composable
internal fun ReadingSyncSheet(
    serverName: String,
    ownSync: Boolean,
    syncs: List<SyncServer>,
    selectedId: String?,
    onSelect: (String?) -> Unit,
    onAddSyncServer: () -> Unit,
    onDone: () -> Unit,
) {
    val name = serverName.ifBlank { "This server" }
    Column(
        Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp)
            .padding(bottom = 12.dp)
            .navigationBarsPadding(),
    ) {
        Text("Reading sync", style = MaterialTheme.typography.titleMedium)
        Text(
            if (ownSync) {
                "$name keeps your place through its own library API. Also send it to a sync server, " +
                    "so KOReader on your other devices stays in step."
            } else {
                "Where this library's reading progress is shared. Sync servers are added under Servers, like any other server."
            },
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 4.dp, bottom = 12.dp),
        )
        if (ownSync) {
            ListItem(
                headlineContent = { Text("$name's own sync") },
                trailingContent = {
                    Text("Always on", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                },
                leadingContent = { Icon(Icons.Filled.CheckCircle, contentDescription = null, tint = MaterialTheme.colorScheme.primary) },
            )
            ServersSectionLabel("Also sync with")
        }
        syncs.forEach { sync ->
            SyncChoice(sync.displayName, "${hostOf(sync.url)} · ${sync.username}", selectedId == sync.id) { onSelect(sync.id) }
        }
        SyncChoice(
            "None",
            if (ownSync) "Only $name keeps your place" else "Progress stays on this device",
            selectedId == null || syncs.none { it.id == selectedId },
        ) { onSelect(null) }
        TextButton(onClick = onAddSyncServer) {
            Icon(Icons.Filled.Add, contentDescription = null)
            Text("  Add a sync server")
        }
        Spacer(Modifier.height(8.dp))
        Button(onClick = onDone, modifier = Modifier.fillMaxWidth()) { Text("Done") }
        Spacer(Modifier.height(8.dp))
    }
}

@Composable
internal fun SyncChoice(title: String, subtitle: String, selected: Boolean, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .selectable(selected = selected, onClick = onClick, role = Role.RadioButton)
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = selected, onClick = null)
        Spacer(Modifier.width(12.dp))
        Column {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** issue #542 — Add / Edit sync server. [onSaved] gets the saved sync server. */
@Composable
fun AddSyncServerScreen(
    container: AppContainer,
    editingId: String?,
    onBack: () -> Unit,
    onSaved: (SyncServer) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val state = remember(editingId) {
        SyncServerFormState(
            editingId = editingId,
            scope = scope,
            load = container.syncServerRepository::get,
            savedPassword = container.syncServerRepository::password,
            signIn = { url, user, pw ->
                // A test is the user asking again: an earlier failure at this host (say, HTTPS
                // at the same port before HTTP) mustn't refuse it (issue #507's fail-fast).
                HostHealth.hostOf(url)?.let(HostHealth.shared::markUp)
                container.koSyncRepository.test(url, user, pw)
            },
            store = container.syncServerRepository::save,
        )
    }
    val noAutocorrect = KeyboardOptions(capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false)
    Scaffold { padding ->
        Column(
            Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(Modifier.padding(vertical = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                BackPill(onBack)
                Spacer(Modifier.width(12.dp))
                Text(if (state.isEditing) "Edit sync server" else "Add sync server", style = MaterialTheme.typography.headlineSmall)
            }
            Text(
                "A KOReader sync server (kosync). It keeps reading positions in step with the KOReader app and your " +
                    "other devices. Once added, pick it on a library's Edit screen under Reading sync.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            OutlinedTextField(
                value = state.name,
                onValueChange = state::onNameChange,
                label = { Text("Display name") },
                placeholder = { Text(SyncServerFormState.DEFAULT_NAME) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = state.url,
                onValueChange = state::onUrlChange,
                label = { Text("Sync server URL") },
                placeholder = { Text("sync.example.org") },
                supportingText = { Text("Without http:// or https://, HTTPS is tried first, then HTTP.") },
                singleLine = true,
                // issue #273 — no iOS autocorrect on a URL.
                keyboardOptions = noAutocorrect.copy(keyboardType = KeyboardType.Uri),
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = state.username,
                onValueChange = state::onUsernameChange,
                label = { Text("Username") },
                singleLine = true,
                keyboardOptions = noAutocorrect,
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = state.password,
                onValueChange = state::onPasswordChange,
                label = { Text(if (state.isEditing) "Password (leave blank to keep current)" else "Password") },
                visualTransformation = PasswordVisualTransformation(),
                singleLine = true,
                keyboardOptions = noAutocorrect.copy(keyboardType = KeyboardType.Password),
                modifier = Modifier.fillMaxWidth(),
            )
            when (val test = state.testState) {
                SyncTest.Testing -> Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                    Text("  Testing…", style = MaterialTheme.typography.bodySmall)
                }
                is SyncTest.Passed -> Text(
                    "KOReader sync · connected as ${state.username.trim()}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary,
                )
                is SyncTest.Failed -> Text(test.message, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                SyncTest.Idle -> Unit
            }
            Button(onClick = state::test, enabled = state.canTest) { Text("Test connection") }
            Button(
                onClick = { state.save(onSaved) },
                enabled = state.canSave,
                modifier = Modifier.fillMaxWidth(),
            ) { Text(if (state.saving) "Saving…" else "Save") }
            Spacer(Modifier.height(12.dp))
        }
    }
}

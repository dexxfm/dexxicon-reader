package net.dexxicon.reader.shared.backup

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import net.dexxicon.reader.core.data.backup.BackupErrors
import net.dexxicon.reader.core.data.backup.WebDavBackups
import net.dexxicon.reader.shared.di.AppContainer
import net.dexxicon.reader.shared.settings.DefaultsScaffold

/**
 * issue #628 — the "WebDAV folder" form for Backup: the folder's address, user name and password.
 * The folder is checked (and made if it isn't there) before it's picked; the password goes to
 * the credential store, never into a backup.
 *
 * issue #660 — or a WebDAV server already added for books, with its own sign-in: backups go to a
 * folder at its top ([WebDavBackups.SERVER_FOLDER]).
 */
fun backupWebDavForm(container: AppContainer): (@Composable (onDone: () -> Unit, onCancel: () -> Unit) -> Unit)? =
    { onDone, onCancel -> WebDavFolderForm(container, onDone, onCancel) }

@Composable
private fun WebDavFolderForm(container: AppContainer, onDone: () -> Unit, onCancel: () -> Unit) {
    val manager = container.backupManager ?: return
    val scope = rememberCoroutineScope()
    val servers by container.serverRepository.servers.collectAsState(initial = emptyList())
    val choices = WebDavBackups.choices(servers)
    // The server picked, or null for a new address; the first server until one is picked.
    var picked by remember { mutableStateOf<String?>(null) }
    var newAddress by remember { mutableStateOf(false) }
    val server = if (newAddress) null else choices.firstOrNull { it.id == picked } ?: choices.firstOrNull()
    var url by remember { mutableStateOf("") }
    var user by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var checking by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    DefaultsScaffold("WebDAV folder", onCancel) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (choices.isNotEmpty()) {
                Text(
                    "Choose a WebDAV server you have already added, or enter a new WebDAV address.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Column(Modifier.selectableGroup()) {
                    choices.forEach { option ->
                        ChoiceRow(
                            title = option.displayName,
                            subtitle = BackupWording.serverFolderNote(option.normalizedBaseUrl),
                            selected = server?.id == option.id,
                            onClick = { picked = option.id; newAddress = false; error = null },
                        )
                    }
                    ChoiceRow(
                        title = "A new WebDAV address",
                        subtitle = "Nextcloud, ownCloud or a network drive (NAS).",
                        selected = server == null,
                        onClick = { newAddress = true; error = null },
                    )
                }
            }
            if (server == null) NewAddressFields(
                showIntro = choices.isEmpty(),
                url = url,
                user = user,
                password = password,
                onUrl = { url = it; error = null },
                onUser = { user = it; error = null },
                onPassword = { password = it; error = null },
            )
            error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium) }
            if (checking) LinearProgressIndicator(Modifier.fillMaxWidth())
            Button(
                onClick = {
                    checking = true
                    scope.launch {
                        runCatching {
                            if (server != null) {
                                container.webDavBackups.connectServer(manager, server)
                            } else {
                                container.webDavBackups.connect(manager, url, user, password.ifEmpty { null })
                            }
                        }
                            .onSuccess { onDone() }
                            .onFailure { error = it.message?.takeIf { m -> m.startsWith("Enter ") } ?: BackupErrors.describe(it) }
                        checking = false
                    }
                },
                enabled = (server != null || url.isNotBlank()) && !checking,
                modifier = Modifier.fillMaxWidth().padding(top = 6.dp).height(44.dp),
            ) { Text("Continue") }
            TextButton(onClick = onCancel, modifier = Modifier.fillMaxWidth()) { Text("Cancel") }
        }
    }
}

@Composable
private fun ChoiceRow(title: String, subtitle: String, selected: Boolean, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 68.dp)
            .selectable(selected = selected, role = Role.RadioButton, onClick = onClick),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        RadioButton(selected = selected, onClick = null)
    }
}

@Composable
private fun NewAddressFields(
    showIntro: Boolean,
    url: String,
    user: String,
    password: String,
    onUrl: (String) -> Unit,
    onUser: (String) -> Unit,
    onPassword: (String) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (showIntro) {
            Text(
                "Nextcloud, ownCloud or a network drive (NAS). Backups are saved in this folder. The folder is created if it doesn't exist.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        OutlinedTextField(
            value = url,
            onValueChange = onUrl,
            label = { Text("Folder address") },
            placeholder = { Text("https://cloud.example.org/remote.php/dav/files/reader/Backups/") },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
            modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(
            value = user,
            onValueChange = onUser,
            label = { Text("User name") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(
            value = password,
            onValueChange = onPassword,
            label = { Text("Password") },
            singleLine = true,
            visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

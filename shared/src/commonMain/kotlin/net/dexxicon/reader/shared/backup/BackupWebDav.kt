package net.dexxicon.reader.shared.backup

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import net.dexxicon.reader.core.data.backup.BackupErrors
import net.dexxicon.reader.shared.di.AppContainer
import net.dexxicon.reader.shared.settings.DefaultsScaffold

/**
 * issue #628 — the "WebDAV folder" form for Backup: the folder's address, user name and password.
 * The folder is checked (and made if it isn't there) before it's picked; the password goes to
 * the credential store, never into a backup.
 */
fun backupWebDavForm(container: AppContainer): (@Composable (onDone: () -> Unit, onCancel: () -> Unit) -> Unit)? =
    { onDone, onCancel -> WebDavFolderForm(container, onDone, onCancel) }

@Composable
private fun WebDavFolderForm(container: AppContainer, onDone: () -> Unit, onCancel: () -> Unit) {
    val manager = container.backupManager ?: return
    val scope = rememberCoroutineScope()
    var url by remember { mutableStateOf("") }
    var user by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var checking by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    DefaultsScaffold("WebDAV folder", onCancel) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(
                "Nextcloud, ownCloud or a network drive (NAS). Backups are saved in this folder. The folder is created if it doesn't exist.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            OutlinedTextField(
                value = url,
                onValueChange = { url = it; error = null },
                label = { Text("Folder address") },
                placeholder = { Text("https://cloud.example.org/remote.php/dav/files/reader/Backups/") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = user,
                onValueChange = { user = it; error = null },
                label = { Text("User name") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = password,
                onValueChange = { password = it; error = null },
                label = { Text("Password") },
                singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                modifier = Modifier.fillMaxWidth(),
            )
            error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium) }
            if (checking) LinearProgressIndicator(Modifier.fillMaxWidth())
            Button(
                onClick = {
                    checking = true
                    scope.launch {
                        runCatching { container.webDavBackups.connect(manager, url, user, password.ifEmpty { null }) }
                            .onSuccess { onDone() }
                            .onFailure { error = it.message?.takeIf { m -> m.startsWith("Enter ") } ?: BackupErrors.describe(it) }
                        checking = false
                    }
                },
                enabled = url.isNotBlank() && !checking,
                modifier = Modifier.fillMaxWidth().padding(top = 6.dp).height(44.dp),
            ) { Text("Continue") }
            TextButton(onClick = onCancel, modifier = Modifier.fillMaxWidth()) { Text("Cancel") }
        }
    }
}

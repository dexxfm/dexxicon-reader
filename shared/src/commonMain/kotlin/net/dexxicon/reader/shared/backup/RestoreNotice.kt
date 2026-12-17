package net.dexxicon.reader.shared.backup

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import net.dexxicon.reader.core.datastore.BackupSettings
import net.dexxicon.reader.core.model.Server
import net.dexxicon.reader.shared.di.AppContainer

/**
 * issue #628 — Manage servers after a restore: passwords never come back from a backup, so each
 * server the restore added is listed with Sign in (its edit form) until it is signed in again
 * (issue #776) or the notice is dismissed. Catalogs with no account aren't listed.
 * The restore's count ("Restored 4 servers, …") shows once in [snackbar].
 */
@Composable
fun RestoreNotice(
    container: AppContainer,
    servers: List<Server>,
    snackbar: SnackbarHostState,
    onSignIn: (serverId: String) -> Unit,
) {
    val manager = container.backupManager ?: return
    val scope = rememberCoroutineScope()
    val message by manager.restoredMessage.collectAsState()
    LaunchedEffect(message) {
        message?.let {
            manager.restoredMessageShown()
            snackbar.showSnackbar(it)
        }
    }
    val settings by manager.settings.collectAsState(initial = BackupSettings())
    val notice = settings.restoreNotice ?: return
    val toSignIn = servers.filter { it.id in settings.restoreSignIn }
    Column(Modifier.fillMaxWidth().padding(bottom = 8.dp)) {
        Text(
            notice,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(bottom = 6.dp),
        )
        toSignIn.forEach { server ->
            Row(
                Modifier.fillMaxWidth().heightIn(min = 68.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Column(Modifier.weight(1f)) {
                    Text(server.displayName, style = MaterialTheme.typography.titleMedium)
                    Text(
                        serverLine(server),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Button(onClick = { onSignIn(server.id) }) { Text("Sign in") }
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        }
        // issue #776 — easy to miss as a text link under a long list.
        OutlinedButton(
            onClick = { scope.launch { manager.dismissRestoreNotice() } },
            modifier = Modifier.align(Alignment.End).padding(top = 8.dp),
        ) { Text("Done") }
    }
}

/** "books.example.org · reader". */
internal fun serverLine(server: Server): String {
    val host = server.baseUrl.substringAfter("://").trimEnd('/')
    return listOf(host, server.username).filter { it.isNotBlank() }.joinToString(" · ")
}

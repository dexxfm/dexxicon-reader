package net.dexxicon.reader.shared.cawpile

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import net.dexxicon.reader.core.model.ServerType
import net.dexxicon.reader.shared.di.AppContainer

/**
 * issue #783 — "Rate with CAWPILE" on a BookOrbit server's settings: the reader's own setting on
 * that server, changed there straight away. Shown only when the server has CAWPILE.
 */
@Composable
fun CawpileServerSwitch(container: AppContainer, serverId: String) {
    val scope = rememberCoroutineScope()
    var bookOrbit by remember(serverId) { mutableStateOf(false) }
    LaunchedEffect(serverId) {
        bookOrbit = container.serverRepository.get(serverId)?.type == ServerType.BOOKORBIT
        if (bookOrbit) container.cawpile.load(serverId, refresh = true)
    }
    val access by remember(serverId) { container.cawpile.access(serverId) }.collectAsState(initial = null)
    val shown = access?.takeIf { bookOrbit && it.supported } ?: return
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    Column {
        Row(
            Modifier
                .fillMaxWidth()
                .toggleable(value = shown.enabled, enabled = !busy, role = Role.Switch) { on ->
                    busy = true
                    error = null
                    scope.launch {
                        container.cawpile.setEnabled(serverId, on)
                            .onFailure { error = "Couldn't change this setting. Check the connection and try again." }
                        busy = false
                    }
                }
                .padding(vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(CawpileTexts.SWITCH_TITLE, style = MaterialTheme.typography.titleMedium)
                Text(CawpileTexts.SWITCH_NOTE, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Spacer(Modifier.width(16.dp))
            Switch(checked = shown.enabled, onCheckedChange = null, enabled = !busy)
        }
        error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
    }
}

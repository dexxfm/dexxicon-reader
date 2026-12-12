package net.dexxicon.reader.shared.reader

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import net.dexxicon.reader.core.datastore.ReaderDisplayPreferences

class ReaderScreenOnController(
    private val scope: CoroutineScope,
    private val setScreenOn: (Boolean) -> Unit,
) {
    private var enabled = false
    private var foreground = false
    private var timeout: Job? = null

    fun setEnabled(value: Boolean) {
        if (enabled == value) return
        enabled = value
        if (enabled && foreground) activity() else release()
    }

    fun setForeground(value: Boolean) {
        if (foreground == value) return
        foreground = value
        if (foreground && enabled) activity() else release()
    }

    fun activity() {
        if (!enabled || !foreground) return
        timeout?.cancel()
        setScreenOn(true)
        timeout = scope.launch {
            delay(10 * 60 * 1000L)
            setScreenOn(false)
        }
    }

    private fun release() {
        timeout?.cancel()
        timeout = null
        setScreenOn(false)
    }
}

@Composable
fun ReaderScreenOnSetting(
    preferences: ReaderDisplayPreferences,
    onChange: ((ReaderDisplayPreferences) -> ReaderDisplayPreferences) -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().padding(top = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            Text("Keep screen on", style = MaterialTheme.typography.titleMedium)
            Text(
                "While reading, until 10 minutes without activity.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Switch(
            checked = preferences.keepScreenOnWhileReading,
            onCheckedChange = { on -> onChange { it.copy(keepScreenOnWhileReading = on) } },
        )
    }
}

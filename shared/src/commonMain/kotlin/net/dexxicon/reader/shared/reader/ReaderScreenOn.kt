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
import kotlin.time.TimeSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import net.dexxicon.reader.core.datastore.ReaderDisplayPreferences

/**
 * issue #700 — keeps the screen on while reading, until [TIMEOUT_MILLIS] pass without a touch.
 *
 * [activity] is called for every touch, so it only notes the time: the running timer looks at it
 * when it's due, and [setScreenOn] is called only when the answer changes.
 */
class ReaderScreenOnController(
    private val scope: CoroutineScope,
    private val now: () -> Long = monotonicMillis(),
    private val setScreenOn: (Boolean) -> Unit,
) {
    private var enabled = false
    private var foreground = false
    private var lastActivity = 0L
    private var timer: Job? = null

    fun setEnabled(value: Boolean) {
        if (enabled == value) return
        enabled = value
        if (enabled) activity() else release()
    }

    fun setForeground(value: Boolean) {
        if (foreground == value) return
        foreground = value
        if (foreground) activity() else release()
    }

    fun activity() {
        if (!enabled || !foreground) return
        lastActivity = now()
        if (timer != null) return
        setScreenOn(true)
        timer = scope.launch {
            while (true) {
                val left = lastActivity + TIMEOUT_MILLIS - now()
                if (left <= 0) break
                delay(left)
            }
            timer = null
            setScreenOn(false)
        }
    }

    private fun release() {
        val running = timer ?: return
        timer = null
        running.cancel()
        setScreenOn(false)
    }

    private companion object {
        const val TIMEOUT_MILLIS = 10 * 60 * 1000L
    }
}

private fun monotonicMillis(): () -> Long {
    val start = TimeSource.Monotonic.markNow()
    return { start.elapsedNow().inWholeMilliseconds }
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

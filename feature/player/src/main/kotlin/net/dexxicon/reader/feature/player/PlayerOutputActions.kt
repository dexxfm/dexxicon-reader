package net.dexxicon.reader.feature.player

import android.Manifest
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bluetooth
import androidx.compose.material.icons.filled.Cast
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Headphones
import androidx.compose.material.icons.filled.Speaker
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.mediarouter.app.MediaRouteButton
import com.google.android.gms.cast.framework.CastButtonFactory
import com.google.android.gms.cast.framework.CastContext
import net.dexxicon.reader.core.network.LocalNetworkAccess

/**
 * The player's Android-only top-bar controls (issue #423): Google Cast, and where on this phone
 * the audio comes out. They were lost when Android moved to the shared player screen (#184),
 * which now takes them through its `topBarActions` slot.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PlayerOutputActions(
    /** `AudioDeviceInfo.id` playback is pinned to, or null for the system's own choice. */
    preferredDeviceId: Int?,
    onPickOutput: (Int?) -> Unit,
) {
    CastButton()
    val outputs = rememberAudioOutputs()
    var picking by remember { mutableStateOf(false) }
    val activeId = activeOutputId(outputs, preferredDeviceId)
    IconButton(onClick = { picking = true }) {
        Icon(
            outputs.devices.firstOrNull { it.id == activeId }?.icon ?: Icons.Filled.Speaker,
            contentDescription = "Audio output",
        )
    }
    if (picking) {
        ModalBottomSheet(onDismissRequest = { picking = false }) {
            Column(Modifier.fillMaxWidth().padding(bottom = 24.dp)) {
                Text(
                    "Audio output",
                    Modifier.padding(start = 20.dp, end = 20.dp, bottom = 8.dp),
                    style = MaterialTheme.typography.titleMedium,
                )
                AudioOutputList(outputs, activeId, onPick = { id -> onPickOutput(id); picking = false })
            }
        }
    }
}

/**
 * The framework's own [MediaRouteButton], which opens the standard device chooser and, while
 * casting, the controller dialog. It needs an AppCompat theme and a `FragmentActivity` (see
 * `Theme.Dexxicon` and `ReaderActivity`). Picking a device starts a Cast session, which the
 * playback service hands the book to.
 *
 * On Android 17 it can't see any device before the user allows local network access, so until
 * then a plain button stands in that asks for it, and opens the chooser once it's given.
 */
@Composable
private fun CastButton() {
    val context = LocalContext.current
    val available = remember {
        runCatching {
            CastContext.getSharedInstance(context.applicationContext, ContextCompat.getMainExecutor(context))
        }.isSuccess
    }
    if (!available) return
    var mustAsk by remember { mutableStateOf(LocalNetworkAccess.isMissing(context)) }
    var openChooser by remember { mutableStateOf(false) }
    // It may also be allowed, or taken back, in the phone's settings.
    LifecycleResumeEffect(Unit) {
        mustAsk = LocalNetworkAccess.isMissing(context)
        onPauseOrDispose {}
    }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        mustAsk = !granted
        openChooser = granted
        if (!granted) {
            Toast.makeText(
                context,
                "To cast, allow Nearby devices for Dexxicon Reader in the phone's settings.",
                Toast.LENGTH_LONG,
            ).show()
        }
    }
    if (mustAsk) {
        IconButton(onClick = {
            LocalNetworkAccess.askedThisLaunch = true
            ask.launch(Manifest.permission.ACCESS_LOCAL_NETWORK)
        }) {
            Icon(Icons.Filled.Cast, contentDescription = "Cast")
        }
        return
    }
    // The button's own icon follows the phone's theme; the player's colours follow the app's
    // setting and the book's cover.
    val tint = LocalContentColor.current
    val icon = if (tint.luminance() > 0.5f) {
        androidx.mediarouter.R.drawable.mr_button_dark
    } else {
        androidx.mediarouter.R.drawable.mr_button_light
    }
    AndroidView(
        factory = { ctx ->
            MediaRouteButton(ctx).also { CastButtonFactory.setUpMediaRouteButton(ctx.applicationContext, it) }
        },
        update = { button ->
            if (openChooser) {
                openChooser = false
                button.post { button.performClick() }
            }
            button.setRemoteIndicatorDrawable(
                ContextCompat.getDrawable(button.context, icon)?.mutate()?.apply { setTint(tint.toArgb()) },
            )
        },
        modifier = Modifier.size(48.dp),
    )
}

private data class OutputDevice(
    /** `AudioDeviceInfo.id`, or -1 for the built-in speaker when the system won't name one. */
    val id: Int,
    val label: String,
    val icon: ImageVector,
)

private data class AudioOutputs(
    val devices: List<OutputDevice>,
    /** `AudioDeviceInfo.id` of whatever is playing right now (best effort). */
    val liveRouteId: Int?,
)

/** The row to mark: the pinned device while it's connected, else wherever audio is coming out. */
private fun activeOutputId(outputs: AudioOutputs, preferredDeviceId: Int?): Int? =
    preferredDeviceId?.takeIf { pinned -> outputs.devices.any { it.id == pinned } }
        ?: outputs.liveRouteId

/** The available outputs and the live one, kept up to date as devices come and go. */
@Composable
private fun rememberAudioOutputs(): AudioOutputs {
    val context = LocalContext.current
    val audioManager = remember { context.getSystemService(AudioManager::class.java) }
    var outputs by remember { mutableStateOf(readAudioOutputs(audioManager)) }

    DisposableEffect(audioManager) {
        val am = audioManager ?: return@DisposableEffect onDispose {}
        val callback = object : AudioDeviceCallback() {
            override fun onAudioDevicesAdded(added: Array<out AudioDeviceInfo>?) {
                outputs = readAudioOutputs(am)
            }

            override fun onAudioDevicesRemoved(removed: Array<out AudioDeviceInfo>?) {
                outputs = readAudioOutputs(am)
            }
        }
        am.registerAudioDeviceCallback(callback, Handler(Looper.getMainLooper()))
        onDispose { am.unregisterAudioDeviceCallback(callback) }
    }
    return outputs
}

@Suppress("DEPRECATION") // isBluetoothA2dpOn / isWiredHeadsetOn: still the simplest "which route is live" read
private fun readAudioOutputs(am: AudioManager?): AudioOutputs {
    if (am == null) {
        return AudioOutputs(listOf(OutputDevice(-1, "Phone speaker", Icons.Filled.Speaker)), -1)
    }
    val all = am.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
    fun firstOfType(vararg types: Int) = all.firstOrNull { it.type in types }

    val speaker = firstOfType(AudioDeviceInfo.TYPE_BUILTIN_SPEAKER)
    val devices = mutableListOf(OutputDevice(speaker?.id ?: -1, "Phone speaker", Icons.Filled.Speaker))
    val seenLabels = hashSetOf("Phone speaker")
    // A2DP/BLE devices before SCO so a headset's media profile wins over its call profile
    // (routing media to SCO drops to mono and can fall back to the earpiece).
    for (d in all.sortedBy { if (it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO) 1 else 0 }) {
        val (label, icon) = when (d.type) {
            AudioDeviceInfo.TYPE_BLUETOOTH_A2DP,
            AudioDeviceInfo.TYPE_BLE_HEADSET,
            AudioDeviceInfo.TYPE_BLE_SPEAKER ->
                (d.productName?.toString()?.takeIf { it.isNotBlank() } ?: "Bluetooth") to Icons.Filled.Bluetooth
            AudioDeviceInfo.TYPE_WIRED_HEADPHONES,
            AudioDeviceInfo.TYPE_WIRED_HEADSET ->
                "Wired headphones" to Icons.Filled.Headphones
            AudioDeviceInfo.TYPE_USB_HEADSET,
            AudioDeviceInfo.TYPE_USB_DEVICE ->
                "USB audio" to Icons.Filled.Headphones
            else -> continue
        }
        if (seenLabels.add(label)) devices += OutputDevice(d.id, label, icon)
    }

    val liveRouteId = when {
        am.isBluetoothA2dpOn -> firstOfType(
            AudioDeviceInfo.TYPE_BLUETOOTH_A2DP,
            AudioDeviceInfo.TYPE_BLE_HEADSET,
            AudioDeviceInfo.TYPE_BLE_SPEAKER,
        )?.id
        am.isWiredHeadsetOn -> firstOfType(
            AudioDeviceInfo.TYPE_WIRED_HEADPHONES,
            AudioDeviceInfo.TYPE_WIRED_HEADSET,
            AudioDeviceInfo.TYPE_USB_HEADSET,
            AudioDeviceInfo.TYPE_USB_DEVICE,
        )?.id
        else -> speaker?.id ?: -1
    }
    return AudioOutputs(devices, liveRouteId)
}

@Composable
private fun AudioOutputList(
    outputs: AudioOutputs,
    activeId: Int?,
    onPick: (Int?) -> Unit,
) {
    Column(Modifier.fillMaxWidth()) {
        outputs.devices.forEach { device ->
            val selected = device.id == activeId
            val tint = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
            Row(
                Modifier
                    .fillMaxWidth()
                    // A speaker id of -1 means "system default": pass null to clear the pin.
                    .clickable { onPick(device.id.takeIf { it >= 0 }) }
                    .padding(horizontal = 20.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(device.icon, contentDescription = null, tint = tint)
                Text(
                    device.label,
                    Modifier.weight(1f).padding(start = 16.dp),
                    style = MaterialTheme.typography.bodyLarge,
                    color = tint,
                )
                if (selected) {
                    Icon(Icons.Filled.Check, contentDescription = "Selected", tint = MaterialTheme.colorScheme.primary)
                }
            }
        }
    }
}

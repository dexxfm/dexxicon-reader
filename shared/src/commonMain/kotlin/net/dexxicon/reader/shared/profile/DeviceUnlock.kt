package net.dexxicon.reader.shared.profile

import androidx.compose.runtime.Composable

/** issue #937 — how asking for the device's own screen lock went. */
enum class DeviceUnlockResult { UNLOCKED, CANCELLED, NO_SCREEN_LOCK }

/**
 * issue #937 — the way past a forgotten profile PIN: the device's own screen lock (PIN, pattern,
 * password, fingerprint or face), asked by the system.
 */
fun interface DeviceUnlock {
    fun ask(onResult: (DeviceUnlockResult) -> Unit)
}

@Composable
internal expect fun rememberDeviceUnlock(): DeviceUnlock

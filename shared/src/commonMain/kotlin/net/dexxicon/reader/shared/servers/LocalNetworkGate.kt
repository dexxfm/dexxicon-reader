package net.dexxicon.reader.shared.servers

import androidx.compose.runtime.Composable

/**
 * issue #430 — holds an action that talks to a server until the app may reach that server. On
 * Android 17 a server on the local network needs the user's permission first.
 */
internal fun interface LocalNetworkGate {
    /** Runs [action] once [address] can be reached, or [onRefused] if the user says no. */
    fun run(address: String, onRefused: () -> Unit, action: () -> Unit)
}

@Composable
internal expect fun rememberLocalNetworkGate(): LocalNetworkGate

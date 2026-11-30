package net.dexxicon.reader.shared.servers

import androidx.compose.runtime.Composable

/** iOS puts up its own local network question when a connection first needs it. */
@Composable
internal actual fun rememberLocalNetworkGate(): LocalNetworkGate =
    LocalNetworkGate { _, _, action -> action() }

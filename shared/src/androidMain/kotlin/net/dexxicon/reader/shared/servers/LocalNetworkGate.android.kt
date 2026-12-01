package net.dexxicon.reader.shared.servers

import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.launch
import net.dexxicon.reader.core.network.LocalNetworkAccess

private class Waiting(val onRefused: () -> Unit, val action: () -> Unit)

@Composable
internal actual fun rememberLocalNetworkGate(): LocalNetworkGate {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var waiting by remember { mutableStateOf<Waiting?>(null) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        waiting?.let { if (granted) it.action() else it.onRefused() }
        waiting = null
    }
    return LocalNetworkGate { address, onRefused, action ->
        scope.launch {
            if (LocalNetworkAccess.isMissing(context) && LocalNetworkAccess.isNeededFor(address)) {
                LocalNetworkAccess.askedThisLaunch = true
                waiting = Waiting(onRefused, action)
                ask.launch(Manifest.permission.ACCESS_LOCAL_NETWORK)
            } else {
                action()
            }
        }
    }
}

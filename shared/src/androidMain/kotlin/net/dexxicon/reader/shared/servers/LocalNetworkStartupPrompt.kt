package net.dexxicon.reader.shared.servers

import android.Manifest
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import net.dexxicon.reader.core.network.LocalNetworkAccess

/**
 * issue #430 — for servers saved before the app asked: once a launch, if one of [addresses] is on
 * the local network and Android won't let the app reach it, says so and asks.
 */
@Composable
fun LocalNetworkStartupPrompt(addresses: List<String>) {
    val context = LocalContext.current
    var show by remember { mutableStateOf(false) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        val message = if (granted) {
            "Allowed. Pull down to refresh."
        } else {
            "To reach your server, allow Nearby devices for Dexxicon Reader in the phone's settings."
        }
        Toast.makeText(context, message, Toast.LENGTH_LONG).show()
    }
    LaunchedEffect(addresses) {
        if (!LocalNetworkAccess.askedThisLaunch && LocalNetworkAccess.isMissing(context) &&
            addresses.any { LocalNetworkAccess.isNeededFor(it) }
        ) {
            LocalNetworkAccess.askedThisLaunch = true
            show = true
        }
    }
    if (show) {
        AlertDialog(
            onDismissRequest = { show = false },
            title = { Text("Reach your server") },
            text = {
                Text(
                    "A server you added is on your local network. Android needs you to allow " +
                        "Dexxicon Reader to find nearby devices before it can connect.",
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    show = false
                    ask.launch(Manifest.permission.ACCESS_LOCAL_NETWORK)
                }) { Text("Continue") }
            },
            dismissButton = { TextButton(onClick = { show = false }) { Text("Not now") } },
        )
    }
}

package net.dexxicon.reader.shared.profile

import android.app.Activity
import android.app.KeyguardManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext

@Composable
internal actual fun rememberDeviceUnlock(): DeviceUnlock {
    val context = LocalContext.current
    var waiting by remember { mutableStateOf<((DeviceUnlockResult) -> Unit)?>(null) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        waiting?.invoke(if (result.resultCode == Activity.RESULT_OK) DeviceUnlockResult.UNLOCKED else DeviceUnlockResult.CANCELLED)
        waiting = null
    }
    return remember(context, launcher) {
        DeviceUnlock { onResult ->
            // Deprecated for BiometricPrompt, which can't ask for only the screen lock on Android 10.
            @Suppress("DEPRECATION")
            val ask = context.getSystemService(KeyguardManager::class.java)
                ?.createConfirmDeviceCredentialIntent("Forgot PIN", "Use this device’s screen lock to open the profile.")
            if (ask == null) {
                onResult(DeviceUnlockResult.NO_SCREEN_LOCK)
            } else {
                waiting = onResult
                launcher.launch(ask)
            }
        }
    }
}

package net.dexxicon.reader.shared.profile

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import kotlinx.cinterop.ExperimentalForeignApi
import platform.LocalAuthentication.LAContext
import platform.LocalAuthentication.LAPolicyDeviceOwnerAuthentication
import platform.darwin.dispatch_async
import platform.darwin.dispatch_get_main_queue

/** Face ID or Touch ID, then the passcode: whatever unlocks this iPhone or iPad. */
@OptIn(ExperimentalForeignApi::class)
@Composable
internal actual fun rememberDeviceUnlock(): DeviceUnlock = remember {
    DeviceUnlock { onResult ->
        val context = LAContext()
        if (!context.canEvaluatePolicy(LAPolicyDeviceOwnerAuthentication, error = null)) {
            onResult(DeviceUnlockResult.NO_SCREEN_LOCK)
        } else {
            context.evaluatePolicy(LAPolicyDeviceOwnerAuthentication, localizedReason = "Open the profile without its PIN.") { ok, _ ->
                dispatch_async(dispatch_get_main_queue()) {
                    onResult(if (ok) DeviceUnlockResult.UNLOCKED else DeviceUnlockResult.CANCELLED)
                }
            }
        }
    }
}

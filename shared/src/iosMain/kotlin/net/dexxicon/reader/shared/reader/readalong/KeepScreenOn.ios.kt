package net.dexxicon.reader.shared.reader.readalong

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import platform.UIKit.UIApplication

internal object ScreenOnRequests {
    private val requests = mutableSetOf<Any>()

    fun set(owner: Any, enabled: Boolean) {
        if (enabled) requests.add(owner) else requests.remove(owner)
        UIApplication.sharedApplication.idleTimerDisabled = requests.isNotEmpty()
    }
}

@Composable
actual fun KeepScreenOn(enabled: Boolean) {
    val owner = remember { Any() }
    DisposableEffect(owner, enabled) {
        ScreenOnRequests.set(owner, enabled)
        onDispose { ScreenOnRequests.set(owner, false) }
    }
}

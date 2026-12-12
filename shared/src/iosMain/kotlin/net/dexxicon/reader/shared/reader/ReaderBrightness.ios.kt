package net.dexxicon.reader.shared.reader

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import platform.UIKit.UIScreen

@Composable
internal actual fun rememberReaderBrightness(): ReaderBrightness {
    val controller = remember {
        val screen = UIScreen.mainScreen
        val original = screen.brightness
        object : ReaderBrightness {
            var changed = false

            override fun current(): Float = screen.brightness.toFloat()

            override fun set(value: Float) {
                screen.brightness = value.toDouble()
                changed = true
            }

            fun restore() {
                if (changed) screen.brightness = original
            }
        }
    }
    DisposableEffect(controller) { onDispose { controller.restore() } }
    return controller
}

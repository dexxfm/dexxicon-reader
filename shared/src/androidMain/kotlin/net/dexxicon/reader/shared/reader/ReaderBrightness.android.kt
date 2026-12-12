package net.dexxicon.reader.shared.reader

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.provider.Settings
import android.util.Log
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalView

@Composable
internal actual fun rememberReaderBrightness(): ReaderBrightness {
    val view = LocalView.current
    val controller = remember(view) {
        var context: Context = view.context
        while (context is ContextWrapper && context !is Activity) {
            val base = context.baseContext
            check(base !== context) { "Reader requires an activity window" }
            context = base
        }
        val activity = context as? Activity ?: error("Reader requires an activity window")
        val window = activity.window
        val original = window.attributes.screenBrightness
        object : ReaderBrightness {
            var changed = false

            override fun current(): Float {
                val value = window.attributes.screenBrightness
                if (value >= 0f) return value
                return try {
                    Settings.System.getInt(activity.contentResolver, Settings.System.SCREEN_BRIGHTNESS) / 255f
                } catch (e: Settings.SettingNotFoundException) {
                    Log.w("ReaderBrightness", "System brightness is unavailable; starting at half brightness", e)
                    0.5f
                }
            }

            override fun set(value: Float) {
                window.attributes = window.attributes.apply { screenBrightness = value }
                changed = true
            }

            fun restore() {
                if (changed) {
                    window.attributes = window.attributes.apply { screenBrightness = original }
                }
            }
        }
    }
    DisposableEffect(controller) { onDispose { controller.restore() } }
    return controller
}

package net.dexxicon.reader.shared.reader

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.provider.Settings
import android.util.Log
import android.view.Window
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalView

@Composable
internal actual fun rememberReaderBrightness(enabled: Boolean): ReaderBrightness {
    val view = LocalView.current
    // Saved, so a switch between light and dark (which restarts the reader) keeps the level.
    val chosen = rememberSaveable { mutableStateOf<Float?>(null) }
    val brightness = remember(view) {
        var context: Context = view.context
        while (context is ContextWrapper && context !is Activity) {
            val base = context.baseContext
            check(base !== context) { "Reader requires an activity window" }
            context = base
        }
        WindowBrightness(context as? Activity ?: error("Reader requires an activity window"), chosen)
    }
    DisposableEffect(brightness, enabled) {
        if (enabled) brightness.showChosen() else brightness.forget()
        onDispose { brightness.restore() }
    }
    return brightness
}

private class WindowBrightness(
    private val activity: Activity,
    private val chosen: MutableState<Float?>,
) : ReaderBrightness {
    private val window: Window = activity.window
    private val original = window.attributes.screenBrightness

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
        chosen.value = value
        show(value)
    }

    fun showChosen() {
        chosen.value?.let(::show)
    }

    fun restore() {
        if (chosen.value != null) show(original)
    }

    fun forget() {
        restore()
        chosen.value = null
    }

    private fun show(value: Float) {
        window.attributes = window.attributes.apply { screenBrightness = value }
    }
}

@Composable
internal actual fun Modifier.readerBrightnessGesture(brightness: ReaderBrightness, enabled: Boolean): Modifier {
    if (!enabled) return this
    return pointerInput(brightness) {
        awaitEachGesture {
            val first = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            val second = awaitSecondFinger(first) ?: return@awaitEachGesture
            val firstFrom = first.position
            val secondFrom = second.position
            if (size.height <= 0 || !startsOnBrightnessSide(firstFrom, secondFrom, size.width.toFloat())) {
                return@awaitEachGesture
            }
            var start: Float? = null
            while (true) {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                val one = event.changes.firstOrNull { it.id == first.id && it.pressed }
                val two = event.changes.firstOrNull { it.id == second.id && it.pressed }
                if (one == null || two == null || event.changes.count { it.pressed } > 2) {
                    if (start == null) return@awaitEachGesture
                    // The drag is over. The page doesn't get what's left of the touch.
                    event.changes.forEach { it.consume() }
                    if (event.changes.none { it.pressed }) return@awaitEachGesture
                    continue
                }
                if (start == null) {
                    when (
                        twoFingerDrag(firstFrom, secondFrom, one.position, two.position, viewConfiguration.touchSlop)
                    ) {
                        TwoFingerDrag.UNDECIDED -> continue
                        TwoFingerDrag.SOMETHING_ELSE -> return@awaitEachGesture
                        TwoFingerDrag.BRIGHTNESS -> start = brightness.current()
                    }
                }
                val moved = ((one.position - firstFrom) + (two.position - secondFrom)) / 2f
                brightness.set(brightnessAfterDrag(start, moved.y, size.height.toFloat()))
                event.changes.forEach { it.consume() }
            }
        }
    }
}

/** The second of two fingers, or null when the [first] lifts or is already on the move (turning a page). */
private suspend fun AwaitPointerEventScope.awaitSecondFinger(first: PointerInputChange): PointerInputChange? {
    while (true) {
        val pressed = awaitPointerEvent(PointerEventPass.Initial).changes.filter { it.pressed }
        val one = pressed.firstOrNull { it.id == first.id } ?: return null
        if ((one.position - first.position).getDistance() > viewConfiguration.touchSlop) return null
        if (pressed.size > 1) return pressed.first { it.id != first.id }.takeIf { pressed.size == 2 }
    }
}

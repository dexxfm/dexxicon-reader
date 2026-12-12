package net.dexxicon.reader.shared.reader

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import kotlin.math.abs

internal interface ReaderBrightness {
    fun current(): Float
    fun set(value: Float)
}

@Composable
internal expect fun rememberReaderBrightness(): ReaderBrightness

internal fun brightnessAfterDrag(start: Float, verticalDistance: Float, height: Float): Float =
    (start - verticalDistance / height).coerceIn(0.01f, 1f)

internal fun Modifier.readerBrightnessGesture(brightness: ReaderBrightness): Modifier = pointerInput(brightness) {
    val edgeWidth = 32.dp.toPx()
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
        if (down.position.x > edgeWidth || size.height <= 0) return@awaitEachGesture
        var dragging = false
        var startBrightness = 0f
        while (true) {
            val event = awaitPointerEvent(PointerEventPass.Initial)
            val change = event.changes.firstOrNull { it.id == down.id } ?: break
            if (!change.pressed || event.changes.count { it.pressed } > 1) break
            val delta = change.position - down.position
            if (!dragging) {
                if (abs(delta.x) > viewConfiguration.touchSlop && abs(delta.x) >= abs(delta.y)) break
                if (abs(delta.y) > viewConfiguration.touchSlop && abs(delta.y) > abs(delta.x)) {
                    startBrightness = brightness.current()
                    dragging = true
                }
            }
            if (dragging) {
                brightness.set(brightnessAfterDrag(startBrightness, delta.y, size.height.toFloat()))
                change.consume()
            }
        }
    }
}

package net.dexxicon.reader.core.designsystem.component

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.changedToUp
import androidx.compose.ui.input.pointer.isOutOfBounds

/**
 * issue #854 — taps and double taps, like Compose's `detectTapGestures`, except that a finger
 * that moves past the touch slop before it lifts is a drag, never a tap.
 *
 * `detectTapGestures` only gives up on a tap when something else consumes the drag. On a page
 * whose drags can go unclaimed (a drag too steep to curl the page, or one nothing else wanted) it
 * reported the drag as a tap where the finger lifted, and a drag ending in the middle of the page
 * showed or hid the reader's controls.
 *
 * [onTap] and [onDoubleTap] get where the finger lifted. With a double-tap handler a tap waits
 * the double-tap time first, as with `detectTapGestures` — except where [tapsAtOnce] (issue #924):
 * there a tap is reported as the finger lifts, and two quick taps are two taps.
 */
suspend fun PointerInputScope.detectStillTaps(
    onTap: (Offset) -> Unit,
    onDoubleTap: ((Offset) -> Unit)? = null,
    tapsAtOnce: (Offset) -> Boolean = { false },
) {
    awaitEachGesture {
        val down = awaitFirstDown()
        val up = awaitStillUp(down) ?: return@awaitEachGesture
        up.consume()
        if (onDoubleTap == null || tapsAtOnce(up.position)) {
            onTap(up.position)
            return@awaitEachGesture
        }
        val second = withTimeoutOrNull(viewConfiguration.doubleTapTimeoutMillis) {
            val earliest = up.uptimeMillis + viewConfiguration.doubleTapMinTimeMillis
            var next: PointerInputChange
            do {
                next = awaitFirstDown()
            } while (next.uptimeMillis < earliest)
            next
        }
        if (second == null) {
            onTap(up.position)
            return@awaitEachGesture
        }
        val secondUp = awaitStillUp(second) ?: return@awaitEachGesture
        secondUp.consume()
        onDoubleTap(secondUp.position)
    }
}

/**
 * The finger that went [down] lifting without having moved past the touch slop, or null when it
 * moved further, left the area, or something else took the gesture (consumed it).
 */
private suspend fun AwaitPointerEventScope.awaitStillUp(down: PointerInputChange): PointerInputChange? {
    val slop = viewConfiguration.touchSlop
    while (true) {
        val event = awaitPointerEvent()
        val change = event.changes.firstOrNull { it.id == down.id } ?: return null
        val moved = change.position - down.position
        // A quick flick can come as a down and an up with all its travel in the up: check it too.
        if (movedPastSlop(moved.x, moved.y, slop)) return null
        if (event.changes.all { it.changedToUp() }) return change
        if (event.changes.any { it.isConsumed || it.isOutOfBounds(size, extendedTouchPadding) }) return null
        // Something drawn above may take it on the last pass.
        val check = awaitPointerEvent(PointerEventPass.Final)
        if (check.changes.any { it.isConsumed }) return null
    }
}

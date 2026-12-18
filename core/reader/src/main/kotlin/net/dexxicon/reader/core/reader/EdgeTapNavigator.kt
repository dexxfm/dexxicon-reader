package net.dexxicon.reader.core.reader

import net.dexxicon.reader.core.datastore.ReaderTapZone
import org.readium.r2.navigator.OverflowableNavigator
import org.readium.r2.navigator.input.DragEvent
import org.readium.r2.navigator.input.InputListener
import org.readium.r2.navigator.input.TapEvent
import kotlin.math.abs

/**
 * Page-turn gestures for a Readium navigator:
 *
 *  - **Tap** near the left/right edge → previous/next page; tap in the middle → [onCenterTap]
 *    (toggles the reader chrome). When [enabled] is false every tap is a centre tap so the
 *    reader's own controls still work.
 *  - **Horizontal swipe** → previous/next page. Readium consumes horizontal drags itself in
 *    paginated mode, so this only takes effect where it otherwise wouldn't (e.g. vertical
 *    scroll mode), giving a consistent left/right page turn in every layout.
 *
 * [OverflowableNavigator.goForward]/[goBackward][OverflowableNavigator.goBackward] decide +1
 * vs -1 from the *system locale's* layout direction, not the book's own reading direction —
 * so for a manga read right-to-left on an otherwise LTR device, calling the "correct" method
 * for the edge tapped would still turn pages the wrong way. [rightToLeft] flips which edge
 * (and swipe direction) maps to which call, independent of the system locale.
 */
class EdgeTapNavigator(
    private val navigator: OverflowableNavigator,
    private val viewWidth: () -> Int,
    private val onCenterTap: () -> Unit,
    private val enabled: () -> Boolean,
    private val rightToLeft: () -> Boolean = { false },
    /**
     * issue #583 — after each forward turn, with what [OverflowableNavigator.goForward] said.
     * Reflowable EPUBs say true even on the last page, so the caller checks the page moved.
     */
    private val onForward: (turned: Boolean) -> Unit = {},
    /** issue #613 — whether a turn slides (false: "Instant", the next page appears without it). */
    private val animated: () -> Boolean = { true },
    /**
     * issue #699 — how far across the screen a tap at [x] on the page's view is, from 0 to 1. The
     * view can be narrower than the screen (margins, or a page drawn smaller between the reader's
     * controls), and its edges aren't the screen's then.
     */
    private val tapPosition: (x: Float, viewWidth: Int) -> Float = { x, viewWidth -> x / viewWidth },
    /**
     * issue #805 — turns the page with a curl instead, when page turns curl: true when it took
     * the turn, false to turn as before.
     */
    private val curlTurn: (forward: Boolean) -> Boolean = { false },
) : InputListener {

    private fun turnForward(): Boolean {
        if (curlTurn(true)) return true
        onForward(navigator.goForward(animated()))
        return true
    }

    private fun turnBackward(): Boolean = curlTurn(false) || navigator.goBackward(animated())

    override fun onTap(event: TapEvent): Boolean {
        val width = viewWidth().takeIf { it > 0 }
        if (!enabled() || width == null) {
            onCenterTap()
            return true
        }
        val rtl = rightToLeft()
        return when (ReaderTapZone.at(tapPosition(event.point.x, width))) {
            ReaderTapZone.LEFT -> if (rtl) turnForward() else turnBackward()
            ReaderTapZone.RIGHT -> if (rtl) turnBackward() else turnForward()
            ReaderTapZone.MIDDLE -> {
                onCenterTap()
                true
            }
        }
    }

    override fun onDrag(event: DragEvent): Boolean {
        if (event.type != DragEvent.Type.End) return false
        // In paginated mode the navigator turns pages on a swipe itself; only step in for
        // vertical-scroll layouts, where a horizontal swipe would otherwise do nothing.
        if (!navigator.overflow.value.scroll) return false
        val width = viewWidth().takeIf { it > 0 } ?: return false
        val dx = event.offset.x
        val dy = event.offset.y
        if (abs(dx) < width * SWIPE_FRACTION || abs(dx) < abs(dy) * 1.5f) return false
        val forward = dx < 0
        val rtl = rightToLeft()
        return if (forward != rtl) turnForward() else turnBackward()
    }

    private companion object {
        const val SWIPE_FRACTION = 0.18f
    }
}

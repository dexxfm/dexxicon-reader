package net.dexxicon.reader.shared.reader.curl

/**
 * issue #856 — where a finger can take hold of the page for a curl, over a native page view (the
 * iPhone's EPUB and PDF readers):
 *
 * - on the page view itself, or
 * - on the paper round it ([onPaper]: inside the page area, off the page view) when the reader's
 *   own hit test sent the finger to the page's margins ([marginHeld]): the margins' tap and swipe
 *   areas. Anything drawn over the page there (the toolbar, the slider, the settings, a pill, a
 *   sheet) takes the finger instead, so a drag that starts on a control is the control's.
 *
 * Asked once the finger has moved far enough to be a drag, when the margins already know whether
 * they have it. The same rule holds with the reader's controls showing or hidden.
 */
fun curlGrabTakes(onPageView: Boolean, onPaper: Boolean, marginHeld: Boolean): Boolean =
    onPageView || (onPaper && marginHeld)

/**
 * issue #856 — the fingers held down on the page's margins (their tap and swipe areas), counted
 * as each comes down and lifts, so [held] stays true while any of them is still down.
 */
class CurlMarginHold {
    private var fingers = 0

    val held: Boolean get() = fingers > 0

    /** A finger came down on a margin ([down]), or lifted or was taken away (not [down]). */
    fun update(down: Boolean) {
        fingers = if (down) fingers + 1 else (fingers - 1).coerceAtLeast(0)
    }
}

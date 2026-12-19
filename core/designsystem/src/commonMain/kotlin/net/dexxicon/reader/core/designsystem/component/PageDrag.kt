package net.dexxicon.reader.core.designsystem.component

import kotlin.math.abs

/**
 * issue #854 — what one finger's drag on a page is, from how far it has come since it went down.
 * Shared by every reader that curls its pages (comics, PDF and EPUB, on Android and iOS), so a
 * drag reads the same everywhere.
 */
enum class PageDrag {
    /** Still within the touch slop: it may yet be a tap, or a drag either way. */
    UNDECIDED,

    /** Past the slop and sideways enough to turn the page, even when it slants (a corner pulled up or down). */
    TURN,

    /** Past the slop but too steep to turn the page: scrolling or panning, left to the page. */
    OTHER,
}

/**
 * issue #854 — the steepest a drag can run and still curl the page: tan(60°), so anything up to
 * 60° from level turns it, and only a drag within 30° of straight up or down is left to the page.
 * A finger pulling a page's corner moves up or down about as much as sideways, and that used to
 * be refused (it needed 1.0 to 1.4 times more sideways than up or down).
 */
const val CURL_DRAG_STEEPNESS = 1.7320508f

/**
 * issue #854 — whether a finger that has come ([dx], [dy]) since it went down has moved past
 * [slop] in any direction. Once it has, the touch is a drag, never a tap.
 */
fun movedPastSlop(dx: Float, dy: Float, slop: Float): Boolean = dx * dx + dy * dy > slop * slop

/**
 * issue #854 — what a drag that has come ([dx], [dy]) is: undecided until it has moved past
 * [slop] in any direction, then a page turn when it runs no steeper than [steepness] (how many
 * times more up or down than sideways it may go), else something for the page itself.
 */
fun pageDrag(dx: Float, dy: Float, slop: Float, steepness: Float = CURL_DRAG_STEEPNESS): PageDrag = when {
    !movedPastSlop(dx, dy, slop) -> PageDrag.UNDECIDED
    dx != 0f && abs(dy) <= abs(dx) * steepness -> PageDrag.TURN
    else -> PageDrag.OTHER
}

package net.dexxicon.reader.shared.reader.curl

import androidx.compose.ui.geometry.Rect
import kotlin.math.abs
import net.dexxicon.reader.core.designsystem.component.CURL_DRAG_STEEPNESS
import net.dexxicon.reader.core.designsystem.component.curlCompletes

/**
 * issue #805 — Curl over a reader whose page is drawn by a native view (Readium's PDF and EPUB
 * navigators on iPhone and iPad). The curl is drawn from two stills of the whole page area: the
 * earlier one (the page, or two-page spread, that comes first in the book) and the later one.
 * Going forward the earlier still is the page being read; going back it's the page before.
 *
 * - A single page turns whole: the earlier still is the front, the later one lies under it, and
 *   the back of the paper shows the front through it.
 * - Two pages side by side: the page on the free-edge side of the spine turns over it, the next
 *   spread's facing page printed on its back. The page on the other side of the spine stays where
 *   it is until the turned page lands on it, so it's drawn from the earlier still over the later one.
 */
internal data class StillCurlLayout(
    /** The part of the page area that turns. */
    val page: Rect,
    /** The free edge is on the right (left-to-right books). */
    val freeEdgeRight: Boolean,
    /** Two pages side by side: the turning page lands in view on the other side of the spine. */
    val spread: Boolean,
    /** Two pages: the half of the earlier still that stays put until the turned page lands on it. */
    val staying: Rect?,
)

/**
 * issue #805 — what turns in a page area [sheet] whose spine (two pages side by side, [spread])
 * is at [spineX]. Right-to-left books ([rtl]) turn from the left.
 */
internal fun stillCurlLayout(sheet: Rect, spineX: Float, spread: Boolean, rtl: Boolean): StillCurlLayout {
    if (!spread || spineX <= sheet.left || spineX >= sheet.right) {
        return StillCurlLayout(sheet, freeEdgeRight = !rtl, spread = false, staying = null)
    }
    val left = Rect(sheet.left, sheet.top, spineX, sheet.bottom)
    val right = Rect(spineX, sheet.top, sheet.right, sheet.bottom)
    return if (rtl) {
        StillCurlLayout(left, freeEdgeRight = false, spread = true, staying = right)
    } else {
        StillCurlLayout(right, freeEdgeRight = true, spread = true, staying = left)
    }
}

/**
 * issue #813 — the sheet the curl turns: the page's own rectangle on screen ([page]) when the view
 * shows it smaller than its box (a PDF page letterboxed in grey), so the corner that lifts is the
 * page's and the grey round it stays still; the whole page area ([area]) when there's no page
 * rectangle, or it's empty. The page is kept inside the area.
 */
internal fun stillCurlSheet(area: Rect, page: Rect?): Rect {
    if (page == null) return area
    val inside = page.intersect(area)
    return if (inside.width < 1f || inside.height < 1f) area else inside
}

/**
 * issue #813 — where the spine is: between the two pages of a spread ([pageSpine], from the view),
 * else the middle of the view ([boxWidth]).
 */
internal fun stillCurlSpine(pageSpine: Float?, boxWidth: Float): Float = pageSpine ?: (boxWidth / 2f)

/** issue #805 — a turn starts on a flick this fast, in points (iOS) a second: the comic reader's. */
const val PAGE_CURL_FLICK_POINTS = 450f

/** issue #805 — and only once the finger has come this far, in points. */
const val PAGE_CURL_FLICK_MIN_POINTS = 16f

/** A finger held still this long before it moves is choosing text, not turning the page. */
private const val PAGE_CURL_HOLD_SECONDS = 0.35

/**
 * issue #805 — whether a pan on a native page turns it with a curl: sideways enough ([dx], [dy]:
 * how far it has moved; issue #854: up to 60° from level, so a corner pulled up or down turns it
 * too, as on Android, [CURL_DRAG_STEEPNESS]), started straight away rather than after the finger
 * was held still ([heldSeconds]: a long press chooses text), with no text selected and the page
 * not zoomed in. Anything else is left to the page view itself. UIKit starts the pan only once the
 * finger has moved past its own slop.
 */
fun pageCurlPanBegins(dx: Double, dy: Double, heldSeconds: Double, selecting: Boolean, zoomed: Boolean): Boolean =
    !selecting && !zoomed && heldSeconds < PAGE_CURL_HOLD_SECONDS && abs(dx) > 0.0 && abs(dy) <= abs(dx) * CURL_DRAG_STEEPNESS

/**
 * issue #805 — whether a drag would have turned the page, for a turn there was no page for (the
 * end of the book): [along] is how far the finger came towards the turn and [velocity] how fast
 * it was going that way, both in points, on a page [pageWidth] points wide. The same rule as the
 * curl itself ([curlCompletes]).
 */
fun pageCurlWouldTurn(along: Double, velocity: Double, pageWidth: Double): Boolean {
    val width = pageWidth.coerceAtLeast(1.0)
    return curlCompletes(
        travel = (along / width).toFloat(),
        velocity = velocity.toFloat(),
        flickVelocity = PAGE_CURL_FLICK_POINTS,
        minFlickTravel = (PAGE_CURL_FLICK_MIN_POINTS / width).toFloat(),
    )
}

/**
 * issue #805 — which way a page view went when something other than a finger moved it (Read
 * aloud, Read along): 1 forward, -1 back, 0 when it stayed on the same page. [before] and [after]
 * are where in the book it was, from 0 to 1; [moved] whether it's showing another place at all.
 */
fun pageCurlMoveDirection(before: Double?, after: Double?, moved: Boolean): Int = when {
    !moved -> 0
    before == null || after == null -> 1
    after < before -> -1
    else -> 1
}

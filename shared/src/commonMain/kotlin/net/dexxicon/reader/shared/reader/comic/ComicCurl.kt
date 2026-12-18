package net.dexxicon.reader.shared.reader.comic

import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import kotlin.math.roundToInt

/** issue #805 — something drawn at [rect] on screen: a comic page, for a curl. */
internal data class Placed<T>(val item: T, val rect: Rect)

/**
 * issue #805 — what a curl between two comic spreads draws. [page] is the paper that turns, with
 * its free edge on the right ([freeEdgeRight]) or, for manga, the left; [front] is what's printed
 * on it, [back] what's printed on its back where it lands once turned over (null: the front
 * shows through), and [under] what it uncovers.
 */
internal data class CurlLayout<T>(
    val page: Rect,
    val freeEdgeRight: Boolean,
    val front: List<Placed<T>>,
    val back: Placed<T>?,
    val under: List<Placed<T>>,
)

/**
 * issue #805 — lays out a curl from the spread showing ([from], its pages left to right as drawn)
 * to the one before or after it ([to]).
 *
 * Going forward the spread showing turns; going back the spread before is laid back down over
 * it. Between two two-page spreads only one page turns, over the spine like a real book: the
 * right page (the left for manga), with the next spread's other page printed on its back, and
 * the page beside it stays until the turning page covers it. Otherwise (one page, or a wide page
 * on its own) the whole spread turns, on a sheet as big as both spreads' pages so nothing jumps.
 */
internal fun <T> comicCurlLayout(
    forward: Boolean,
    rightToLeft: Boolean,
    viewport: Size,
    from: List<Placed<T>>,
    to: List<Placed<T>>,
): CurlLayout<T> {
    val freeEdgeRight = !rightToLeft
    val turning = if (forward) from else to
    val uncovered = if (forward) to else from
    if (turning.size == 2 && uncovered.size == 2) {
        val side = if (freeEdgeRight) 1 else 0
        val other = 1 - side
        val page = turning[side].rect
        val spine = if (freeEdgeRight) page.left else page.right
        val landing = Rect(2f * spine - page.right, page.top, 2f * spine - page.left, page.bottom)
        return CurlLayout(
            page = page,
            freeEdgeRight = freeEdgeRight,
            front = listOf(turning[side]),
            back = Placed(uncovered[other].item, landing),
            under = listOf(turning[other], uncovered[side]),
        )
    }
    val screen = Rect(0f, 0f, viewport.width, viewport.height)
    val sheet = (turning + uncovered).map { it.rect }.reduce { a, b -> a.union(b) }.intersect(screen)
    return CurlLayout(
        page = if (sheet.isEmpty) screen else sheet,
        freeEdgeRight = freeEdgeRight,
        front = turning,
        back = null,
        under = uncovered,
    )
}

private fun Rect.union(other: Rect) = Rect(
    minOf(left, other.left),
    minOf(top, other.top),
    maxOf(right, other.right),
    maxOf(bottom, other.bottom),
)

/**
 * issue #805 — [CurlLayout] made ready to draw: the pictures, on the reader's [backdrop] (it
 * covers the pager while the curl is drawn).
 */
internal class CurlPlan(layout: CurlLayout<ImageBitmap>, backdrop: Color) {
    val page = layout.page
    val freeEdgeRight = layout.freeEdgeRight
    val front: DrawScope.() -> Unit = { for (i in layout.front.indices) drawPlaced(layout.front[i]) }
    val back: (DrawScope.() -> Unit)? = layout.back?.let { placed -> { drawPlaced(placed) } }
    val under: DrawScope.() -> Unit = {
        drawRect(backdrop)
        for (i in layout.under.indices) drawPlaced(layout.under[i])
    }
}

internal fun comicCurlPlan(
    forward: Boolean,
    rightToLeft: Boolean,
    viewport: Size,
    from: List<Placed<ImageBitmap>>,
    to: List<Placed<ImageBitmap>>,
    backdrop: Color,
): CurlPlan = CurlPlan(comicCurlLayout(forward, rightToLeft, viewport, from, to), backdrop)

/** Draws a page the way the pager does ([SpreadSurface]), so the curl starts and lands on the same pixels. */
private fun DrawScope.drawPlaced(placed: Placed<ImageBitmap>) {
    val image = placed.item
    val rect = placed.rect
    val left = rect.left.roundToInt()
    val top = rect.top.roundToInt()
    drawImage(
        image = image,
        srcOffset = IntOffset.Zero,
        srcSize = IntSize(image.width, image.height),
        dstOffset = IntOffset(left, top),
        dstSize = IntSize(rect.right.roundToInt() - left, rect.bottom.roundToInt() - top),
        filterQuality = FilterQuality.Medium,
    )
}

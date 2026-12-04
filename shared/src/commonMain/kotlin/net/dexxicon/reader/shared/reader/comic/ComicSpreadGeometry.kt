package net.dexxicon.reader.shared.reader.comic

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size

/**
 * Where a spread's pages are drawn (issue #464): its whole content — every page side by side,
 * all the same height — at [scale] times its fitted size, with its top-left corner at
 * ([left], [top]) in the viewport. Pinch, pan, double-tap and Smart zoom all move this one
 * transform, so both pages of a spread always zoom and pan together.
 */
data class SpreadTransform(val scale: Float, val left: Float, val top: Float) {
    fun drawnRect(base: Rect): Rect = Rect(left, top, left + base.width * scale, top + base.height * scale)
}

/** A page's width / height before its image has loaded: ISO paper, close to most comics. */
const val DEFAULT_PAGE_ASPECT = 0.7071f

/** How far past its fitted size a spread can be pinched. */
const val MAX_SPREAD_ZOOM = 4f

/** How far a double-tap zooms in. */
const val DOUBLE_TAP_ZOOM = 2.5f

private const val EPSILON = 0.5f

/**
 * The spread's fitted rectangle in a [viewport]: pages of [aspects] (width / height, in the
 * order they're drawn, left to right) side by side at one shared height.
 *
 * Fit-to-page contains the whole spread, centred. Fit-to-width fills the width; a page taller
 * than the screen then starts at its top and scrolls, and a shorter one is centred.
 */
fun spreadBaseRect(viewport: Size, aspects: List<Float>, fitWidth: Boolean): Rect {
    if (viewport.width <= 0f || viewport.height <= 0f || aspects.isEmpty()) return Rect.Zero
    val contentAspect = aspects.sumOf { it.coerceAtLeast(0.01f).toDouble() }.toFloat()
    if (fitWidth) {
        val width = viewport.width
        val height = width / contentAspect
        val top = if (height > viewport.height) 0f else (viewport.height - height) / 2f
        return Rect(0f, top, width, top + height)
    }
    val height = minOf(viewport.height, viewport.width / contentAspect)
    val width = height * contentAspect
    val left = (viewport.width - width) / 2f
    val top = (viewport.height - height) / 2f
    return Rect(left, top, left + width, top + height)
}

/** Each page's share of [content] (a spread's drawn or fitted rectangle), left to right. */
fun spreadPageRects(content: Rect, aspects: List<Float>): List<Rect> {
    val total = aspects.sumOf { it.coerceAtLeast(0.01f).toDouble() }.toFloat()
    if (total <= 0f) return emptyList()
    var x = content.left
    return aspects.map { aspect ->
        val width = content.width * aspect.coerceAtLeast(0.01f) / total
        Rect(x, content.top, x + width, content.bottom).also { x += width }
    }
}

/** The transform that shows the spread at its fitted size. */
fun identityTransform(base: Rect): SpreadTransform = SpreadTransform(1f, base.left, base.top)

/**
 * Keeps the content on screen: along each axis, content larger than the viewport may pan only
 * until its edge meets the viewport's edge, and content that fits is centred — except that a
 * fit-to-width page taller than the screen keeps its own position within that range.
 */
fun SpreadTransform.clamped(base: Rect, viewport: Size): SpreadTransform {
    val s = scale.coerceIn(1f, MAX_SPREAD_ZOOM)
    val width = base.width * s
    val height = base.height * s
    val x = if (width <= viewport.width + EPSILON) (viewport.width - width) / 2f else left.coerceIn(viewport.width - width, 0f)
    val y = if (height <= viewport.height + EPSILON) (viewport.height - height) / 2f else top.coerceIn(viewport.height - height, 0f)
    return SpreadTransform(s, x, y)
}

/** Zooms by [factor] keeping the content point under [focus] still, then clamps. */
fun SpreadTransform.zoomedAbout(factor: Float, focus: Offset, base: Rect, viewport: Size): SpreadTransform {
    val newScale = (scale * factor).coerceIn(1f, MAX_SPREAD_ZOOM)
    val ratio = newScale / scale
    return SpreadTransform(
        scale = newScale,
        left = focus.x - (focus.x - left) * ratio,
        top = focus.y - (focus.y - top) * ratio,
    ).clamped(base, viewport)
}

/** Moves the content by ([dx], [dy]), then clamps. */
fun SpreadTransform.pannedBy(dx: Float, dy: Float, base: Rect, viewport: Size): SpreadTransform =
    copy(left = left + dx, top = top + dy).clamped(base, viewport)

/** Whether a horizontal drag of [dx] would move the content — false once it's at that edge
 * (or fits the width), which is when a swipe should turn the page instead. */
fun SpreadTransform.canPanHorizontally(dx: Float, base: Rect, viewport: Size): Boolean {
    val rect = drawnRect(base)
    if (rect.width <= viewport.width + EPSILON) return false
    return if (dx > 0f) rect.left < -EPSILON else rect.right > viewport.width + EPSILON
}

/** Whether there's anything to scroll vertically: content taller than the viewport. */
fun SpreadTransform.overflowsVertically(base: Rect, viewport: Size): Boolean =
    base.height * scale > viewport.height + EPSILON

/** Whether the spread is zoomed past its fitted size. */
val SpreadTransform.isZoomed: Boolean get() = scale > 1.01f

/**
 * A double-tap: back to the fitted size when zoomed in, otherwise [DOUBLE_TAP_ZOOM] times in,
 * centred on the tapped point.
 */
fun SpreadTransform.doubleTapped(at: Offset, base: Rect, viewport: Size): SpreadTransform =
    if (isZoomed) {
        identityTransform(base).clamped(base, viewport)
    } else {
        zoomedAbout(DOUBLE_TAP_ZOOM, at, base, viewport)
    }

/**
 * Frames a [target] — given as fractions (0..1) of the whole spread's content — in the middle
 * of the [viewport], as large as fits with a small margin, up to 3x (Smart zoom's panel view).
 * Clamped, so a panel at the page's edge sits against the screen's edge rather than leaving
 * empty space beside it.
 */
fun frameTransform(target: Rect, base: Rect, viewport: Size): SpreadTransform {
    val targetWidth = target.width * base.width
    val targetHeight = target.height * base.height
    if (targetWidth <= 0f || targetHeight <= 0f) return identityTransform(base).clamped(base, viewport)
    val scale = (minOf(viewport.width / targetWidth, viewport.height / targetHeight) * PANEL_MARGIN).coerceIn(1f, MAX_PANEL_ZOOM)
    val centerX = target.center.x * base.width * scale
    val centerY = target.center.y * base.height * scale
    return SpreadTransform(scale, viewport.width / 2f - centerX, viewport.height / 2f - centerY).clamped(base, viewport)
}

private const val PANEL_MARGIN = 0.94f
private const val MAX_PANEL_ZOOM = 3f

/**
 * Which of a spread's [panels] (fractions of the whole spread, as [spreadPanels] gives them) is
 * under [point] on screen, with the spread drawn at [drawn] — or -1 for none (a gutter, the
 * margin, off the page). Where panels overlap, the smallest wins: it's the one being pointed at.
 */
fun panelAt(point: Offset, panels: List<Rect>, drawn: Rect): Int {
    if (drawn.width <= 0f || drawn.height <= 0f) return -1
    val at = Offset((point.x - drawn.left) / drawn.width, (point.y - drawn.top) / drawn.height)
    return panels.indices
        .filter { panels[it].contains(at) }
        .minByOrNull { panels[it].width * panels[it].height }
        ?: -1
}

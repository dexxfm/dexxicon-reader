package net.dexxicon.reader.shared.reader.epub

/**
 * issue #699 — how the book's page is drawn while the reader's controls show: the finished page,
 * made smaller to fit between them. The same text stays on the page, only smaller; with the
 * controls hidden it fills the screen again. (Laying the page out for the smaller space instead
 * would split the book up into other pages, and the reader would land on other text.)
 *
 * The page's view is scaled about its own top left corner by [scale], then moved by [left] and
 * [top] (dp on Android, points on iOS).
 */
data class EpubPageZoom(val scale: Float = 1f, val left: Float = 0f, val top: Float = 0f) {
    companion object {
        val None = EpubPageZoom()
    }
}

/** However little room there is, the page doesn't get smaller than this. */
private const val MIN_PAGE_ZOOM = 0.3f

/**
 * The zoom for a page of [width] by [height], margins included, with [coveredTop] and
 * [coveredBottom] of it under controls. [geometry] holds the margins the page's view sits inside.
 */
fun epubPageZoom(
    geometry: EpubMarginGeometry,
    width: Float,
    height: Float,
    coveredTop: Float,
    coveredBottom: Float,
): EpubPageZoom {
    val top = coveredTop.coerceAtLeast(0f)
    val bottom = coveredBottom.coerceAtLeast(0f)
    if (height <= 0f || (top == 0f && bottom == 0f)) return EpubPageZoom.None
    val scale = ((height - top - bottom) / height).coerceIn(MIN_PAGE_ZOOM, 1f)
    return EpubPageZoom(
        scale = scale,
        left = (1f - scale) * (width / 2f - geometry.left),
        top = top - (1f - scale) * geometry.top,
    )
}

/** Between the last line of text and the small player, in dp. */
private const val PILL_GAP = 8f

/**
 * issue #715 — the zoom while the controls are hidden and the small narration player starts
 * [pillTop] down the page. The player may lie over the empty space under the text (the page's
 * margin, and [underText] more), so the page only gets as much smaller as it takes to lift the
 * last line clear of it.
 */
fun epubPageZoomAbovePill(
    geometry: EpubMarginGeometry,
    width: Float,
    height: Float,
    pillTop: Float,
    underText: Float = 0f,
): EpubPageZoom {
    val textBottom = height - geometry.bottom - underText
    val free = pillTop - PILL_GAP
    if (textBottom <= 0f || free >= textBottom) return EpubPageZoom.None
    return epubPageZoom(geometry, width, height, coveredTop = 0f, coveredBottom = height * (1f - free / textBottom))
}

/**
 * How far across the reader a tap is, from 0 to 1, for its tap zones. The tap is at [x] on the
 * page's view, which is [viewWidth] wide before [zoom] and sits inside the page's margins; both
 * are in px, at [density] px to a dp.
 */
fun epubTapPosition(
    geometry: EpubMarginGeometry,
    zoom: EpubPageZoom,
    x: Float,
    viewWidth: Float,
    density: Float = 1f,
): Float {
    val width = viewWidth + (geometry.left + geometry.right) * density
    return if (width <= 0f) 0.5f else ((geometry.left + zoom.left) * density + x * zoom.scale) / width
}

/** The space around the page's view once it is drawn at [zoom]: where the margin taps are. */
fun EpubMarginGeometry.zoomed(zoom: EpubPageZoom, width: Float, height: Float): EpubMarginGeometry {
    if (zoom == EpubPageZoom.None) return this
    val newLeft = left + zoom.left
    val newTop = top + zoom.top
    return copy(
        left = newLeft,
        top = newTop,
        right = (width - newLeft - (width - left - right) * zoom.scale).coerceAtLeast(0f),
        bottom = (height - newTop - (height - top - bottom) * zoom.scale).coerceAtLeast(0f),
    )
}

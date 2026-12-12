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
    /** Where [x] on the page is once it is drawn, measured as [x] is: px, at [density] px to a dp. */
    fun screenX(x: Float, density: Float): Float = left * density + x * scale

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

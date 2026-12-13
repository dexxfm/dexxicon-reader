package net.dexxicon.reader.shared.reader.comic

import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import net.dexxicon.reader.core.common.comic.ComicPanelDetector
import net.dexxicon.reader.core.common.comic.PanelRect

/**
 * Guided view's panels on one decoded page (issue #465), in reading order, as fractions of the
 * page. The page is drawn down to the finder's analysis size first, so only a small copy's
 * pixels are read. Empty when the page doesn't split into panels.
 */
fun detectPagePanels(image: ImageBitmap, rightToLeft: Boolean): List<PanelRect> {
    val width = image.width
    val height = image.height
    if (width <= 0 || height <= 0) return emptyList()
    val scale = (ComicPanelDetector.MAX_ANALYSIS_DIMENSION.toFloat() / maxOf(width, height)).coerceAtMost(1f)
    val smallWidth = (width * scale).toInt().coerceAtLeast(1)
    val smallHeight = (height * scale).toInt().coerceAtLeast(1)
    val small = if (scale >= 1f) {
        image
    } else {
        ImageBitmap(smallWidth, smallHeight).also { target ->
            Canvas(target).drawImageRect(
                image = image,
                srcOffset = IntOffset.Zero,
                srcSize = IntSize(width, height),
                dstOffset = IntOffset.Zero,
                dstSize = IntSize(smallWidth, smallHeight),
                paint = Paint().apply { filterQuality = FilterQuality.Low },
            )
        }
    }
    val pixels = IntArray(smallWidth * smallHeight)
    small.readPixels(pixels, 0, 0, smallWidth, smallHeight)
    return ComicPanelDetector.detectPanels(pixels, smallWidth, smallHeight, rightToLeft)
}

/**
 * A spread's panels as fractions of the whole spread (what [frameTransform] takes), in reading
 * order across both pages: every panel of the leading page, then the next page's. [pages] are
 * in reading order; [rightToLeft] puts the leading page on the right. Empty when no page has
 * panels; beside a page that has some, a page without any is framed whole, so it isn't skipped.
 */
fun spreadPanels(
    pages: List<Int>,
    aspectOf: (Int) -> Float,
    panelsOf: (Int) -> List<PanelRect>,
    rightToLeft: Boolean,
): List<Rect> {
    val visual = if (rightToLeft) pages.asReversed() else pages
    val total = visual.sumOf { aspectOf(it).coerceAtLeast(0.01f).toDouble() }.toFloat()
    if (total <= 0f) return emptyList()
    val startOf = HashMap<Int, Float>()
    var x = 0f
    for (page in visual) {
        startOf[page] = x
        x += aspectOf(page).coerceAtLeast(0.01f) / total
    }
    val found = pages.associateWith(panelsOf)
    if (found.values.all { it.isEmpty() }) return emptyList()
    return pages.flatMap { page ->
        val start = startOf.getValue(page)
        val share = aspectOf(page).coerceAtLeast(0.01f) / total
        found.getValue(page).ifEmpty { listOf(PanelRect(0f, 0f, 1f, 1f)) }.map { panel ->
            Rect(start + panel.left * share, panel.top, start + panel.right * share, panel.bottom)
        }
    }
}

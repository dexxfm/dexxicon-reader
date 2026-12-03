package net.dexxicon.reader.core.reader

import android.graphics.Bitmap
import android.graphics.RectF
import net.dexxicon.reader.core.common.comic.ComicPanelDetector as SharedPanelDetector

/**
 * Android entry point to the shared panel finder ([SharedPanelDetector], issue #465): scales
 * the `Bitmap` down to the analysis size with the platform's own filtered scaler, reads its
 * pixels and maps the results back to `RectF` page fractions. The algorithm itself lives in
 * `core:common` so iOS runs the same one.
 */
object ComicPanelDetector {

    fun detectPanels(bitmap: Bitmap, rightToLeft: Boolean = false): List<RectF> {
        if (bitmap.width <= 0 || bitmap.height <= 0) return emptyList()
        val scale = (SharedPanelDetector.MAX_ANALYSIS_DIMENSION.toFloat() / maxOf(bitmap.width, bitmap.height))
            .coerceAtMost(1f)
        val w = (bitmap.width * scale).toInt().coerceAtLeast(1)
        val h = (bitmap.height * scale).toInt().coerceAtLeast(1)
        val scaled = if (w == bitmap.width && h == bitmap.height) bitmap else Bitmap.createScaledBitmap(bitmap, w, h, true)
        val pixels = runCatching {
            IntArray(w * h).also { scaled.getPixels(it, 0, w, 0, 0, w, h) }
        }.getOrNull()
        if (scaled !== bitmap) scaled.recycle()
        pixels ?: return emptyList()
        return SharedPanelDetector.detectPanels(pixels, w, h, rightToLeft)
            .map { RectF(it.left, it.top, it.right, it.bottom) }
    }
}

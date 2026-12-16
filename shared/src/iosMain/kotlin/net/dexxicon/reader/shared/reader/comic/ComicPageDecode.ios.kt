package net.dexxicon.reader.shared.reader.comic

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asComposeImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import kotlin.math.sqrt
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.Canvas
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.ImageInfo
import org.jetbrains.skia.Image
import org.jetbrains.skia.Rect
import org.jetbrains.skia.SamplingMode

/**
 * iOS: decodes with Skia (what Compose draws with), drawing a page that's larger than
 * [MAX_PAGE_SIDE] or [MAX_PAGE_PIXELS] down into a smaller raster bitmap.
 */
actual fun decodeComicPage(bytes: ByteArray): ImageBitmap? = runCatching {
    val image = Image.makeFromEncoded(bytes)
    val width = image.width
    val height = image.height
    if (width <= 0 || height <= 0) return@runCatching null
    var scale = minOf(1f, MAX_PAGE_SIDE.toFloat() / maxOf(width, height))
    val pixels = width.toDouble() * height * scale * scale
    if (pixels > MAX_PAGE_PIXELS) scale *= sqrt(MAX_PAGE_PIXELS / pixels).toFloat()
    if (scale >= 1f) return@runCatching image.toComposeImageBitmap()
    val targetWidth = (width * scale).toInt().coerceAtLeast(1)
    val targetHeight = (height * scale).toInt().coerceAtLeast(1)
    val bitmap = Bitmap()
    bitmap.allocN32Pixels(targetWidth, targetHeight)
    Canvas(bitmap).drawImageRect(
        image,
        Rect.makeWH(width.toFloat(), height.toFloat()),
        Rect.makeWH(targetWidth.toFloat(), targetHeight.toFloat()),
        SamplingMode.LINEAR,
        null,
        true,
    )
    bitmap.setImmutable()
    bitmap.asComposeImageBitmap()
}.getOrNull()

/**
 * issue #622 — a filtered page as a raster bitmap. `0xAARRGGBB` colours laid out little-endian
 * are B, G, R, A in memory: Skia's BGRA_8888.
 */
actual fun imageBitmapOf(page: PagePixels): ImageBitmap {
    val bytes = ByteArray(page.argb.size * 4)
    var o = 0
    for (c in page.argb) {
        bytes[o] = c.toByte()
        bytes[o + 1] = (c shr 8).toByte()
        bytes[o + 2] = (c shr 16).toByte()
        bytes[o + 3] = (c shr 24).toByte()
        o += 4
    }
    val info = ImageInfo(page.width, page.height, ColorType.BGRA_8888, ColorAlphaType.UNPREMUL)
    val bitmap = Bitmap()
    bitmap.installPixels(info, bytes, page.width * 4)
    bitmap.setImmutable()
    return bitmap.asComposeImageBitmap()
}

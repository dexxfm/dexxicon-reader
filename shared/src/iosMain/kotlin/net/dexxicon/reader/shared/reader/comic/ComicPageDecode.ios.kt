package net.dexxicon.reader.shared.reader.comic

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asComposeImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import kotlin.math.sqrt
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.Canvas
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

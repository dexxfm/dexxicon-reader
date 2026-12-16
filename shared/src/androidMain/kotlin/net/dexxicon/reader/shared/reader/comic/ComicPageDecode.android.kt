package net.dexxicon.reader.shared.reader.comic

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap

/**
 * Android: reads the image's size first, then decodes it at the smallest power-of-two
 * reduction that fits [MAX_PAGE_SIDE] and [MAX_PAGE_PIXELS] — in software (`ARGB_8888`), so
 * guided view can read its pixels.
 */
actual fun decodeComicPage(bytes: ByteArray): ImageBitmap? = runCatching {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return@runCatching null
    var sample = 1
    while (
        bounds.outWidth / sample > MAX_PAGE_SIDE ||
        bounds.outHeight / sample > MAX_PAGE_SIDE ||
        (bounds.outWidth / sample).toLong() * (bounds.outHeight / sample) > MAX_PAGE_PIXELS
    ) {
        sample *= 2
    }
    val options = BitmapFactory.Options().apply {
        inSampleSize = sample
        inPreferredConfig = Bitmap.Config.ARGB_8888
    }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)?.asImageBitmap()
}.getOrNull()

/** issue #622 — a filtered page as a bitmap (software, so guided view can still read it). */
actual fun imageBitmapOf(page: PagePixels): ImageBitmap =
    Bitmap.createBitmap(page.argb, page.width, page.height, Bitmap.Config.ARGB_8888).asImageBitmap()

package net.dexxicon.reader.core.designsystem.theme

import coil3.BitmapImage
import coil3.Image

internal actual fun samplePixels(image: Image): IntArray? {
    val bitmap = (image as? BitmapImage)?.bitmap ?: return null
    if (bitmap.width <= 0 || bitmap.height <= 0) return null
    return IntArray(COVER_SAMPLES * COVER_SAMPLES) { i ->
        bitmap.getColor(
            (i % COVER_SAMPLES) * bitmap.width / COVER_SAMPLES,
            (i / COVER_SAMPLES) * bitmap.height / COVER_SAMPLES,
        )
    }
}

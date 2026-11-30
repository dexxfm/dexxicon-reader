package net.dexxicon.reader.core.designsystem.theme

import android.graphics.Bitmap
import coil3.BitmapImage
import coil3.Image

internal actual fun samplePixels(image: Image): IntArray? {
    var bitmap = (image as? BitmapImage)?.bitmap ?: return null
    // Pixels of a bitmap held by the GPU can only be read from a copy.
    if (bitmap.config == Bitmap.Config.HARDWARE) {
        bitmap = bitmap.copy(Bitmap.Config.ARGB_8888, false) ?: return null
    }
    return IntArray(COVER_SAMPLES * COVER_SAMPLES) { i ->
        bitmap.getPixel(
            (i % COVER_SAMPLES) * bitmap.width / COVER_SAMPLES,
            (i / COVER_SAMPLES) * bitmap.height / COVER_SAMPLES,
        )
    }
}

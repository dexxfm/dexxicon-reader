package net.dexxicon.reader.shared.stats

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asSkiaBitmap
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.useContents
import kotlinx.cinterop.usePinned
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image
import platform.CoreGraphics.CGRectMake
import platform.Foundation.NSData
import platform.Foundation.create
import platform.UIKit.UIActivityViewController
import platform.UIKit.UIApplication
import platform.UIKit.UIImage
import platform.UIKit.UIViewController
import platform.UIKit.popoverPresentationController

/** Encodes the picture as PNG and opens the share sheet over whatever is on screen. */
@Composable
internal actual fun rememberPictureSharer(): ((ImageBitmap, String) -> Unit)? =
    remember { { image, _ -> sharePicture(image) } }

@OptIn(ExperimentalForeignApi::class)
private fun sharePicture(image: ImageBitmap) {
    val bytes = Image.makeFromBitmap(image.asSkiaBitmap()).encodeToData(EncodedImageFormat.PNG)?.bytes ?: return
    if (bytes.isEmpty()) return
    val data = bytes.usePinned { NSData.create(bytes = it.addressOf(0), length = bytes.size.toULong()) }
    val picture = UIImage.imageWithData(data) ?: return
    var top: UIViewController? = UIApplication.sharedApplication.keyWindow?.rootViewController
    while (top?.presentedViewController != null) top = top.presentedViewController
    val host = top ?: return
    val sheet = UIActivityViewController(activityItems = listOf(picture), applicationActivities = null)
    // An iPad shows the sheet as a popover, which needs somewhere to point.
    sheet.popoverPresentationController?.let { popover ->
        popover.sourceView = host.view
        host.view.bounds.useContents { popover.sourceRect = CGRectMake(size.width / 2, size.height / 2, 0.0, 0.0) }
    }
    host.presentViewController(sheet, animated = true, completion = null)
}

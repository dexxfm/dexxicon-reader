package net.dexxicon.reader.shared.share

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asSkiaBitmap
import kotlinx.cinterop.BetaInteropApi
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.useContents
import kotlinx.cinterop.usePinned
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image
import platform.CoreGraphics.CGRectMake
import platform.Foundation.NSData
import platform.Foundation.NSURL
import platform.Foundation.create
import platform.UIKit.UIActivityViewController
import platform.UIKit.UIApplication
import platform.UIKit.UIImage
import platform.UIKit.UIPasteboard
import platform.UIKit.UIViewController
import platform.UIKit.popoverPresentationController

/**
 * issue #567 — iOS has no way to hand a picture and text to one chosen app, so:
 * X and Bluesky open their compose page (the app, where it's installed) with the text, and the
 * picture goes to the clipboard to paste; Facebook and Instagram open the share sheet with the
 * picture (pick the app there), and the text goes to the clipboard; More is the share sheet with both.
 */
@Composable
internal actual fun rememberShareLauncher(): ShareLauncher = remember { IosShareLauncher() }

private class IosShareLauncher : ShareLauncher {
    override suspend fun share(target: ShareTarget, text: String, picture: ImageBitmap, story: ImageBitmap, name: String): String? {
        val image = uiImage(if (target == ShareTarget.INSTAGRAM) story else picture) ?: return "Couldn’t make the picture."
        val pasteboard = UIPasteboard.generalPasteboard
        return when (target) {
            ShareTarget.X, ShareTarget.BLUESKY -> {
                pasteboard.image = image
                val url = if (target == ShareTarget.X) xComposeUrl(text) else blueskyComposeUrl(text)
                NSURL.URLWithString(url)?.let { UIApplication.sharedApplication.openURL(it, options = emptyMap<Any?, Any?>(), completionHandler = null) }
                PICTURE_COPIED
            }
            ShareTarget.FACEBOOK, ShareTarget.INSTAGRAM -> {
                pasteboard.string = text
                present(listOf(image))
                TEXT_COPIED
            }
            ShareTarget.MORE -> {
                // The picture first, so the sheet's header shows it rather than the text.
                present(listOf(image, text))
                null
            }
        }
    }

    @OptIn(ExperimentalForeignApi::class, BetaInteropApi::class)
    private fun uiImage(bitmap: ImageBitmap): UIImage? {
        val bytes = Image.makeFromBitmap(bitmap.asSkiaBitmap()).encodeToData(EncodedImageFormat.PNG)?.bytes ?: return null
        if (bytes.isEmpty()) return null
        val data = bytes.usePinned { NSData.create(bytes = it.addressOf(0), length = bytes.size.toULong()) }
        return UIImage.imageWithData(data)
    }

    @OptIn(ExperimentalForeignApi::class)
    private fun present(items: List<Any>) {
        var top: UIViewController? = UIApplication.sharedApplication.keyWindow?.rootViewController
        while (top?.presentedViewController != null) top = top.presentedViewController
        val host = top ?: return
        val sheet = UIActivityViewController(activityItems = items, applicationActivities = null)
        // An iPad shows the sheet as a popover, which needs somewhere to point.
        sheet.popoverPresentationController?.let { popover ->
            popover.sourceView = host.view
            host.view.bounds.useContents { popover.sourceRect = CGRectMake(size.width / 2, size.height / 2, 0.0, 0.0) }
        }
        host.presentViewController(sheet, animated = true, completion = null)
    }
}

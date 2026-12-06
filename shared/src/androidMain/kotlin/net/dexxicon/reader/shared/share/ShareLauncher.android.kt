package net.dexxicon.reader.shared.share

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

private const val X_APP = "com.twitter.android"
private const val BLUESKY_APP = "xyz.blueskyweb.app"
private const val FACEBOOK_APP = "com.facebook.katana"
private const val INSTAGRAM_APP = "com.instagram.android"

/**
 * issue #567 — each network's own app by its package, with the picture (and the text, where the
 * app takes it). Facebook and Instagram don't take text from another app, so it goes to the
 * clipboard to paste. An app that isn't installed falls back to its web compose page (X,
 * Bluesky) or the system chooser.
 */
@Composable
internal actual fun rememberShareLauncher(): ShareLauncher {
    val context = LocalContext.current
    return remember(context) { AndroidShareLauncher(context) }
}

private class AndroidShareLauncher(private val context: Context) : ShareLauncher {
    override suspend fun share(target: ShareTarget, text: String, picture: ImageBitmap, story: ImageBitmap, name: String): String? {
        val image = if (target == ShareTarget.INSTAGRAM) story else picture
        val uri = withContext(Dispatchers.IO) { writePng(image, if (target == ShareTarget.INSTAGRAM) "$name-story" else name) }
            ?: return "Couldn’t make the picture."
        return when (target) {
            ShareTarget.X -> if (toApp(X_APP, uri, text)) {
                null
            } else {
                view(xComposeUrl(text))
                openedOnTheWeb("X")
            }
            ShareTarget.BLUESKY -> if (toApp(BLUESKY_APP, uri, text)) {
                null
            } else {
                view(blueskyComposeUrl(text))
                openedOnTheWeb("Bluesky")
            }
            ShareTarget.FACEBOOK -> pictureOnly(FACEBOOK_APP, "Facebook", uri, text)
            ShareTarget.INSTAGRAM -> pictureOnly(INSTAGRAM_APP, "Instagram", uri, text)
            ShareTarget.MORE -> {
                chooser(uri, text)
                null
            }
        }
    }

    private fun send(uri: Uri, text: String?) = Intent(Intent.ACTION_SEND).apply {
        type = "image/png"
        putExtra(Intent.EXTRA_STREAM, uri)
        if (text != null) putExtra(Intent.EXTRA_TEXT, text)
        clipData = ClipData.newRawUri(null, uri)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
    }

    /** False when [app] isn't installed. */
    private fun toApp(app: String, uri: Uri, text: String?): Boolean = try {
        context.startActivity(send(uri, text).setPackage(app))
        true
    } catch (_: ActivityNotFoundException) {
        false
    }

    /** An app that takes the picture but not the text: the text goes to the clipboard to paste. */
    private fun pictureOnly(app: String, label: String, uri: Uri, text: String): String {
        copy(text)
        if (toApp(app, uri, null)) return TEXT_COPIED
        chooser(uri, text)
        return notInstalled(label)
    }

    private fun chooser(uri: Uri, text: String) {
        try {
            context.startActivity(Intent.createChooser(send(uri, text), null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (_: ActivityNotFoundException) {
        }
    }

    private fun view(url: String) {
        try {
            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (_: ActivityNotFoundException) {
        }
    }

    private fun copy(text: String) {
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
        clipboard.setPrimaryClip(ClipData.newPlainText("Post", text))
    }

    /** `cache/shared-images/` is the folder the app's FileProvider shares; only the newest pictures are kept. */
    private fun writePng(image: ImageBitmap, name: String): Uri? = runCatching {
        val dir = File(context.cacheDir, "shared-images").apply { mkdirs() }
        dir.listFiles()?.forEach { it.delete() }
        val file = File(dir, "${name.replace(Regex("[^A-Za-z0-9._-]"), "-")}.png")
        file.outputStream().use { image.asAndroidBitmap().compress(Bitmap.CompressFormat.PNG, 100, it) }
        FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
    }.getOrNull()
}

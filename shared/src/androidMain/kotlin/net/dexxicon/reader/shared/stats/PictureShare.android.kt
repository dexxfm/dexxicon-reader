package net.dexxicon.reader.shared.stats

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Writes the picture to `cache/shared-images/` (the app's FileProvider shares that folder, as it
 * does crash reports) and opens the system chooser. Only the newest picture is kept.
 */
@Composable
internal actual fun rememberPictureSharer(): ((ImageBitmap, String) -> Unit)? {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    return remember(context, scope) {
        { image, name ->
            scope.launch {
                val file = withContext(Dispatchers.IO) { writePng(context, image, name) } ?: return@launch
                val uri = runCatching {
                    FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
                }.getOrNull() ?: return@launch
                val send = Intent(Intent.ACTION_SEND).apply {
                    type = "image/png"
                    putExtra(Intent.EXTRA_STREAM, uri)
                    clipData = ClipData.newRawUri(null, uri)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                runCatching {
                    context.startActivity(Intent.createChooser(send, null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                }
            }
        }
    }
}

private fun writePng(context: Context, image: ImageBitmap, name: String): File? = runCatching {
    val dir = File(context.cacheDir, "shared-images").apply { mkdirs() }
    dir.listFiles()?.forEach { it.delete() }
    val file = File(dir, "${name.replace(Regex("[^A-Za-z0-9._-]"), "-")}.png")
    file.outputStream().use { image.asAndroidBitmap().compress(Bitmap.CompressFormat.PNG, 100, it) }
    file
}.getOrNull()

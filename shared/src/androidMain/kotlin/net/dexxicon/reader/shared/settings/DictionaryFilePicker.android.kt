package net.dexxicon.reader.shared.settings

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalContext
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal actual fun rememberDictionaryFilePicker(onBusy: () -> Unit, onPicked: (PickedFiles?) -> Unit): () -> Unit {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isEmpty()) return@rememberLauncherForActivityResult onPicked(null)
        onBusy()
        scope.launch {
            onPicked(withContext(Dispatchers.IO) { runCatching { copy(context, uris) }.getOrNull() })
        }
    }
    // StarDict's files have no type of their own, so any file can be chosen.
    return { launcher.launch(arrayOf("*/*")) }
}

/** Into the app's cache, each under its own name, which says what part of the dictionary it is. */
private fun copy(context: Context, uris: List<Uri>): PickedFiles {
    val folder = File(context.cacheDir, "dictionary-import").apply {
        deleteRecursively()
        mkdirs()
    }
    val names = uris.mapIndexed { i, uri ->
        val name = displayName(context, uri) ?: "file-$i"
        val target = File(folder, "$i-${name.replace('/', '_')}")
        context.contentResolver.openInputStream(uri)!!.use { input -> target.outputStream().use { input.copyTo(it) } }
        name to target.absolutePath
    }
    return PickedFiles(names.map { it.second }, names.first().first)
}

private fun displayName(context: Context, uri: Uri): String? =
    context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
        if (cursor.moveToFirst()) cursor.getString(0) else null
    }

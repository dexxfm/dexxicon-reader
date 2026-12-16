package net.dexxicon.reader.shared.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import platform.Foundation.NSFileManager
import platform.Foundation.NSTemporaryDirectory
import platform.Foundation.NSURL
import platform.UIKit.UIApplication
import platform.UIKit.UIDocumentPickerDelegateProtocol
import platform.UIKit.UIDocumentPickerViewController
import platform.UIKit.UIViewController
import platform.UniformTypeIdentifiers.UTTypeItem
import platform.darwin.NSObject

@Composable
internal actual fun rememberDictionaryFilePicker(onBusy: () -> Unit, onPicked: (PickedFiles?) -> Unit): () -> Unit {
    val scope = rememberCoroutineScope()
    val busy = rememberUpdatedState(onBusy)
    val picked = rememberUpdatedState(onPicked)
    val delegate = remember {
        PickerDelegate { urls ->
            if (urls.isEmpty()) return@PickerDelegate picked.value(null)
            busy.value()
            scope.launch { picked.value(withContext(Dispatchers.IO) { runCatching { copy(urls) }.getOrNull() }) }
        }
    }
    return {
        var top: UIViewController? = UIApplication.sharedApplication.keyWindow?.rootViewController
        while (top?.presentedViewController != null) top = top.presentedViewController
        // As copies, so the files are the app's to read; StarDict's files have no type of their own.
        val picker = UIDocumentPickerViewController(forOpeningContentTypes = listOf(UTTypeItem), asCopy = true)
        picker.allowsMultipleSelection = true
        picker.delegate = delegate
        top?.presentViewController(picker, animated = true, completion = null)
    }
}

private class PickerDelegate(private val onDone: (List<NSURL>) -> Unit) : NSObject(), UIDocumentPickerDelegateProtocol {
    override fun documentPicker(controller: UIDocumentPickerViewController, didPickDocumentsAtURLs: List<*>) {
        onDone(didPickDocumentsAtURLs.filterIsInstance<NSURL>())
    }

    override fun documentPickerWasCancelled(controller: UIDocumentPickerViewController) {
        onDone(emptyList())
    }
}

/** Moved out of the picker's own folder, which iOS may clear, each under its own name. */
@OptIn(ExperimentalForeignApi::class)
private fun copy(urls: List<NSURL>): PickedFiles {
    val manager = NSFileManager.defaultManager
    val folder = NSTemporaryDirectory() + "dictionary-import"
    manager.removeItemAtPath(folder, null)
    manager.createDirectoryAtPath(folder, withIntermediateDirectories = true, attributes = null, error = null)
    val names = urls.mapIndexed { i, url ->
        val name = url.lastPathComponent ?: "file-$i"
        val target = "$folder/$i-$name"
        check(manager.moveItemAtPath(url.path!!, toPath = target, error = null) || manager.copyItemAtPath(url.path!!, toPath = target, error = null))
        name to target
    }
    return PickedFiles(names.map { it.second }, names.first().first)
}

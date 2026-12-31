package net.dexxicon.reader.core.common.profile

import kotlinx.cinterop.ExperimentalForeignApi
import platform.Foundation.NSApplicationSupportDirectory
import platform.Foundation.NSDocumentDirectory
import platform.Foundation.NSFileManager
import platform.Foundation.NSSearchPathDirectory
import platform.Foundation.NSURL
import platform.Foundation.NSUserDomainMask

/** issue #937 — [id]'s part of the app's Documents, made if it isn't there: all of it for the first profile. */
fun profileDocumentsDirectory(id: String = ProfileSpace.active): String = profileDirectory(NSDocumentDirectory, id)

/** issue #937 — [id]'s part of Application Support, as [profileDocumentsDirectory]. */
fun profileSupportDirectory(id: String = ProfileSpace.active): String = profileDirectory(NSApplicationSupportDirectory, id)

@OptIn(ExperimentalForeignApi::class)
private fun profileDirectory(kind: NSSearchPathDirectory, id: String): String {
    val files = NSFileManager.defaultManager
    val base = (files.URLsForDirectory(kind, NSUserDomainMask).firstOrNull() as? NSURL)?.path
        ?: files.currentDirectoryPath
    if (id == ProfileSpace.FIRST) return base
    val folder = "$base/" + ProfileSpace.folder(id).removeSuffix("/")
    files.createDirectoryAtPath(folder, withIntermediateDirectories = true, attributes = null, error = null)
    return folder
}

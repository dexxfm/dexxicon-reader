package net.dexxicon.reader.shared.reader.xray

import platform.Foundation.NSFileManager
import platform.Foundation.NSFileSystemFreeSize
import platform.Foundation.NSNumber
import platform.Foundation.NSProcessInfo

internal actual fun xrayReportedMemory(): Long = NSProcessInfo.processInfo.physicalMemory.toLong()

@OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)
internal actual fun xrayFreeBytes(path: String): Long? {
    val files = NSFileManager.defaultManager
    var dir = path
    while (dir.isNotEmpty() && !files.fileExistsAtPath(dir)) dir = dir.substringBeforeLast('/', "")
    val attributes = files.attributesOfFileSystemForPath(dir.ifEmpty { "/" }, null) ?: return null
    return (attributes[NSFileSystemFreeSize] as? NSNumber)?.longLongValue
}

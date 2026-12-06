package net.dexxicon.reader.core.datastore

actual fun hardcoverFilePath(context: PlatformStorageContext): String {
    val dir = context.context.filesDir.resolve("datastore").apply { mkdirs() }
    return dir.resolve("hardcover.preferences_pb").absolutePath
}

package net.dexxicon.reader.core.datastore

actual fun siteFilePath(context: PlatformStorageContext, site: String): String {
    val dir = context.context.filesDir.resolve("datastore").apply { mkdirs() }
    return dir.resolve("$site.preferences_pb").absolutePath
}

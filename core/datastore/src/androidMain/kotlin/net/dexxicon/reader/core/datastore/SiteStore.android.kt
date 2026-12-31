package net.dexxicon.reader.core.datastore

import net.dexxicon.reader.core.common.profile.profileFilesDir

actual fun siteFilePath(context: PlatformStorageContext, site: String): String {
    val dir = context.context.profileFilesDir().resolve("datastore").apply { mkdirs() }
    return dir.resolve("$site.preferences_pb").absolutePath
}

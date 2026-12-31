package net.dexxicon.reader.core.datastore

import net.dexxicon.reader.core.common.profile.profileFilesDir

actual fun hardcoverFilePath(context: PlatformStorageContext): String {
    val dir = context.context.profileFilesDir().resolve("datastore").apply { mkdirs() }
    return dir.resolve("hardcover.preferences_pb").absolutePath
}

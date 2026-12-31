package net.dexxicon.reader.core.datastore

import net.dexxicon.reader.core.common.profile.profileDocumentsDirectory

actual fun hardcoverFilePath(context: PlatformStorageContext): String =
    "${profileDocumentsDirectory()}/hardcover.preferences_pb"

package net.dexxicon.reader.core.datastore

import net.dexxicon.reader.core.common.profile.profileDocumentsDirectory

actual class PlatformStorageContext

actual fun syncStateFilePath(context: PlatformStorageContext): String =
    "${profileDocumentsDirectory()}/sync_state.preferences_pb"

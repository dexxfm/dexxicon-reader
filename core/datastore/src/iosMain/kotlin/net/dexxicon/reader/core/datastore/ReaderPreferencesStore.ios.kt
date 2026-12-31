package net.dexxicon.reader.core.datastore

import net.dexxicon.reader.core.common.profile.profileDocumentsDirectory

actual fun readerPreferencesFilePath(context: PlatformStorageContext): String =
    "${profileDocumentsDirectory()}/reader_prefs.preferences_pb"

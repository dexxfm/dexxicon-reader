package net.dexxicon.reader.core.datastore

import net.dexxicon.reader.core.common.profile.profileDocumentsDirectory

actual fun appPreferencesFilePath(context: PlatformStorageContext): String =
    "${profileDocumentsDirectory()}/app_prefs.preferences_pb"

package net.dexxicon.reader.core.datastore

import net.dexxicon.reader.core.common.profile.profileDocumentsDirectory

actual fun playerPreferencesFilePath(context: PlatformStorageContext): String =
    "${profileDocumentsDirectory()}/player_prefs.preferences_pb"

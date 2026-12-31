package net.dexxicon.reader.core.datastore

import net.dexxicon.reader.core.common.profile.profileDocumentsDirectory

actual fun siteFilePath(context: PlatformStorageContext, site: String): String =
    "${profileDocumentsDirectory()}/$site.preferences_pb"

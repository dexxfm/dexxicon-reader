package net.dexxicon.reader.core.datastore

import android.content.Context
import net.dexxicon.reader.core.common.profile.profileFilesDir

actual class PlatformStorageContext(val context: Context)

actual fun syncStateFilePath(context: PlatformStorageContext): String =
    context.context.profileFilesDir().resolve("sync_state.preferences_pb").absolutePath

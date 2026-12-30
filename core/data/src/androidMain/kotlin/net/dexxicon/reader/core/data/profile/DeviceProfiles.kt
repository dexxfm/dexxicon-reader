package net.dexxicon.reader.core.data.profile

import android.content.Context
import net.dexxicon.reader.core.common.profile.ProfileSpace
import net.dexxicon.reader.core.common.profile.profileFilesDir
import net.dexxicon.reader.core.common.profile.profileNoBackupDir
import net.dexxicon.reader.core.network.PersistentCookieJar
import okio.Path.Companion.toOkioPath

/** issue #937 — the profiles of this device: the one [ProfileRegistry] the process has. */
object DeviceProfiles {
    @Volatile
    private var instance: ProfileRegistry? = null

    fun registry(context: Context): ProfileRegistry = instance ?: synchronized(this) {
        instance ?: ProfileRegistry(
            path = context.applicationContext.filesDir.resolve(ProfileRegistry.FILE_NAME).toOkioPath(),
            now = System::currentTimeMillis,
        ).also { instance = it }
    }

    /**
     * Makes the profile last used the running one. Called first thing in `Application.onCreate`:
     * every store opened after it is that profile's.
     */
    fun start(context: Context) {
        ProfileSpace.active = registry(context).current.active.id
    }

    /** Deletes everything [id] has on the device. Never the first profile's, which are the app's own files. */
    fun deleteFiles(context: Context, id: String) {
        if (id == ProfileSpace.FIRST || id == ProfileSpace.active) return
        context.profileFilesDir(id).deleteRecursively()
        context.profileNoBackupDir(id).deleteRecursively()
        PersistentCookieJar.clear(context, id)
    }
}

package net.dexxicon.reader.shared.profile

import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import net.dexxicon.reader.core.data.download.AndroidDownloadRepository
import net.dexxicon.reader.core.data.profile.DeviceProfiles

/**
 * issue #937 — changing profiles on Android starts the app again. Everything the app has open
 * (Hilt's singletons, the database, the settings, the player's service) is the old profile's, so
 * a new process is the one way to be sure nothing of it is left.
 */
class AndroidProfileHost(private val context: Context) : ProfileHost {

    override suspend fun stopWork() {
        AndroidDownloadRepository.stopAll(context)
        // "Sign in to …" names a server of the profile being left.
        context.getSystemService(NotificationManager::class.java)?.cancelAll()
    }

    override suspend fun reopen() {
        val launch = checkNotNull(context.packageManager.getLaunchIntentForPackage(context.packageName)?.component)
        context.startActivity(Intent.makeRestartActivityTask(launch))
        Runtime.getRuntime().exit(0)
    }

    override suspend fun deleteFiles(id: String) = withContext(Dispatchers.IO) { DeviceProfiles.deleteFiles(context, id) }
}

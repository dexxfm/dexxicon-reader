package net.dexxicon.reader.shared.backup

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.AuthorizationResult
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.api.Scope
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.suspendCancellableCoroutine
import net.dexxicon.reader.core.data.backup.AccessTokens
import net.dexxicon.reader.core.data.backup.BackupDestination
import net.dexxicon.reader.core.data.backup.BackupFrequency
import net.dexxicon.reader.core.data.backup.BackupPlatform
import net.dexxicon.reader.core.datastore.BackupSettings
import net.dexxicon.reader.core.network.NetworkStatus
import net.dexxicon.reader.core.data.backup.NO_GOOGLE_ACCESS
import net.dexxicon.reader.core.serverapi.backup.CloudAccessDeniedException
import net.dexxicon.reader.core.serverapi.backup.CloudAuthException
import net.dexxicon.reader.core.serverapi.backup.GoogleDriveOAuth
import net.dexxicon.reader.shared.di.AndroidAppContainer

/** issue #628 — Android's part of backups: Google through Play services, WorkManager for the schedule. */
class AndroidBackupPlatform(private val context: Context) : BackupPlatform {
    override val platformName = "android"
    override val deviceName: String = Build.MODEL ?: "Android"
    override val playServicesGoogle: AccessTokens = PlayServicesGoogle(context)
    override val iCloud: BackupDestination? = null

    override fun schedule(settings: BackupSettings) = BackupWorker.schedule(context, settings)
}

/**
 * Google Drive access through Google Identity Services' authorization client: Google's own
 * sheet asks once, after which a token comes back silently each time, including in the
 * background. Google matches the app by its package and signing key (the Android OAuth client
 * the owner registers; see [GoogleDriveOAuth]).
 */
class PlayServicesGoogle(private val context: Context) : AccessTokens {
    override suspend fun accessToken(): String {
        val result = authorize(context)
        if (result.hasResolution()) throw CloudAuthException("Google Drive needs you to sign in again.")
        // issue #756 — signed in, but the Drive box wasn't ticked: say that, not "sign in again".
        if (!hasDriveScope(result.grantedScopes)) throw CloudAccessDeniedException(NO_GOOGLE_ACCESS)
        return result.accessToken ?: throw CloudAuthException("Google Drive needs you to sign in again.")
    }

    companion object {
        val request: AuthorizationRequest = AuthorizationRequest.builder()
            .setRequestedScopes(listOf(Scope(GoogleDriveOAuth.SCOPE_APPDATA), Scope(GoogleDriveOAuth.SCOPE_EMAIL)))
            .build()

        suspend fun authorize(context: Context): AuthorizationResult = suspendCancellableCoroutine { cont ->
            Identity.getAuthorizationClient(context).authorize(request)
                .addOnSuccessListener { cont.resume(it) }
                .addOnFailureListener { cont.resumeWithException(it) }
        }
    }
}

/** issue #756 — whether what Google granted includes the Drive app folder (an empty list says nothing either way). */
internal fun hasDriveScope(granted: List<String>?): Boolean = granted.isNullOrEmpty() || GoogleDriveOAuth.SCOPE_APPDATA in granted

/**
 * The automatic backup. A periodic job at the chosen frequency, on Wi-Fi (unmetered) only when
 * that's asked for; each run still checks [net.dexxicon.reader.core.data.backup.BackupSchedule]
 * so a job that wakes early, or twice, doesn't back up twice.
 *
 * A plain (Context, WorkerParameters) constructor: WorkManager builds it itself when
 * `CoreDataWorkerFactory` returns null for it. The app's container is created in
 * `DexxiconApplication.onCreate`, before any work runs.
 */
class BackupWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val manager = AndroidAppContainer.current()?.backupManager ?: return Result.retry()
        val done = manager.runScheduled(networkStatus(applicationContext))
        return if (done) Result.success() else Result.retry()
    }

    companion object {
        private const val UNIQUE_NAME = "backup"

        fun schedule(context: Context, settings: BackupSettings) {
            val work = WorkManager.getInstance(context)
            val every = BackupFrequency.of(settings.frequency).millis
            if (settings.location == null || every == null) {
                work.cancelUniqueWork(UNIQUE_NAME)
                return
            }
            val request = PeriodicWorkRequestBuilder<BackupWorker>(every, TimeUnit.MILLISECONDS)
                .setConstraints(
                    Constraints.Builder()
                        .setRequiredNetworkType(if (settings.wifiOnly) NetworkType.UNMETERED else NetworkType.CONNECTED)
                        .setRequiresBatteryNotLow(true)
                        .build(),
                )
                .build()
            work.enqueueUniquePeriodicWork(UNIQUE_NAME, ExistingPeriodicWorkPolicy.UPDATE, request)
        }

        fun networkStatus(context: Context): NetworkStatus {
            val cm = context.getSystemService(ConnectivityManager::class.java) ?: return NetworkStatus.UNAVAILABLE
            val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return NetworkStatus.UNAVAILABLE
            if (!caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) return NetworkStatus.UNAVAILABLE
            return if (caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)) NetworkStatus.UNMETERED else NetworkStatus.AVAILABLE
        }
    }
}

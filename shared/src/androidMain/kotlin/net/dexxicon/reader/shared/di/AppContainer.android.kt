package net.dexxicon.reader.shared.di

import android.annotation.SuppressLint
import android.content.Context
import net.dexxicon.reader.core.datastore.BackupStore
import net.dexxicon.reader.shared.backup.AndroidBackupPlatform
import android.os.Build
import android.provider.Settings
import io.ktor.client.engine.okhttp.OkHttp
import kotlinx.coroutines.Dispatchers
import net.dexxicon.reader.core.common.profile.profileFilesDir
import net.dexxicon.reader.core.data.download.AndroidDownloadRepository
import net.dexxicon.reader.core.data.profile.DeviceProfiles
import net.dexxicon.reader.core.database.DexxiconDatabase
import net.dexxicon.reader.core.database.finish
import net.dexxicon.reader.core.database.getDatabaseBuilder
import net.dexxicon.reader.core.datastore.AppPreferencesStore
import net.dexxicon.reader.core.datastore.PlatformStorageContext
import net.dexxicon.reader.core.datastore.HardcoverStore
import net.dexxicon.reader.core.datastore.SiteStore
import net.dexxicon.reader.core.datastore.EndOfBookStore
import net.dexxicon.reader.core.datastore.LookUpStore
import net.dexxicon.reader.core.datastore.PairingStore
import net.dexxicon.reader.core.datastore.SeriesStreamStore
import net.dexxicon.reader.core.datastore.SocialStore
import net.dexxicon.reader.core.datastore.PlayerPreferencesStore
import net.dexxicon.reader.core.datastore.ReaderPreferencesStore
import net.dexxicon.reader.core.datastore.SyncStateStore
import net.dexxicon.reader.core.security.CredentialStore
import net.dexxicon.reader.core.security.CryptoStore
import net.dexxicon.reader.shared.profile.AndroidProfileHost
import net.dexxicon.reader.shared.reader.lookup.AndroidLookUpDevice
import net.dexxicon.reader.shared.reader.lookup.MlKitTranslator
import okhttp3.OkHttpClient

/**
 * Android [actual]: wraps the plain [Context] the DB path and [CredentialStore]'s DataStore
 * need. A wrapper class rather than `actual typealias PlatformContext = Context` — a
 * typealias to Android's `Context` (itself an abstract class) makes `PlatformContext`
 * abstract too, which then conflicts with the commonMain `expect class PlatformContext`
 * (implicitly final) and, worse, wouldn't let the iOS actual stay a plain concrete class.
 */
actual class PlatformContext(val context: Context)

/**
 * A plain OkHttp engine (not `:app`'s Hilt-provided [okhttp3.OkHttpClient] with its cookie
 * jar/logging) — `:shared` has no access to `:app`'s Hilt graph (see [AppContainer]'s doc
 * comment on [AuthHeaderProviderImpl][net.dexxicon.reader.core.data.auth.AuthHeaderProviderImpl]
 * for how it gets a real one anyway).
 *
 * `coil3.PlatformContext` is `android.content.Context` itself on Android (a typealias, per
 * Coil's own `androidMain`) — [appContext] satisfies the [AppContainer] constructor's
 * `coilPlatformContext` param with no extra wrapping needed.
 */
actual fun createAppContainer(context: PlatformContext): AppContainer =
    createAppContainer(context, sharedDatabase = null, sharedOkHttpClient = null)

/**
 * issue #156 — `:app`'s Hilt graph (see `DatabaseModule.provideDatabase`) and this function's
 * no-[database]-given path each build their own [DexxiconDatabase] against the same on-disk
 * file. Room's `InvalidationTracker` only re-emits a DAO `Flow` for writes made through the
 * *same* `RoomDatabase` instance, so a second instance never saw `DownloadWorker`'s progress
 * writes (made through `:app`'s instance) — the UI sat frozen on "Queued" until the screen
 * was torn down and rebuilt, forcing a fresh cold read. Passing `:app`'s already-built
 * [database] down here (see [net.dexxicon.reader.shared.di.AndroidAppContainer]'s `get`
 * overload) closes that gap for the real app; [SharedPreviewActivity][net.dexxicon.reader.SharedPreviewActivity]
 * still passes `null` since it deliberately has no access to `:app`'s Hilt graph and was
 * never in this bug's path (a debug-only, one-shot comparison screen).
 *
 * issue #161 — [sharedOkHttpClient], when given, is `:app`'s Hilt-provided `OkHttpClient`
 * (`@DexxiconHttpClient`), which carries `PersistentCookieJar` — BookOrbit's session refresh
 * depends on an HttpOnly cookie that jar stores. Without it, this container's own `TokenManager`
 * (the one every real sign-in and every real API call actually goes through) ran on a bare
 * `OkHttp.create()` with no cookie jar at all, silently dropping that cookie on every request.
 * `OkHttp.create { preconfigured = ... }` is the same "wrap the shared client in a Ktor engine"
 * pattern `ServerAuthModule.provideServerHttpClient` already uses for the same reason — its own
 * doc comment there confirms the shared client's `AuthInterceptor` is a no-op on auth endpoints,
 * so nothing double-fires.
 */
fun createAppContainer(
    context: PlatformContext,
    sharedDatabase: DexxiconDatabase?,
    sharedOkHttpClient: OkHttpClient?,
): AppContainer {
    val appContext = context.context.applicationContext
    val database = sharedDatabase ?: getDatabaseBuilder(appContext).finish(Dispatchers.IO)
    val credentialStore = CredentialStore(appContext, CryptoStore())
    val appPreferences = AppPreferencesStore(PlatformStorageContext(appContext))
    val downloadRepository = AndroidDownloadRepository(
        context = appContext,
        dao = database.downloadDao(),
        appPreferences = appPreferences,
        io = Dispatchers.IO,
    )
    val syncStateStore = SyncStateStore(PlatformStorageContext(appContext))
    val networkStatus = net.dexxicon.reader.core.network.ConnectivityMonitor(appContext)::currentStatus
    val engine = sharedOkHttpClient
        ?.let { OkHttp.create { preconfigured = it } }
        ?: OkHttp.create()
    val xrayModelDirectory = appContext.noBackupFilesDir.resolve("xray-model").absolutePath
    net.dexxicon.reader.shared.reader.xray.installXRayLlama(appContext, xrayModelDirectory)
    // issue #870 — Read Along (AI)'s listening model, on the same native library.
    net.dexxicon.reader.shared.reader.readalong.ai.installReadAlongSpeech(appContext)
    return AppContainer(
        engine = engine,
        credentialStore = credentialStore,
        database = database,
        io = Dispatchers.IO,
        coilPlatformContext = appContext,
        downloadRepository = downloadRepository,
        syncStateStore = syncStateStore,
        koSyncRawDeviceId = deviceId(appContext),
        koSyncDeviceModel = Build.MODEL ?: "Android",
        appPreferences = appPreferences,
        readerPreferences = ReaderPreferencesStore(PlatformStorageContext(appContext)),
        playerPreferences = PlayerPreferencesStore(PlatformStorageContext(appContext)),
        hardcoverStore = HardcoverStore(PlatformStorageContext(appContext)),
        socialStore = SocialStore(PlatformStorageContext(appContext)),
        siteStore = { SiteStore(PlatformStorageContext(appContext), it) },
        endOfBookStore = EndOfBookStore(PlatformStorageContext(appContext)),
        pairingStore = PairingStore(PlatformStorageContext(appContext)),
        seriesStreamStore = SeriesStreamStore(PlatformStorageContext(appContext)),
        lookUpStore = LookUpStore(PlatformStorageContext(appContext)),
        // issue #619 — not in Android's own backup of the app: it's downloaded again instead.
        dictionaryDirectory = appContext.noBackupFilesDir.resolve("dictionary").absolutePath,
        lookUpDevice = AndroidLookUpDevice(appContext),
        translator = MlKitTranslator(appContext, networkStatus),
        fontDirectory = appContext.filesDir.resolve("fonts").absolutePath,
        // issue #617 — the same folder as the app's own (Hilt) catalog uses.
        narrationDirectory = appContext.cacheDir.resolve("narration").absolutePath,
        // issue #616 — kept with the app's files: details are read once per book, not per launch.
        webDavDirectory = appContext.profileFilesDir().resolve("webdav").absolutePath,
        networkStatus = networkStatus,
        // issue #811 — X-Ray's downloaded AI model: not in Android's backup, it's downloaded again instead.
        xrayModelDirectory = xrayModelDirectory,

        bookFileWriter = AndroidBookFileWriter(appContext),
        // issue #628 — backups.
        backupStore = BackupStore(PlatformStorageContext(appContext)),
        backupPlatform = AndroidBackupPlatform(appContext),
        appVersionName = runCatching {
            appContext.packageManager.getPackageInfo(appContext.packageName, 0).versionName
        }.getOrNull() ?: "unknown",
        // issue #937
        profileRegistry = DeviceProfiles.registry(appContext),
        profileHost = AndroidProfileHost(appContext),
    )
}

@SuppressLint("HardwareIds")
private fun deviceId(context: Context): String =
    Settings.Secure.getString(context.contentResolver, Settings.Secure.ANDROID_ID) ?: "dexxicon"

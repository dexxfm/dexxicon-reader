package net.dexxicon.reader.shared.di

import net.dexxicon.reader.core.datastore.BackupStore
import net.dexxicon.reader.shared.backup.IosBackupPlatform
import coil3.PlatformContext as CoilPlatformContext
import io.ktor.client.engine.darwin.Darwin
import io.ktor.http.Url
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import net.dexxicon.reader.core.common.profile.ProfileSpace
import net.dexxicon.reader.core.common.profile.profileDocumentsDirectory
import net.dexxicon.reader.core.common.profile.profileSupportDirectory
import net.dexxicon.reader.core.data.download.IosDownloadRepository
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
import net.dexxicon.reader.core.network.AuthHeaderProvider
import net.dexxicon.reader.core.network.createHttpClient
import net.dexxicon.reader.core.security.CredentialStore
import net.dexxicon.reader.shared.profile.OpenProfile
import net.dexxicon.reader.shared.reader.lookup.AppleTranslator
import net.dexxicon.reader.shared.reader.lookup.IosLookUpDevice
import net.dexxicon.reader.shared.reader.lookup.dictionaryDirectory
import platform.Foundation.NSBundle
import platform.Foundation.NSApplicationSupportDirectory
import platform.Foundation.NSCachesDirectory
import platform.Foundation.NSFileManager
import platform.Foundation.NSHTTPCookieAcceptPolicy
import platform.Foundation.NSHTTPCookieStorage
import platform.Foundation.NSURLSessionConfiguration
import platform.Foundation.NSURL
import platform.Foundation.NSUserDomainMask
import platform.UIKit.UIDevice

/** iOS [actual]: no platform handle is needed — [getDatabaseBuilder] resolves the app's own
 * Documents directory, and [CredentialStore]'s iOS actual takes no constructor args. */
actual class PlatformContext

/**
 * Forwards to [delegate] once it's set — [IosDownloadRepository] (issue #174) needs an
 * authenticated [io.ktor.client.HttpClient] (downloads hit the same Bearer/cookie-protected
 * book-content endpoints everything else does), but it has to exist *before* [AppContainer]
 * (it's one of that class's own constructor parameters), and [AppContainer]'s real auth
 * machinery is only built *inside* that constructor. Same shape as [AppContainer]'s own
 * `realAuthHeaderProvider` forwarding wrapper, just one layer further out — wired up via
 * [delegate] right after [AppContainer] itself is constructed, below.
 */
private class DeferredAuthHeaderProvider : AuthHeaderProvider {
    var delegate: AuthHeaderProvider? = null
    override fun authHeader(url: Url, method: String) = delegate?.authHeader(url, method)
    override fun refreshAuthHeader(url: Url, rejected: String?) = delegate?.refreshAuthHeader(url, rejected)
    override suspend fun awaitAuthHeader(url: Url, method: String) = delegate?.awaitAuthHeader(url, method)
    override fun answerChallenge(url: Url, method: String, challenge: String) =
        delegate?.answerChallenge(url, method, challenge)
    override suspend fun awaitChallengeAnswer(url: Url, method: String, challenge: String) =
        delegate?.awaitChallengeAnswer(url, method, challenge)
    override suspend fun freshAuthHeader(url: Url) = delegate?.freshAuthHeader(url)
    override fun isAuthRejection(url: Url, status: Int) = delegate?.isAuthRejection(url, status) ?: (status == 401)
    override suspend fun awaitRefreshedAuthHeader(url: Url, rejected: String?) =
        delegate?.awaitRefreshedAuthHeader(url, rejected)
}

/**
 * Issue #337 — `NSURLRequest`'s default 60 s timeout made every request to an unreachable
 * server hang for a minute (Android's OkHttp gives up connecting after 20 s). This is the idle
 * time allowed between bytes, not a cap on a whole transfer, so long downloads and streams are
 * unaffected.
 */
private fun darwinEngine() = Darwin.create {
    configureRequest { setTimeoutInterval(REQUEST_IDLE_TIMEOUT_SECONDS) }
    configureSession { keepServerCookies() }
}

/**
 * Issue #878 — Ktor's Darwin engine turns cookies off: it sets the session's
 * `HTTPCookieStorage` to nil (it expects Ktor's own `HttpCookies` plugin instead). So the iPhone
 * app never kept a cookie. BookOrbit hands out its refresh token only as an `HttpOnly`
 * `refresh_token` cookie, so a BookOrbit session could never be renewed: a password sign-in
 * quietly signed in again with the stored password, but an SSO sign-in has no password and
 * asked to sign in again once its 15-minute access token ran out (and after every update,
 * which always starts the app afresh). Android keeps them in `PersistentCookieJar`.
 *
 * The system's shared cookie store keeps cookies across launches and updates (in the app's own
 * Library folder, protected by iOS file encryption), and both of the app's HTTP clients share it.
 * Accept them from every server: a request made in code has no "main document" for iOS's
 * default rule to compare against. The sign-in web view has its own, separate cookie store.
 */
internal fun NSURLSessionConfiguration.keepServerCookies() {
    setHTTPCookieStorage(NSHTTPCookieStorage.sharedHTTPCookieStorage)
    setHTTPCookieAcceptPolicy(NSHTTPCookieAcceptPolicy.NSHTTPCookieAcceptPolicyAlways)
    setHTTPShouldSetCookies(true)
}

private const val REQUEST_IDLE_TIMEOUT_SECONDS = 15.0

/**
 * Uses [Dispatchers.Default] where the Android actual uses `Dispatchers.IO` — Kotlin/Native
 * has no equivalent of the JVM's large-pool blocking-IO dispatcher, and
 * `kotlinx.coroutines.Dispatchers.IO` itself is `internal` (not public API) on Native; a
 * core-sized `Default` pool is the standard KMP substitute (see [AppContainer]'s doc comment
 * on [io][AppContainer]).
 */
actual fun createAppContainer(context: PlatformContext): AppContainer {
    val profile = ProfileSpace.active
    val database = getDatabaseBuilder().finish(Dispatchers.Default)
    val credentialStore = CredentialStore()
    // issue #174 — real downloads now: a dedicated authenticated HttpClient (via the same
    // createHttpClient every other API call uses) plus a process-lifetime scope for the
    // download coroutines themselves to run on, independent of any one screen's lifecycle.
    val deferredAuth = DeferredAuthHeaderProvider()
    val downloadScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val downloadPreferences = AppPreferencesStore(PlatformStorageContext())
    val downloadRepository = IosDownloadRepository(
        httpClient = createHttpClient(darwinEngine(), deferredAuth),
        dao = database.downloadDao(),
        downloadLimitBytes = { downloadPreferences.preferences.first().downloadLimitBytes },
        appScope = downloadScope,
        io = Dispatchers.Default,
        documentsDir = { profileDocumentsDirectory(profile) },
    )
    val container = AppContainer(
        engine = darwinEngine(),
        credentialStore = credentialStore,
        database = database,
        io = Dispatchers.Default,
        // Coil's non-Android PlatformContext is a plain singleton — nothing to configure,
        // unlike Android's (which really is a Context).
        coilPlatformContext = CoilPlatformContext.INSTANCE,
        downloadRepository = downloadRepository,
        syncStateStore = SyncStateStore(PlatformStorageContext()),
        appPreferences = AppPreferencesStore(PlatformStorageContext()),
        readerPreferences = ReaderPreferencesStore(PlatformStorageContext()),
        playerPreferences = PlayerPreferencesStore(PlatformStorageContext(), defaultSmartRewindSeconds = 5),
        hardcoverStore = HardcoverStore(PlatformStorageContext()),
        socialStore = SocialStore(PlatformStorageContext()),
        siteStore = { SiteStore(PlatformStorageContext(), it) },
        endOfBookStore = EndOfBookStore(PlatformStorageContext()),
        pairingStore = PairingStore(PlatformStorageContext()),
        seriesStreamStore = SeriesStreamStore(PlatformStorageContext()),
        lookUpStore = LookUpStore(PlatformStorageContext()),
        dictionaryDirectory = dictionaryDirectory(),
        lookUpDevice = IosLookUpDevice,
        translator = AppleTranslator.forThisPhone(),
        fontDirectory = requireNotNull(
            (NSFileManager.defaultManager.URLsForDirectory(
                NSApplicationSupportDirectory,
                NSUserDomainMask,
            ).firstOrNull() as? NSURL)?.path,
        ) + "/fonts",
        // issue #617 — narration inside a book's EPUB, copied out to play on its own.
        narrationDirectory = requireNotNull(
            (NSFileManager.defaultManager.URLsForDirectory(
                NSCachesDirectory,
                NSUserDomainMask,
            ).firstOrNull() as? NSURL)?.path,
        ) + "/narration",
        // issue #616 — kept with the app's files: details are read once per book, not per launch.
        webDavDirectory = profileSupportDirectory(profile) + "/webdav",
        networkStatus = net.dexxicon.reader.core.network.ConnectivityMonitor()::currentStatus,
        // issue #811 — X-Ray's downloaded AI model, kept out of iCloud backups.
        xrayModelDirectory = net.dexxicon.reader.shared.reader.xray.xrayModelDirectory(),

        // identifierForVendor resets if every app from this vendor is uninstalled, unlike
        // Android's ANDROID_ID — acceptable here: a fresh kosync device id just looks like a
        // new device to KOReader's server, same as reinstalling on Android would after a
        // factory reset.
        koSyncRawDeviceId = UIDevice.currentDevice.identifierForVendor?.UUIDString ?: "dexxicon",
        koSyncDeviceModel = UIDevice.currentDevice.model,
        appVersionName = (NSBundle.mainBundle.infoDictionary?.get("CFBundleShortVersionString") as? String)
            ?: "unknown",
        // issue #628 — backups.
        backupStore = BackupStore(PlatformStorageContext()),
        backupPlatform = IosBackupPlatform(),
        // issue #937
        profileRegistry = OpenProfile.registry,
        profileHost = OpenProfile,
        onClose = downloadScope::cancel,
    )
    deferredAuth.delegate = container.authHeaderProvider
    // issue #719 — downloads the app was closed in the middle of.
    downloadScope.launch { downloadRepository.resumeInterrupted() }
    return container
}

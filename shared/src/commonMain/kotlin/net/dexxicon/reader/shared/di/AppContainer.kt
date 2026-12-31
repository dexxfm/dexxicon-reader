package net.dexxicon.reader.shared.di

import net.dexxicon.reader.core.common.currentTimeMillis
import kotlinx.coroutines.withContext
import kotlinx.coroutines.Dispatchers
import net.dexxicon.reader.core.data.BookFormatChoices
import net.dexxicon.reader.core.serverapi.browse.AudiobookshelfBrowseApi
import net.dexxicon.reader.core.serverapi.browse.BookOrbitMagazineApi
import net.dexxicon.reader.core.data.catalog.BookOrbitMagazines
import net.dexxicon.reader.core.data.catalog.AudiobookshelfCatalogSource
import net.dexxicon.reader.core.model.PageStreamInfo
import net.dexxicon.reader.core.data.catalog.KavitaCatalogSource
import net.dexxicon.reader.core.serverapi.browse.KavitaBrowseApi
import net.dexxicon.reader.core.serverapi.review.KavitaReviewApi
import net.dexxicon.reader.core.serverapi.hardcover.HardcoverApi
import net.dexxicon.reader.core.serverapi.hardcover.HardcoverAuthApi
import net.dexxicon.reader.core.data.SeriesReviews
import net.dexxicon.reader.core.data.CawpileRatings
import net.dexxicon.reader.core.serverapi.review.BookOrbitCawpileApi
import net.dexxicon.reader.core.data.catalog.KomgaCatalogSource
import net.dexxicon.reader.core.data.catalog.CalibreCatalogSource
import net.dexxicon.reader.core.data.catalog.StumpCatalogSource
import net.dexxicon.reader.core.serverapi.browse.CalibreBrowseApi
import net.dexxicon.reader.core.serverapi.browse.StumpApi
import net.dexxicon.reader.core.data.catalog.CodexCatalogSource
import net.dexxicon.reader.core.serverapi.browse.CodexApi
import net.dexxicon.reader.core.data.catalog.StorytellerCatalogSource
import net.dexxicon.reader.core.serverapi.browse.StorytellerApi
import net.dexxicon.reader.core.serverapi.browse.KomgaBrowseApi
import net.dexxicon.reader.core.data.catalog.WebDavCatalogSource
import net.dexxicon.reader.core.data.webdav.WebDavAnnotationSync
import net.dexxicon.reader.core.data.webdav.WebDavDetailsStore
import net.dexxicon.reader.core.data.webdav.WebDavProgressStore
import net.dexxicon.reader.core.network.NetworkStatus
import net.dexxicon.reader.core.serverapi.webdav.WebDavClient
import coil3.ImageLoader

import coil3.PlatformContext as CoilPlatformContext
import coil3.annotation.ExperimentalCoilApi
import coil3.network.ktor3.KtorNetworkFetcherFactory
import coil3.intercept.Interceptor as CoilInterceptor
import coil3.network.httpHeaders
import io.ktor.client.HttpClient
import io.ktor.client.request.prepareGet
import io.ktor.client.statement.bodyAsChannel
import io.ktor.client.request.get
import io.ktor.client.statement.readRawBytes
import io.ktor.http.HttpHeaders
import io.ktor.http.isSuccess
import net.dexxicon.reader.core.data.readwise.HighlightedBook
import net.dexxicon.reader.core.data.readwise.ReadwiseBookInfo
import net.dexxicon.reader.core.data.readwise.ReadwiseCover
import net.dexxicon.reader.core.data.readwise.ReadwiseLibrary
import net.dexxicon.reader.core.data.readwise.ReadwiseSync
import net.dexxicon.reader.core.data.readwise.SiteReadwiseStore
import net.dexxicon.reader.core.serverapi.readwise.Readwise
import net.dexxicon.reader.core.serverapi.readwise.ReadwiseApi
import io.ktor.utils.io.readAvailable
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.flow.first
import net.dexxicon.reader.core.common.DexxiconError
import net.dexxicon.reader.core.common.Outcome
import net.dexxicon.reader.core.model.BookDetail
import net.dexxicon.reader.core.model.BookSummary
import net.dexxicon.reader.core.model.BookSort
import net.dexxicon.reader.core.model.BookGroupKind
import net.dexxicon.reader.core.model.BookGroup
import net.dexxicon.reader.core.model.DownloadStatus
import net.dexxicon.reader.core.model.bookFileName
import net.dexxicon.reader.core.model.bookMimeType
import io.ktor.client.engine.HttpClientEngine
import io.ktor.http.Url
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import net.dexxicon.reader.core.data.BookActions
import net.dexxicon.reader.core.data.hardcover.HardcoverAccount
import net.dexxicon.reader.core.data.hardcover.HardcoverInfo
import net.dexxicon.reader.core.data.hardcover.HardcoverMatcher
import net.dexxicon.reader.core.data.hardcover.HardcoverSync
import net.dexxicon.reader.core.data.ReadAlongRepository
import net.dexxicon.reader.core.data.canonicalBookFileUrl
import net.dexxicon.reader.core.data.BookmarkRepository
import net.dexxicon.reader.core.data.CatalogRepository
import net.dexxicon.reader.core.data.CollectionsRepository
import net.dexxicon.reader.core.data.HighlightRepository
import net.dexxicon.reader.core.model.HighlightColor
import net.dexxicon.reader.core.data.ProgressSeeder
import net.dexxicon.reader.core.data.PeekBooks
import net.dexxicon.reader.core.data.ReadingProgressRepository
import net.dexxicon.reader.core.data.ServerProber
import net.dexxicon.reader.core.data.ServerRepository
import net.dexxicon.reader.core.data.auth.AuthHeaderProviderImpl
import net.dexxicon.reader.core.data.auth.OidcAuthenticator
import net.dexxicon.reader.core.data.auth.TokenManager
import net.dexxicon.reader.core.data.catalog.BookOrbitCatalogSource
import net.dexxicon.reader.core.data.catalog.GrimmoryCatalogSource
import net.dexxicon.reader.core.data.catalog.OpdsCatalogSource
import net.dexxicon.reader.core.data.stats.BookOrbitMeSource
import net.dexxicon.reader.core.data.stats.BookOrbitSessionHistory
import net.dexxicon.reader.core.data.stats.GrimmoryMeSource
import net.dexxicon.reader.core.data.stats.GrimmorySessionHistory
import net.dexxicon.reader.core.data.stats.ReadingSessionsRepository
import net.dexxicon.reader.core.serverapi.sessions.BookOrbitSessionHistoryApi
import net.dexxicon.reader.core.serverapi.sessions.GrimmorySessionHistoryApi
import net.dexxicon.reader.core.data.stats.BookOrbitStatsSource
import net.dexxicon.reader.core.data.stats.BookOrbitYearSource
import net.dexxicon.reader.core.data.stats.GrimmoryYearSource
import net.dexxicon.reader.core.data.stats.GrimmoryStatsSource
import net.dexxicon.reader.core.data.stats.StatsRepository
import net.dexxicon.reader.core.data.stats.ReadingHistoryRepository
import net.dexxicon.reader.core.serverapi.stats.BookOrbitStatsApi
import net.dexxicon.reader.core.serverapi.stats.BookOrbitReadingHistoryApi
import net.dexxicon.reader.core.serverapi.stats.GrimmoryStatsApi
import net.dexxicon.reader.core.serverapi.opds.OpdsClient
import net.dexxicon.reader.core.data.download.DownloadRepository
import net.dexxicon.reader.core.data.font.BookOrbitFontLibrary
import net.dexxicon.reader.core.data.sync.KoSyncRepository
import net.dexxicon.reader.core.data.sync.SyncServerRepository
import net.dexxicon.reader.core.data.sync.LibrarySeeder
import net.dexxicon.reader.core.data.sync.NativeProgressSync
import net.dexxicon.reader.core.data.sync.sessions.BookOrbitFileIds
import net.dexxicon.reader.core.data.sync.sessions.ReadingSessionOutbox
import net.dexxicon.reader.core.data.sync.sessions.ReadingSessions
import net.dexxicon.reader.core.data.sync.sessions.ServerSessionPoster
import net.dexxicon.reader.core.serverapi.sessions.ReadingSessionReportApi
import net.dexxicon.reader.core.database.DexxiconDatabase
import net.dexxicon.reader.core.datastore.AppPreferencesStore
import net.dexxicon.reader.core.data.sites.ComicVineInfo
import net.dexxicon.reader.core.data.sites.KeyAccount
import net.dexxicon.reader.core.data.social.SocialLibraryLink
import net.dexxicon.reader.core.data.sites.AniListAccount
import net.dexxicon.reader.core.data.sites.AniListInfo
import net.dexxicon.reader.core.data.sites.AniListSync
import net.dexxicon.reader.core.data.sites.MalAccount
import net.dexxicon.reader.core.data.sites.MalInfo
import net.dexxicon.reader.core.data.sites.MalSync
import net.dexxicon.reader.core.data.sites.MalTrendingRepository
import net.dexxicon.reader.core.data.sites.MetronSync
import net.dexxicon.reader.core.data.sites.ReadingSite
import net.dexxicon.reader.core.data.sites.SiteCaller
import net.dexxicon.reader.core.data.sites.SiteMatches
import net.dexxicon.reader.core.data.sites.summaryOn
import net.dexxicon.reader.core.datastore.SiteStore
import net.dexxicon.reader.core.serverapi.comicvine.ComicVineApi
import net.dexxicon.reader.core.serverapi.mal.MalApi
import net.dexxicon.reader.core.serverapi.anilist.AniListApi
import net.dexxicon.reader.core.serverapi.anilist.AniListUserApi
import net.dexxicon.reader.core.serverapi.mal.MalAuthApi
import net.dexxicon.reader.core.serverapi.metron.MetronApi
import net.dexxicon.reader.core.datastore.HardcoverStore
import net.dexxicon.reader.core.datastore.EndOfBookSettings
import net.dexxicon.reader.core.datastore.EndOfBookStore
import net.dexxicon.reader.core.datastore.SeriesStreamStore
import net.dexxicon.reader.core.datastore.PairingSettings
import net.dexxicon.reader.core.data.lookup.Dictionaries
import net.dexxicon.reader.core.data.lookup.EnglishDictionary
import net.dexxicon.reader.core.data.lookup.OnlineLookUp
import net.dexxicon.reader.core.data.lookup.SavedWordRepository
import net.dexxicon.reader.core.data.lookup.Translator
import net.dexxicon.reader.core.datastore.LookUpStore
import net.dexxicon.reader.core.datastore.PairingStore
import net.dexxicon.reader.core.data.pairing.AudiobookPairs
import net.dexxicon.reader.core.data.pairing.NarrationAudio
import net.dexxicon.reader.core.data.pairing.NarrationAudiobooks
import net.dexxicon.reader.core.data.pairing.EmbeddedNarration
import net.dexxicon.reader.core.data.whatsnext.WhatsNextRepository
import net.dexxicon.reader.core.data.whatsnext.MangaNext
import net.dexxicon.reader.core.serverapi.anilist.AniListNextApi
import net.dexxicon.reader.core.data.EndOfBookRules
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.stateIn
import net.dexxicon.reader.core.datastore.SocialStore
import net.dexxicon.reader.core.data.social.SocialRepository
import net.dexxicon.reader.core.data.social.TrendingRepository
import net.dexxicon.reader.core.serverapi.review.KavitaSocialApi
import net.dexxicon.reader.core.datastore.PlayerPreferencesStore
import net.dexxicon.reader.core.datastore.ReaderPreferencesStore
import net.dexxicon.reader.core.datastore.SyncStateStore
import net.dexxicon.reader.core.datastore.BackupStore
import net.dexxicon.reader.core.data.backup.BackupManager
import net.dexxicon.reader.core.data.backup.BackupPlatform
import net.dexxicon.reader.core.data.backup.CredentialSlot
import net.dexxicon.reader.core.data.backup.NoBackupPlatform
import net.dexxicon.reader.core.data.backup.RefreshTokenSource
import net.dexxicon.reader.core.data.backup.RoomBackupLocalData
import net.dexxicon.reader.core.serverapi.backup.CloudOAuthApi
import net.dexxicon.reader.core.serverapi.backup.GoogleDriveApi
import net.dexxicon.reader.core.serverapi.backup.GoogleDriveOAuth
import net.dexxicon.reader.core.serverapi.backup.OneDriveApi
import net.dexxicon.reader.core.serverapi.backup.OneDriveOAuth
import net.dexxicon.reader.core.network.AuthHeaderProvider
import net.dexxicon.reader.core.network.createHttpClient
import net.dexxicon.reader.core.security.CredentialStore
import net.dexxicon.reader.core.serverapi.annotation.AnnotationApi
import net.dexxicon.reader.core.serverapi.auth.NativeAuthApi
import net.dexxicon.reader.core.serverapi.auth.NativeAuthClient
import net.dexxicon.reader.core.serverapi.bookmark.BookmarkApi
import net.dexxicon.reader.core.serverapi.browse.BookOrbitBrowseApi
import net.dexxicon.reader.core.serverapi.browse.BookOrbitReadAlongApi
import net.dexxicon.reader.core.serverapi.browse.GrimmoryBrowseApi
import net.dexxicon.reader.core.serverapi.kosync.KoSyncApi
import net.dexxicon.reader.core.serverapi.oidc.OidcApi
import net.dexxicon.reader.core.serverapi.oidc.OidcClient
import net.dexxicon.reader.core.serverapi.progress.NativeProgressApi
import net.dexxicon.reader.core.serverapi.user.NativeUserApi
import net.dexxicon.reader.shared.home.liveHomeLayout
import net.dexxicon.reader.shared.reader.lookup.LookUpDevice
import net.dexxicon.reader.shared.reader.lookup.LookUpPorts
import net.dexxicon.reader.shared.reader.readalong.ai.ReadAlongAi
import net.dexxicon.reader.shared.reader.readalong.ai.ReadAlongAiBooks
import net.dexxicon.reader.shared.reader.readalong.ai.ReadAlongTimingsStore
import net.dexxicon.reader.shared.reader.xray.XRayLocalAi
import net.dexxicon.reader.shared.reader.xray.XRayModelFiles
import net.dexxicon.reader.shared.reader.xray.XRayModelSpec
import net.dexxicon.reader.shared.reader.xray.xrayFreeBytes
import net.dexxicon.reader.shared.reader.lookup.LookUpServices
import net.dexxicon.reader.shared.servers.ServerCheck
import net.dexxicon.reader.shared.endofbook.EndOfBookSessions
import net.dexxicon.reader.shared.seriesstream.SeriesStream
import net.dexxicon.reader.shared.player.AudiobookOptionsBridge
import net.dexxicon.reader.shared.player.NowPlaying
import net.dexxicon.reader.core.data.profile.ProfileRegistry
import net.dexxicon.reader.shared.profile.ProfileHost
import net.dexxicon.reader.shared.profile.ProfilesController
import net.dexxicon.reader.shared.player.AudiobookRef
import net.dexxicon.reader.shared.player.PlayerActions
import net.dexxicon.reader.shared.player.PlayerUiSnapshot
import net.dexxicon.reader.shared.carplay.CarPlayLibraryBridge
import net.dexxicon.reader.shared.reader.AudiobookProgressSync
import net.dexxicon.reader.shared.reader.comic.ComicProgressBridge
import net.dexxicon.reader.shared.reader.epub.EpubProgressBridge
import net.dexxicon.reader.shared.reader.epub.EpubReaderActions
import net.dexxicon.reader.shared.reader.epub.EpubReaderNativeState
import net.dexxicon.reader.shared.reader.pdf.PdfProgressBridge
import net.dexxicon.reader.shared.reader.pdf.PdfReaderActions
import net.dexxicon.reader.shared.reader.pdf.PdfReaderNativeState

/**
 * Manual (non-Hilt) composition root for `:shared`'s commonMain UI. Every `:core:*` module
 * Phase 1 ported to KMP has the same constraint documented on its own `di` module in `:app`
 * (`ServerAuthModule`, `DatabaseModule`, …): the Hilt Gradle plugin refuses to apply to a
 * Kotlin Multiplatform module at all, and `javax.inject` doesn't exist on iOS to begin with —
 * so `:shared` can't reuse `:app`'s Hilt graph and wires its own, smaller one here instead.
 * [createAppContainer] (expect, one `actual` per platform) supplies the handful of pieces
 * that genuinely differ per platform — the Ktor engine, [CredentialStore], and the Room
 * database builder; everything else is identical and lives in this constructor.
 *
 * The shared [HttpClient] uses the real [AuthHeaderProviderImpl] (issue #74 — commonMain since
 * this class; Slice 1/2 used [net.dexxicon.reader.core.network.NoAuthHeaderProvider], since
 * login and SSO discovery are the only calls that don't need a resolved `Authorization`
 * header). Building it hits the same real Dagger-shaped cycle `:app`'s `ServerAuthModule`
 * already solves for the same reason — `AuthHeaderProviderImpl` needs [TokenManager], which
 * needs [NativeAuthClient], which needs this very [httpClient] — broken here with a plain
 * deferred adapter object instead of Dagger's `Provider<T>` (there's no DI container to ask
 * for one): [httpClient] is built against [authHeaderProvider], which forwards to
 * [realAuthHeaderProvider] — set once, after every other `val` below has finished
 * constructing — rather than against the real implementation directly.
 *
 * [io] has no commonMain default (unlike `:app`'s Hilt providers, which can default to
 * `@Dispatcher(IO)`) — `kotlinx.coroutines.Dispatchers.IO` is `internal` on Kotlin/Native
 * (public on Android/JVM only), so a `= Dispatchers.IO` default living in commonMain code
 * fails to compile for the iOS target. Each platform's `createAppContainer` actual supplies
 * its own: `Dispatchers.IO` on Android, `Dispatchers.Default` on iOS (no Native equivalent
 * of the JVM's large-pool blocking-IO dispatcher; `Default`'s core-sized pool is the
 * standard KMP substitute here).
 *
 * [ProgressSeeder] is [progressRepository] itself (Phase 4 restructure, issue #126) —
 * `ReadingProgressRepository` moved to commonMain once `KoSyncRepository`/`DownloadRepository`
 * did, closing the gap the Slice 2 (issue #70) doc comment used to describe here (a
 * `NoOpProgressSeeder` stub, since removed). `OidcAuthenticator` now gets the real thing, so
 * signing in a new server actually seeds its "continue reading" rows on `:shared` too.
 *
 * [imageLoader] (issue #78) is Coil 3's [ImageLoader], built against this same [httpClient]
 * via [KtorNetworkFetcherFactory] rather than a second, unauthenticated client — cover images
 * on private catalogs need the same `Authorization` header everything else does. Needs one
 * more platform-supplied value, [coilPlatformContext] (Coil's own `PlatformContext` — aliased
 * to [CoilPlatformContext] on the import here to avoid colliding with this file's own
 * [PlatformContext]): Android's is `android.content.Context` itself (a typealias), iOS's is
 * `coil3.PlatformContext.INSTANCE`, a singleton with nothing to configure.
 *
 * [bookActions] (issue #84, superseding the narrower `ReadingStatusActions` this class used to
 * expose before issue #126 made the real `BookActions` commonMain) is built with [scope], not
 * a screen's own `rememberCoroutineScope()`, so a status push outlives the screen that started
 * it.
 *
 * [audiobookProgressSync] (issue #114) is iOS's native audiobook player's path to resume
 * position + local/remote progress sync — same [scope]-outlives-the-screen reasoning as
 * [bookActions], and the same "deliberately narrower than the full native-app class" shape;
 * see [AudiobookProgressSync]'s own doc comment for exactly what it reuses vs. reimplements.
 *
 * [downloadRepository] and [koSyncRawDeviceId]/[koSyncDeviceModel] (issue #126) are the three
 * remaining genuinely platform-specific pieces `createAppContainer` supplies: the real
 * `WorkManager`-backed implementation on Android vs. an honest "not supported yet" stub on
 * iOS, and the one-time device id/model each platform resolves with its own native API
 * (`Settings.Secure`/`Build.MODEL` vs. `UIDevice`) — see [DownloadRepository]'s and
 * [KoSyncRepository]'s own doc comments. Everything else `:core:data`'s progress-sync stack
 * needs ([SyncStateStore], [NativeProgressSync], [LibrarySeeder], [KoSyncRepository],
 * [progressRepository], [bookActions]) is built here from those three plus what this class
 * already has.
 *
 * [appPreferences] (issue #133) is likewise platform-supplied — Android's `createAppContainer`
 * reuses the same instance [downloadRepository] already needed one of; iOS builds a fresh one.
 * See [AppPreferencesStore]'s own doc comment for why constructing more than once is safe.
 *
 * [readerPreferences]/[playerPreferences] and [koSyncRepository]/[syncStateStore] (issue #145)
 * follow the same shape for Settings' Book Defaults and Reading sync sections respectively —
 * platform-supplied stores plus a repository this class already builds for other reasons,
 * simply made public.
 */
class AppContainer(
    engine: HttpClientEngine,
    credentialStore: CredentialStore,
    database: DexxiconDatabase,
    io: CoroutineDispatcher,
    coilPlatformContext: CoilPlatformContext,
    val downloadRepository: DownloadRepository,
    /** Phase 4 Stage H (issue #145) — public so Settings' Reading sync section can read
     * [SyncStateStore.lastSyncedAt] directly, the same way [appPreferences] already is. */
    val syncStateStore: SyncStateStore,
    koSyncRawDeviceId: String,
    koSyncDeviceModel: String,
    /** Phase 4 Stage D (issue #133) — Library's view-mode toggle and cover-tap-action need
     * this directly, the same way [progressRepository]/[bookActions] are exposed publicly. */
    val appPreferences: AppPreferencesStore,
    /** Phase 4 Stage H (issue #145) — Settings' Book Defaults sub-screens. Platform-supplied
     * the same way [appPreferences] is; see [ReaderPreferencesStore]'s own doc comment for
     * why it moved to commonMain. */
    val readerPreferences: ReaderPreferencesStore,
    val playerPreferences: PlayerPreferencesStore,
    /** issue #568 — Hardcover's account, switches and book matches. */
    hardcoverStore: HardcoverStore,
    /** issue #569 — the Kavita readers you follow, and those seen in reviews. */
    socialStore: SocialStore,
    /** issues #585, #586, #587 — each reading site's store, by [ReadingSite.id]. */
    siteStore: (String) -> SiteStore,
    /** issue #583 — what happens when you finish a book, and What's next's setup. */
    val endOfBookStore: EndOfBookStore,
    /** issue #617 — books and their audiobooks. */
    val pairingStore: PairingStore,
    /** issue #612 — reading on into the next issue of a comic or manga series. */
    val seriesStreamStore: SeriesStreamStore,
    /** issue #619 — the dictionary and translation settings. */
    lookUpStore: LookUpStore,
    /** issue #619 — where the English dictionary is kept once downloaded. */
    dictionaryDirectory: String,
    /** issue #619 — the phone's voice, clipboard and language names, for the look-up sheet. */
    lookUpDevice: LookUpDevice,
    /** issue #619 — the phone's own translation; null where it has none (iOS before 18). */
    translator: Translator?,
    fontDirectory: String,
    /** issue #617 — where narration inside a book's EPUB is copied out to play on its own. */
    narrationDirectory: String,
    /** issue #616 — where details read from WebDAV books (and their covers) are kept. */
    webDavDirectory: String,
    /** issue #616 — the network right now: WebDAV book details are read on Wi-Fi. */
    networkStatus: () -> NetworkStatus,
    /** issue #811 — where X-Ray's downloaded AI model is kept (not backed up). */
    xrayModelDirectory: String,
    /**
     * issue #870 — where Read Along (AI)'s listening model and each book's matched timings are kept
     * (not backed up): beside X-Ray's model unless a platform says otherwise.
     */
    readAlongDirectory: String = siblingFolder(xrayModelDirectory, "readalong"),
    /** Phase 4 Stage E1 (issue #136) — Settings' About row. Resolved once per platform, same
     * "plain value, no expect/actual needed" shape as [koSyncRawDeviceId]/[koSyncDeviceModel]:
     * Android reads it via `PackageManager` (the same call
     * [net.dexxicon.reader.core.common.crash.CrashReporter.deviceBlock] already makes for the
     * same value), iOS via `NSBundle.mainBundle`'s `CFBundleShortVersionString`. */
    val appVersionName: String,
    /** issue #259 — Book Detail's "save a copy" button. Null where the platform has no
     *  user-visible place to save a book file (iOS, for now), which hides the button. */
    val bookFileWriter: BookFileWriter? = null,
    /** issue #628 — how this device backs up (place, schedule, last backup). */
    backupStore: BackupStore? = null,
    /** issue #628 — Google through Play services and WorkManager (Android), iCloud and background tasks (iOS). */
    val backupPlatform: BackupPlatform = NoBackupPlatform,
    /** issue #937 — this device's profiles; everything else here is the active one's. */
    profileRegistry: ProfileRegistry? = null,
    profileHost: ProfileHost? = null,
    /** issue #937 — what the platform started for this container and [close] should end. */
    private val onClose: () -> Unit = {},
) {
    /** Process-lifetime scope for [AuthHeaderProviderImpl]'s server-list collector — mirrors
     * `:app`'s `@ApplicationScope` (`CoroutineScope(SupervisorJob() + Dispatchers.Default)`)
     * closely enough for this one purpose without needing a second platform-supplied
     * dispatcher; [io] already differs correctly per platform (see this class's doc comment). */
    private val scope = CoroutineScope(SupervisorJob() + io)

    /**
     * issue #937 — iOS, when another profile opens: ends this one's background work. Not needed
     * on Android, where changing profiles starts the app again.
     */
    fun close() {
        onClose()
        scope.cancel()
    }

    /** issue #937 — switching profiles, and their PINs. Its work outlives [close], which it calls for. */
    val profiles: ProfilesController? = if (profileRegistry == null || profileHost == null) null else {
        ProfilesController(
            registry = profileRegistry,
            host = profileHost,
            activeId = profileRegistry.current.active.id,
            scope = CoroutineScope(SupervisorJob() + Dispatchers.Main),
            now = { currentTimeMillis() },
            stopPlayback = { onMiniPlayerDismiss() },
        )
    }

    private lateinit var realAuthHeaderProvider: AuthHeaderProvider

    /** Forwards to [realAuthHeaderProvider] once it exists (see this class's doc comment for
     * why the cycle needs this indirection). Exposed publicly (issue #99) — the reader-launch
     * hand-off needs a fresh `Authorization` header for a book's acquisition URL, and this is
     * the same provider [httpClient] itself uses, so the header always matches what a real
     * network call would have sent. */
    val authHeaderProvider: AuthHeaderProvider = object : AuthHeaderProvider {
        override fun authHeader(url: Url, method: String) = realAuthHeaderProvider.authHeader(url, method)
        override fun refreshAuthHeader(url: Url, rejected: String?) =
            realAuthHeaderProvider.refreshAuthHeader(url, rejected)
        override suspend fun awaitAuthHeader(url: Url, method: String) =
            realAuthHeaderProvider.awaitAuthHeader(url, method)
        override fun answerChallenge(url: Url, method: String, challenge: String) =
            realAuthHeaderProvider.answerChallenge(url, method, challenge)
        override suspend fun awaitChallengeAnswer(url: Url, method: String, challenge: String) =
            realAuthHeaderProvider.awaitChallengeAnswer(url, method, challenge)
        override suspend fun freshAuthHeader(url: Url) = realAuthHeaderProvider.freshAuthHeader(url)
        override fun isAuthRejection(url: Url, status: Int) = realAuthHeaderProvider.isAuthRejection(url, status)
        override suspend fun awaitRefreshedAuthHeader(url: Url, rejected: String?) =
            realAuthHeaderProvider.awaitRefreshedAuthHeader(url, rejected)
    }
    private val httpClient: HttpClient = createHttpClient(engine, authHeaderProvider)
    val fontLibrary = BookOrbitFontLibrary(httpClient, fontDirectory, io)

    /** issue #811, part 3 — X-Ray's downloaded AI model: downloaded once, for phones without built-in AI. */
    val xrayModel: XRayModelFiles = XRayModelFiles(
        httpClient, xrayModelDirectory, io, scope, networkStatus,
        spec = XRayLocalAi.testSpec ?: XRayModelSpec.QWEN,
        freeBytes = ::xrayFreeBytes,
    )
        .also { XRayLocalAi.files = it }

    /** issue #870 — Read Along (AI): the listening model (downloaded once, for every book) and the timings matched. */
    private val readAlongModel: XRayModelFiles = XRayModelFiles(
        httpClient, "$readAlongDirectory-model", io, scope, networkStatus,
        spec = ReadAlongAi.WHISPER,
        freeBytes = ::xrayFreeBytes,
    )
    private val readAlongStore = ReadAlongTimingsStore(readAlongDirectory, io)

    /** issue #619 — the dictionary, translation, Wiktionary, Wikipedia and saved words. */
    val lookUp: LookUpPorts = LookUpServices(
        scope = scope,
        dictionaries = Dictionaries(httpClient, dictionaryDirectory, io, EnglishDictionary(httpClient, dictionaryDirectory, io)),
        online = OnlineLookUp(httpClient),
        store = lookUpStore,
        words = SavedWordRepository(database.savedWordDao(), io),
        translator = translator,
        device = lookUpDevice,
    )

    private val nativeAuthApi = NativeAuthApi(httpClient)
    private val nativeAuthClient = NativeAuthClient(nativeAuthApi)
    private val nativeUserApi = NativeUserApi(httpClient)

    /** issue #291 — OPDS catalogs: browsing (via [catalogRepository]) and Add server's test. */
    val opdsClient = OpdsClient(httpClient)
    private val oidcApi = OidcApi(httpClient)
    private val oidcClient = OidcClient(oidcApi)
    private val bookOrbitBrowseApi = BookOrbitBrowseApi(httpClient)
    private val grimmoryBrowseApi = GrimmoryBrowseApi(httpClient)
    private val komgaBrowseApi = KomgaBrowseApi(httpClient)
    private val kavitaBrowseApi = KavitaBrowseApi(httpClient)

    /** issue #329 */
    private val calibreBrowseApi = CalibreBrowseApi(httpClient)

    /** issue #353 — one API and one source: Library browsing, Continue reading and sync share them. */
    private val stumpApi = StumpApi(httpClient)
    private val stumpSource = StumpCatalogSource(stumpApi)

    /** issue #511 — likewise for Codex. */
    private val codexApi = CodexApi(httpClient)
    private val codexSource = CodexCatalogSource(codexApi)

    /** issue #354 — and for Storyteller: browsing and Continue reading share its book list. */
    private val storytellerApi = StorytellerApi(httpClient)
    private val storytellerSource = StorytellerCatalogSource(storytellerApi)

    /** issue #328 — one instance: Library browsing and Continue reading share its caches. */
    private val kavitaSource = KavitaCatalogSource(kavitaBrowseApi)
    private val audiobookshelfBrowseApi = AudiobookshelfBrowseApi(httpClient)

    /** issue #352 — one instance: Library browsing and Continue reading share it. */
    private val audiobookshelfSource = AudiobookshelfCatalogSource(audiobookshelfBrowseApi) { serverId, bookIds ->
        // issue #873 — what was kept for an item with an ebook too, as an audiobook, moves to its half.
        progressRepository.moveAudiobooksToHalves(serverId, bookIds)
    }
    private val nativeProgressApi = NativeProgressApi(httpClient)
    private val koSyncApi = KoSyncApi(httpClient)

    @OptIn(ExperimentalCoilApi::class)
    val imageLoader: ImageLoader = ImageLoader.Builder(coilPlatformContext)
        .components {
            add(KtorNetworkFetcherFactory(httpClient = httpClient))
            add(AcceptImages)
        }
        .build()

    val tokenManager: TokenManager = TokenManager(nativeAuthClient, credentialStore)
    val serverProber: ServerProber =
        ServerProber(nativeAuthClient, io, komgaBrowseApi, kavitaBrowseApi, audiobookshelfBrowseApi, calibreBrowseApi, stumpApi, codexApi,
            storytellerApi,
        )
    val serverRepository: ServerRepository = ServerRepository(
        serverDao = database.serverDao(),
        credentialStore = credentialStore,
        tokenManager = tokenManager,
        nativeUserApi = nativeUserApi,
        io = io,
        bookmarkDao = database.bookmarkDao(),
        highlightDao = database.highlightDao(),
        readingProgressDao = database.readingProgressDao(),
        savedWordDao = database.savedWordDao(),
        downloadRepository = downloadRepository,
        onDeleted = {
            socialStore.forgetServer(it)
            // issue #616 — read when a server is removed, long after the container is built.
            webDavSource.forget(it)
        },
        onSweep = { socialStore.keepServers(it) },
    )

    /** issue #544 — Turn on's connection test of a saved, turned-off server. */
    val serverCheck: ServerCheck = ServerCheck(
        probe = serverProber::probe,
        loadFeed = { url -> opdsClient.feed(url) },
        signedInAs = serverRepository::signedInAs,
        savedPassword = credentialStore::getPassword,
        listWebDav = { webDavSource.list(it.baseUrl, "", fresh = true) },
    )

    /** issue #616 — WebDAV folders: one client, one progress-file store, one catalog source. */
    private val webDavClient = WebDavClient(httpClient)
    private val webDavProgressStore = WebDavProgressStore(webDavClient)
    private val webDavAnnotations = WebDavAnnotationSync(webDavProgressStore, database.highlightDao(), database.bookmarkDao())
    val webDavSource: WebDavCatalogSource = WebDavCatalogSource(
        client = webDavClient,
        detailsStore = WebDavDetailsStore(webDavDirectory),
        networkStatus = networkStatus,
        readOnMobileData = { appPreferences.preferences.first().bookDetailsOnMobileData },
        background = scope,
    )

    private val nativeProgressSync = NativeProgressSync(
        nativeProgressApi, bookOrbitBrowseApi, syncStateStore, io, stumpApi, codexApi, storytellerApi, webDavProgressStore,
    )
    private val librarySeeder = LibrarySeeder(
        grimmoryBrowseApi, bookOrbitBrowseApi, komgaBrowseApi, kavitaSource, io, audiobookshelfSource,
        onCoverShapes = { appPreferences.addCoverShapes(it) },
        stump = stumpSource,
        codex = codexSource,
        storyteller = storytellerSource,
    )
    /** issue #542 — KOReader sync servers, picked per library. */
    val syncServerRepository = SyncServerRepository(database.syncServerDao(), database.serverDao(), credentialStore, io)

    /** Phase 4 Stage H (issue #145) — public so Settings' Reading sync section can call
     * [KoSyncRepository.verify] directly, the same shape [progressRepository] already has. */
    val koSyncRepository = KoSyncRepository(
        api = koSyncApi,
        credentialStore = credentialStore,
        syncStateStore = syncStateStore,
        httpClient = httpClient,
        io = io,
        rawDeviceId = koSyncRawDeviceId,
        deviceModel = koSyncDeviceModel,
        accountFor = syncServerRepository::accountFor,
    )
    /** issue #822 — books read on Peek. One per app: Android's readers get this one through Hilt. */
    val peekBooks: PeekBooks = PeekBooks(appPreferences.peekBooks, appPreferences::setPeek)

    val progressRepository: ReadingProgressRepository = ReadingProgressRepository(
        dao = database.readingProgressDao(),
        koSync = koSyncRepository,
        nativeSync = nativeProgressSync,
        librarySeeder = librarySeeder,
        serverRepository = serverRepository,
        tokenManager = tokenManager,
        downloadRepository = downloadRepository,
        appScope = scope,
        io = io,
        peekBooks = peekBooks,
    )

    /** issue #932 — the format each book opens in, where its server has it in several. */
    val bookFormats: BookFormatChoices = BookFormatChoices(
        chosen = appPreferences.bookFormats,
        store = appPreferences::setBookFormat,
        progress = progressRepository.observeAll(),
        downloads = downloadRepository.downloads,
    )

    /** Phase 2 of the shared-reader-chrome redesign (issue #183) — moved to commonMain
     * alongside [progressRepository] (same [BookmarkRepository]/[HighlightRepository] doc
     * comment reasoning); built by hand here for the same reason as everything else in
     * this class. */
    val bookmarkRepository: BookmarkRepository = BookmarkRepository(
        dao = database.bookmarkDao(),
        api = BookmarkApi(httpClient),
        serverRepository = serverRepository,
        io = io,
        webDav = webDavAnnotations,
    )
    val highlightRepository: HighlightRepository = HighlightRepository(
        dao = database.highlightDao(),
        api = AnnotationApi(httpClient),
        serverRepository = serverRepository,
        io = io,
        webDav = webDavAnnotations,
    )

    /** issue #495 — BookOrbit narration for read-along EPUBs. */
    val readAlongRepository: ReadAlongRepository = ReadAlongRepository(
        api = BookOrbitReadAlongApi(httpClient),
        serverRepository = serverRepository,
        io = io,
    )

    val oidcAuthenticator: OidcAuthenticator = OidcAuthenticator(
        oidcClient = oidcClient,
        serverRepository = serverRepository,
        progressSeeder = progressRepository,
        tokenManager = tokenManager,
        io = io,
    )
    /** issue #617 — a book's narration, played without its text. */
    val narrationAudiobooks = NarrationAudiobooks(
        readAlongRepository,
        EmbeddedNarration(downloadRepository, narrationDirectory, io),
    )
    /** issue #784 — magazines, on BookOrbit 3.13.0 and later. */
    val magazines: BookOrbitMagazines = BookOrbitMagazines(BookOrbitMagazineApi(httpClient)) { serverRepository.get(it) }

    val catalogRepository: CatalogRepository = CatalogRepository(
        serverRepository = serverRepository,
        grimmorySource = GrimmoryCatalogSource(grimmoryBrowseApi),
        bookOrbitSource = BookOrbitCatalogSource(bookOrbitBrowseApi, hasMagazines = { magazines.supports(it) }) { serverId, bookIds ->
            // issue #755 — what was kept for a merged book as an audiobook moves to its half.
            progressRepository.moveAudiobooksToHalves(serverId, bookIds)
        },
        komgaSource = KomgaCatalogSource(komgaBrowseApi),
        kavitaSource = kavitaSource,
        audiobookshelfSource = audiobookshelfSource,
        opdsSource = OpdsCatalogSource(opdsClient),
        io = io,
        calibreSource = CalibreCatalogSource(calibreBrowseApi),
        stumpSource = stumpSource,
        codexSource = codexSource,
        storytellerSource = storytellerSource,
        narration = narrationAudiobooks,
        webDavSource = webDavSource,
    )
    private val bookOrbitStatsApi = BookOrbitStatsApi(httpClient)

    /** issues #731, #732, #743 — changing your servers' collections; a pinned one follows a rename or a delete. */
    val collections: CollectionsRepository =
        CollectionsRepository(serverRepository.servers, catalogRepository::collectionEditor, io) { change ->
            appPreferences.setHomeLayout(change(liveHomeLayout().first()))
        }

    /** This device has no connection at all. */
    val isOffline: () -> Boolean = { networkStatus() == NetworkStatus.UNAVAILABLE }

    /** issue #617 — a book's audiobook, or an audiobook's book, on any of your servers. */
    val audiobookPairs: AudiobookPairs = AudiobookPairs(catalogRepository, pairingStore)

    /** issue #870 — what a book needs for Read Along (AI). */
    val readAlongAi: ReadAlongAiBooks = ReadAlongAiBooks(
        audiobookPairs, catalogRepository, downloadRepository, pairingStore, readAlongModel, readAlongStore,
    )
    private val grimmoryStatsApi = GrimmoryStatsApi(httpClient)

    /** issue #535 — reading sessions read back, for book details and Stats › Me. */
    val sessionHistory: ReadingSessionsRepository = ReadingSessionsRepository(
        servers = serverRepository.servers,
        bookOrbit = BookOrbitSessionHistory(BookOrbitSessionHistoryApi(httpClient), bookOrbitStatsApi),
        grimmory = GrimmorySessionHistory(GrimmorySessionHistoryApi(httpClient), grimmoryStatsApi),
        io = io,
    )

    /** issue #455 — the Stats screen. */
    val statsRepository: StatsRepository = run {
        val bookOrbitStats = bookOrbitStatsApi
        val grimmoryStats = grimmoryStatsApi
        val grimmory = GrimmoryStatsSource(grimmoryStats)
        StatsRepository(
            servers = serverRepository.servers,
            bookOrbit = BookOrbitStatsSource(bookOrbitStats),
            grimmory = grimmory,
            io = io,
            // issue #506 — Year in Review.
            bookOrbitYear = BookOrbitYearSource(bookOrbitStats, bookOrbitBrowseApi),
            grimmoryYear = GrimmoryYearSource(grimmoryStats, grimmory),
            highlightsBetween = { from, to -> highlightRepository.createdBetween(from, to) },
            bookNames = {
                database.readingProgressDao().all().associate { "${it.serverId}/${it.bookId}" to (it.title to it.author) }
            },
            // issue #535 — more on Me.
            bookOrbitMe = BookOrbitMeSource(bookOrbitStats),
            grimmoryMe = GrimmoryMeSource(grimmoryStats),
            sessions = sessionHistory,
        )
    }
    /** issue #585 — MyAnimeList (manga): sign-in, sync, lists, Top manga; reviews from AniList (#602). */
    val malStore: SiteStore = siteStore(ReadingSite.MYANIMELIST.id)
    private val malApi = MalApi(httpClient)
    val malAccount = MalAccount(
        api = malApi,
        authApi = MalAuthApi(httpClient),
        credentials = credentialStore,
        store = malStore,
        // MAL doesn't publish its limit; a request a second keeps well clear of it.
        caller = SiteCaller(ReadingSite.MYANIMELIST.label, { currentTimeMillis() }, perMinute = 60),
        scope = scope,
        now = { currentTimeMillis() },
    )
    private val malMatches = SiteMatches(malStore, { currentTimeMillis() })
    val malSync = MalSync(
        api = malApi,
        account = malAccount,
        matches = malMatches,
        serverRepository = serverRepository,
        catalogRepository = catalogRepository,
        progressRepository = progressRepository,
        scope = scope,
        now = { currentTimeMillis() },
    )
    private val aniListApi = AniListApi(httpClient)

    // AniList allows 90 a minute, and has been running at 30 for a while.
    private val aniListCaller = SiteCaller("AniList", { currentTimeMillis() }, perMinute = 25)
    val malInfo = MalInfo(
        api = malApi,
        aniList = aniListApi,
        aniListCaller = aniListCaller,
        account = malAccount,
        sync = malSync,
        matches = malMatches,
        serverRepository = serverRepository,
        now = { currentTimeMillis() },
    )
    val malNotFound = malMatches.unmatched

    /** MyAnimeList's Sync now: reading progress, then collections copied with Keep it in step. */
    suspend fun malSyncNow() {
        malSync.syncNow()
        malInfo.keepCopiesInStep { copy -> copiedGroupBooks(copy.serverId, copy.groupKind, copy.groupId, copy.groupName) }
    }

    /** A copied group's books as they are now (up to 1,000); null when the server can't be read. */
    suspend fun copiedGroupBooks(serverId: String, kind: String, groupId: String, name: String): List<BookSummary>? {
        val group = BookGroup(serverId, BookGroupKind.valueOf(kind), groupId, name)
        val books = mutableListOf<BookSummary>()
        for (page in 0 until MAL_COPY_PAGES) {
            val result = catalogRepository.groupBooks(listOf(group), null, BookSort.TITLE, page, pageSize = 100)
            val value = (result as? Outcome.Success)?.value ?: return null
            books += value.books.mapNotNull { it.summaryOn(serverId) }
            if (!value.hasMore) break
        }
        return books
    }

    /**
     * issue #603 — AniList (manga): sign-in, sync beside MyAnimeList's, your lists in Collections,
     * groups copied as your own lists, and the people you follow. Shares the reviews' caller,
     * so the app keeps under AniList's one request limit.
     */
    val aniListStore: SiteStore = siteStore(ReadingSite.ANILIST.id)
    private val aniListUserApi = AniListUserApi(aniListApi)
    val aniListAccount = AniListAccount(
        api = aniListUserApi,
        credentials = credentialStore,
        store = aniListStore,
        caller = aniListCaller,
        scope = scope,
        now = { currentTimeMillis() },
    )
    private val aniListMatches = SiteMatches(aniListStore, { currentTimeMillis() })
    val aniListSync = AniListSync(
        api = aniListUserApi,
        account = aniListAccount,
        matches = aniListMatches,
        malMatch = { key -> malMatches.cached(key)?.id },
        serverRepository = serverRepository,
        catalogRepository = catalogRepository,
        progressRepository = progressRepository,
        scope = scope,
        now = { currentTimeMillis() },
    )
    val aniListInfo = AniListInfo(
        api = aniListUserApi,
        account = aniListAccount,
        sync = aniListSync,
        matches = aniListMatches,
        malLinks = {
            val names = serverRepository.servers.first().associate { it.id to it.displayName }
            malMatches.byId().mapNotNull { (id, m) ->
                val serverId = m.serverId?.takeIf { it in names } ?: return@mapNotNull null
                id to SocialLibraryLink(serverId, names[serverId], bookId = m.bookId, seriesName = m.title)
            }.toMap()
        },
        serverRepository = serverRepository,
        now = { currentTimeMillis() },
    )
    val aniListNotFound = aniListMatches.unmatched

    /** AniList's Sync now: reading progress, then groups copied with Keep it in step. */
    suspend fun aniListSyncNow() {
        aniListSync.syncNow()
        aniListInfo.keepCopiesInStep { serverId, groupId, name, kind -> copiedGroupBooks(serverId, kind, groupId, name) }
    }

    /** issue #586 — Comic Vine (comics): issue details and story arcs, with the reader's own key. */
    val comicVineStore: SiteStore = siteStore(ReadingSite.COMIC_VINE.id)
    val comicVineApi = ComicVineApi(httpClient)
    val comicVineAccount = KeyAccount(
        site = ReadingSite.COMIC_VINE,
        credentials = credentialStore,
        store = comicVineStore,
        // 200 an hour per resource, and it blocks keys that ask too fast.
        caller = SiteCaller(ReadingSite.COMIC_VINE.label, { currentTimeMillis() }, perMinute = 30, perSecond = 1),
        scope = scope,
    )
    private val comicVineMatches = SiteMatches(comicVineStore, { currentTimeMillis() })
    val comicVine = ComicVineInfo(comicVineApi, comicVineAccount, comicVineMatches, serverRepository, { currentTimeMillis() })
    val comicVineNotFound = comicVineMatches.unmatched

    /** issue #587 — Metron (comics): read issues and stars, pull list, wish list, reading lists. */
    val metronStore: SiteStore = siteStore(ReadingSite.METRON.id)
    val metronApi = MetronApi(httpClient)
    val metronAccount = KeyAccount(
        site = ReadingSite.METRON,
        credentials = credentialStore,
        store = metronStore,
        // Metron allows 20 a minute in bursts and 5,000 a day.
        caller = SiteCaller(ReadingSite.METRON.label, { currentTimeMillis() }, perMinute = 18),
        scope = scope,
    )
    private val metronMatches = SiteMatches(metronStore, { currentTimeMillis() })
    val metronSync = MetronSync(
        api = metronApi,
        account = metronAccount,
        matches = metronMatches,
        comicVineMatch = { serverId, bookId -> comicVineMatches.cached(SiteMatches.key(serverId, bookId))?.id },
        serverRepository = serverRepository,
        catalogRepository = catalogRepository,
        scope = scope,
        now = { currentTimeMillis() },
    )
    val metronNotFound = metronMatches.unmatched

    /** issue #796 — Readwise: each book's highlights and notes, sent with the reader's own token. */
    val readwiseStore: SiteStore = siteStore(SiteReadwiseStore.CREDENTIAL_ID)

    /** issue #796 — debug builds only (Android's MainActivity): a local stand-in for Readwise. */
    var readwiseBaseUrlOverride: String? = null
    private val readwiseApi = ReadwiseApi(httpClient) { readwiseBaseUrlOverride ?: Readwise.API_URL }
    val readwise: ReadwiseSync = ReadwiseSync(
        api = readwiseApi,
        store = SiteReadwiseStore(readwiseStore, credentialStore),
        library = object : ReadwiseLibrary {
            override suspend fun highlights(serverId: String, bookId: String) = highlightRepository.forBook(serverId, bookId)

            override suspend fun highlightedBooks() = highlightRepository.highlightedBooks()
                .map { HighlightedBook(it.serverId, it.bookId, it.highlights, it.notes) }

            override suspend fun book(serverId: String, bookId: String): ReadwiseBookInfo? {
                (catalogRepository.detail(serverId, bookId) as? Outcome.Success)?.value?.summary?.let { book ->
                    return ReadwiseBookInfo(book.title, book.authors.joinToString(", ").ifBlank { null }, book.coverUrl)
                }
                return downloadRepository.get(serverId, bookId)?.let { d ->
                    ReadwiseBookInfo(d.title, d.authors.joinToString(", ").ifBlank { null }, d.coverUrl)
                }
            }

            override suspend fun serverExists(serverId: String) = serverRepository.get(serverId) != null

            override suspend fun cover(url: String): ReadwiseCover? = runCatching {
                val response = httpClient.get(url)
                if (!response.status.isSuccess()) return@runCatching null
                val type = response.headers[HttpHeaders.ContentType]?.substringBefore(';')?.trim()
                    ?.takeIf { it.startsWith("image/") } ?: "image/jpeg"
                ReadwiseCover(response.readRawBytes(), type)
            }.getOrNull()
        },
        scope = scope,
        now = { currentTimeMillis() },
        peeking = peekBooks::isPeeking,
    ).also { sync -> scope.launch { HighlightRepository.changes.collect { sync.onChange(it) } } }

    /** issue #568 — Hardcover: sign-in, one-way sync from the servers, and what's shown from it. */
    val hardcoverStore: HardcoverStore = hardcoverStore
    private val hardcoverApi = HardcoverApi(httpClient)
    val hardcoverAuthApi = HardcoverAuthApi(httpClient)
    val hardcoverAccount = HardcoverAccount(
        api = hardcoverApi,
        authApi = hardcoverAuthApi,
        credentials = credentialStore,
        store = hardcoverStore,
        scope = scope,
        now = { currentTimeMillis() },
    )
    val hardcoverMatcher = HardcoverMatcher(hardcoverApi, hardcoverAccount, hardcoverStore, { currentTimeMillis() })
    val hardcoverSync = HardcoverSync(
        api = hardcoverApi,
        account = hardcoverAccount,
        matcher = hardcoverMatcher,
        store = hardcoverStore,
        serverRepository = serverRepository,
        catalogRepository = catalogRepository,
        progressRepository = progressRepository,
        scope = scope,
        now = { currentTimeMillis() },
    )

    /** issue #573 — your Hardcover lists in Collections, and collections copied to Hardcover. */
    val hardcoverLists = net.dexxicon.reader.core.data.hardcover.HardcoverLists(
        api = hardcoverApi,
        account = hardcoverAccount,
        matcher = hardcoverMatcher,
        store = hardcoverStore,
        serverRepository = serverRepository,
        catalogRepository = catalogRepository,
        now = { currentTimeMillis() },
    )

    /** Hardcover's Sync now: books from every server, then collections copied with Keep it in step. */
    suspend fun hardcoverSyncNow() {
        hardcoverSync.syncNow()
        hardcoverLists.keepCopiesInStep { serverId, groupId, name, kind -> copiedGroupBooks(serverId, kind, groupId, name) }
    }

    /** issue #569 — Social: friends' reading and reviews from Hardcover and Kavita. */
    val social = SocialRepository(
        hardcoverApi = hardcoverApi,
        account = hardcoverAccount,
        hardcoverStore = hardcoverStore,
        matcher = hardcoverMatcher,
        kavita = KavitaSocialApi(httpClient),
        store = socialStore,
        serverRepository = serverRepository,
        now = { currentTimeMillis() },
        aniList = aniListInfo,
    )

    /** issue #576 — Trending on Hardcover, in Social. */
    val trending = TrendingRepository(
        api = hardcoverApi,
        account = hardcoverAccount,
        matcher = hardcoverMatcher,
        social = social,
        catalog = catalogRepository,
        serverRepository = serverRepository,
        hardcoverStore = hardcoverStore,
        store = socialStore,
        now = { currentTimeMillis() },
    )

    /** issues #595, #596 — MyAnimeList's rankings on Trending, and its manga's own screen. */
    val malTrending = MalTrendingRepository(
        api = malApi,
        account = malAccount,
        aniList = aniListApi,
        aniListCaller = aniListCaller,
        matches = malMatches,
        catalog = catalogRepository,
        serverRepository = serverRepository,
        store = socialStore,
        now = { currentTimeMillis() },
    )

    /** issue #583 — What's next, after the end of a book. */
    val whatsNext = WhatsNextRepository(
        api = hardcoverApi,
        account = hardcoverAccount,
        matcher = hardcoverMatcher,
        catalog = catalogRepository,
        serverRepository = serverRepository,
        progress = progressRepository,
        // issue #608 — after a manga, MyAnimeList's and AniList's suggestions.
        manga = MangaNext(
            malApi = malApi,
            malAccount = malAccount,
            malSync = malSync,
            malMatches = malMatches,
            aniList = AniListNextApi(aniListApi),
            aniListUser = aniListUserApi,
            aniListAccount = aniListAccount,
            aniListSync = aniListSync,
            aniListMatches = aniListMatches,
            aniListCaller = aniListCaller,
        ),
    )

    /**
     * issue #583 — the open end-of-book flow, held here rather than in the UI so a recreated
     * activity picks it up where it was (a fresh one would mark the book Read again after Undo).
     */
    val endOfBookSessions: EndOfBookSessions by lazy { EndOfBookSessions(this) }

    /** issue #583 — the end-of-book switches, held so a reader knows at once whether to offer the end. */
    val endOfBookSettings: StateFlow<EndOfBookSettings> =
        endOfBookStore.settings.stateIn(scope, SharingStarted.Eagerly, EndOfBookSettings())

    /** issue #617 — Settings › Audiobooks › Books and their audiobooks. */
    val pairingSettings: StateFlow<PairingSettings> =
        pairingStore.settings.stateIn(scope, SharingStarted.Eagerly, PairingSettings())

    /** issue #612 — the run of issues read straight on, and the pages between them. */
    val seriesStream: SeriesStream by lazy { SeriesStream(this) }

    val hardcoverInfo = HardcoverInfo(
        api = hardcoverApi,
        account = hardcoverAccount,
        matcher = hardcoverMatcher,
        store = hardcoverStore,
        serverRepository = serverRepository,
        now = { currentTimeMillis() },
        friendsOf = { bookId, here -> social.hardcoverFriendsOf(bookId, here) },
    )

    /** issue #628 — token requests for the backup clouds' sign-ins. */
    val cloudOAuth = CloudOAuthApi(httpClient)

    /**
     * issue #628 — backups of the app's own data to Google Drive, OneDrive, iCloud or a WebDAV
     * folder. Null only where no [BackupStore] was given (a debug preview with no app data).
     */
    /** issue #628 — WebDAV backups (the password in the credential store, never in a backup). */
    val webDavBackups = net.dexxicon.reader.core.data.backup.WebDavBackups(
        httpClient,
        CredentialSlot(credentialStore, "webdav"),
        servers = { serverRepository.allServers.first() },
    )

    val backupManager: BackupManager? = backupStore?.let { store ->
        BackupManager(
            store = store,
            local = RoomBackupLocalData(
                database = database,
                sections = listOf(
                    appPreferences, readerPreferences, playerPreferences, endOfBookStore,
                    pairingStore, seriesStreamStore, socialStore, lookUpStore,
                ),
                removeServer = { serverRepository.delete(it) },
            ),
            platform = backupPlatform,
            appVersion = appVersionName,
            googleRefresh = RefreshTokenSource(
                CredentialSlot(credentialStore, "google"), cloudOAuth, GoogleDriveOAuth.TOKEN_URL,
                { GoogleDriveOAuth.IOS_CLIENT_ID }, null, { currentTimeMillis() },
            ),
            oneDriveRefresh = RefreshTokenSource(
                CredentialSlot(credentialStore, "onedrive"), cloudOAuth, OneDriveOAuth.TOKEN_URL,
                { OneDriveOAuth.CLIENT_ID }, OneDriveOAuth.SCOPES, { currentTimeMillis() },
            ),
            driveApi = GoogleDriveApi(httpClient),
            oneDriveApi = OneDriveApi(httpClient),
            now = { currentTimeMillis() },
            webDav = { webDavBackups.destination(it) },
            webDavForget = { webDavBackups.forget() },
            // issue #937 — named in the restore list, and thinned out on its own.
            profile = { profiles?.active?.takeUnless { it.isFirst } },
        ).also { manager -> scope.launch { runCatching { manager.ensureScheduled() } } }
    }

    val bookActions: BookActions = BookActions(
        catalogRepository = catalogRepository,
        downloadRepository = downloadRepository,
        progressRepository = progressRepository,
        serverRepository = serverRepository,
        nativeProgressSync = nativeProgressSync,
        scope = scope,
        hardcover = hardcoverSync,
        sites = listOf(malSync, aniListSync, metronSync),
        formats = bookFormats,
    )

    /** issue #553 — your review of a series, on Kavita. */
    val seriesReviews: SeriesReviews = SeriesReviews(KavitaReviewApi(httpClient), { serverRepository.get(it) }, scope)

    /** issue #783 — CAWPILE ratings, on BookOrbit 3.13.0 and later. */
    val cawpile: CawpileRatings = CawpileRatings(BookOrbitCawpileApi(httpClient), { serverRepository.get(it) })

    /**
     * issue #798 — BookOrbit's reading history (3.13.0 and later): every read, its own rating and
     * CAWPILE scores (#799). The last copy loaded is kept beside the WebDAV details, for offline.
     */
    val readingHistory: ReadingHistoryRepository = ReadingHistoryRepository(
        api = BookOrbitReadingHistoryApi(httpClient),
        servers = serverRepository.servers,
        io = io,
        cawpileOn = { server -> runCatching { cawpile.load(server.id).on }.getOrDefault(false) },
        directory = webDavDirectory.substringBeforeLast('/') + "/reading-history",
    )

    /** issue #534 — reading and listening sessions, reported to BookOrbit and Grimmory. One per
     *  app: Android's readers and player reach this same instance through Hilt. */
    val readingSessions: ReadingSessions = ReadingSessions(
        outbox = ReadingSessionOutbox(
            dao = database.readingSessionDao(),
            servers = { serverRepository.get(it) },
            poster = ServerSessionPoster(
                api = ReadingSessionReportApi(httpClient),
                fileIds = BookOrbitFileIds(
                    knownUrls = { serverId, bookId ->
                        listOf(
                            database.readingProgressDao().find("$serverId::$bookId")?.digestUrl,
                            downloadRepository.get(serverId, bookId)?.sourceUrl,
                        )
                    },
                    book = { server, bookId -> bookOrbitBrowseApi.book(server.resolve("/api/v1/books/$bookId")) },
                ),
                source = platformSessionSource,
            ),
            sendingEnabled = { appPreferences.sendReadingTime.first() },
            clock = ::currentTimeMillis,
        ),
        serverType = { serverRepository.get(it)?.type },
        enabled = appPreferences.sendReadingTime,
        scope = scope,
        peeking = peekBooks::isPeeking,
    )
    /**
     * issue #352 — the `Authorization` header for an audio request on iOS, whose player can't go
     * through the HTTP client: the current one, or a renewed one when [rejected] was refused
     * (Audiobookshelf's tokens last an hour, less than many listens). Answers on the main thread.
     */
    fun audioAuthHeader(url: String, rejected: String?, onResult: (String?) -> Unit) {
        scope.launch {
            val header = runCatching {
                if (rejected == null) {
                    authHeaderProvider.awaitAuthHeader(Url(url))
                } else {
                    authHeaderProvider.awaitRefreshedAuthHeader(Url(url), rejected)
                }
            }.getOrNull()
            withContext(Dispatchers.Main) { onResult(header) }
        }
    }

    val audiobookProgressSync: AudiobookProgressSync = AudiobookProgressSync(
        api = nativeProgressApi,
        bookOrbitBrowseApi = bookOrbitBrowseApi,
        serverRepository = serverRepository,
        progressRepository = progressRepository,
        scope = scope,
    )

    /** issue #425 — the audiobook settings, for iOS's native player. */
    val audiobookOptions: AudiobookOptionsBridge = AudiobookOptionsBridge(playerPreferences, scope)

    /** issue #240 — CarPlay's library browse tree. `this` is safe to capture here despite
     *  being mid-construction: [CarPlayLibraryBridge] only calls back into it later (async,
     *  after this whole container is built), never during its own init. */
    val carPlayLibraryBridge: CarPlayLibraryBridge = CarPlayLibraryBridge(
        appContainer = this,
        scope = scope,
    )

    /** Phase 4 Stage I (issue #146) — see [NowPlaying]'s own doc comment for the full design.
     * Each platform's native player engine calls [updateNowPlaying] on every state change;
     * `:shared`'s `MiniPlayer` just collects this. */
    private val _nowPlaying = MutableStateFlow<NowPlaying?>(null)
    val nowPlaying: StateFlow<NowPlaying?> = _nowPlaying.asStateFlow()

    fun updateNowPlaying(value: NowPlaying?) {
        _nowPlaying.value = value
    }

    /**
     * Deliberately mutable `var`s, not constructor params: unlike everything else this class
     * builds itself, the real play/pause/dismiss actions live inside each platform's native
     * player singleton (Android's Hilt-provided `AudiobookPlayer`, iOS's
     * `AudiobookPlaybackController.shared`) — a genuine composition-order cycle, the same shape
     * [realAuthHeaderProvider] already works around above: the platform constructs its player
     * *after* this container exists (it needs a `Context`/needs nothing extra respectively, but
     * either way the wiring happens post-construction), then points these at it. Defaulted to
     * no-ops so `:shared`'s `MiniPlayer` never needs to null-check them.
     */
    var onMiniPlayerPlayPause: () -> Unit = {}
    var onMiniPlayerDismiss: () -> Unit = {}

    /** Tapping the mini-player to reopen the full player screen — the platform re-presents its
     * native player UI over the already-running engine (both engines already short-circuit a
     * reload when the requested book is already loaded), rather than this needing a fresh
     * [net.dexxicon.reader.shared.OnOpenReader] call with a re-resolved stream URL. */
    var onMiniPlayerReopen: () -> Unit = {}

    /** Phase 1 of the shared-reader-chrome redesign (issue #183) — the full player screen's own
     * richer state, alongside (not replacing) [nowPlaying]'s narrower mini-player slice. Same
     * bridge shape: each platform's native engine pushes a fresh [PlayerUiSnapshot] on every
     * state change. */
    private val _playerState = MutableStateFlow<PlayerUiSnapshot?>(null)
    val playerState: StateFlow<PlayerUiSnapshot?> = _playerState.asStateFlow()

    fun updatePlayerState(value: PlayerUiSnapshot?) {
        _playerState.value = value
    }

    /** Same "platform points this at its real native player after construction" shape as
     * [onMiniPlayerPlayPause] and friends, bundled into one object since the full player screen
     * needs many more commands than the mini-player ever did. Null until a platform wires it up;
     * [net.dexxicon.reader.shared.player.PlayerScreen]'s caller is expected to only render once
     * [playerState] is non-null, by which point this is always set too. */
    var playerActions: PlayerActions? = null

    /** issue #408 — true when it's time to ask for a store rating; asking is then the caller's
     * job, and it won't be due again for months. */
    suspend fun takeReviewRequest(): Boolean = appPreferences.takeReviewRequest(currentTimeMillis())

    /** [takeReviewRequest] for Swift, answering on the main thread. */
    fun takeReviewRequest(onResult: (Boolean) -> Unit) {
        scope.launch {
            val due = runCatching { takeReviewRequest() }.getOrDefault(false)
            withContext(Dispatchers.Main) { onResult(due) }
        }
    }

    /** issue #394 — each platform's engine reports a book that has played to its end. */
    private val _finishedAudiobooks = MutableSharedFlow<AudiobookRef>(extraBufferCapacity = 1)
    val finishedAudiobooks: SharedFlow<AudiobookRef> = _finishedAudiobooks.asSharedFlow()

    fun audiobookFinished(serverId: String, bookId: String) {
        _finishedAudiobooks.tryEmit(AudiobookRef(serverId, bookId))
    }

    /** A book whose details the app should show, until it has (then null again). Held rather
     * than sent, so it survives the app's screen being rebuilt behind the player. */
    private val _bookDetailRequest = MutableStateFlow<AudiobookRef?>(null)
    val bookDetailRequest: StateFlow<AudiobookRef?> = _bookDetailRequest.asStateFlow()

    fun requestBookDetail(book: AudiobookRef?) {
        _bookDetailRequest.value = book?.narratedBook()
    }

    /**
     * issue #583 — a book whose end-of-book screens (review, What's next) the app should show,
     * until it has. Held like [bookDetailRequest], so it survives the reader closing over it.
     */
    private val _endOfBookRequest = MutableStateFlow<AudiobookRef?>(null)
    val endOfBookRequest: StateFlow<AudiobookRef?> = _endOfBookRequest.asStateFlow()

    fun requestEndOfBook(book: AudiobookRef?) {
        // issue #617 — the narration played to its end: the book itself is finished.
        _endOfBookRequest.value = book?.narratedBook()
    }

    /** issue #617 — a book's narration, played on its own, stands for its book here. */
    private fun AudiobookRef.narratedBook(): AudiobookRef =
        NarrationAudio.bookIdOf(bookId)?.let { copy(bookId = it) } ?: this

    /**
     * issue #617 — a book to open in its reader once the player has closed ("Read the book"
     * from its audiobook). Held like [bookDetailRequest], so it survives the player closing.
     */
    private val _openBookRequest = MutableStateFlow<AudiobookRef?>(null)
    val openBookRequest: StateFlow<AudiobookRef?> = _openBookRequest.asStateFlow()

    fun requestOpenBook(book: AudiobookRef?) {
        _openBookRequest.value = book
    }

    /** issue #583 — whether a reader should offer the end of a book (comic) or an audiobook at all. */
    fun offersEndOfBook(audiobook: Boolean): Boolean = EndOfBookRules.offered(endOfBookSettings.value, audiobook)

    /**
     * issue #583 — a reader went past the last page: the app shows the end-of-book screens once
     * the reader has closed. Readers call this, then close.
     */
    fun bookFinished(serverId: String, bookId: String) {
        requestEndOfBook(AudiobookRef(serverId, bookId))
    }

    /** Phase 2 of the shared-reader-chrome redesign (issue #183) — the iOS EPUB reader's own
     * bridge; see [EpubReaderNativeState]/[EpubReaderActions]'s own doc comments for why this
     * exists only for iOS (Android's native embed is Kotlin, so it needs no push at all). */
    private val _epubReaderState = MutableStateFlow<EpubReaderNativeState?>(null)
    val epubReaderState: StateFlow<EpubReaderNativeState?> = _epubReaderState.asStateFlow()

    fun updateEpubReaderState(value: EpubReaderNativeState?) {
        _epubReaderState.value = value
    }

    var epubReaderActions: EpubReaderActions? = null

    val epubProgressBridge: EpubProgressBridge = EpubProgressBridge(progressRepository, scope, readingSessions)

    /** Pure UI state the shared chrome owns — unlike [epubReaderState], a native *gesture*
     * (an edge-tap-navigator centre tap, a decoration tap) is the only thing that needs to
     * reach in and change these from outside Compose, so they're exposed as plain mutable
     * state rather than folded into the native-authoritative snapshot above. */
    private val _epubChromeVisible = MutableStateFlow(true)
    val epubChromeVisible: StateFlow<Boolean> = _epubChromeVisible.asStateFlow()

    fun toggleEpubChrome() {
        _epubChromeVisible.value = !_epubChromeVisible.value
    }

    /** issue #686 — each book opens with its controls (and the status bar) showing, as PDFs do. */
    fun resetEpubChrome() {
        _epubChromeVisible.value = true
    }

    private val _epubActiveHighlightId = MutableStateFlow<String?>(null)
    val epubActiveHighlightId: StateFlow<String?> = _epubActiveHighlightId.asStateFlow()

    fun setEpubActiveHighlightId(value: String?) {
        _epubActiveHighlightId.value = value
    }

    /**
     * Fire-and-forget, non-`suspend` — the text-selection "Highlight" menu item's own action
     * handler is native-only (Swift's `EditingAction`/Android's `HighlightSelectionCallback`,
     * neither routed through the shared chrome at all), so it needs the same closure-based
     * entry point [EpubProgressBridge] uses rather than calling
     * [HighlightRepository.add] — a `suspend` function — directly.
     */
    fun addEpubHighlight(
        serverId: String,
        bookId: String,
        locatorJson: String,
        progression: Double,
        text: String,
        chapterTitle: String?,
        cfi: String?,
        sourceUrl: String?,
        note: String? = null,
    ) {
        scope.launch {
            val acquisition = canonicalBookFileUrl(
                if (sourceUrl?.startsWith("file:") == true) {
                    downloadRepository.get(serverId, bookId)?.sourceUrl
                } else {
                    sourceUrl
                },
            )
            highlightRepository.add(
                serverId = serverId,
                bookId = bookId,
                locatorJson = locatorJson,
                progression = progression,
                text = text,
                color = HighlightColor.YELLOW,
                chapterTitle = chapterTitle,
                cfi = cfi,
                sourceUrl = acquisition,
                note = note,
            )
        }
    }

    /** The iOS PDF reader's native state and chrome actions. */
    private val _pdfReaderState = MutableStateFlow<PdfReaderNativeState?>(null)
    val pdfReaderState: StateFlow<PdfReaderNativeState?> = _pdfReaderState.asStateFlow()

    fun updatePdfReaderState(value: PdfReaderNativeState?) {
        _pdfReaderState.value = value
    }

    var pdfReaderActions: PdfReaderActions? = null

    val pdfProgressBridge: PdfProgressBridge = PdfProgressBridge(progressRepository, scope, readingSessions)

    private val _pdfChromeVisible = MutableStateFlow(true)
    val pdfChromeVisible: StateFlow<Boolean> = _pdfChromeVisible.asStateFlow()

    fun togglePdfChrome() {
        _pdfChromeVisible.value = !_pdfChromeVisible.value
    }

    fun resetPdfChrome() {
        _pdfChromeVisible.value = true
    }

    /** issue #349 — page streams of the comics opened, per "serverId::bookId" (see openReader). */
    private val pageStreams = mutableMapOf<String, PageStreamInfo>()

    fun rememberPageStream(serverId: String, bookId: String, stream: PageStreamInfo?) {
        val key = "$serverId::$bookId"
        if (stream == null) pageStreams.remove(key) else pageStreams[key] = stream
    }

    fun pageStream(serverId: String, bookId: String): PageStreamInfo? = pageStreams["$serverId::$bookId"]

    val comicProgressBridge: ComicProgressBridge = ComicProgressBridge(progressRepository, scope, readingSessions)

    /**
     * issue #259 — saves a copy of [detail]'s book file to the Downloads folder, or the folder
     * picked in Settings. An offline copy is copied as-is; otherwise the file is streamed from
     * the server with the same auth as everything else.
     */
    suspend fun saveBookToDevice(detail: BookDetail, serverId: String, bookId: String): Outcome<SavedBook> {
        val writer = bookFileWriter
            ?: return Outcome.Failure(DexxiconError.Unsupported("Saving books isn't available on this device"))
        val prefs = appPreferences.preferences.first()
        val summary = detail.summary
        val fileName = bookFileName(summary.title, summary.authorLine, detail.fileExtension, summary.format)
        val mimeType = bookMimeType(fileName)
        return try {
            val offline = downloadRepository.get(serverId, bookId)
                ?.takeIf { it.status == DownloadStatus.DONE }
                ?.localPath
            val where = if (offline != null) {
                writer.copy(offline, fileName, mimeType, prefs.saveCopiesFolderUri)
            } else {
                val href = (detail.acquisitions.firstOrNull { it.format == summary.format } ?: detail.primaryAcquisition)
                    ?.href
                    ?: return Outcome.Failure(DexxiconError.NotFound("This book has no file to save"))
                writer.write(fileName, mimeType, prefs.saveCopiesFolderUri) { sink ->
                    httpClient.prepareGet(href).execute { response ->
                        val channel = response.bodyAsChannel()
                        val buffer = ByteArray(DOWNLOAD_BUFFER_BYTES)
                        while (true) {
                            val read = channel.readAvailable(buffer, 0, buffer.size)
                            if (read < 0) break
                            if (read > 0) sink(buffer, read)
                        }
                    }
                }
            }
            Outcome.Success(SavedBook(fileName, prefs.saveCopiesFolderName ?: where))
        } catch (e: CancellationException) {
            throw e
        } catch (e: SaveFolderUnavailableException) {
            Outcome.Failure(DexxiconError.Unauthorized(e.message))
        } catch (e: Exception) {
            Outcome.Failure(DexxiconError.Unknown(e.message ?: "Couldn't save the book", e))
        }
    }

    init {
        realAuthHeaderProvider =
            AuthHeaderProviderImpl(database.serverDao(), credentialStore, tokenManager, scope) { url ->
                runCatching { calibreBrowseApi.unsigned(url).challenge }.getOrNull()
            }
        // issue #206 follow-up — one-time-per-launch sweep for rows orphaned by a server
        // deleted before the delete()-time cascade existed; cheap DB-only no-op once clean.
        scope.launch { serverRepository.sweepOrphanedData() }
        // issue #542 — pre-1.8.0 per-catalog KOReader accounts become sync servers, once.
        scope.launch { runCatching { syncServerRepository.adoptLegacyAccounts() } }
        // issue #656 — once: comics saved as 100% at their last page, and not Read, go back to its start.
        scope.launch {
            runCatching {
                if (!appPreferences.comicEndsCorrected() && bookActions.correctOldComicEnds()) appPreferences.setComicEndsCorrected()
            }
        }
        hardcoverSync.start()
        malSync.start()
        aniListSync.start()
    }
}

/** Opaque per-platform handle [createAppContainer] needs — an `android.content.Context` on
 * Android, nothing on iOS (there's no equivalent object to thread through). */
expect class PlatformContext

private const val DOWNLOAD_BUFFER_BYTES = 64 * 1024

expect fun createAppContainer(context: PlatformContext): AppContainer

/**
 * issue #511 — asks for an image when loading one. Left alone, [httpClient]'s JSON content
 * negotiation sends `Accept: application/json` with every request, covers included, and a server
 * that honours it refuses the cover: Codex answers 406. (Android's image loader goes through
 * OkHttp, which sends no `Accept` at all.)
 */
private object AcceptImages : CoilInterceptor {
    override suspend fun intercept(chain: CoilInterceptor.Chain): coil3.request.ImageResult {
        val request = chain.request
        if (request.httpHeaders[ACCEPT] != null) return chain.proceed()
        val headers = request.httpHeaders.newBuilder().set(ACCEPT, IMAGE_ACCEPT).build()
        return chain.withRequest(request.newBuilder().httpHeaders(headers).build()).proceed()
    }

    private const val ACCEPT = "Accept"
    private const val IMAGE_ACCEPT = "image/*,*/*;q=0.8"
}

/** issue #585 — Keep it in step reads at most this many pages of 100 books per copied collection. */
private const val MAL_COPY_PAGES = 10

/** issue #870 — a folder called [name] beside [folder]. */
private fun siblingFolder(folder: String, name: String): String {
    val trimmed = folder.trimEnd('/', '\\')
    val cut = maxOf(trimmed.lastIndexOf('/'), trimmed.lastIndexOf('\\'))
    return if (cut < 0) name else trimmed.substring(0, cut + 1) + name
}

package net.dexxicon.reader.core.data.backup

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import net.dexxicon.reader.core.data.profile.Profile
import net.dexxicon.reader.core.datastore.BackupSettings
import net.dexxicon.reader.core.datastore.BackupStore
import net.dexxicon.reader.core.network.NetworkStatus
import net.dexxicon.reader.core.serverapi.backup.CloudAccessDeniedException
import net.dexxicon.reader.core.serverapi.backup.CloudApiException
import net.dexxicon.reader.core.serverapi.backup.CloudAuthException
import net.dexxicon.reader.core.serverapi.backup.CloudStorageFullException
import net.dexxicon.reader.core.serverapi.backup.CloudTokens
import net.dexxicon.reader.core.serverapi.backup.GoogleDriveApi
import net.dexxicon.reader.core.serverapi.backup.GoogleDriveOAuth
import net.dexxicon.reader.core.serverapi.backup.OneDriveApi
import net.dexxicon.reader.core.serverapi.backup.OneDriveOAuth

/** issue #628 — what each platform brings to backups. */
interface BackupPlatform {
    /** "android" or "ios", written into each backup. */
    val platformName: String

    /** Shown in the restore list ("Pixel 9", "iPad"). */
    val deviceName: String

    /**
     * Android: Google Drive access tokens from Google Play services, which signs in without a
     * browser and hands out tokens silently once allowed. Null on iOS, where Google is signed in
     * through the browser sheet and a refresh token is kept instead.
     */
    val playServicesGoogle: AccessTokens?

    /** iOS: the app's iCloud Drive folder. Null where there's no iCloud (Android). */
    val iCloud: BackupDestination?

    /**
     * issue #696 — whether this build may use [iCloud]: it needs the iCloud entitlement, which
     * the App Store profile doesn't have yet, so iOS lists iCloud as not set up until then.
     */
    val iCloudSetUp: Boolean get() = iCloud != null

    /** Plans (or cancels) the automatic backup to match [settings]. */
    fun schedule(settings: BackupSettings)
}

/** Nothing platform-specific: no Google through Play services, no iCloud, nothing scheduled. */
object NoBackupPlatform : BackupPlatform {
    override val platformName = ""
    override val deviceName = "This device"
    override val playServicesGoogle: AccessTokens? = null
    override val iCloud: BackupDestination? = null
    override fun schedule(settings: BackupSettings) = Unit
}

/** issue #756 — Google's sign-in came back without the Drive box ticked. */
const val NO_GOOGLE_ACCESS = "Google Drive wasn't allowed, so nothing can be saved there."

/** A backup place that can't be used yet, with why, in words a reader understands. */
class BackupNotReadyException(message: String) : Exception(message)

/**
 * issue #628 — backs the app's data up to the place the user picked, keeps only as many backups
 * as they asked for, and restores one by merging it in or replacing what's here.
 *
 * Automatic backups run through [runScheduled], which each platform's background task calls;
 * [BackupPlatform.schedule] is told about every change that affects when they run.
 */
class BackupManager(
    private val store: BackupStore,
    private val local: BackupLocalData,
    private val platform: BackupPlatform,
    private val appVersion: String,
    private val googleRefresh: RefreshTokenSource,
    private val oneDriveRefresh: RefreshTokenSource,
    private val driveApi: GoogleDriveApi,
    private val oneDriveApi: OneDriveApi,
    private val now: () -> Long,
    /** The WebDAV folder for these settings (issue #616's client); null where WebDAV isn't offered. */
    private val webDav: (suspend (BackupSettings) -> BackupDestination)? = null,
    /** Forgets the WebDAV password when backups stop. */
    private val webDavForget: suspend () -> Unit = {},
    /** issue #937 — the profile these backups are of; null for the first. */
    private val profile: () -> Profile? = { null },
) {
    private val lock = Mutex()
    private val _busy = MutableStateFlow(false)
    private val _restored = MutableStateFlow<String?>(null)
    private val _placeChange = MutableStateFlow<PlaceChange?>(null)

    /**
     * issue #756 — set when the place is picked again while one was already in use (a new place,
     * or the same one signed in to again); the Backup screen then calls [backUpAfterChange].
     */
    val placeChange: StateFlow<PlaceChange?> = _placeChange.asStateFlow()

    /** "Restored 4 servers, 212 reading positions and 96 highlights.", once, for the screen after a restore. */
    val restoredMessage: StateFlow<String?> = _restored.asStateFlow()

    fun restoredMessageShown() { _restored.value = null }

    /** True while a backup or restore is running. */
    val busy: StateFlow<Boolean> = _busy.asStateFlow()

    val settings: Flow<BackupSettings> = store.settings

    /** The places this platform offers, in the order the "Backup location" list shows them. */
    val locations: List<BackupLocation> = buildList {
        if (platform.iCloud != null) add(BackupLocation.ICLOUD)
        add(BackupLocation.GOOGLE_DRIVE)
        add(BackupLocation.ONEDRIVE)
        add(BackupLocation.WEBDAV)
    }

    /** False when this build has no sign-in for [location] yet (the owner hasn't registered the app). */
    fun isSetUp(location: BackupLocation): Boolean = when (location) {
        BackupLocation.GOOGLE_DRIVE ->
            if (platform.playServicesGoogle != null) GoogleDriveOAuth.isConfiguredAndroid else GoogleDriveOAuth.isConfiguredIos
        BackupLocation.ONEDRIVE -> OneDriveOAuth.isConfigured
        BackupLocation.ICLOUD -> platform.iCloudSetUp
        BackupLocation.WEBDAV -> webDav != null
    }

    /** Re-plans the automatic backup; call once at app start. */
    suspend fun ensureScheduled() = platform.schedule(store.current())

    // --- Picking a place --------------------------------------------------------------------

    /** OneDrive after its sign-in: keeps the refresh token, names the account. */
    suspend fun connectOneDrive(tokens: CloudTokens) {
        oneDriveRefresh.save(tokens)
        val name = runCatching { oneDriveApi.account(tokens.accessToken) }.getOrNull()
        pick(BackupLocation.ONEDRIVE, name)
    }

    /**
     * Google Drive after the browser sign-in (iOS). issue #756 — Google leaves the Drive scope out
     * when its box wasn't ticked: then nothing is kept and the place stays as it was.
     */
    suspend fun connectGoogle(tokens: CloudTokens) {
        if (!tokens.grants(GoogleDriveOAuth.SCOPE_APPDATA)) throw CloudAccessDeniedException(NO_GOOGLE_ACCESS)
        googleRefresh.save(tokens)
        val email = runCatching { driveApi.account(tokens.accessToken) }.getOrNull()
        pick(BackupLocation.GOOGLE_DRIVE, email)
    }

    /**
     * Google Drive after Google Play services allowed it (Android). A token without the Drive
     * scope fails here (issue #756) with [CloudAccessDeniedException], before the place changes.
     */
    suspend fun connectGoogleWithPlayServices() {
        val tokens = platform.playServicesGoogle ?: throw BackupNotReadyException("Google Drive isn't available here.")
        // Outside runCatching: a token without the Drive scope has to stop the change of place.
        val token = tokens.accessToken()
        val email = runCatching { driveApi.account(token) }.getOrNull()
        pick(BackupLocation.GOOGLE_DRIVE, email)
    }

    suspend fun useICloud() {
        if (platform.iCloud == null) throw BackupNotReadyException("iCloud isn't available on this device.")
        pick(BackupLocation.ICLOUD, null)
    }

    /** issue #616 — a WebDAV folder; the password (if any) is already in the credential store. */
    suspend fun useWebDav(url: String, user: String?, serverId: String?) =
        pick(BackupLocation.WEBDAV, user, webDavUrl = url, webDavServerId = serverId)

    private suspend fun pick(location: BackupLocation, account: String?, webDavUrl: String? = null, webDavServerId: String? = null) {
        val before = store.current()
        val from = BackupLocation.of(before.location)
        val same = from == location && before.account == account &&
            before.webDavUrl == webDavUrl && before.webDavServerId == webDavServerId
        store.setLocation(
            location.name, account,
            webDavUrl = webDavUrl, webDavUser = account.takeIf { location == BackupLocation.WEBDAV }, webDavServerId = webDavServerId,
            samePlace = same,
        )
        platform.schedule(store.current())
        // issue #756 — a change of place (or a sign-in again) is followed by a backup there at once.
        if (from != null) _placeChange.value = PlaceChange(from, location, same)
    }

    /**
     * issue #756 — after the place was picked again ([placeChange]): backs up there at once.
     * Backups already made in the earlier place stay where they are; nothing there is touched.
     * Null when there's no change waiting.
     */
    suspend fun backUpAfterChange(): PlaceChangeBackup? {
        val change = _placeChange.getAndUpdate { null } ?: return null
        return PlaceChangeBackup(change, backUpNow())
    }

    /** issue #756 — the one-time "Backups have stopped" notice was shown for the current problem. */
    suspend fun markProblemNoticed() = store.markProblemNoticed()

    /** Stops backing up there; the backups already made stay where they are. */
    suspend fun disconnect() {
        _placeChange.value = null
        googleRefresh.forget()
        oneDriveRefresh.forget()
        webDavForget()
        store.clearLocation()
        platform.schedule(store.current())
    }

    suspend fun setFrequency(frequency: BackupFrequency) {
        store.setFrequency(frequency.name)
        platform.schedule(store.current())
    }

    suspend fun setWifiOnly(on: Boolean) {
        store.setWifiOnly(on)
        platform.schedule(store.current())
    }

    /** Takes effect at the next backup, when the oldest over the limit go. */
    suspend fun setKeep(count: Int) = store.setKeep(count)

    suspend fun dismissRestoreNotice() = store.setRestoreNotice(null)

    /** issue #776 — [serverId] was signed in again after a restore: it leaves the Sign in list. */
    suspend fun signedIn(serverId: String) = store.restoreSignedIn(serverId)

    // --- Backing up and restoring ------------------------------------------------------------

    /** Everything that goes into a backup made now, secrets taken out. */
    suspend fun makeBackup(): BackupFile {
        val excluded = store.current().excludedParts
        val parts = BackupPart.entries.filter { it.name !in excluded }
        val all = local.read()
        return BackupSecrets.scrub(
            all.copy(
                app = appVersion,
                platform = platform.platformName,
                device = listOfNotNull(platform.deviceName, profile()?.name).joinToString(" "),
                createdAt = now(),
                parts = parts.map { it.name },
                settings = if (BackupPart.SETTINGS in parts) all.settings else emptyMap(),
                progress = if (BackupPart.READING in parts) all.progress else emptyList(),
                highlights = if (BackupPart.HIGHLIGHTS in parts) all.highlights else emptyList(),
                bookmarks = if (BackupPart.HIGHLIGHTS in parts) all.bookmarks else emptyList(),
                savedWords = if (BackupPart.HIGHLIGHTS in parts) all.savedWords else emptyList(),
                servers = if (BackupPart.SERVERS in parts) all.servers else emptyList(),
                syncServers = if (BackupPart.SERVERS in parts) all.syncServers else emptyList(),
            ),
        )
    }

    suspend fun setIncluded(part: BackupPart, included: Boolean) = store.setPartIncluded(part.name, included)

    /** Backs up now; the oldest backups past the number kept are then deleted. */
    suspend fun backUpNow(): Result<Unit> = exclusive {
        val settings = store.current()
        val destination = destination(settings)
        val file = makeBackup()
        val profileId = profile()?.id.orEmpty()
        val bytes = BackupCodec.encode(file)
        destination.upload(BackupNames.fileName(file.createdAt, file.device, profileId), bytes)
        // issue #937 — another profile's backups are its own to count and thin out.
        val mine = destination.list().filter { BackupNames.profileOf(it.name) == profileId }
        val old = BackupRetention.toDelete(mine, settings.keep)
        old.forEach { runCatching { destination.delete(it) } }
        store.noteBackup(file.createdAt, bytes.size.toLong(), mine.size - old.size)
    }.onFailure { store.noteFailure(now(), BackupErrors.describe(it), BackupProblem.of(it)?.name) }

    suspend fun list(): Result<List<RemoteBackup>> = runCatching {
        destination(store.current()).list().also { store.noteStored(it.size) }
    }

    /** Restores [backup]; Merge unless the user picked Replace. */
    suspend fun restore(backup: RemoteBackup, mode: RestoreMode): Result<RestoreSummary> = exclusive {
        val bytes = destination(store.current()).download(backup)
        restoreBytes(bytes, mode)
    }

    /** The part of [restore] after the download; also what a restore from a file would use. */
    suspend fun restoreBytes(bytes: ByteArray, mode: RestoreMode): RestoreSummary {
        val file = BackupCodec.decode(bytes)
        val plan = BackupRestore.plan(local.read(), file, mode)
        local.apply(plan)
        val summary = BackupRestore.summary(plan, file)
        _restored.value = BackupText.restored(summary)
        if (summary.needSignIn > 0) {
            store.setRestoreNotice(
                "Your data was restored from ${BackupText.day(file.createdAt, now())}. " +
                    "Sign in to each server again to continue. Your reading progress has already been restored.",
                plan.needSignIn.map { it.id }.toSet(),
            )
        }
        return summary
    }

    /**
     * The automatic backup, from the platform's background task: runs only when it's due and the
     * network is one the user allows. True when nothing more needs doing (it ran, or wasn't due);
     * false when it failed and should be tried again later.
     */
    suspend fun runScheduled(status: NetworkStatus): Boolean {
        val s = store.current()
        val due = BackupSchedule.shouldRun(
            location = s.location,
            frequency = BackupFrequency.of(s.frequency),
            lastBackupAt = s.lastBackupAt,
            wifiOnly = s.wifiOnly,
            status = status,
            now = now(),
        )
        if (!due) return true
        val result = backUpNow()
        // A sign-in that needs doing again, a full drive or iCloud Drive turned off (issue #756)
        // won't fix itself by retrying soon.
        val error = result.exceptionOrNull() ?: return true
        return BackupProblem.of(error) != null || error is BackupNotReadyException
    }

    private suspend fun destination(settings: BackupSettings): BackupDestination =
        when (BackupLocation.of(settings.location)) {
            null -> throw BackupNotReadyException("Pick where to back up first.")
            BackupLocation.GOOGLE_DRIVE -> GoogleDriveDestination(driveApi, platform.playServicesGoogle ?: googleRefresh)
            BackupLocation.ONEDRIVE -> OneDriveDestination(oneDriveApi, oneDriveRefresh)
            BackupLocation.ICLOUD -> platform.iCloud ?: throw BackupNotReadyException("iCloud isn't available on this device.")
            BackupLocation.WEBDAV -> webDav?.invoke(settings) ?: throw BackupNotReadyException("WebDAV backups aren't available in this build.")
        }

    private suspend fun <T> exclusive(block: suspend () -> T): Result<T> = lock.withLock {
        _busy.value = true
        try {
            runCatching { block() }
        } finally {
            _busy.value = false
        }
    }
}

/** Errors as a reader would want them said. */
object BackupErrors {
    fun describe(e: Throwable): String = when (e) {
        is CloudAuthException, is BackupNotReadyException, is BackupFormatException -> e.message ?: "Backup failed."
        is CloudAccessDeniedException, is CloudStorageFullException, is ICloudOffException -> e.message ?: "Backup failed."
        is CloudApiException -> e.message ?: "Backup failed."
        is io.ktor.client.plugins.ResponseException -> when (e.response.status.value) {
            401, 403 -> "The server didn't accept the user name or password."
            404 -> "That folder wasn't found on the server."
            405, 501 -> "That address isn't a WebDAV folder."
            507 -> "The server is out of space."
            else -> "The server answered with an error (${e.response.status.value})."
        }
        else -> "Backup failed. Check your connection and try again."
    }
}

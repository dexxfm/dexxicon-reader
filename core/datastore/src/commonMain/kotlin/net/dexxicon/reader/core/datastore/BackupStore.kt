package net.dexxicon.reader.core.datastore

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import okio.Path.Companion.toPath

/** issue #628 — how this device backs up. Never part of a backup itself: it's this device's. */
data class BackupSettings(
    /** "GOOGLE_DRIVE", "ONEDRIVE", "ICLOUD" or "WEBDAV"; null until a place is picked. */
    val location: String? = null,
    /** Who's signed in there, as shown ("sam@example.org"); null for iCloud. */
    val account: String? = null,
    /** WebDAV: the folder backups go in, its user name, and the server it came from (if any). */
    val webDavUrl: String? = null,
    val webDavUser: String? = null,
    val webDavServerId: String? = null,
    /** "OFF", "DAILY" or "WEEKLY". Daily once a place is picked (owner, 2026-12-10). */
    val frequency: String = "DAILY",
    val wifiOnly: Boolean = true,
    /** How many backups to keep; 0 keeps them all. */
    val keep: Int = 3,
    val lastBackupAt: Long? = null,
    val lastBackupBytes: Long? = null,
    val storedCount: Int? = null,
    /** When an automatic backup last tried, and why it failed (null when it worked). */
    val lastAttemptAt: Long? = null,
    val lastError: String? = null,
    /** After a restore, what Manage servers says until it's dismissed, and the servers to sign in to. */
    val restoreNotice: String? = null,
    val restoreSignIn: Set<String> = emptySet(),
    /** Parts switched off under "Included in the backup" (BackupPart names). */
    val excludedParts: Set<String> = emptySet(),
    /**
     * issue #756 — why backups can't go on, when it's something the user has to fix: a BackupProblem
     * name ("SIGN_IN", "NO_ACCESS", "STORAGE_FULL", "ICLOUD_OFF"); null while backups work.
     */
    val problem: String? = null,
    /** When [problem] began; a new problem (or the same one after a backup worked) starts again. */
    val problemSince: Long? = null,
    /** The [problemSince] the one-time "Backups have stopped" notice was last shown for. */
    val problemNoticed: Long? = null,
)

class BackupStore(path: String) {
    constructor(context: PlatformStorageContext) : this(backupFilePath(context))

    private val dataStore: DataStore<Preferences> = dataStoreFor(path)

    val settings: Flow<BackupSettings> = dataStore.data.map { p ->
        BackupSettings(
            location = p[LOCATION],
            account = p[ACCOUNT],
            webDavUrl = p[WEBDAV_URL],
            webDavUser = p[WEBDAV_USER],
            webDavServerId = p[WEBDAV_SERVER],
            frequency = p[FREQUENCY] ?: "DAILY",
            wifiOnly = p[WIFI_ONLY] ?: true,
            keep = p[KEEP] ?: 3,
            lastBackupAt = p[LAST_AT],
            lastBackupBytes = p[LAST_BYTES],
            storedCount = p[STORED],
            lastAttemptAt = p[ATTEMPT_AT],
            lastError = p[ERROR],
            restoreNotice = p[RESTORE_NOTICE],
            restoreSignIn = p[RESTORE_SIGN_IN].orEmpty(),
            excludedParts = p[EXCLUDED].orEmpty(),
            problem = p[PROBLEM],
            problemSince = p[PROBLEM_SINCE],
            problemNoticed = p[PROBLEM_NOTICED],
        )
    }.distinctUntilChanged()

    suspend fun current(): BackupSettings = settings.first()

    /**
     * A new place: what was known about the last one (its backups, its errors) goes. With
     * [samePlace] (signing in again to the place already used, issue #756) the last backup and
     * count stay; only the problem that needed the sign-in goes.
     */
    suspend fun setLocation(
        location: String,
        account: String?,
        webDavUrl: String? = null,
        webDavUser: String? = null,
        webDavServerId: String? = null,
        samePlace: Boolean = false,
    ) {
        dataStore.edit {
            it[LOCATION] = location
            it.putOrRemove(ACCOUNT, account)
            it.putOrRemove(WEBDAV_URL, webDavUrl)
            it.putOrRemove(WEBDAV_USER, webDavUser)
            it.putOrRemove(WEBDAV_SERVER, webDavServerId)
            if (!samePlace) {
                listOf(LAST_AT, LAST_BYTES, ATTEMPT_AT).forEach { k -> it.remove(k) }
                it.remove(STORED)
            }
            it.remove(ERROR)
            it.clearProblem()
        }
    }

    suspend fun clearLocation() {
        dataStore.edit {
            listOf(LOCATION, ACCOUNT, WEBDAV_URL, WEBDAV_USER, WEBDAV_SERVER, ERROR).forEach { k -> it.remove(k) }
            listOf(LAST_AT, LAST_BYTES, ATTEMPT_AT).forEach { k -> it.remove(k) }
            it.remove(STORED)
            it.clearProblem()
        }
    }

    suspend fun setFrequency(value: String) { dataStore.edit { it[FREQUENCY] = value } }
    suspend fun setWifiOnly(on: Boolean) { dataStore.edit { it[WIFI_ONLY] = on } }
    suspend fun setKeep(count: Int) { dataStore.edit { it[KEEP] = count.coerceAtLeast(0) } }

    suspend fun noteBackup(at: Long, bytes: Long, stored: Int) {
        dataStore.edit {
            it[LAST_AT] = at
            it[LAST_BYTES] = bytes
            it[STORED] = stored
            it[ATTEMPT_AT] = at
            it.remove(ERROR)
            it.clearProblem()
        }
    }

    suspend fun noteStored(count: Int) { dataStore.edit { it[STORED] = count } }

    /**
     * A backup that failed; [problem] (issue #756) when it's one the user has to fix. The same
     * problem again keeps its start, so the one-time notice isn't shown again for it; a failure
     * with no problem of its own (no connection) leaves the one there: it isn't fixed until a
     * backup works or the place changes.
     */
    suspend fun noteFailure(at: Long, error: String, problem: String? = null) {
        dataStore.edit {
            it[ATTEMPT_AT] = at
            it[ERROR] = error
            if (problem != null && it[PROBLEM] != problem) {
                it[PROBLEM] = problem
                it[PROBLEM_SINCE] = at
                it.remove(PROBLEM_NOTICED)
            }
        }
    }

    /** issue #756 — the "Backups have stopped" notice has been shown for the current problem. */
    suspend fun markProblemNoticed() {
        dataStore.edit { p -> p[PROBLEM_SINCE]?.let { p[PROBLEM_NOTICED] = it } }
    }

    private fun androidx.datastore.preferences.core.MutablePreferences.clearProblem() {
        remove(PROBLEM)
        remove(PROBLEM_SINCE)
        remove(PROBLEM_NOTICED)
    }

    suspend fun setRestoreNotice(text: String?, signIn: Set<String> = emptySet()) {
        dataStore.edit {
            it.putOrRemove(RESTORE_NOTICE, text)
            if (text == null || signIn.isEmpty()) it.remove(RESTORE_SIGN_IN) else it[RESTORE_SIGN_IN] = signIn
        }
    }

    /**
     * issue #776 — [serverId] is signed in again: off the restore's Sign in list, and the notice
     * goes once the list is empty.
     */
    suspend fun restoreSignedIn(serverId: String) {
        dataStore.edit {
            val left = it[RESTORE_SIGN_IN] ?: return@edit
            if (serverId !in left) return@edit
            if (left.size == 1) {
                it.remove(RESTORE_SIGN_IN)
                it.remove(RESTORE_NOTICE)
            } else {
                it[RESTORE_SIGN_IN] = left - serverId
            }
        }
    }

    suspend fun setPartIncluded(part: String, included: Boolean) {
        dataStore.edit {
            val now = it[EXCLUDED].orEmpty()
            it[EXCLUDED] = if (included) now - part else now + part
        }
    }

    private fun androidx.datastore.preferences.core.MutablePreferences.putOrRemove(
        key: Preferences.Key<String>,
        value: String?,
    ) {
        if (value == null) remove(key) else this[key] = value
    }

    private companion object {
        val LOCATION = stringPreferencesKey("location")
        val ACCOUNT = stringPreferencesKey("account")
        val WEBDAV_URL = stringPreferencesKey("webdav_url")
        val WEBDAV_USER = stringPreferencesKey("webdav_user")
        val WEBDAV_SERVER = stringPreferencesKey("webdav_server")
        val FREQUENCY = stringPreferencesKey("frequency")
        val WIFI_ONLY = booleanPreferencesKey("wifi_only")
        val KEEP = intPreferencesKey("keep")
        val LAST_AT = longPreferencesKey("last_backup_at")
        val LAST_BYTES = longPreferencesKey("last_backup_bytes")
        val STORED = intPreferencesKey("stored_count")
        val ATTEMPT_AT = longPreferencesKey("last_attempt_at")
        val ERROR = stringPreferencesKey("last_error")
        val RESTORE_NOTICE = stringPreferencesKey("restore_notice")
        val RESTORE_SIGN_IN = stringSetPreferencesKey("restore_sign_in")
        val EXCLUDED = stringSetPreferencesKey("excluded_parts")
        val PROBLEM = stringPreferencesKey("problem")
        val PROBLEM_SINCE = longPreferencesKey("problem_since")
        val PROBLEM_NOTICED = longPreferencesKey("problem_noticed")

        /** One DataStore per file per process — see [SyncStateStore]'s doc comment. */
        private val dataStores = mutableMapOf<String, DataStore<Preferences>>()

        private fun dataStoreFor(path: String): DataStore<Preferences> =
            dataStores.getOrPut(path) {
                PreferenceDataStoreFactory.createWithPath(produceFile = { path.toPath() })
            }
    }
}

/** Beside Hardcover's file, in the same folder on each platform. */
internal fun backupFilePath(context: PlatformStorageContext): String =
    hardcoverFilePath(context).replace("hardcover.preferences_pb", "backup.preferences_pb")

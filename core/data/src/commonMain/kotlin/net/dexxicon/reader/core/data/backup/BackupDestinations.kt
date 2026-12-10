package net.dexxicon.reader.core.data.backup

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import net.dexxicon.reader.core.security.CredentialStore
import net.dexxicon.reader.core.serverapi.backup.CloudAuthException
import net.dexxicon.reader.core.serverapi.backup.CloudFile
import net.dexxicon.reader.core.serverapi.backup.CloudOAuthApi
import net.dexxicon.reader.core.serverapi.backup.CloudTokens
import net.dexxicon.reader.core.serverapi.backup.GoogleDriveApi
import net.dexxicon.reader.core.serverapi.backup.OneDriveApi

/** One of the app's backups where it's kept, as the restore list shows it. */
data class RemoteBackup(
    /** The place's own id for it (a Drive file id, a OneDrive item id, a file URL or path). */
    val id: String,
    val name: String,
    val createdAt: Long,
    val device: String,
    val sizeBytes: Long?,
)

/** issue #628 — somewhere backups are kept: Google Drive, OneDrive, iCloud or a WebDAV folder. */
interface BackupDestination {
    /** The app's backups there, newest first. Other files in the folder are left out. */
    suspend fun list(): List<RemoteBackup>
    suspend fun upload(name: String, bytes: ByteArray)
    suspend fun download(backup: RemoteBackup): ByteArray
    suspend fun delete(backup: RemoteBackup)
}

enum class BackupLocation(val title: String) {
    GOOGLE_DRIVE("Google Drive"),
    ONEDRIVE("OneDrive"),
    ICLOUD("iCloud"),
    WEBDAV("WebDAV folder"),
    ;

    companion object {
        fun of(name: String?): BackupLocation? = entries.firstOrNull { it.name == name }
    }
}

/** Files named like the app's backups, as [RemoteBackup]s, newest first. */
fun List<CloudFile>.asBackups(): List<RemoteBackup> = mapNotNull { f ->
    BackupNames.parse(f.name)?.let { (at, device) -> RemoteBackup(f.id, f.name, at, device, f.size) }
}.sortedByDescending { it.createdAt }

/** An access token, asked for each time it's needed: from a refresh token, or from the platform. */
fun interface AccessTokens {
    suspend fun accessToken(): String
}

/** One secret kept on this device only (the credential store), never in a backup. */
interface SecretSlot {
    suspend fun get(): String?
    suspend fun put(value: String?)
}

/** [provider]'s slot in the credential store, under [RefreshTokenSource.SECRET_ID]. */
class CredentialSlot(private val credentialStore: CredentialStore, private val provider: String) : SecretSlot {
    override suspend fun get(): String? = credentialStore.getSyncSecret(RefreshTokenSource.SECRET_ID, provider)?.takeIf { it.isNotBlank() }
    override suspend fun put(value: String?) = credentialStore.putSyncSecret(RefreshTokenSource.SECRET_ID, provider, value.orEmpty())
}

/**
 * The refresh token kept in the credential store (never in a backup, never in Settings), turned
 * into an access token when one's needed and kept in memory until shortly before it expires.
 * Used for OneDrive on both platforms and for Google Drive on iOS.
 */
class RefreshTokenSource(
    private val slot: SecretSlot,
    private val oauth: CloudOAuthApi,
    private val tokenUrl: String,
    private val clientId: () -> String,
    private val scope: String?,
    private val now: () -> Long,
) : AccessTokens {
    private val lock = Mutex()
    private var cached: Pair<String, Long>? = null

    /** Keeps what a sign-in brought back. */
    suspend fun save(tokens: CloudTokens) = lock.withLock {
        tokens.refreshToken?.let { slot.put(it) }
        cached = tokens.accessToken to expiry(tokens)
    }

    suspend fun forget() = lock.withLock {
        cached = null
        slot.put(null)
    }

    suspend fun hasRefreshToken(): Boolean = !slot.get().isNullOrBlank()

    override suspend fun accessToken(): String = lock.withLock {
        cached?.let { (token, until) -> if (now() < until) return@withLock token }
        val refresh = slot.get()?.takeIf { it.isNotBlank() }
            ?: throw CloudAuthException("Sign in again to keep backing up.")
        val tokens = oauth.refresh(tokenUrl, clientId(), refresh, scope)
        // Microsoft hands back a new refresh token each time; the newest is the one to keep.
        tokens.refreshToken?.let { slot.put(it) }
        cached = tokens.accessToken to expiry(tokens)
        tokens.accessToken
    }

    private fun expiry(tokens: CloudTokens): Long = now() + ((tokens.expiresIn ?: 3600L) - 120L).coerceAtLeast(60L) * 1000L

    companion object {
        /** The credential store's slot for backup sign-ins: not a server, so never cleared with one. */
        const val SECRET_ID = "dexxicon-backup"
    }
}

class GoogleDriveDestination(private val api: GoogleDriveApi, private val tokens: AccessTokens) : BackupDestination {
    override suspend fun list() = api.list(tokens.accessToken()).asBackups()
    override suspend fun upload(name: String, bytes: ByteArray) { api.upload(tokens.accessToken(), name, bytes) }
    override suspend fun download(backup: RemoteBackup) = api.download(tokens.accessToken(), backup.id)
    override suspend fun delete(backup: RemoteBackup) = api.delete(tokens.accessToken(), backup.id)
}

class OneDriveDestination(private val api: OneDriveApi, private val tokens: AccessTokens) : BackupDestination {
    override suspend fun list() = api.list(tokens.accessToken()).asBackups()
    override suspend fun upload(name: String, bytes: ByteArray) { api.upload(tokens.accessToken(), name, bytes) }
    override suspend fun download(backup: RemoteBackup) = api.download(tokens.accessToken(), backup.id)
    override suspend fun delete(backup: RemoteBackup) = api.delete(tokens.accessToken(), backup.id)
}

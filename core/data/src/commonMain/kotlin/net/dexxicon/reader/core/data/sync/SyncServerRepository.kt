package net.dexxicon.reader.core.data.sync

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import net.dexxicon.reader.core.data.KOSYNC_CREDENTIAL_PROVIDER
import net.dexxicon.reader.core.database.dao.ServerDao
import net.dexxicon.reader.core.database.dao.SyncServerDao
import net.dexxicon.reader.core.database.entity.SyncServerEntity
import net.dexxicon.reader.core.model.Server
import net.dexxicon.reader.core.model.SyncServer
import net.dexxicon.reader.core.security.CredentialStore
import kotlin.random.Random
import kotlin.time.Clock

/** issue #542 — where a library's KOReader progress goes: a sync server's address and account. */
data class KoSyncAccount(val id: String, val url: String, val username: String)

/**
 * issue #542 — KOReader sync servers, added under Servers and picked per library. Their
 * passwords sit in the credential store under the sync server's own id.
 *
 * Before #542 each catalog carried its own KOReader account ([Server.koSyncUrl],
 * [Server.koSyncUsername], a password under the catalog's id). [adoptLegacyAccounts] turns those
 * into sync servers once — one per address and username, shared by every catalog that used it.
 */
class SyncServerRepository(
    private val syncServerDao: SyncServerDao,
    private val serverDao: ServerDao,
    private val credentialStore: CredentialStore,
    private val io: CoroutineDispatcher,
    private val now: () -> Long = { Clock.System.now().toEpochMilliseconds() },
    private val newId: () -> String = { "sync-" + Random.nextLong().toULong().toString(16) },
) {
    private val adopting = Mutex()

    val syncServers: Flow<List<SyncServer>> = syncServerDao.observeAll().map { rows -> rows.map { it.toDomain() } }

    suspend fun get(id: String): SyncServer? = withContext(io) { syncServerDao.findById(id)?.toDomain() }

    suspend fun getAll(): List<SyncServer> = withContext(io) { syncServerDao.getAll().map { it.toDomain() } }

    /** Adds or updates [server]; a null or blank [password] keeps the saved one. */
    suspend fun save(server: SyncServer, password: String?): SyncServer = withContext(io) {
        val saved = server.copy(
            id = server.id.ifBlank { newId() },
            url = server.normalizedUrl,
            createdAt = server.createdAt.takeIf { it > 0 } ?: now(),
        )
        syncServerDao.upsert(SyncServerEntity.fromDomain(saved))
        if (!password.isNullOrBlank()) credentialStore.putSyncSecret(saved.id, KOSYNC_CREDENTIAL_PROVIDER, password)
        saved
    }

    /** Removes [id]; the libraries that used it are left with no sync server. */
    suspend fun remove(id: String) = withContext(io) {
        serverDao.clearSyncServer(id)
        syncServerDao.deleteById(id)
        credentialStore.clear(id)
    }

    suspend fun password(id: String): String? = credentialStore.getSyncSecret(id, KOSYNC_CREDENTIAL_PROVIDER)

    /** The KOReader account [server]'s progress goes to, or null when it has none. */
    suspend fun accountFor(server: Server): KoSyncAccount? {
        val id = server.syncServerId ?: return null
        val sync = get(id) ?: return null
        if (sync.username.isBlank()) return null
        return KoSyncAccount(sync.id, sync.normalizedUrl, sync.username)
    }

    /**
     * Moves every pre-#542 per-catalog KOReader account to a sync server. Safe to run at every
     * start: a moved catalog has no account left on it, and an address + username already
     * added is reused rather than added twice.
     */
    suspend fun adoptLegacyAccounts() = adopting.withLock {
        withContext(io) {
            val plan = planLegacyAdoption(
                servers = serverDao.getAll().map { it.toDomain() },
                existing = syncServerDao.getAll().map { it.toDomain() },
                newId = newId,
                now = now(),
            )
            for (step in plan) {
                step.newSync?.let { sync ->
                    syncServerDao.upsert(SyncServerEntity.fromDomain(sync))
                    credentialStore.getSyncSecret(step.serverId, KOSYNC_CREDENTIAL_PROVIDER)
                        ?.let { credentialStore.putSyncSecret(sync.id, KOSYNC_CREDENTIAL_PROVIDER, it) }
                }
                serverDao.adoptSyncServer(step.serverId, step.syncServerId)
            }
        }
    }
}

/** issue #542 — one library moving to a sync server; [newSync] is set when it has to be added
 *  first (with the password saved under [serverId]). */
internal data class LegacyAdoption(val serverId: String, val syncServerId: String, val newSync: SyncServer?)

/**
 * issue #542 — which sync server each pre-#542 KOReader account becomes: one per address and
 * username, reusing one already added. Named "KOReader sync", then "KOReader sync (host)".
 */
internal fun planLegacyAdoption(
    servers: List<Server>,
    existing: List<SyncServer>,
    newId: () -> String,
    now: Long,
): List<LegacyAdoption> {
    val known = existing.toMutableList()
    return servers
        .filter { !it.koSyncUsername.isNullOrBlank() && it.syncServerId == null }
        .map { server ->
            val url = server.effectiveKoSyncUrl.trimEnd('/')
            val username = server.koSyncUsername!!.trim()
            val found = known.firstOrNull { it.normalizedUrl == url && it.username == username }
            if (found != null) {
                LegacyAdoption(server.id, found.id, null)
            } else {
                val name = if (known.none { it.displayName == LEGACY_NAME }) LEGACY_NAME
                else "$LEGACY_NAME (${url.substringAfter("://").substringBefore('/').substringBefore(':')})"
                val sync = SyncServer(newId(), name, url, username, now)
                known += sync
                LegacyAdoption(server.id, sync.id, sync)
            }
        }
}

private const val LEGACY_NAME = "KOReader sync"

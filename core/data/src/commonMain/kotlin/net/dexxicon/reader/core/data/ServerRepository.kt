package net.dexxicon.reader.core.data

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import kotlin.time.Clock
import kotlin.time.ExperimentalTime
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid
import net.dexxicon.reader.core.data.auth.TokenManager
import net.dexxicon.reader.core.data.download.DownloadRepository
import net.dexxicon.reader.core.database.dao.BookmarkDao
import net.dexxicon.reader.core.database.dao.HighlightDao
import net.dexxicon.reader.core.database.dao.ReadingProgressDao
import net.dexxicon.reader.core.database.dao.SavedWordDao
import net.dexxicon.reader.core.database.dao.ServerDao
import net.dexxicon.reader.core.database.entity.ServerEntity
import net.dexxicon.reader.core.model.Server
import net.dexxicon.reader.core.model.ServerType
import net.dexxicon.reader.core.security.CredentialStore
import net.dexxicon.reader.core.serverapi.user.NativeUserApi

/**
 * The `provider` key [CredentialStore] uses for KOReader kosync credentials. Lives here
 * (rather than as a companion constant on `KoSyncRepository`, its original home) because
 * `KoSyncRepository` stays Android-only — it has real Android-specific code (`Context`,
 * `Settings.Secure`, raw `OkHttpClient` range reads) — while [ServerRepository], which also
 * needs this value, is commonMain. A plain string constant has no such constraint either way.
 */
const val KOSYNC_CREDENTIAL_PROVIDER = "kosync"

/**
 * [io] is a plain, unqualified [CoroutineDispatcher] rather than `@Dispatcher(IO)` — that
 * qualifier annotation is `javax.inject`-based (Hilt/androidMain-only) and can't live on a
 * commonMain constructor. The `:app`-hosted provider resolves the qualified binding and
 * passes the instance through instead.
 */
@OptIn(ExperimentalTime::class, ExperimentalUuidApi::class)
class ServerRepository(
    private val serverDao: ServerDao,
    private val credentialStore: CredentialStore,
    private val tokenManager: TokenManager,
    private val nativeUserApi: NativeUserApi,
    private val io: CoroutineDispatcher,
    // issue #206 — deleted-server cascade cleanup. Raw DAOs (not ReadingProgressRepository
    // etc.) specifically to avoid a circular dependency: ReadingProgressRepository already
    // depends on this class.
    private val bookmarkDao: BookmarkDao,
    private val highlightDao: HighlightDao,
    private val readingProgressDao: ReadingProgressDao,
    private val savedWordDao: SavedWordDao,
    private val downloadRepository: DownloadRepository,
    /**
     * What else a removed server leaves on the device, outside the database: a WebDAV server's
     * book details and covers (issue #616), a Kavita server's readers (issue #721).
     */
    private val onDeleted: suspend (serverId: String) -> Unit = {},
    /** issue #721 — the same for servers removed earlier: clears what belongs to none of [allServers]. */
    private val onSweep: suspend (savedServerIds: Set<String>) -> Unit = {},
) {
    /**
     * Every saved server, turned off or not — for the Servers screen and for what must outlive a
     * server being turned off (Home's pinned shelves, downloaded books).
     */
    val allServers: Flow<List<Server>> =
        serverDao.observeAll().map { list -> list.map { it.toDomain() } }

    /**
     * The servers in use. issue #507 — one the user has turned off is left out, so browsing,
     * Home, Stats and sync don't wait on it.
     */
    val servers: Flow<List<Server>> = allServers.map { list -> list.filter { it.enabled } }

    fun server(id: String): Flow<Server?> =
        serverDao.observe(id).map { it?.toDomain() }

    suspend fun get(id: String): Server? = serverDao.findById(id)?.toDomain()

    /** Insert or update a server. Pass [password] to (re)store the secret. */
    suspend fun save(server: Server, password: String?, koSyncPassword: String? = null): Server {
        val withId = if (server.id.isBlank()) {
            server.copy(
                id = Uuid.random().toString(),
                createdAt = Clock.System.now().toEpochMilliseconds(),
                sortOrder = serverDao.getAll().size,
            )
        } else {
            server
        }
        val previous = serverDao.findById(withId.id)?.toDomain()
        serverDao.upsert(ServerEntity.fromDomain(withId))
        if (password != null) credentialStore.putPassword(withId.id, password)
        // A new password means a new session; so does a new address or account, whose old access
        // token must not be sent there (it's kept across restarts, issue #358).
        val moved = previous != null &&
            (previous.baseUrl != withId.baseUrl || previous.username != withId.username)
        if (password != null || moved) tokenManager.invalidate(withId.id)
        if (koSyncPassword != null) {
            credentialStore.putSyncSecret(withId.id, KOSYNC_CREDENTIAL_PROVIDER, koSyncPassword)
        }
        return withId
    }

    /**
     * The account the app is authenticated as on [server], from the server's "me" endpoint —
     * so Settings can show it and account mix-ups (e.g. OIDC provisioning a second user)
     * are visible. Null when it can't be determined or the server isn't a native one.
     */
    suspend fun signedInAs(server: Server): String? = withContext(io) {
        val path = when (server.type) {
            ServerType.BOOKORBIT -> "/api/v1/auth/me"
            ServerType.GRIMMORY -> "/api/v1/users/me"
            ServerType.KOMGA -> "/api/v2/users/me"
            ServerType.KAVITA -> "/api/Account/refresh-account"
            ServerType.AUDIOBOOKSHELF -> "/api/me"
            ServerType.STUMP -> "/api/v2/auth/me"
            // issue #354 — `{id, name, username, email, permissions}`.
            ServerType.STORYTELLER -> "/api/v2/user"
            else -> return@withContext server.username.takeIf { it.isNotBlank() }
        }
        runCatching { nativeUserApi.me(server.resolve(path)) }.getOrNull()?.let { me ->
            listOfNotNull(me.username, me.name, me.email)
                .firstOrNull { it.isNotBlank() }
        }
    }

    /** issue #507 — turn [id] off (kept, with its sign-in) or on again. */
    suspend fun setEnabled(id: String, enabled: Boolean) = withContext(io) {
        serverDao.setEnabled(id, enabled)
    }

    /** issue #544 — record a connection test of [id]: [error] null when it passed. */
    suspend fun recordTest(id: String, error: String?) = withContext(io) {
        serverDao.setLastTest(id, error, Clock.System.now().toEpochMilliseconds())
    }

    /** Persist a new display priority. [orderedIds] is the full server list, first = highest. */
    suspend fun reorder(orderedIds: List<String>) = withContext(io) {
        serverDao.applyOrder(orderedIds)
    }

    /**
     * issue #206 — deleting a server used to leave every bookmark/highlight/reading-progress/
     * download row tied to it behind forever: nothing else referenced [id] again, but nothing
     * ever deleted them either (no DB-level cascade exists on any of these tables). Home's
     * Continue reading/listening and Downloaded shelves in particular read *all* rows with no
     * server-list filtering of their own, and both `ReadingProgressEntity`/`DownloadEntity`
     * cache their own title/cover — so an orphaned row from a removed server kept surfacing
     * there indefinitely, showing stale data for a book whose server no longer exists.
     */
    suspend fun delete(id: String) = withContext(io) {
        serverDao.deleteById(id)
        credentialStore.clear(id)
        tokenManager.invalidate(id)
        bookmarkDao.deleteForServer(id)
        highlightDao.deleteForServer(id)
        readingProgressDao.deleteForServer(id)
        savedWordDao.deleteForServer(id)
        downloadRepository.removeAllForServer(id)
        runCatching { onDeleted(id) }
    }

    /**
     * issue #206 follow-up — [delete]'s cascade only stops *new* orphans; servers deleted
     * before that fix existed left rows behind that this never retroactively cleans up on its
     * own. Safe to call anytime (e.g. once per app start) — a no-op once nothing's orphaned.
     */
    suspend fun sweepOrphanedData() = withContext(io) {
        bookmarkDao.deleteOrphaned()
        highlightDao.deleteOrphaned()
        readingProgressDao.deleteOrphaned()
        savedWordDao.deleteOrphaned()
        downloadRepository.removeOrphaned()
        onSweep(serverDao.getAll().mapTo(mutableSetOf()) { it.id })
    }
}

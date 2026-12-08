package net.dexxicon.reader.core.data.hardcover

import kotlin.concurrent.Volatile
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import net.dexxicon.reader.core.datastore.HardcoverStore
import net.dexxicon.reader.core.security.CredentialStore
import net.dexxicon.reader.core.serverapi.hardcover.HardcoverApi
import net.dexxicon.reader.core.serverapi.hardcover.HardcoverAuthApi
import net.dexxicon.reader.core.serverapi.hardcover.HardcoverAuthException
import net.dexxicon.reader.core.serverapi.hardcover.HardcoverTokens

/** The signed-in Hardcover account, as Settings shows it. */
@Serializable
data class HardcoverProfile(
    val id: Int,
    val username: String,
    val name: String? = null,
    val avatarUrl: String? = null,
)

@Serializable
internal data class StoredHardcoverTokens(
    val access: String,
    val refresh: String? = null,
    /** Epoch millis; 0 when Hardcover didn't say. */
    val expiresAt: Long = 0,
    /** issue #573 — the sign-in asked for read:lists and write:lists (sign-ins from 2.0.0 didn't). */
    val lists: Boolean = false,
)

/**
 * issue #568 — the user's Hardcover sign-in. The tokens are kept in the credential store (the
 * keystore/keychain), under the made-up server id [CREDENTIAL_ID]; the profile in
 * [HardcoverStore].
 *
 * Every API call goes through [call], which:
 *  - keeps under Hardcover's 60 requests a minute ([pace]);
 *  - gives each request [callTimeoutMillis], and after Hardcover fails to answer, fails the
 *    calls of the next [downMillis] at once instead of making each wait again ([retryNow]
 *    clears that for a Retry);
 *  - refreshes the access token when it's about to run out, or once after Hardcover turns it
 *    away, saving the new refresh token **before** using it (Hardcover rotates them, and an
 *    old one sent again revokes the lot);
 *  - marks the account [expired] when even the refresh is turned away, so Settings can ask
 *    the user to sign in again instead of failing quietly.
 */
class HardcoverAccount(
    private val api: HardcoverApi,
    private val authApi: HardcoverAuthApi,
    private val credentials: CredentialStore,
    private val store: HardcoverStore,
    scope: CoroutineScope,
    private val now: () -> Long,
    private val perMinute: Int = 55,
    private val backgroundPerMinute: Int = 40,
    private val callTimeoutMillis: Long = 15_000,
    private val downMillis: Long = 20_000,
) {
    private val json = Json { ignoreUnknownKeys = true }
    private val tokenLock = Mutex()
    private val paceLock = Mutex()
    private val sent = ArrayDeque<Long>()

    val profile: StateFlow<HardcoverProfile?> = store.account
        .map { raw -> raw?.let { runCatching { json.decodeFromString<HardcoverProfile>(it) }.getOrNull() } }
        .stateIn(scope, SharingStarted.Eagerly, null)

    private val _expired = MutableStateFlow(false)

    /** True after Hardcover turned the saved sign-in away: Settings offers to sign in again. */
    val expired: StateFlow<Boolean> = _expired.asStateFlow()

    /**
     * issue #573 — whether this sign-in may read and make lists. Sign-ins from before lists were
     * asked for need Hardcover's OK once more (signing in again).
     */
    suspend fun listsAllowed(): Boolean = loadTokens()?.lists == true

    /** Whether an account is saved (read straight from storage, for work started early). */
    suspend fun isConnected(): Boolean = credentials.getSession(CREDENTIAL_ID) != null

    /** Finishes "Sign in with Hardcover": swaps the code for tokens and loads the profile. */
    suspend fun connect(code: String, codeVerifier: String): Result<HardcoverProfile> = runCatching {
        val tokens = timed { authApi.exchange(code, codeVerifier) }
        save(tokens, previousRefresh = null, lists = true)
        val user = timed { api.me(tokens.accessToken) }
        val profile = HardcoverProfile(user.id, user.username, user.name, user.image?.url)
        store.setAccount(json.encodeToString(HardcoverProfile.serializer(), profile))
        _expired.value = false
        profile
    }

    /** Signs out: revokes the tokens on Hardcover (best effort) and forgets everything. */
    suspend fun disconnect() {
        val saved = loadTokens()
        credentials.removeSession(CREDENTIAL_ID)
        store.clear()
        _expired.value = false
        saved?.refresh?.let { runCatching { timed { authApi.revoke(it, "refresh_token") } } }
        saved?.access?.let { runCatching { timed { authApi.revoke(it, "access_token") } } }
    }

    /** Runs [block] with a valid access token; see the class comment. */
    suspend fun <T> call(block: suspend (token: String) -> T): T {
        downCause()?.let { throw HardcoverDownException(it) }
        return try {
            val token = timed { validToken() }
            try {
                timed { pace(); block(token) }
            } catch (e: HardcoverAuthException) {
                val fresh = timed { refresh(rejected = token) } ?: throw e
                timed { pace(); block(fresh) }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (HardcoverErrors.isUnreachable(e) && e !is HardcoverDownException) markDown(e)
            throw e
        }
    }

    /** Forgets that Hardcover just failed, for a Retry the user asked for. */
    fun retryNow() {
        downUntil = 0
        downError = null
    }

    @Volatile private var downUntil = 0L
    @Volatile private var downError: Throwable? = null

    private fun downCause(): Throwable? = downError?.takeIf { now() < downUntil }

    private fun markDown(e: Throwable) {
        downError = e
        downUntil = now() + downMillis
    }

    /** [block], given up after [callTimeoutMillis] with a [HardcoverTimeoutException]. */
    private suspend fun <T> timed(block: suspend () -> T): T = try {
        withTimeout(callTimeoutMillis) { block() }
    } catch (e: TimeoutCancellationException) {
        throw HardcoverTimeoutException((callTimeoutMillis / 1000).toInt())
    }

    /**
     * Keeps under Hardcover's 60 requests a minute over any rolling minute, without spacing
     * requests out: a screen's few calls go at once. Background work (sync, progress) stops at
     * [backgroundPerMinute] so a screen opened meanwhile still has room.
     */
    private suspend fun pace() {
        val limit = if (currentCoroutineContext()[HardcoverBackground.Key] != null) backgroundPerMinute else perMinute
        while (true) {
            val wait = paceLock.withLock {
                val t = now()
                while (sent.isNotEmpty() && t - sent.first() >= WINDOW_MILLIS) sent.removeFirst()
                if (sent.size < limit) {
                    sent.addLast(t)
                    0L
                } else {
                    sent.first() + WINDOW_MILLIS - t
                }
            }
            if (wait <= 0) return
            delay(wait)
        }
    }

    private suspend fun validToken(): String {
        val saved = loadTokens() ?: throw HardcoverAuthException("Not signed in to Hardcover")
        if (saved.expiresAt == 0L || saved.expiresAt - now() > REFRESH_MARGIN_MILLIS) return saved.access
        return refresh(rejected = saved.access) ?: saved.access
    }

    /** A new access token, or null when the refresh token was turned away (sign-in expired). */
    private suspend fun refresh(rejected: String): String? = tokenLock.withLock {
        val saved = loadTokens() ?: return@withLock null
        // Someone else refreshed while this call waited: use theirs.
        if (saved.access != rejected) return@withLock saved.access
        val refreshToken = saved.refresh ?: return@withLock expire()
        val tokens = try {
            authApi.refresh(refreshToken)
        } catch (e: HardcoverAuthException) {
            return@withLock expire()
        }
        save(tokens, previousRefresh = refreshToken, lists = saved.lists)
        tokens.accessToken
    }

    private fun expire(): String? {
        _expired.value = true
        return null
    }

    private suspend fun save(tokens: HardcoverTokens, previousRefresh: String?, lists: Boolean) {
        val stored = StoredHardcoverTokens(
            access = tokens.accessToken,
            // A refresh that sends no new refresh token leaves the old one in use.
            refresh = tokens.refreshToken ?: previousRefresh,
            expiresAt = tokens.expiresIn?.let { now() + it * 1000 } ?: 0L,
            lists = lists,
        )
        credentials.putSession(CREDENTIAL_ID, json.encodeToString(StoredHardcoverTokens.serializer(), stored))
    }

    private suspend fun loadTokens(): StoredHardcoverTokens? =
        credentials.getSession(CREDENTIAL_ID)?.let { runCatching { json.decodeFromString<StoredHardcoverTokens>(it) }.getOrNull() }

    companion object {
        /** Not a server: the credential store slot Hardcover's tokens are kept under. */
        const val CREDENTIAL_ID = "hardcover"

        private const val WINDOW_MILLIS = 60_000L

        /** Refresh a day early rather than let a request fail on the last minute of a week. */
        private const val REFRESH_MARGIN_MILLIS = 24 * 60 * 60 * 1000L
    }
}

/**
 * Marks Hardcover calls made by background work (sync, progress pushes): they keep to a
 * smaller share of the request allowance so screens never wait behind them.
 */
object HardcoverBackground : CoroutineContext.Element {
    // A separate key: an object can't be its own key while it's still being made.
    object Key : CoroutineContext.Key<HardcoverBackground>

    override val key: CoroutineContext.Key<*> get() = Key
}

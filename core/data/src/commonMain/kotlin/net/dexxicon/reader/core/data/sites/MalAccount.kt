package net.dexxicon.reader.core.data.sites

import kotlinx.coroutines.CoroutineScope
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
import net.dexxicon.reader.core.datastore.SiteStore
import net.dexxicon.reader.core.security.CredentialStore
import net.dexxicon.reader.core.serverapi.mal.MalApi
import net.dexxicon.reader.core.serverapi.mal.MalAuthApi
import net.dexxicon.reader.core.serverapi.mal.MalAuthException
import net.dexxicon.reader.core.serverapi.mal.MalTokens

/** The signed-in MyAnimeList account, as Settings shows it. */
@Serializable
data class SiteProfile(val id: Int? = null, val name: String, val pictureUrl: String? = null)

@Serializable
internal data class StoredMalTokens(val access: String, val refresh: String? = null, val expiresAt: Long = 0)

/**
 * issue #585 — the MyAnimeList sign-in. Tokens are kept in the credential store under
 * [CREDENTIAL_ID], the profile in the site's [SiteStore]. Calls go through [call], which paces
 * them ([SiteCaller]) and refreshes the access token when it's about to run out or after MAL
 * turns it away. MAL revokes the old access token on refresh, so refreshes run one at a time
 * and the new tokens are saved before anyone uses them.
 */
class MalAccount(
    private val api: MalApi,
    private val authApi: MalAuthApi,
    private val credentials: CredentialStore,
    val store: SiteStore,
    val caller: SiteCaller,
    scope: CoroutineScope,
    private val now: () -> Long,
) {
    private val json = Json { ignoreUnknownKeys = true }
    private val tokenLock = Mutex()

    val profile: StateFlow<SiteProfile?> = store.account
        .map { raw -> raw?.let { runCatching { json.decodeFromString<SiteProfile>(it) }.getOrNull() } }
        .stateIn(scope, SharingStarted.Eagerly, null)

    private val _expired = MutableStateFlow(false)
    val expired: StateFlow<Boolean> = _expired.asStateFlow()

    suspend fun isConnected(): Boolean = credentials.getSession(CREDENTIAL_ID) != null

    /** Finishes "Sign in with MyAnimeList": swaps the code for tokens and loads the profile. */
    suspend fun connect(code: String, codeVerifier: String): Result<SiteProfile> = runCatching {
        val tokens = caller.call { authApi.exchange(code, codeVerifier) }
        save(tokens, previousRefresh = null)
        val user = caller.call { api.me(tokens.accessToken) }
        val profile = SiteProfile(user.id, user.name, user.pictureUrl)
        store.setAccount(json.encodeToString(SiteProfile.serializer(), profile))
        _expired.value = false
        profile
    }

    /** Forgets the sign-in and everything kept about MyAnimeList. MAL has no revoke endpoint. */
    suspend fun disconnect() {
        credentials.removeSession(CREDENTIAL_ID)
        store.clear()
        _expired.value = false
    }

    suspend fun <T> call(block: suspend (token: String) -> T): T {
        val token = validToken()
        return try {
            caller.call { block(token) }
        } catch (e: MalAuthException) {
            val fresh = refresh(rejected = token) ?: throw e
            caller.call { block(fresh) }
        }
    }

    private suspend fun validToken(): String {
        val saved = load() ?: throw SiteSignedOutException(ReadingSite.MYANIMELIST.label)
        if (saved.expiresAt == 0L || saved.expiresAt - now() > REFRESH_MARGIN_MILLIS) return saved.access
        return refresh(rejected = saved.access) ?: saved.access
    }

    private suspend fun refresh(rejected: String): String? = tokenLock.withLock {
        val saved = load() ?: return@withLock null
        if (saved.access != rejected) return@withLock saved.access
        val refreshToken = saved.refresh ?: return@withLock expire()
        val tokens = try {
            caller.call { authApi.refresh(refreshToken) }
        } catch (e: MalAuthException) {
            return@withLock expire()
        }
        save(tokens, previousRefresh = refreshToken)
        tokens.accessToken
    }

    private fun expire(): String? {
        _expired.value = true
        return null
    }

    private suspend fun save(tokens: MalTokens, previousRefresh: String?) {
        val stored = StoredMalTokens(
            access = tokens.accessToken,
            refresh = tokens.refreshToken ?: previousRefresh,
            expiresAt = tokens.expiresIn?.let { now() + it * 1000 } ?: 0L,
        )
        credentials.putSession(CREDENTIAL_ID, json.encodeToString(StoredMalTokens.serializer(), stored))
    }

    private suspend fun load(): StoredMalTokens? =
        credentials.getSession(CREDENTIAL_ID)?.let { runCatching { json.decodeFromString<StoredMalTokens>(it) }.getOrNull() }

    companion object {
        const val CREDENTIAL_ID = "myanimelist"

        /** MAL access tokens last about a month; refresh a day early. */
        private const val REFRESH_MARGIN_MILLIS = 24 * 60 * 60 * 1000L
    }
}

/**
 * issues #586, #587 — a site that signs apps in with a key or token the reader pastes (Comic
 * Vine's API key, Metron's API token). The key is kept in the credential store under the
 * site's id; the account name, when the site has one, in its [SiteStore].
 */
class KeyAccount(
    val site: ReadingSite,
    private val credentials: CredentialStore,
    val store: SiteStore,
    val caller: SiteCaller,
    scope: CoroutineScope,
) {
    private val json = Json { ignoreUnknownKeys = true }

    val profile: StateFlow<SiteProfile?> = store.account
        .map { raw -> raw?.let { runCatching { json.decodeFromString<SiteProfile>(it) }.getOrNull() } }
        .stateIn(scope, SharingStarted.Eagerly, null)

    private val _rejected = MutableStateFlow(false)

    /** True after the site turned the saved key down: Settings asks for a new one. */
    val rejected: StateFlow<Boolean> = _rejected.asStateFlow()

    suspend fun isConnected(): Boolean = credentials.getSession(site.id) != null

    /** The last four characters of the saved key, for "•••• 3f9a". */
    suspend fun keyHint(): String? = credentials.getSession(site.id)?.takeLast(4)

    /** Checks [key] with [check] and saves it when it works; the profile shown is [name]. */
    suspend fun save(key: String, check: suspend (String) -> Unit, name: String): Result<Unit> = runCatching {
        val trimmed = key.trim()
        require(trimmed.isNotEmpty()) { "Paste the key first." }
        caller.retryNow()
        caller.call { check(trimmed) }
        credentials.putSession(site.id, trimmed)
        store.setAccount(json.encodeToString(SiteProfile.serializer(), SiteProfile(name = name)))
        _rejected.value = false
    }

    suspend fun remove() {
        credentials.removeSession(site.id)
        store.clear()
        _rejected.value = false
    }

    suspend fun <T> call(block: suspend (key: String) -> T): T {
        val key = credentials.getSession(site.id) ?: throw SiteSignedOutException(site.label)
        return try {
            caller.call { block(key) }
        } catch (e: Exception) {
            if (SiteErrors.isSignedOut(e)) _rejected.value = true
            throw e
        }
    }
}

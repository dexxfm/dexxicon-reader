package net.dexxicon.reader.core.data.auth

import io.ktor.http.Url
import kotlin.concurrent.Volatile
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import net.dexxicon.reader.core.common.Outcome
import net.dexxicon.reader.core.database.dao.ServerDao
import net.dexxicon.reader.core.model.AuthMode
import net.dexxicon.reader.core.model.Server
import net.dexxicon.reader.core.model.ServerType
import net.dexxicon.reader.core.network.AuthHeaderProvider
import net.dexxicon.reader.core.security.CredentialStore

/**
 * Resolves a request URL to a saved server (by host:port) and returns Basic or Bearer. Holds
 * a plain snapshot of servers so it can answer synchronously — [AuthHeaderProvider]'s
 * contract is deliberately non-suspend so it can be called from OkHttp's synchronous
 * `Interceptor` chain (androidMain's `AuthInterceptor`) as well as from Ktor's `HttpSend`
 * plugin (`:core:network`'s `installAuthHeaderPlugin`, commonMain) — the `runBlocking` calls
 * below already existed on Android for exactly this reason; this port doesn't introduce them,
 * it just means they now also run on iOS.
 *
 * [scope] is a plain, unqualified `CoroutineScope` rather than `@ApplicationScope` — same
 * reason as every other Phase 1/2 qualifier: `javax.inject` doesn't exist on iOS, so the
 * qualified binding is resolved at the `:app`-hosted `@Provides` call site instead.
 *
 * Two real platform swaps from the original androidMain version: `android.util.Base64` ->
 * the stdlib's own `kotlin.io.encoding.Base64` (already used for `:shared`'s `Pkce`), and
 * `okhttp3.HttpUrl.toHttpUrlOrNull()` (parsing a base URL's host:port) -> Ktor's
 * multiplatform `Url`.
 */
@OptIn(ExperimentalEncodingApi::class)
class AuthHeaderProviderImpl(
    private val serverDao: ServerDao,
    private val credentialStore: CredentialStore,
    private val tokenManager: TokenManager,
    scope: CoroutineScope,
    /**
     * issue #329 — asks the server at this address for its sign-in challenge (its
     * `WWW-Authenticate` value), sending no credentials; null if it wants none or can't be
     * reached. A function, because the client that would ask is built on this provider.
     */
    private val fetchChallenge: suspend (url: String) -> String? = { null },
) : AuthHeaderProvider {

    private val challenges = ChallengeSessions()

    @Volatile
    private var serversByAuthority: Map<String, Server> = emptyMap()

    init {
        scope.launch {
            serverDao.observeAll().collect { entities ->
                serversByAuthority = entities
                    .map { it.toDomain() }
                    .associateBy { authorityOf(it.baseUrl) }
            }
        }
    }

    // Called from OkHttp's own threads, so it never makes a request: one made from there waits
    // for a free connection to the same server, which the waiting requests are using up.
    override fun authHeader(url: Url, method: String): String? =
        runBlocking { header(url, method, mayAsk = false) }

    override fun refreshAuthHeader(url: Url, rejected: String?): String? =
        runBlocking { awaitRefreshedAuthHeader(url, rejected) }

    // issue #511 — Codex turns a lapsed or missing session down with 403, never 401.
    override fun isAuthRejection(url: Url, status: Int): Boolean =
        status == 401 || (status == 403 && lookup(serversByAuthority, url)?.type == ServerType.CODEX)

    override suspend fun awaitAuthHeader(url: Url, method: String): String? = header(url, method, mayAsk = true)

    override fun answerChallenge(url: Url, method: String, challenge: String): String? =
        runBlocking { awaitChallengeAnswer(url, method, challenge) }

    override suspend fun awaitChallengeAnswer(url: Url, method: String, challenge: String): String? {
        val server = serverFor(url)?.takeIf { it.authMode == AuthMode.DIGEST } ?: return null
        challenges.accept(server.id, AuthChallenge.parse(challenge) ?: return null)
        return challengeHeader(server, url, method)
    }

    override suspend fun freshAuthHeader(url: Url): String? {
        val server = serverFor(url) ?: return null
        if (server.authMode != AuthMode.DIGEST || server.username.isBlank()) return awaitAuthHeader(url)
        // No answer (offline, say): whatever is on hand.
        askForChallenge(server)
        return awaitAuthHeader(url)
    }

    private suspend fun askForChallenge(server: Server) {
        val challenge = fetchChallenge(server.resolve(CHALLENGE_PATH))?.let(AuthChallenge::parse) ?: return
        challenges.accept(server.id, challenge)
    }

    private suspend fun header(url: Url, method: String, mayAsk: Boolean): String? {
        val server = serverFor(url) ?: return null
        return when (server.authMode) {
            AuthMode.BASIC -> basicHeader(server)
            AuthMode.NATIVE, AuthMode.OIDC -> bearerHeader(server)
            // issue #329 — signed with the challenge on hand; the native readers take one header
            // up front, so a caller that can wait asks for a challenge when there's none.
            AuthMode.DIGEST -> challengeHeader(server, url, method) ?: run {
                if (!mayAsk || server.username.isBlank()) return@run null
                askForChallenge(server)
                challengeHeader(server, url, method)
            }
        }
    }

    private suspend fun challengeHeader(server: Server, url: Url, method: String): String? {
        if (server.username.isBlank()) return null
        val password = credentialStore.getPassword(server.id) ?: return null
        return challenges.header(server.id, server.username, password, method, url.requestTarget)
    }

    override suspend fun awaitRefreshedAuthHeader(url: Url, rejected: String?): String? {
        val server = serverFor(url) ?: return null
        if (server.authMode == AuthMode.BASIC || server.authMode == AuthMode.DIGEST) return null
        val rejectedToken = rejected?.removePrefix("Bearer ")
        return (tokenManager.forceRefresh(server, rejectedToken) as? Outcome.Success)
            ?.let { "Bearer ${it.value}" }
    }

    private suspend fun serverFor(url: Url): Server? {
        lookup(serversByAuthority, url)?.let { return it }
        // Cold-start race: the observeAll() collector may not have emitted yet. Load once.
        val fresh = serverDao.getAll()
            .map { it.toDomain() }
            .associateBy { authorityOf(it.baseUrl) }
        serversByAuthority = fresh
        return lookup(fresh, url)
    }

    private fun lookup(map: Map<String, Server>, url: Url): Server? =
        map["${url.host}:${url.port}"]
            ?: map.values.firstOrNull { url.toString().startsWith(it.normalizedBaseUrl) }

    private suspend fun basicHeader(server: Server): String? {
        val password = credentialStore.getPassword(server.id) ?: return null
        val raw = "${server.username}:$password"
        return "Basic " + Base64.Default.encode(raw.encodeToByteArray())
    }

    private suspend fun bearerHeader(server: Server): String? =
        (tokenManager.bearerToken(server) as? Outcome.Success)
            ?.let { "Bearer ${it.value}" }

    private companion object {
        /** A small page every Calibre content server has, asked only for its challenge. */
        const val CHALLENGE_PATH = "/ajax/library-info"
    }

    private fun authorityOf(baseUrl: String): String =
        runCatching { Url(baseUrl) }.getOrNull()?.let { "${it.host}:${it.port}" } ?: baseUrl
}

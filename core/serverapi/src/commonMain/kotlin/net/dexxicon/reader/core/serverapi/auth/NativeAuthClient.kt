package net.dexxicon.reader.core.serverapi.auth

import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.Json
import kotlin.io.encoding.ExperimentalEncodingApi
import kotlin.io.encoding.Base64
import io.ktor.client.plugins.ResponseException
import io.ktor.http.HttpHeaders
import kotlinx.io.IOException
import kotlin.time.Clock
import kotlin.time.ExperimentalTime
import kotlin.time.Instant
import net.dexxicon.reader.core.common.DexxiconError
import net.dexxicon.reader.core.common.Outcome
import net.dexxicon.reader.core.model.Server
import net.dexxicon.reader.core.model.ServerType

/** A freshly issued token set from a native login/refresh. */
data class NativeSession(
    val accessToken: String,
    val refreshToken: String?,
    /** Epoch millis when [accessToken] should be treated as expired (with skew applied). */
    val expiresAtMillis: Long,
)

/**
 * Wraps [NativeAuthApi] with per-server endpoint paths and expiry handling. Stateless —
 * token caching lives in `TokenManager` (`:core:data`).
 */
@OptIn(ExperimentalTime::class)
class NativeAuthClient(
    private val api: NativeAuthApi,
) {
    suspend fun login(server: Server, username: String, password: String): Outcome<NativeSession> =
        when (server.type) {
            ServerType.KAVITA -> kavitaLogin(server, username, password)
            ServerType.AUDIOBOOKSHELF -> runCatching {
                api.audiobookshelfLogin(server.resolve(AUDIOBOOKSHELF_LOGIN_PATH), LoginRequest(username, password))
            }.fold(::toAudiobookshelfSession, ::toError)
            ServerType.STUMP -> runCatching {
                api.stumpLogin(server.resolve(STUMP_LOGIN_PATH), LoginRequest(username, password))
            }.fold(::toStumpSession, ::toError)
            ServerType.CODEX -> codexLogin(server, username, password)
            ServerType.STORYTELLER -> storytellerLogin(server, username, password)
            else -> runCatching { api.login(server.resolve(LOGIN_PATH), LoginRequest(username, password)) }
                .fold(::toSession, ::toError)
        }

    /**
     * issue #511 — Codex signs in to a Django session: the `sessionid` cookie, kept by the shared
     * cookie jar, is what authenticates every later request, and it lasts 60 days by default (its
     * `Max-Age`). Codex 2.7+ can't make API tokens any more, so there is nothing else to ask for.
     *
     * The session's id becomes the "access token" the app sends as a bearer. While the cookie is
     * good Codex never looks at it (its session check comes first); without the cookie, an
     * unknown bearer makes Codex refuse the request rather than quietly treat it as an anonymous
     * visitor's, which a server that lets visitors browse would otherwise do. There is no refresh:
     * a new session is a new sign-in with the stored password, like Kavita.
     *
     * Traps: a wrong password is HTTP 400 ("Login or password invalid."), not 401; and signing in
     * while the old session is still live is checked for CSRF, so a token is fetched first.
     */
    private suspend fun codexLogin(server: Server, username: String, password: String): Outcome<NativeSession> =
        runCatching {
            val csrf = runCatching { api.codexCsrf(server.resolve(CODEX_CSRF_PATH)) }.getOrNull()
            val response = api.codexLogin(
                server.resolve(CODEX_LOGIN_PATH),
                CodexLoginRequest(username, password),
                csrf,
                serverOrigin(server.baseUrl),
            )
            val cookies = response.headers.getAll(HttpHeaders.SetCookie).orEmpty()
            val now = Clock.System.now().toEpochMilliseconds()
            val token = codexCookie(cookies, CODEX_SESSION_COOKIE) ?: "codex-session-$now"
            val maxAge = codexSessionMaxAgeSeconds(cookies) ?: CODEX_DEFAULT_TTL_SECONDS
            NativeSession(token, refreshToken = null, expiresAtMillis = now + maxAge * 1000 - EXPIRY_SKEW_MILLIS)
        }.fold(
            onSuccess = { Outcome.Success(it) },
            onFailure = { t ->
                if (t is ResponseException && t.response.status.value == 400) {
                    Outcome.Failure(DexxiconError.Unauthorized("Invalid username or password"))
                } else {
                    toError(t)
                }
            },
        )

    /**
     * issue #354 — Storyteller's token is a session id that lasts 30 days, used as a bearer.
     * There's no refresh: a new token is a new sign-in with the stored password, like Kavita.
     * The answer's `expires_in` is the session's expiry in milliseconds multiplied by another
     * thousand, so the server's own 30 days are assumed instead (a day short, to renew early).
     */
    private suspend fun storytellerLogin(server: Server, username: String, password: String): Outcome<NativeSession> =
        runCatching { api.storytellerToken(server.resolve(STORYTELLER_TOKEN_PATH), username, password) }
            .fold(
                onSuccess = { response ->
                    val token = response.accessToken?.takeIf { it.isNotBlank() }
                        ?: return@fold Outcome.Failure(DexxiconError.Parse("No token in Storyteller's answer"))
                    val now = Clock.System.now().toEpochMilliseconds()
                    Outcome.Success(NativeSession(token, refreshToken = null, expiresAtMillis = now + STORYTELLER_TTL_MILLIS))
                },
                onFailure = ::toError,
            )

    /**
     * issue #353 — Stump's access token is a JWT that lasts a day and its refresh token a month;
     * the refresh token stays usable after a refresh, and a new one comes back each time.
     */
    private fun toStumpSession(response: StumpLoginResponse): Outcome<NativeSession> {
        val token = response.accessToken
            ?: return Outcome.Failure(DexxiconError.Parse("No access token in Stump's response"))
        val expires = jwtExpiryMillis(token)
            ?: runCatching { Instant.parse(response.expiresAt!!).toEpochMilliseconds() }.getOrNull()
            ?: (Clock.System.now().toEpochMilliseconds() + STUMP_DEFAULT_TTL_MILLIS)
        return Outcome.Success(NativeSession(token, response.refreshToken, expires - EXPIRY_SKEW_MILLIS))
    }

    /** issue #352 — the access token is a JWT (an hour by default); its expiry is read from it. */
    private fun toAudiobookshelfSession(response: AudiobookshelfLoginResponse): Outcome<NativeSession> {
        val user = response.user
        val token = user?.accessToken
            ?: return Outcome.Failure(DexxiconError.Parse("No access token in Audiobookshelf's response"))
        val expires = jwtExpiryMillis(token)
            ?: (Clock.System.now().toEpochMilliseconds() + AUDIOBOOKSHELF_DEFAULT_TTL_MILLIS)
        return Outcome.Success(NativeSession(token, user.refreshToken, expires - EXPIRY_SKEW_MILLIS))
    }

    /**
     * issue #328 — Kavita signs in at `/api/Account/login` and answers with a JWT that lives for
     * days (its expiry is read from the token). Kavita's refresh needs the old access token as
     * well, so the app simply signs in again with the stored password when this one runs out:
     * [NativeSession.refreshToken] stays null and nothing else is kept.
     */
    suspend fun kavitaLogin(server: Server, username: String, password: String): Outcome<NativeSession> =
        runCatching { api.kavitaLogin(server.resolve(KAVITA_LOGIN_PATH), LoginRequest(username, password)) }
            .fold(
                onSuccess = { response ->
                    val token = response.token
                        ?: return@fold Outcome.Failure(DexxiconError.Parse("No token in Kavita's login response"))
                    val now = Clock.System.now().toEpochMilliseconds()
                    val expires = jwtExpiryMillis(token) ?: (now + KAVITA_DEFAULT_TTL_MILLIS)
                    Outcome.Success(NativeSession(token, refreshToken = null, expiresAtMillis = expires - EXPIRY_SKEW_MILLIS))
                },
                onFailure = ::toError,
            )

    suspend fun refresh(server: Server, refreshToken: String): Outcome<NativeSession> =
        when (server.type) {
            ServerType.AUDIOBOOKSHELF -> runCatching {
                api.audiobookshelfRefresh(server.resolve(AUDIOBOOKSHELF_REFRESH_PATH), refreshToken)
            }.fold(::toAudiobookshelfSession, ::toError)
            ServerType.STUMP -> runCatching {
                api.stumpRefresh(server.resolve(STUMP_REFRESH_PATH), refreshToken)
            }.fold(::toStumpSession, ::toError)
            else -> runCatching { api.refresh(server.resolve(REFRESH_PATH), RefreshRequest(refreshToken)) }
                .fold(::toSession, ::toError)
        }

    /** BookOrbit: the `refresh_token` cookie in the shared jar authorises this call. */
    suspend fun refreshViaCookie(server: Server): Outcome<NativeSession> =
        runCatching { api.refreshWithCookie(server.resolve(REFRESH_PATH)) }
            .fold(::toSession, ::toError)

    private fun toSession(response: LoginResponse): Outcome<NativeSession> {
        val token = response.accessToken
            ?: return Outcome.Failure(DexxiconError.Parse("No access token in response"))
        return Outcome.Success(
            NativeSession(
                accessToken = token,
                refreshToken = response.refreshToken,
                expiresAtMillis = Clock.System.now().toEpochMilliseconds() +
                    ((response.expires ?: DEFAULT_TTL_SECONDS) * 1000L) - EXPIRY_SKEW_MILLIS,
            ),
        )
    }

    private fun toError(t: Throwable): Outcome<NativeSession> = when (t) {
        // expectSuccess = true (the shared Ktor client, :core:network's createHttpClient)
        // throws this for any non-2xx — the Ktor equivalent of Retrofit's HttpException.
        is ResponseException -> {
            val status = t.response.status.value
            if (status == 401 || status == 403) {
                Outcome.Failure(DexxiconError.Unauthorized("Invalid username or password"))
            } else {
                Outcome.Failure(DexxiconError.Network("Server returned HTTP $status"))
            }
        }
        // kotlinx.io.IOException is Ktor 3.x's multiplatform connection-failure type — on
        // the JVM/Android target it's an actual typealias for java.io.IOException, so this
        // matches the pre-KMP behaviour exactly there; on iOS it covers the Darwin engine's
        // equivalent failures the same way.
        is IOException -> Outcome.Failure(DexxiconError.Network(t.message ?: "Network error"))
        else -> Outcome.Failure(DexxiconError.Unknown(t.message, t))
    }

    companion object {
        const val LOGIN_PATH = "/api/v1/auth/login"
        const val REFRESH_PATH = "/api/v1/auth/refresh"
        const val KAVITA_LOGIN_PATH = "/api/Account/login"
        const val AUDIOBOOKSHELF_LOGIN_PATH = "/login"
        const val AUDIOBOOKSHELF_REFRESH_PATH = "/auth/refresh"
        const val STUMP_LOGIN_PATH = "/api/v2/auth/login?generate_token=true&create_session=false"
        const val STUMP_REFRESH_PATH = "/api/v2/auth/refresh-token"
        const val STORYTELLER_TOKEN_PATH = "/api/v2/token"
        /** Storyteller's sessions last 30 days; renewed a day early. */
        private const val STORYTELLER_TTL_MILLIS = 29 * 24 * 60 * 60 * 1000L
        const val CODEX_LOGIN_PATH = "/api/v4/auth/login"
        const val CODEX_CSRF_PATH = "/api/v4/auth/csrf"
        const val CODEX_SESSION_COOKIE = "sessionid"
        /** Codex's own `SESSION_COOKIE_AGE` is 60 days; a day if the cookie doesn't say. */
        private const val CODEX_DEFAULT_TTL_SECONDS = 24 * 60 * 60L

        /**
         * issue #511 — the value of cookie [name] among [setCookies] (`Set-Cookie` values; iOS may
         * fold several into one, comma-separated). Null when it isn't there.
         */
        fun codexCookie(setCookies: List<String>, name: String): String? =
            setCookies.firstNotNullOfOrNull { header ->
                Regex("""(?:^|[;,]\s*)${Regex.escape(name)}=([^;,\s]+)""").find(header)?.groupValues?.get(1)
            }?.takeIf { it.isNotBlank() && it != "\"\"" }

        /** The `sessionid` cookie's `Max-Age`, in seconds. */
        fun codexSessionMaxAgeSeconds(setCookies: List<String>): Long? =
            setCookies.firstNotNullOfOrNull { header ->
                val start = Regex("""(?:^|[;,]\s*)$CODEX_SESSION_COOKIE=""").find(header)?.range?.first ?: return@firstNotNullOfOrNull null
                // Only the attributes of the session cookie itself, up to the next cookie if folded.
                val tail = header.substring(start).let { t ->
                    Regex(""",\s*[A-Za-z0-9_-]+=""").find(t, 1)?.let { t.substring(0, it.range.first) } ?: t
                }
                Regex("""Max-Age=(\d+)""", RegexOption.IGNORE_CASE).find(tail)?.groupValues?.get(1)?.toLongOrNull()
            }?.takeIf { it > 0 }
        private const val STUMP_DEFAULT_TTL_MILLIS = 24 * 60 * 60 * 1000L
        private const val AUDIOBOOKSHELF_DEFAULT_TTL_MILLIS = 60 * 60 * 1000L
        private const val KAVITA_DEFAULT_TTL_MILLIS = 24 * 60 * 60 * 1000L

        /** A JWT's `exp` claim in epoch millis; null for anything that isn't a readable JWT. */
        @OptIn(ExperimentalEncodingApi::class)
        fun jwtExpiryMillis(token: String): Long? = runCatching {
            val payload = token.split('.').getOrNull(1) ?: return null
            val json = Base64.UrlSafe.withPadding(Base64.PaddingOption.ABSENT_OPTIONAL).decode(payload).decodeToString()
            Json.parseToJsonElement(json).jsonObject["exp"]?.jsonPrimitive?.longOrNull?.times(1000)
        }.getOrNull()
        private const val DEFAULT_TTL_SECONDS = 840L
        private const val EXPIRY_SKEW_MILLIS = 30_000L

        /** Guess the server family from the shape of a login response. */
        fun detectType(response: LoginResponse): ServerType = when {
            response.refreshToken != null -> ServerType.GRIMMORY
            response.user != null -> ServerType.BOOKORBIT
            else -> ServerType.GENERIC
        }
    }
}

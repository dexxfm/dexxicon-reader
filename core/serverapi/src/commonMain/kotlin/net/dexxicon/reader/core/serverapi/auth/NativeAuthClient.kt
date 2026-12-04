package net.dexxicon.reader.core.serverapi.auth

import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.Json
import kotlin.io.encoding.ExperimentalEncodingApi
import kotlin.io.encoding.Base64
import io.ktor.client.plugins.ResponseException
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
            else -> runCatching { api.login(server.resolve(LOGIN_PATH), LoginRequest(username, password)) }
                .fold(::toSession, ::toError)
        }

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

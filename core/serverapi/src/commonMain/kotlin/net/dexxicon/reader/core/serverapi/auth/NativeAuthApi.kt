package net.dexxicon.reader.core.serverapi.auth

import io.ktor.client.request.header
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.request.get
import io.ktor.client.request.post
import io.ktor.client.request.forms.submitForm
import io.ktor.http.parameters
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.http.ContentType
import net.dexxicon.reader.core.network.NO_AUTH_HEADER
import io.ktor.http.HttpHeaders
import io.ktor.http.contentType
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * Native login for both supported server families:
 *  - Grimmory / BookLore: `POST /api/v1/auth/login` -> access + refresh token, `expires` (s)
 *  - BookOrbit:            `POST /api/v1/auth/login` -> access token + `user`, no refresh
 */
class NativeAuthApi(private val client: HttpClient) {

    suspend fun login(url: String, body: LoginRequest): LoginResponse =
        client.post(url) {
            contentType(ContentType.Application.Json)
            setBody(body)
        }.body()

    suspend fun refresh(url: String, body: RefreshRequest): LoginResponse =
        client.post(url) {
            contentType(ContentType.Application.Json)
            setBody(body)
        }.body()

    /** BookOrbit: refresh token travels as an HttpOnly cookie, so no request body. */
    suspend fun refreshWithCookie(url: String): LoginResponse = client.post(url).body()

    /**
     * issue #352 — Audiobookshelf: `POST /login`. `x-return-tokens` puts the refresh token in
     * the answer; without it the server only sets it as a browser cookie.
     */
    suspend fun audiobookshelfLogin(url: String, body: LoginRequest): AudiobookshelfLoginResponse =
        client.post(url) {
            header("x-return-tokens", "true")
            contentType(ContentType.Application.Json)
            setBody(body)
        }.body()

    /** issue #352 — `POST /auth/refresh`: the refresh token travels as a header, and is replaced. */
    suspend fun audiobookshelfRefresh(url: String, refreshToken: String): AudiobookshelfLoginResponse =
        client.post(url) { header("x-refresh-token", refreshToken) }.body()

    /**
     * issue #353 — Stump: `POST /api/v2/auth/login?generate_token=true&create_session=false`
     * -> a JWT pair and no cookie session.
     */
    suspend fun stumpLogin(url: String, body: LoginRequest): StumpLoginResponse =
        client.post(url) {
            contentType(ContentType.Application.Json)
            setBody(body)
        }.body()

    /** issue #353 — `POST /api/v2/auth/refresh-token`: the refresh token is sent as the bearer. */
    suspend fun stumpRefresh(url: String, refreshToken: String): StumpLoginResponse =
        client.post(url) { header(HttpHeaders.Authorization, "Bearer $refreshToken") }.body()

    /** issue #328 — Kavita: `POST /api/Account/login` -> a JWT (`token`) and the account. */
    suspend fun kavitaLogin(url: String, body: LoginRequest): KavitaLoginResponse =
        client.post(url) {
            contentType(ContentType.Application.Json)
            setBody(body)
        }.body()

    /**
     * issue #511 — Codex: `GET /api/v4/auth/csrf`, a CSRF token for the next write (and the
     * `csrftoken` cookie it pairs with). Sent bare: it's asked for while the session is being
     * obtained, so it mustn't wait for that session itself.
     */
    suspend fun codexCsrf(url: String): String? =
        client.get(url) { header(NO_AUTH_HEADER, "1") }.body<CodexEnvelope<CodexCsrf>>().data?.csrfToken

    /**
     * issue #511 — Codex: `POST /api/v4/auth/login`. The answer only says it worked; the session
     * is the `sessionid` cookie it sets, so the whole response comes back for its headers. Codex
     * checks CSRF here whenever the request still carries a live session (signing in again), so
     * the token and the origin go along.
     */
    suspend fun codexLogin(url: String, body: CodexLoginRequest, csrfToken: String?, origin: String): HttpResponse =
        client.post(url) {
            contentType(ContentType.Application.Json)
            csrfToken?.let { header(CODEX_CSRF_HEADER, it) }
            header(HttpHeaders.Origin, origin)
            header(HttpHeaders.Referrer, "$origin/")
            setBody(body)
        }

    /**
     * issue #354 — Storyteller: `POST /api/v2/token`, a form with `usernameOrEmail` and
     * `password` -> `{access_token, expires_in, token_type}`. A wrong password is a 401. Sent
     * bare: it's what gets the token in the first place.
     */
    suspend fun storytellerToken(url: String, usernameOrEmail: String, password: String): StorytellerTokenResponse =
        client.submitForm(
            url,
            parameters {
                append("usernameOrEmail", usernameOrEmail)
                append("password", password)
            },
        ) { header(NO_AUTH_HEADER, "1") }.body()

    companion object {
        /** Django's CSRF header. */
        const val CODEX_CSRF_HEADER = "X-CSRFToken"
    }
}

/** issue #354 — Storyteller's answer to a sign-in. Its `expires_in` is wrong (see NativeAuthClient). */
@Serializable
data class StorytellerTokenResponse(
    @SerialName("access_token") val accessToken: String? = null,
    @SerialName("token_type") val tokenType: String? = null,
)

/** issue #511 — every Codex v4 answer is wrapped like this. */
@Serializable
data class CodexEnvelope<T>(val data: T? = null)

@Serializable
data class CodexCsrf(val csrfToken: String? = null)

/** issue #511 — Codex signs in by `login` (a username or an email), not `username`. */
@Serializable
data class CodexLoginRequest(val login: String, val password: String)

/** issue #352 — Audiobookshelf's answer to a login or a refresh: the account carries the tokens. */
@Serializable
data class AudiobookshelfLoginResponse(
    val user: AudiobookshelfAuthUser? = null,
)

@Serializable
data class AudiobookshelfAuthUser(
    val username: String? = null,
    val accessToken: String? = null,
    val refreshToken: String? = null,
)

/** issue #353 — Stump's answer to a login or a refresh. */
@Serializable
data class StumpLoginResponse(
    val accessToken: String? = null,
    val refreshToken: String? = null,
    /** ISO time [accessToken] runs out. */
    val expiresAt: String? = null,
)

/** issue #328 — Kavita's login answer (its `UserDto`); [kavitaVersion] marks it as Kavita. */
@Serializable
data class KavitaLoginResponse(
    val token: String? = null,
    val refreshToken: String? = null,
    val username: String? = null,
    val kavitaVersion: String? = null,
)

@Serializable
data class LoginRequest(
    val username: String,
    val password: String,
)

@Serializable
data class RefreshRequest(
    @SerialName("refreshToken") val refreshToken: String,
)

@Serializable
data class LoginResponse(
    val accessToken: String? = null,
    val refreshToken: String? = null,
    /** Grimmory: seconds until [accessToken] expires. BookOrbit omits it. */
    val expires: Long? = null,
    val user: LoginUser? = null,
)

@Serializable
data class LoginUser(
    val id: Int? = null,
    val username: String? = null,
    val name: String? = null,
)

/**
 * issue #511 — `scheme://host[:port]` of [url], what a browser would send as `Origin`. Codex
 * (Django) checks a write's `Origin`/`Referer` against its own host over HTTPS.
 */
fun serverOrigin(url: String): String {
    val trimmed = url.trim()
    val scheme = trimmed.substringBefore("://", "https")
    val authority = trimmed.substringAfter("://").substringBefore('/').substringBefore('?').substringBefore('#')
    return "$scheme://$authority"
}

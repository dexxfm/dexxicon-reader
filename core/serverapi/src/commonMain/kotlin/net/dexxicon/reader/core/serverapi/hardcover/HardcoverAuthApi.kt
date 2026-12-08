package net.dexxicon.reader.core.serverapi.hardcover

import io.ktor.client.HttpClient
import io.ktor.client.request.forms.FormDataContent
import io.ktor.client.request.setBody
import io.ktor.http.HttpMethod
import io.ktor.http.URLBuilder
import io.ktor.http.encodeURLPathPart
import io.ktor.http.Url
import io.ktor.http.parameters
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import net.dexxicon.reader.core.network.apiResponse

/**
 * issue #568 — "Sign in with Hardcover". Hardcover's OAuth for native apps: a public client
 * (no secret) with PKCE S256. Its docs say never to ask a user to paste a personal token.
 *
 * Tokens: the access token (`hc_at_`) lasts a week; the refresh token (`hc_rt_`) lasts six
 * months and **rotates** on every refresh — sending an old one again revokes the whole chain,
 * so the newest one must always be the one saved.
 */
object HardcoverOAuth {
    /** The app's registered Developer App on hardcover.app (public, like any native client id). */
    const val CLIENT_ID = "b0baac78-658a-4caa-aed3-998efd19e366"

    /** Caught by the in-app sign-in WebView only; nothing is registered with the OS. */
    const val REDIRECT_URI = "dexxicon://hardcover"

    const val AUTHORIZE_URL = "https://hardcover.app/oauth2/authorize"
    const val TOKEN_URL = "https://api.hardcover.app/oauth2/token"
    const val REVOKE_URL = "https://api.hardcover.app/oauth2/revoke"
    const val ISSUER = "https://api.hardcover.app"
    const val GRAPHQL_URL = "https://api.hardcover.app/v1/graphql"
    const val WEB_URL = "https://hardcover.app"

    /** A reader's public profile on hardcover.app, where you can follow them (issue #569). */
    fun profileUrl(username: String): String = "$WEB_URL/@${username.trim().removePrefix("@").encodeURLPathPart()}"

    val SCOPES: String = listOf(
        "read:me", "read:catalog", "read:library", "write:library", "write:reviews",
        "read:social", "read:users", "read:goals", "read:lists", "write:lists", "offline_access",
    ).joinToString(" ")

    fun authorizeUrl(state: String, codeChallenge: String): String =
        URLBuilder(AUTHORIZE_URL).apply {
            parameters.append("response_type", "code")
            parameters.append("client_id", CLIENT_ID)
            parameters.append("redirect_uri", REDIRECT_URI)
            parameters.append("scope", SCOPES)
            parameters.append("state", state)
            parameters.append("code_challenge", codeChallenge)
            parameters.append("code_challenge_method", "S256")
        }.buildString()

    /**
     * Reads the redirect the WebView caught. Checks `state` and, when Hardcover sends it
     * (RFC 9207), `iss` — a code from anywhere else is turned away.
     */
    fun readRedirect(url: String, expectedState: String): HardcoverRedirect {
        val params = Url(url).parameters
        params["error"]?.let { error ->
            return if (error == "access_denied") {
                HardcoverRedirect.Cancelled
            } else {
                HardcoverRedirect.Failed(params["error_description"] ?: error)
            }
        }
        if (params["state"] != expectedState) return HardcoverRedirect.Failed("Security check failed — try again")
        params["iss"]?.let { if (it.trimEnd('/') != ISSUER) return HardcoverRedirect.Failed("Unexpected sign-in issuer") }
        val code = params["code"] ?: return HardcoverRedirect.Failed("Hardcover didn't send a sign-in code")
        return HardcoverRedirect.Code(code)
    }
}

sealed interface HardcoverRedirect {
    data class Code(val code: String) : HardcoverRedirect
    data object Cancelled : HardcoverRedirect
    data class Failed(val message: String) : HardcoverRedirect
}

@Serializable
data class HardcoverTokens(
    @SerialName("access_token") val accessToken: String,
    @SerialName("refresh_token") val refreshToken: String? = null,
    @SerialName("expires_in") val expiresIn: Long? = null,
    @SerialName("token_type") val tokenType: String? = null,
    val scope: String? = null,
)

/** Thrown when Hardcover turns a token or a refresh token away: the user has to sign in again. */
class HardcoverAuthException(message: String) : Exception(message)

class HardcoverAuthApi(
    private val client: HttpClient,
    private val tokenUrl: String = HardcoverOAuth.TOKEN_URL,
    private val revokeUrl: String = HardcoverOAuth.REVOKE_URL,
) {
    suspend fun exchange(code: String, codeVerifier: String): HardcoverTokens = token(
        "grant_type" to "authorization_code",
        "code" to code,
        "redirect_uri" to HardcoverOAuth.REDIRECT_URI,
        "code_verifier" to codeVerifier,
    )

    suspend fun refresh(refreshToken: String): HardcoverTokens = token(
        "grant_type" to "refresh_token",
        "refresh_token" to refreshToken,
    )

    /** Best effort: signing out locally goes ahead whatever this returns. */
    suspend fun revoke(token: String, hint: String): Boolean = runCatching {
        client.apiResponse<Unit>(revokeUrl) {
            method = HttpMethod.Post
            headers.append(USER_AGENT, HardcoverApi.USER_AGENT_VALUE)
            setBody(FormDataContent(parameters {
                append("token", token)
                append("token_type_hint", hint)
                append("client_id", HardcoverOAuth.CLIENT_ID)
            }))
        }.isSuccessful
    }.getOrDefault(false)

    private suspend fun token(vararg form: Pair<String, String>): HardcoverTokens {
        val response = client.apiResponse<HardcoverTokens>(tokenUrl) {
            method = HttpMethod.Post
            headers.append(USER_AGENT, HardcoverApi.USER_AGENT_VALUE)
            setBody(FormDataContent(parameters {
                form.forEach { (k, v) -> append(k, v) }
                append("client_id", HardcoverOAuth.CLIENT_ID)
            }))
        }
        val tokens = response.body()
        if (response.isSuccessful && tokens != null) return tokens
        // 400 invalid_grant: the code or refresh token was used, expired or revoked.
        if (response.code() in 400..401) throw HardcoverAuthException("Hardcover sign-in expired")
        error("Hardcover sign-in failed (HTTP ${response.code()})")
    }

    private companion object {
        const val USER_AGENT = "User-Agent"
    }
}

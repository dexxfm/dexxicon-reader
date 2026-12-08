package net.dexxicon.reader.core.serverapi.mal

import io.ktor.client.HttpClient
import io.ktor.client.request.forms.FormDataContent
import io.ktor.client.request.setBody
import io.ktor.http.HttpMethod
import io.ktor.http.URLBuilder
import io.ktor.http.Url
import io.ktor.http.encodeURLPathPart
import io.ktor.http.parameters
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import net.dexxicon.reader.core.network.apiResponse

/**
 * issue #585 — "Sign in with MyAnimeList". MAL's OAuth for apps is the authorization code flow
 * with PKCE, but only the **plain** method: the code challenge is the code verifier itself
 * (43–128 characters). The app is a public client, so no client secret is ever sent.
 *
 * Tokens: refreshing revokes the old access token, so the newest tokens must always be the
 * ones saved. MAL has no revoke endpoint — signing out just forgets the tokens.
 */
object MalOAuth {
    /**
     * The app registered on myanimelist.net/apiconfig (issue #591). Not a secret: it goes out in
     * the sign-in address, and PKCE needs no client secret.
     */
    const val CLIENT_ID: String = "7bf738affe03a43e98e1072728395b43"

    /** Caught by the in-app sign-in WebView only; nothing is registered with the OS. */
    const val REDIRECT_URI = "dexxicon://myanimelist"

    const val AUTHORIZE_URL = "https://myanimelist.net/v1/oauth2/authorize"
    const val TOKEN_URL = "https://myanimelist.net/v1/oauth2/token"
    const val API_URL = "https://api.myanimelist.net/v2"
    const val WEB_URL = "https://myanimelist.net"

    /** issue #585 — MAL turns away verifiers outside this length range. */
    val CODE_VERIFIER_LENGTH: IntRange = 43..128

    /** issue #585 — the sign-in is hidden until there's a client id to sign in with. */
    val isConfigured: Boolean get() = CLIENT_ID.isNotBlank()

    /** The plain PKCE method sends the verifier as the challenge, so it goes in as-is. */
    fun authorizeUrl(state: String, codeVerifier: String, clientId: String = CLIENT_ID): String {
        require(clientId.isNotBlank()) { "MyAnimeList isn't set up yet (no client id)" }
        require(codeVerifier.length in CODE_VERIFIER_LENGTH) { "The PKCE code verifier must be 43–128 characters" }
        return URLBuilder(AUTHORIZE_URL).apply {
            parameters.append("response_type", "code")
            parameters.append("client_id", clientId)
            parameters.append("code_challenge", codeVerifier)
            parameters.append("code_challenge_method", "plain")
            parameters.append("state", state)
            parameters.append("redirect_uri", REDIRECT_URI)
        }.buildString()
    }

    /** Reads the redirect the WebView caught. Checks `state` — a code from anywhere else is turned away. */
    fun readRedirect(url: String, expectedState: String): MalRedirect {
        val params = Url(url).parameters
        params["error"]?.let { error ->
            return if (error == "access_denied") {
                MalRedirect.Cancelled
            } else {
                MalRedirect.Failed(params["message"] ?: params["error_description"] ?: error)
            }
        }
        if (params["state"] != expectedState) return MalRedirect.Failed("Security check failed — try again")
        val code = params["code"] ?: return MalRedirect.Failed("MyAnimeList didn't send a sign-in code")
        return MalRedirect.Code(code)
    }

    /** A manga's page on myanimelist.net (MAL fills in the title part of the address itself). */
    fun mangaUrl(id: Int): String = "$WEB_URL/manga/$id"

    /** A reader's public profile on myanimelist.net, where you can add them as a friend. */
    fun profileUrl(username: String): String = "$WEB_URL/profile/${username.trim().encodeURLPathPart()}"

    /**
     * issue #585 — all of a manga's reviews on myanimelist.net. MAL's address wants a title in
     * the middle but ignores what it is, so `_` stands in (checked 7 Dec 2026).
     */
    fun reviewsUrl(id: Int): String = "$WEB_URL/manga/$id/_/reviews"

    /** issue #602 — your friends on myanimelist.net; MAL's API doesn't give them to apps. */
    fun friendsUrl(username: String): String = profileUrl(username) + "/friends"
}

sealed interface MalRedirect {
    data class Code(val code: String) : MalRedirect
    data object Cancelled : MalRedirect
    data class Failed(val message: String) : MalRedirect
}

@Serializable
data class MalTokens(
    @SerialName("access_token") val accessToken: String,
    @SerialName("refresh_token") val refreshToken: String? = null,
    @SerialName("expires_in") val expiresIn: Long? = null,
    @SerialName("token_type") val tokenType: String? = null,
)

/** Thrown when MAL turns a token or a refresh token away: the user has to sign in again. */
class MalAuthException(message: String) : Exception(message)

class MalAuthApi(
    private val client: HttpClient,
    private val tokenUrl: String = MalOAuth.TOKEN_URL,
    private val clientId: String = MalOAuth.CLIENT_ID,
) {
    /** The verifier is the same string the authorize URL sent as the plain challenge. */
    suspend fun exchange(code: String, codeVerifier: String): MalTokens = token(
        "grant_type" to "authorization_code",
        "code" to code,
        "code_verifier" to codeVerifier,
        "redirect_uri" to MalOAuth.REDIRECT_URI,
    )

    /** issue #585 — this revokes the old access token, so save what comes back straight away. */
    suspend fun refresh(refreshToken: String): MalTokens = token(
        "grant_type" to "refresh_token",
        "refresh_token" to refreshToken,
    )

    private suspend fun token(vararg form: Pair<String, String>): MalTokens {
        val response = client.apiResponse<MalTokens>(tokenUrl) {
            method = HttpMethod.Post
            headers.append(USER_AGENT, MalApi.USER_AGENT_VALUE)
            // A public client: client_id only, never a client_secret.
            setBody(FormDataContent(parameters {
                form.forEach { (k, v) -> append(k, v) }
                append("client_id", clientId)
            }))
        }
        val tokens = response.body()
        if (response.isSuccessful && tokens != null) return tokens
        // 400 invalid_grant: the code or refresh token was used, expired or revoked.
        if (response.code() in 400..401) throw MalAuthException("MyAnimeList sign-in expired")
        throw MalApiException(response.code(), "MyAnimeList sign-in failed (HTTP ${response.code()})")
    }

    private companion object {
        const val USER_AGENT = "User-Agent"
    }
}

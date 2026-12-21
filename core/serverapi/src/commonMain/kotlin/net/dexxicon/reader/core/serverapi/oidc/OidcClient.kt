package net.dexxicon.reader.core.serverapi.oidc

import net.dexxicon.reader.core.serverapi.auth.NativeAuthClient
import io.ktor.http.Url
import io.ktor.http.URLBuilder
import io.ktor.client.plugins.ResponseException
import io.ktor.client.statement.bodyAsText
import kotlinx.io.IOException
import kotlin.time.Clock
import kotlin.time.ExperimentalTime
import net.dexxicon.reader.core.common.DexxiconError
import net.dexxicon.reader.core.common.Outcome
import net.dexxicon.reader.core.model.Server
import net.dexxicon.reader.core.model.ServerType
import net.dexxicon.reader.core.serverapi.auth.NativeSession

/** Everything the app needs to run the auth-code flow for one server. */
data class OidcHandshake(
    val authorizationEndpoint: String,
    val tokenEndpoint: String?,
    val clientId: String,
    val scopes: String,
    val state: String,
    val exchangeUrl: String,
    val redirectUri: String,
    val serverType: ServerType,
    val providerName: String?,
    /** The sign-in page to open as it is, when the server builds it (issue #352); else the app
     *  builds it from [authorizationEndpoint]. */
    val authorizeUrl: String? = null,
    /** Cookies that tie the code exchange to the request that started it (issue #352). */
    val sessionCookie: String? = null,
    /**
     * issue #867 — the app's own redirect for this server family (`grimmory://oauth2-callback`,
     * `bookorbit://oauth2-callback`, `dexxicon://oauth`), which the system sign-in sheet can catch.
     * [redirectUri] is the server's web callback, which only an in-app web view can catch.
     */
    val appRedirectUri: String? = null,
) {
    /** This handshake sent to [appRedirectUri] instead, or null when the family has none. */
    fun usingAppRedirect(): OidcHandshake? = appRedirectUri?.let { copy(redirectUri = it) }

    /** True when [redirectUri] is the app's own redirect rather than the server's web page. */
    val redirectsToApp: Boolean get() = appRedirectUri != null && redirectUri == appRedirectUri
}

@OptIn(ExperimentalTime::class)
class OidcClient(
    private val api: OidcApi,
) {
    /**
     * Discovers OIDC config + a fresh `state` for [server]. [codeChallenge] is the PKCE challenge
     * for servers that take it when the sign-in starts (Audiobookshelf).
     */
    suspend fun beginHandshake(server: Server, codeChallenge: String): Outcome<OidcHandshake> = when (server.type) {
        ServerType.BOOKORBIT -> runCatching { bookorbitHandshake(server) }.getOrElse { it.toFailure() }
        ServerType.GRIMMORY -> runCatching { bookloreHandshake(server) }.getOrElse { it.toFailure() }
        // issue #327 — Komga signs in with its own username and password, not SSO.
        ServerType.KOMGA -> Outcome.Failure(DexxiconError.Unsupported("Komga signs in with a username and password"))
        ServerType.KAVITA -> Outcome.Failure(DexxiconError.Unsupported("Kavita signs in with a username and password"))
        ServerType.CALIBRE -> Outcome.Failure(DexxiconError.Unsupported("Calibre signs in with a username and password"))
        ServerType.STUMP -> Outcome.Failure(DexxiconError.Unsupported("Stump signs in with a username and password"))
        ServerType.CODEX -> Outcome.Failure(DexxiconError.Unsupported("Codex signs in with a username and password"))
        ServerType.STORYTELLER -> Outcome.Failure(DexxiconError.Unsupported("Storyteller signs in with a username and password"))
        ServerType.WEBDAV -> Outcome.Failure(DexxiconError.Unsupported("A WebDAV folder signs in with a username and password"))
        ServerType.AUDIOBOOKSHELF ->
            runCatching { audiobookshelfHandshake(server, codeChallenge) }.getOrElse { it.toFailure() }
        ServerType.GENERIC -> {
            val booklore = runCatching { bookloreHandshake(server) }.getOrElse { it.toFailure() }
            if (booklore is Outcome.Success) {
                booklore
            } else {
                runCatching { bookorbitHandshake(server) }.getOrElse { booklore }
            }
        }
    }

    /** Exchanges the auth code for a native session. */
    suspend fun exchange(
        handshake: OidcHandshake,
        code: String,
        codeVerifier: String,
        nonce: String,
    ): Outcome<NativeSession> = runCatching {
        if (handshake.serverType == ServerType.AUDIOBOOKSHELF) {
            return@runCatching audiobookshelfExchange(handshake, code, codeVerifier)
        }
        val response = api.exchangeJson(
            handshake.exchangeUrl,
            OidcExchangeRequest(code, codeVerifier, handshake.redirectUri, nonce, handshake.state),
        )
        val token = response.accessToken
            ?: return Outcome.Failure(DexxiconError.Parse("OIDC exchange returned no token"))
        Outcome.Success(
            NativeSession(
                accessToken = token,
                refreshToken = response.refreshToken,
                expiresAtMillis = Clock.System.now().toEpochMilliseconds() +
                    ((response.expires ?: 840L) * 1000L) - 30_000L,
            ),
        )
    }.getOrElse { it.toFailure() }

    /**
     * issue #352 — Audiobookshelf runs the provider's flow itself: `/auth/openid` with the app's
     * PKCE challenge and redirect URI answers with the provider's sign-in page (and a session
     * cookie); the provider returns to the server, which forwards the code to the app's URI. The
     * server's administrator has to allow that URI.
     */
    private suspend fun audiobookshelfHandshake(server: Server, codeChallenge: String): Outcome<OidcHandshake> {
        val status = api.audiobookshelfStatus(server.resolve(AUDIOBOOKSHELF_STATUS))
        if ("openid" !in status.authMethods) {
            return Outcome.Failure(DexxiconError.Unsupported("SSO is not enabled on this server"))
        }
        val url = URLBuilder(server.resolve(AUDIOBOOKSHELF_AUTHORIZE)).apply {
            parameters.append("response_type", "code")
            parameters.append("redirect_uri", AUDIOBOOKSHELF_REDIRECT_URI)
            parameters.append("code_challenge", codeChallenge)
            parameters.append("code_challenge_method", "S256")
        }.buildString()
        val start = api.audiobookshelfAuthorize(url)
        val location = start.location
        if (location == null) {
            return Outcome.Failure(
                if (start.status == 400 && start.body.contains("redirect_uri", ignoreCase = true)) {
                    DexxiconError.Unsupported(
                        "Audiobookshelf doesn't allow this app's sign-in yet. Ask its administrator to add " +
                            "$AUDIOBOOKSHELF_REDIRECT_URI to Allowed Mobile Redirect URIs " +
                            "(Settings > Authentication > OpenID Connect).",
                    )
                } else {
                    DexxiconError.Network("SSO could not start (HTTP ${start.status})")
                },
            )
        }
        val state = Url(location).parameters["state"]
            ?: return Outcome.Failure(DexxiconError.Parse("The sign-in page address has no state"))
        return Outcome.Success(
            OidcHandshake(
                authorizationEndpoint = location,
                tokenEndpoint = null,
                clientId = "",
                scopes = "",
                state = state,
                exchangeUrl = server.resolve(AUDIOBOOKSHELF_CALLBACK),
                redirectUri = AUDIOBOOKSHELF_REDIRECT_URI,
                serverType = ServerType.AUDIOBOOKSHELF,
                providerName = null,
                authorizeUrl = location,
                sessionCookie = start.cookie,
                appRedirectUri = AUDIOBOOKSHELF_REDIRECT_URI,
            ),
        )
    }

    private suspend fun audiobookshelfExchange(
        handshake: OidcHandshake,
        code: String,
        codeVerifier: String,
    ): Outcome<NativeSession> {
        val url = URLBuilder(handshake.exchangeUrl).apply {
            parameters.append("state", handshake.state)
            parameters.append("code", code)
            parameters.append("code_verifier", codeVerifier)
        }.buildString()
        val user = api.audiobookshelfCallback(url, handshake.sessionCookie).user
        val token = user?.accessToken
            ?: return Outcome.Failure(DexxiconError.Parse("SSO exchange returned no token"))
        val expires = NativeAuthClient.jwtExpiryMillis(token)
            ?: (Clock.System.now().toEpochMilliseconds() + 3_600_000L)
        return Outcome.Success(NativeSession(token, user.refreshToken, expires - 30_000L))
    }

    private suspend fun bookloreHandshake(server: Server): Outcome<OidcHandshake> {
        val settings = api.bookloreSettings(server.resolve(BOOKLORE_SETTINGS))
        val details = settings.oidcProviderDetails
        if (!settings.oidcEnabled || details == null || details.issuerUri.isNullOrBlank()) {
            return Outcome.Failure(DexxiconError.Unsupported("SSO is not enabled on this server"))
        }
        val discovery = api.openIdConfiguration(details.issuerUri.trimEnd('/') + OPENID_CONFIG)
        val authEndpoint = discovery.authorization_endpoint
            ?: return Outcome.Failure(DexxiconError.Parse("No authorization_endpoint in discovery"))
        val state = api.bookloreState(server.resolve(BOOKLORE_STATE)).state
        return Outcome.Success(
            OidcHandshake(
                authorizationEndpoint = authEndpoint,
                tokenEndpoint = discovery.token_endpoint,
                clientId = details.clientId,
                scopes = withOfflineAccess(details.scopes.ifBlank { DEFAULT_SCOPES }),
                state = state,
                exchangeUrl = server.resolve(BOOKLORE_WEB_CALLBACK),
                // The server's own web callback — already whitelisted in the IdP (the web
                // flow uses it) and BookLore accepts it when the origin matches the server.
                redirectUri = server.normalizedBaseUrl + OAUTH2_CALLBACK_PATH,
                serverType = ServerType.GRIMMORY,
                providerName = details.providerName,
                appRedirectUri = GRIMMORY_APP_REDIRECT_URI,
            ),
        )
    }

    private suspend fun bookorbitHandshake(server: Server): Outcome<OidcHandshake> {
        val providers = api.bookorbitProviders(server.resolve(BOOKORBIT_PROVIDERS))
        val provider = providers.firstOrNull { it.enabled }
            ?: return Outcome.Failure(DexxiconError.Unsupported("No SSO provider is enabled"))
        val stateResponse = api.bookorbitState(server.resolve(bookorbitStatePath(provider.slug)))
        val authEndpoint = stateResponse.authorizationEndpoint
            ?: provider.authorizationEndpoint
            ?: return Outcome.Failure(DexxiconError.Parse("SSO provider is unreachable"))
        return Outcome.Success(
            OidcHandshake(
                authorizationEndpoint = authEndpoint,
                tokenEndpoint = null,
                clientId = provider.clientId,
                scopes = withOfflineAccess(provider.scopes.ifBlank { DEFAULT_SCOPES }),
                state = stateResponse.state,
                exchangeUrl = server.resolve(BOOKORBIT_CALLBACK),
                // BookOrbit hardcodes `${appUrl}/oauth2-callback`; capture it with a WebView.
                redirectUri = server.normalizedBaseUrl + OAUTH2_CALLBACK_PATH,
                serverType = ServerType.BOOKORBIT,
                providerName = provider.label,
                appRedirectUri = BOOKORBIT_APP_REDIRECT_URI,
            ),
        )
    }

    /**
     * issue #867 — whether the identity provider takes [authorizeUrl] (built with the app's own
     * redirect) instead of refusing its `redirect_uri`. Only a 2xx or 3xx answer counts as yes; an
     * unreachable provider counts as no, so the sign-in falls back to the in-app web view.
     */
    suspend fun providerAcceptsRedirect(authorizeUrl: String): Boolean =
        runCatching { api.authorizeStatus(authorizeUrl) in 200..399 }.getOrDefault(false)

    /**
     * Guarantee `offline_access` is in the requested scopes so the IdP issues a long-lived
     * refresh token — without it an OIDC session dies for good the moment the short access
     * token expires. Harmless when the server config already asked for it.
     */
    private fun withOfflineAccess(scopes: String): String {
        val parts = scopes.split(' ', '\t', '\n').filter { it.isNotBlank() }
        return if (parts.any { it.equals("offline_access", ignoreCase = true) }) {
            parts.joinToString(" ")
        } else {
            (parts + "offline_access").joinToString(" ")
        }
    }

    private suspend fun Throwable.toFailure(): Outcome<Nothing> = when (this) {
        // expectSuccess = true (the shared Ktor client, :core:network's createHttpClient)
        // throws this for any non-2xx — the Ktor equivalent of Retrofit's HttpException. The
        // response body is still readable here; Ktor validates status before content
        // negotiation consumes it.
        is ResponseException -> {
            val status = response.status.value
            val detail = runCatching { response.bodyAsText().take(200) }.getOrNull()
                ?.takeIf { it.isNotBlank() }
            Outcome.Failure(
                DexxiconError.Network("SSO exchange failed (HTTP $status)${detail?.let { " — $it" } ?: ""}"),
            )
        }
        // See NativeAuthClient's toError() for why kotlinx.io.IOException is the right
        // multiplatform type here (it's java.io.IOException on the JVM/Android target).
        is IOException -> Outcome.Failure(DexxiconError.Network(message ?: "Network error"))
        else -> Outcome.Failure(DexxiconError.Unknown(message, this))
    }

    companion object {
        const val AUDIOBOOKSHELF_STATUS = "/status"
        const val AUDIOBOOKSHELF_AUTHORIZE = "/auth/openid"
        const val AUDIOBOOKSHELF_CALLBACK = "/auth/openid/callback"

        /**
         * Caught by the app's sign-in web view, or by the system sign-in sheet on iPhone (issue
         * #867); nothing is registered with the OS.
         */
        const val AUDIOBOOKSHELF_REDIRECT_URI = "dexxicon://oauth"

        /**
         * issue #867 — the app redirects Grimmory and BookOrbit already accept for the code
         * exchange (Grimmory's default "mobile redirect URI", BookOrbit's `NATIVE_REDIRECT_URI`).
         * The identity provider must list them too.
         */
        const val GRIMMORY_APP_REDIRECT_URI = "grimmory://oauth2-callback"
        const val BOOKORBIT_APP_REDIRECT_URI = "bookorbit://oauth2-callback"

        /**
         * issue #867 — true when [error] is the server refusing the app's own redirect for the code
         * exchange (Grimmory: an invalid-redirect-URI error; BookOrbit: "Redirect URI is not
         * allowed"), so the sign-in can start again in the web view.
         */
        fun isRedirectRefusal(error: DexxiconError): Boolean {
            val message = error.message ?: return false
            return Regex("""HTTP 4\d\d""").containsMatchIn(message) && message.contains("redirect", ignoreCase = true)
        }
        const val BOOKLORE_SETTINGS = "/api/v1/public-settings"
        const val BOOKLORE_STATE = "/api/v1/auth/oidc/state"
        const val BOOKLORE_WEB_CALLBACK = "/api/v1/auth/oidc/callback"
        const val BOOKORBIT_PROVIDERS = "/api/v1/app-settings/oidc/providers/public"
        const val BOOKORBIT_CALLBACK = "/api/v1/auth/oidc/callback"
        const val OPENID_CONFIG = "/.well-known/openid-configuration"
        const val OAUTH2_CALLBACK_PATH = "/oauth2-callback"
        const val DEFAULT_SCOPES = "openid profile email"

        // String.format/"%s" isn't available outside the JVM target, so this is a function
        // rather than a format-string constant (kept as one on the Retrofit/androidMain era).
        private fun bookorbitStatePath(slug: String) = "/api/v1/auth/oidc/$slug/state"
    }
}

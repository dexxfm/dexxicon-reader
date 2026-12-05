package net.dexxicon.reader.core.data

import net.dexxicon.reader.core.serverapi.browse.AudiobookshelfBrowseApi
import net.dexxicon.reader.core.serverapi.browse.CalibreBrowseApi
import net.dexxicon.reader.core.serverapi.browse.StumpApi
import net.dexxicon.reader.core.serverapi.browse.CodexApi
import net.dexxicon.reader.core.serverapi.browse.StorytellerApi
import net.dexxicon.reader.core.data.auth.AuthChallenge
import net.dexxicon.reader.core.data.auth.challengeResponse
import io.ktor.http.Url
import net.dexxicon.reader.core.data.auth.requestTarget
import net.dexxicon.reader.core.serverapi.browse.KavitaBrowseApi
import kotlin.io.encoding.ExperimentalEncodingApi
import kotlin.io.encoding.Base64
import net.dexxicon.reader.core.serverapi.browse.KomgaBrowseApi
import net.dexxicon.reader.core.common.DexxiconError
import net.dexxicon.reader.core.common.Outcome
import net.dexxicon.reader.core.model.AuthMode
import net.dexxicon.reader.core.model.Server
import net.dexxicon.reader.core.model.ServerProbeResult
import net.dexxicon.reader.core.model.ServerType
import net.dexxicon.reader.core.serverapi.auth.NativeAuthClient
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext

/**
 * Verifies a server + credentials before it is saved: tries a native login, and on success
 * reports the detected family so the UI can confirm.
 *
 * [io] is a plain, unqualified [CoroutineDispatcher] rather than `@Dispatcher(IO)` —
 * that qualifier annotation is `javax.inject`-based (Hilt/androidMain-only), so it can't
 * live on a commonMain constructor. The `:app`-hosted provider resolves the qualified
 * binding and passes the instance through instead.
 */
class ServerProber(
    private val authClient: NativeAuthClient,
    private val io: CoroutineDispatcher,
    /** issue #327 — Komga signs in with HTTP Basic, checked before the token-login families. */
    private val komga: KomgaBrowseApi? = null,
    /** issue #328 — Kavita has its own login route, tried after Komga. */
    private val kavita: KavitaBrowseApi? = null,
    /** issue #352 — Audiobookshelf says who it is on a sign-in-free page, checked first. */
    private val audiobookshelf: AudiobookshelfBrowseApi? = null,
    /** issue #329 — Calibre's sign-in challenge names it, so it too is checked without credentials. */
    private val calibre: CalibreBrowseApi? = null,
    /** issue #353 — Stump names its version on a sign-in-free route, checked before Komga. */
    private val stump: StumpApi? = null,
    /** issue #511 — so does Codex, also checked before Komga. */
    private val codex: CodexApi? = null,
    /** issue #354 — Storyteller's OPDS sign-in document names it without credentials. */
    private val storyteller: StorytellerApi? = null,
) {
    /**
     * issue #267 — a URL typed without a scheme used to become `https://` unconditionally, so a
     * self-hosted server on a LAN (typically plain HTTP, e.g. `192.168.1.200:3001`) failed with
     * a bare TLS error even though the same address worked in a browser, which falls back to
     * HTTP on its own. Now: an explicit scheme is used exactly as typed; without one, HTTPS is
     * tried first and HTTP only if HTTPS couldn't connect at all. The address that actually
     * worked comes back in [ServerProbeResult.Success.baseUrl] for the caller to save.
     */
    suspend fun probe(
        baseUrl: String,
        username: String,
        password: String,
    ): ServerProbeResult = withContext(io) {
        val typed = baseUrl.trim().trimEnd('/')
        if (typed.hasScheme()) return@withContext attempt(typed, username, password)

        val secure = attempt("https://$typed", username, password)
        if (secure !is ServerProbeResult.Unreachable) return@withContext secure
        when (val plain = attempt("http://$typed", username, password)) {
            is ServerProbeResult.Unreachable -> ServerProbeResult.Unreachable(
                "Couldn't reach $typed over HTTPS or HTTP (${plain.message})",
            )
            else -> plain
        }
    }

    private suspend fun attempt(url: String, username: String, password: String): ServerProbeResult {
        // Before the others: Komga's check would send it a password it answers with an error.
        calibreProbe(url, username, password)?.let { return it }
        audiobookshelfProbe(url, username, password)?.let { return it }
        stumpProbe(url, username, password)?.let { return it }
        codexProbe(url, username, password)?.let { return it }
        storytellerProbe(url, username, password)?.let { return it }
        if (isKomga(url, username, password)) {
            return ServerProbeResult.Success(
                detectedType = ServerType.KOMGA,
                detectedAuthMode = AuthMode.BASIC,
                serverName = null,
                serverVersion = null,
                baseUrl = url,
            )
        }
        kavitaProbe(url, username, password)?.let { return it }
        val candidate = Server(
            id = "",
            displayName = url,
            baseUrl = url,
            authMode = AuthMode.NATIVE,
        )
        return when (val result = authClient.login(candidate, username, password)) {
            is Outcome.Success -> {
                val session = result.value
                ServerProbeResult.Success(
                    detectedType = if (session.refreshToken != null) {
                        ServerType.GRIMMORY
                    } else {
                        ServerType.BOOKORBIT
                    },
                    detectedAuthMode = AuthMode.NATIVE,
                    serverName = null,
                    serverVersion = null,
                    baseUrl = url,
                )
            }
            is Outcome.Failure -> when (result.error) {
                is DexxiconError.Unauthorized ->
                    ServerProbeResult.InvalidCredentials(
                        result.error.message ?: "Invalid username or password",
                    )
                is DexxiconError.Parse ->
                    ServerProbeResult.NotAServer(
                        "That URL responded, but not like BookOrbit, Grimmory, Komga, Kavita, Audiobookshelf, Calibre, Stump, Codex or Storyteller",
                    )
                else -> ServerProbeResult.Unreachable(unreachableMessage(url, result.error.message))
            }
        }
    }

    /**
     * issue #329 — a Calibre content server either asks for its "calibre" realm or, with accounts
     * off, lists its libraries to anyone. Null = neither (or no answer).
     */
    private suspend fun calibreProbe(url: String, username: String, password: String): ServerProbeResult? {
        val api = calibre ?: return null
        val page = url.trimEnd('/') + "/ajax/library-info"
        val reply = runCatching { api.unsigned(page) }.getOrNull() ?: return null
        val found = ServerProbeResult.Success(
            detectedType = ServerType.CALIBRE,
            detectedAuthMode = AuthMode.DIGEST,
            serverName = null,
            serverVersion = null,
            baseUrl = url,
        )
        if (reply.status == 200) return found.takeIf { reply.body.contains("\"library_map\"") }
        val challenge = reply.challenge?.takeIf { reply.status == 401 }?.let(AuthChallenge::parse) ?: return null
        if (!challenge.realm.equals("calibre", ignoreCase = true)) return null
        if (username.isBlank() || password.isBlank()) {
            return ServerProbeResult.InvalidCredentials("This Calibre server needs a username and password")
        }
        val refused = ServerProbeResult.InvalidCredentials("Calibre didn't accept that username and password")
        val path = Url(page).requestTarget
        val authorization = challengeResponse(challenge, username, password, "GET", path, 1, "dexxicon") ?: return refused
        val signedIn = runCatching { api.signed(page, authorization) }.getOrElse {
            return ServerProbeResult.Unreachable(unreachableMessage(url, it.message))
        }
        return if (signedIn.status == 200) found else refused
    }

    /**
     * issue #352 — `/status` names the app without any credentials, so they're only sent once the
     * server has said it's Audiobookshelf. Null = it didn't (or didn't answer).
     */
    private suspend fun audiobookshelfProbe(url: String, username: String, password: String): ServerProbeResult? {
        val api = audiobookshelf ?: return null
        if (username.isBlank() || password.isBlank()) return null
        val status = runCatching { api.status(url.trimEnd('/') + "/status") }.getOrNull()
        if (status?.app != "audiobookshelf") return null
        val candidate = Server(id = "", displayName = url, baseUrl = url, type = ServerType.AUDIOBOOKSHELF, authMode = AuthMode.NATIVE)
        return when (val login = authClient.login(candidate, username, password)) {
            is Outcome.Success -> ServerProbeResult.Success(
                detectedType = ServerType.AUDIOBOOKSHELF,
                detectedAuthMode = AuthMode.NATIVE,
                serverName = null,
                serverVersion = status.serverVersion,
                baseUrl = url,
            )
            is Outcome.Failure -> if (login.error is DexxiconError.Unauthorized) {
                ServerProbeResult.InvalidCredentials("Audiobookshelf didn't accept that username and password")
            } else {
                ServerProbeResult.Unreachable(unreachableMessage(url, login.error.message))
            }
        }
    }

    /**
     * issue #353 — Stump says its version at `POST /api/v2/version` without any credentials, so
     * they're only sent once the server has said it's Stump. Null = it didn't (or didn't answer).
     */
    private suspend fun stumpProbe(url: String, username: String, password: String): ServerProbeResult? {
        val api = stump ?: return null
        if (username.isBlank() || password.isBlank()) return null
        val version = runCatching { api.version(url.trimEnd('/') + StumpApi.VERSION_PATH) }.getOrNull()
        if (version?.semver.isNullOrBlank()) return null
        val candidate = Server(id = "", displayName = url, baseUrl = url, type = ServerType.STUMP, authMode = AuthMode.NATIVE)
        return when (val login = authClient.login(candidate, username, password)) {
            is Outcome.Success -> ServerProbeResult.Success(
                detectedType = ServerType.STUMP,
                detectedAuthMode = AuthMode.NATIVE,
                serverName = null,
                serverVersion = version.semver,
                baseUrl = url,
            )
            is Outcome.Failure -> if (login.error is DexxiconError.Unauthorized) {
                ServerProbeResult.InvalidCredentials("Stump didn't accept that username and password")
            } else {
                ServerProbeResult.Unreachable(unreachableMessage(url, login.error.message))
            }
        }
    }

    /**
     * issue #511 — Codex says its version at `GET /api/v4/version` without any credentials, so
     * they're only sent once the server has said it's Codex. Null = it didn't (or didn't answer).
     */
    private suspend fun codexProbe(url: String, username: String, password: String): ServerProbeResult? {
        val api = codex ?: return null
        if (username.isBlank() || password.isBlank()) return null
        val version = runCatching { api.version(url.trimEnd('/') + CodexApi.VERSION_PATH) }.getOrNull()
        if (version?.installed.isNullOrBlank()) return null
        val candidate = Server(id = "", displayName = url, baseUrl = url, type = ServerType.CODEX, authMode = AuthMode.NATIVE)
        return when (val login = authClient.login(candidate, username, password)) {
            is Outcome.Success -> ServerProbeResult.Success(
                detectedType = ServerType.CODEX,
                detectedAuthMode = AuthMode.NATIVE,
                serverName = null,
                serverVersion = version.installed,
                baseUrl = url,
            )
            is Outcome.Failure -> if (login.error is DexxiconError.Unauthorized) {
                ServerProbeResult.InvalidCredentials("Codex didn't accept that username and password")
            } else {
                ServerProbeResult.Unreachable(unreachableMessage(url, login.error.message))
            }
        }
    }

    /**
     * issue #354 — Storyteller serves its OPDS sign-in document (`/opds/auth/auth.json`) to anyone,
     * linking its logo, so credentials are only sent once the server has said it's Storyteller.
     * The document's title is the library's name. Null = it didn't (or didn't answer).
     */
    private suspend fun storytellerProbe(url: String, username: String, password: String): ServerProbeResult? {
        val api = storyteller ?: return null
        if (username.isBlank() || password.isBlank()) return null
        val document = runCatching { api.authDocument(url.trimEnd('/') + StorytellerApi.AUTH_DOCUMENT_PATH) }.getOrNull()
        if (document?.isStoryteller != true) return null
        val candidate = Server(id = "", displayName = url, baseUrl = url, type = ServerType.STORYTELLER, authMode = AuthMode.NATIVE)
        return when (val login = authClient.login(candidate, username, password)) {
            is Outcome.Success -> ServerProbeResult.Success(
                detectedType = ServerType.STORYTELLER,
                detectedAuthMode = AuthMode.NATIVE,
                serverName = document.title?.takeIf { it.isNotBlank() },
                serverVersion = null,
                baseUrl = url,
            )
            is Outcome.Failure -> if (login.error is DexxiconError.Unauthorized) {
                ServerProbeResult.InvalidCredentials("Storyteller didn't accept that username and password")
            } else {
                ServerProbeResult.Unreachable(unreachableMessage(url, login.error.message))
            }
        }
    }

    /**
     * issue #327 — Komga answers `/api/v2/users/me` for HTTP Basic credentials with the account
     * and its roles. Anything else (a 401, another server's 404, Grimmory's catch-all HTML page)
     * isn't a signed-in Komga, and the token-login check that follows reports it properly: a
     * Komga with a wrong password answers that login with 401, "invalid username or password".
     */
    @OptIn(ExperimentalEncodingApi::class)
    private suspend fun isKomga(url: String, username: String, password: String): Boolean {
        val api = komga ?: return false
        if (username.isBlank() || password.isBlank()) return false
        val authorization = "Basic " + Base64.Default.encode("$username:$password".encodeToByteArray())
        return runCatching { api.me(url.trimEnd('/') + "/api/v2/users/me", authorization) }
            .getOrNull()?.let { it.email != null || it.roles.isNotEmpty() } == true
    }

    /**
     * issue #328 — Kavita signs in at `/api/Account/login`. A token back means Kavita; a refusal
     * from a server that answers Kavita's sign-in-free `/api/Admin/exists` means the right server
     * with the wrong password. Anything else (another family, unreachable) falls through to the
     * token login, which reports it the usual way. Null = not a Kavita.
     */
    private suspend fun kavitaProbe(url: String, username: String, password: String): ServerProbeResult? {
        val api = kavita ?: return null
        if (username.isBlank() || password.isBlank()) return null
        val candidate = Server(id = "", displayName = url, baseUrl = url, type = ServerType.KAVITA, authMode = AuthMode.NATIVE)
        return when (val login = authClient.kavitaLogin(candidate, username, password)) {
            is Outcome.Success -> ServerProbeResult.Success(
                detectedType = ServerType.KAVITA,
                detectedAuthMode = AuthMode.NATIVE,
                serverName = null,
                serverVersion = null,
                baseUrl = url,
            )
            is Outcome.Failure -> {
                val isKavita = login.error is DexxiconError.Unauthorized &&
                    runCatching { api.adminExists(candidate.resolve("/api/Admin/exists")) }.getOrNull() != null
                if (isKavita) ServerProbeResult.InvalidCredentials("Kavita didn't accept that username and password") else null
            }
        }
    }

    /** issue #267 — the raw TLS failure ("Unable to parse TLS packet header") says nothing
     *  useful to someone whose server simply doesn't do HTTPS; say what to do instead. */
    private fun unreachableMessage(url: String, raw: String?): String {
        val tlsFailure = raw != null && (raw.contains("TLS", ignoreCase = true) || raw.contains("SSL", ignoreCase = true))
        return if (url.startsWith("https://", ignoreCase = true) && tlsFailure) {
            "Couldn't make a secure (HTTPS) connection. If this server doesn't use HTTPS, " +
                "start the address with http:// instead."
        } else {
            raw ?: "Could not reach the server"
        }
    }

    private fun String.hasScheme(): Boolean =
        startsWith("http://", ignoreCase = true) || startsWith("https://", ignoreCase = true)
}

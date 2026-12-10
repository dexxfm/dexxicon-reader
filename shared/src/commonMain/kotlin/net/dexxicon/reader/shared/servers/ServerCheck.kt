package net.dexxicon.reader.shared.servers

import kotlinx.coroutines.CancellationException
import net.dexxicon.reader.core.data.webdav.WebDavConnection

import net.dexxicon.reader.core.model.AuthMode
import net.dexxicon.reader.core.model.Server
import net.dexxicon.reader.core.model.ServerProbeResult
import net.dexxicon.reader.core.model.ServerType

/**
 * Issue #544 — the connection test behind a turned-off server's Turn on: the server is only
 * turned on once it answers. The same checks as Add server's test, run with what's saved:
 * - an OPDS catalog: its feed must load (with its saved sign-in, sent by the app's client);
 * - an SSO server: it must say who's signed in;
 * - any other: the usual probe with the saved username and password, which also says what the
 *   server is — so one saved turned off without a test gets its real type and address here.
 *
 * Each step is a function so the decisions can be tested without a server.
 */
class ServerCheck(
    private val probe: suspend (baseUrl: String, username: String, password: String) -> ServerProbeResult,
    private val loadFeed: suspend (url: String) -> Unit,
    private val signedInAs: suspend (Server) -> String?,
    private val savedPassword: suspend (serverId: String) -> String?,
    /** issue #616 — a WebDAV folder: its top folder must list, with its saved sign-in. */
    private val listWebDav: suspend (Server) -> Unit = {},
) {
    sealed interface Result {
        /** It answered; [server] is the one to save turned on (its type/address may be updated). */
        data class Connected(val server: Server) : Result
        data class Failed(val message: String) : Result
    }

    suspend fun check(server: Server): Result = try {
        when {
            server.authMode == AuthMode.OIDC ->
                if (signedInAs(server) != null) Result.Connected(server)
                else Result.Failed(SSO_FAILED)
            server.type == ServerType.WEBDAV -> {
                listWebDav(server)
                Result.Connected(server)
            }
            server.type == ServerType.GENERIC -> {
                loadFeed(server.baseUrl)
                Result.Connected(server)
            }
            else -> when (val probed = probe(server.baseUrl, server.username, savedPassword(server.id).orEmpty())) {
                is ServerProbeResult.Success -> Result.Connected(
                    server.copy(
                        baseUrl = probed.baseUrl,
                        type = probed.detectedType,
                        authMode = authModeFor(probed.detectedType, server.authMode),
                    ),
                )
                is ServerProbeResult.InvalidCredentials -> Result.Failed(probed.message)
                is ServerProbeResult.Unreachable -> Result.Failed(probed.message)
                is ServerProbeResult.NotAServer -> Result.Failed(probed.message)
            }
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Result.Failed(
            if (server.type == ServerType.WEBDAV) WebDavConnection.failure(e)
            else if (server.type == ServerType.GENERIC) opdsFailure(e, hasLogin = server.username.isNotBlank())
            else "Couldn't reach the server" + (e.message?.let { " ($it)" } ?: ""),
        )
    }

    private companion object {
        const val SSO_FAILED = "Couldn't connect or sign in. If it keeps failing, use Sign in again."
    }
}

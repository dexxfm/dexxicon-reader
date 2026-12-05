package net.dexxicon.reader.shared.servers

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.test.runTest
import net.dexxicon.reader.core.model.AuthMode
import net.dexxicon.reader.core.model.Server
import net.dexxicon.reader.core.model.ServerProbeResult
import net.dexxicon.reader.core.model.ServerType
import net.dexxicon.reader.core.serverapi.opds.OpdsClient
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.fail

/** Issue #544 — Turn on tests the connection first. */
class ServerCheckTest {

    private val probes = mutableListOf<Triple<String, String, String>>()

    private fun check(
        probe: ServerProbeResult = ServerProbeResult.Unreachable("unused"),
        feed: suspend (String) -> Unit = {},
        me: String? = null,
    ) = ServerCheck(
        probe = { url, user, password -> probes += Triple(url, user, password); probe },
        loadFeed = feed,
        signedInAs = { me },
        savedPassword = { id -> "pw-$id" },
    )

    private val catalog = Server(id = "c", displayName = "Calibre-Web", baseUrl = "https://books.example.org/opds", username = "reader", authMode = AuthMode.BASIC)

    @Test
    fun aCatalogThatLoadsConnects() = runTest {
        assertEquals(ServerCheck.Result.Connected(catalog), check().check(catalog))
    }

    @Test
    fun aCatalogThatRefusesTheLoginSaysSo() = runTest {
        // The same wording as Add server's test, via the real client's error.
        val client = OpdsClient(HttpClient(MockEngine { respond("", HttpStatusCode.Unauthorized) }) { expectSuccess = true })
        val result = check(feed = { client.feed(it) }).check(catalog)
        assertEquals(ServerCheck.Result.Failed("The catalog didn't accept that username and password"), result)
    }

    @Test
    fun anUnreachableCatalogSaysWhy() = runTest {
        val result = check(feed = { throw IllegalStateException("Connection timed out") }).check(catalog)
        assertEquals(ServerCheck.Result.Failed("Couldn't reach the catalog (Connection timed out)"), result)
    }

    @Test
    fun aServerProbedWithItsSavedLoginTakesWhatItTurnedOutToBe() = runTest {
        // Saved turned off without a test: "BookOrbit or Grimmory" stood in as BookOrbit, no scheme checked.
        val saved = Server(id = "s", displayName = "Home", baseUrl = "https://home.example.org", type = ServerType.BOOKORBIT, username = "me")
        val result = check(
            probe = ServerProbeResult.Success(ServerType.GRIMMORY, AuthMode.NATIVE, null, null, "http://home.example.org"),
        ).check(saved)
        assertEquals(Triple("https://home.example.org", "me", "pw-s"), probes.single())
        val connected = result as? ServerCheck.Result.Connected ?: fail("$result")
        assertEquals(ServerType.GRIMMORY, connected.server.type)
        assertEquals("http://home.example.org", connected.server.baseUrl)
        assertEquals(AuthMode.NATIVE, connected.server.authMode)
    }

    @Test
    fun aServerThatTurnsOutToBeKomgaSignsWithBasic() = runTest {
        val saved = Server(id = "k", displayName = "Comics", baseUrl = "https://comics.example.org", type = ServerType.KAVITA, username = "me")
        val result = check(
            probe = ServerProbeResult.Success(ServerType.KOMGA, AuthMode.BASIC, null, null, "https://comics.example.org"),
        ).check(saved) as ServerCheck.Result.Connected
        assertEquals(AuthMode.BASIC, result.server.authMode)
    }

    @Test
    fun aProbeFailureKeepsItsMessage() = runTest {
        val saved = Server(id = "s", displayName = "Home", baseUrl = "https://home.example.org", type = ServerType.BOOKORBIT)
        assertEquals(
            ServerCheck.Result.Failed("Wrong username or password"),
            check(probe = ServerProbeResult.InvalidCredentials("Wrong username or password")).check(saved),
        )
    }

    @Test
    fun anSsoServerMustSayWhoIsSignedIn() = runTest {
        val sso = Server(id = "o", displayName = "SSO", baseUrl = "https://sso.example.org", type = ServerType.BOOKORBIT, authMode = AuthMode.OIDC)
        assertEquals(ServerCheck.Result.Connected(sso), check(me = "reader").check(sso))
        val failed = check(me = null).check(sso)
        assertTrue(failed is ServerCheck.Result.Failed && "Sign in again" in failed.message)
        assertTrue(probes.isEmpty(), "an SSO server has no password to probe with")
    }
}

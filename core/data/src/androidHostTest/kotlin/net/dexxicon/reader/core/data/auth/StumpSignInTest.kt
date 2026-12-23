package net.dexxicon.reader.core.data.auth

import com.google.common.truth.Truth.assertThat
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockRequestHandleScope
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.request.HttpRequestData
import io.ktor.client.request.HttpResponseData
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import io.ktor.serialization.kotlinx.json.json
import java.util.Collections
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi
import kotlin.time.Clock
import kotlin.time.ExperimentalTime
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import net.dexxicon.reader.core.common.Outcome
import net.dexxicon.reader.core.data.ServerProber
import net.dexxicon.reader.core.model.AuthMode
import net.dexxicon.reader.core.model.Server
import net.dexxicon.reader.core.model.ServerProbeResult
import net.dexxicon.reader.core.model.ServerType
import net.dexxicon.reader.core.network.NO_AUTH_HEADER
import net.dexxicon.reader.core.serverapi.auth.NativeAuthApi
import net.dexxicon.reader.core.serverapi.auth.NativeAuthClient
import net.dexxicon.reader.core.serverapi.browse.StumpApi
import org.junit.Test

/** issue #353 — signing in to Stump: a JWT pair from a password, refreshed with the bearer. */
@OptIn(ExperimentalTime::class, ExperimentalEncodingApi::class)
class StumpSignInTest {

    private val server = Server(
        id = "s",
        displayName = "Stump",
        baseUrl = "https://stump.test",
        type = ServerType.STUMP,
        authMode = AuthMode.NATIVE,
        username = "tester",
    )
    private val requests: MutableList<HttpRequestData> = Collections.synchronizedList(mutableListOf())
    private val expiry = Clock.System.now().epochSeconds + 86_400

    private fun jwt(id: String): String {
        val encoder = Base64.UrlSafe.withPadding(Base64.PaddingOption.ABSENT)
        return "h." + encoder.encode("""{"sub":"$id","exp":$expiry}""".encodeToByteArray()) + ".s"
    }

    private fun MockRequestHandleScope.reply(body: String, status: HttpStatusCode = HttpStatusCode.OK) =
        respond(body, status, headersOf(HttpHeaders.ContentType, "application/json"))

    private fun MockRequestHandleScope.tokens(access: String, refresh: String) =
        reply("""{"accessToken":"$access","refreshToken":"$refresh","expiresAt":"2030-01-01T00:00:00Z","forUser":{"id":"u"}}""")

    private fun client(handler: suspend MockRequestHandleScope.(HttpRequestData) -> HttpResponseData) =
        HttpClient(MockEngine { requests += it; handler(it) }) {
            expectSuccess = true
            install(ContentNegotiation) { json(Json { ignoreUnknownKeys = true; explicitNulls = false }) }
        }

    @Test
    fun aPasswordSignInAsksForTokensWithoutACookieSession() = runTest {
        val auth = NativeAuthClient(NativeAuthApi(client { tokens(jwt("one"), "r1") }))

        val result = auth.login(server, "tester", "pw") as Outcome.Success

        val request = requests.single()
        assertThat(request.url.encodedPath).isEqualTo("/api/v2/auth/login")
        assertThat(request.url.parameters["generate_token"]).isEqualTo("true")
        assertThat(request.url.parameters["create_session"]).isEqualTo("false")
        assertThat(result.value.accessToken).isEqualTo(jwt("one"))
        assertThat(result.value.refreshToken).isEqualTo("r1")
        assertThat(result.value.expiresAtMillis).isEqualTo(expiry * 1000 - 30_000)
    }

    @Test
    fun aRefreshSendsTheRefreshTokenAsTheBearerAndKeepsTheNewPair() = runTest {
        val auth = NativeAuthClient(NativeAuthApi(client { tokens(jwt("two"), "r2") }))

        val result = auth.refresh(server, "r1") as Outcome.Success

        val request = requests.single()
        assertThat(request.url.toString()).isEqualTo("https://stump.test/api/v2/auth/refresh-token")
        assertThat(request.headers[HttpHeaders.Authorization]).isEqualTo("Bearer r1")
        assertThat(result.value.accessToken).isEqualTo(jwt("two"))
        assertThat(result.value.refreshToken).isEqualTo("r2")
    }

    @Test
    fun anUnreadableTokenFallsBackToTheAnsweredExpiry() = runTest {
        val auth = NativeAuthClient(NativeAuthApi(client { tokens("opaque", "r1") }))

        val result = auth.login(server, "tester", "pw") as Outcome.Success

        assertThat(result.value.expiresAtMillis).isEqualTo(1_893_456_000_000L - 30_000)
    }

    private fun stumpServer() = client { request ->
        when (request.url.encodedPath) {
            "/api/v2/version" -> if (request.method == HttpMethod.Post) {
                reply("""{"semver":"0.1.14","rev":"abc","compileTime":"2026-11-01"}""")
            } else {
                reply("", HttpStatusCode.MethodNotAllowed)
            }
            "/api/v2/auth/login" -> tokens(jwt("one"), "r1")
            else -> reply("<html></html>", HttpStatusCode.NotFound)
        }
    }

    @Test
    fun theProberRecognisesStumpBeforeSendingAnyPassword() = runTest {
        val http = stumpServer()
        val prober = ServerProber(NativeAuthClient(NativeAuthApi(http)), Dispatchers.Unconfined, stump = StumpApi(http))

        val result = prober.probe("https://stump.test", "tester", "pw") as ServerProbeResult.Success

        assertThat(result.detectedType).isEqualTo(ServerType.STUMP)
        assertThat(result.detectedAuthMode).isEqualTo(AuthMode.NATIVE)
        assertThat(result.serverVersion).isEqualTo("0.1.14")
        assertThat(requests.map { it.url.encodedPath }).containsExactly("/api/v2/version", "/api/v2/auth/login").inOrder()
        // The version check goes out unsigned.
        assertThat(requests.first().headers[NO_AUTH_HEADER]).isEqualTo("1")
    }

    @Test
    fun aRefusedPasswordIsReportedAsSuch() = runTest {
        val http = client { request ->
            if (request.url.encodedPath == "/api/v2/version") reply("""{"semver":"0.1.14"}""")
            else reply("""{"message":"Invalid credentials"}""", HttpStatusCode.Unauthorized)
        }
        val prober = ServerProber(NativeAuthClient(NativeAuthApi(http)), Dispatchers.Unconfined, stump = StumpApi(http))

        val result = prober.probe("https://stump.test", "tester", "wrong")

        assertThat(result).isInstanceOf(ServerProbeResult.InvalidCredentials::class.java)
        assertThat((result as ServerProbeResult.InvalidCredentials).message).contains("Stump")
    }

    @Test
    fun anotherServerIsNotTakenForStump() = runTest {
        // A web app's catch-all page answers every path; Stump's version is JSON with a semver.
        val http = client { reply("<html>app</html>") }
        val stump = StumpApi(http)

        val version = runCatching { stump.version("https://other.test/api/v2/version") }.getOrNull()

        assertThat(version?.semver).isNull()
    }
}

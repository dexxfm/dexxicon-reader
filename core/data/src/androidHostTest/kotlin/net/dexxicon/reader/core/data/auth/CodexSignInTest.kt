package net.dexxicon.reader.core.data.auth

import com.google.common.truth.Truth.assertThat
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockRequestHandleScope
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.ResponseException
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.request.HttpRequestData
import io.ktor.client.request.HttpResponseData
import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.Url
import io.ktor.http.headersOf
import io.ktor.serialization.kotlinx.json.json
import java.util.Collections
import kotlin.time.Clock
import kotlin.time.ExperimentalTime
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import net.dexxicon.reader.core.common.DexxiconError
import net.dexxicon.reader.core.common.Outcome
import net.dexxicon.reader.core.data.ServerProber
import net.dexxicon.reader.core.model.AuthMode
import net.dexxicon.reader.core.model.Server
import net.dexxicon.reader.core.model.ServerProbeResult
import net.dexxicon.reader.core.model.ServerType
import net.dexxicon.reader.core.network.AuthHeaderProvider
import net.dexxicon.reader.core.network.NO_AUTH_HEADER
import net.dexxicon.reader.core.network.createHttpClient
import net.dexxicon.reader.core.serverapi.auth.NativeAuthApi
import net.dexxicon.reader.core.serverapi.auth.NativeAuthClient
import net.dexxicon.reader.core.serverapi.browse.CodexApi
import org.junit.Test

/**
 * issue #511 — signing in to Codex: a Django session cookie from a password, with a CSRF token
 * fetched first; a wrong password is a 400; a lapsed session is a 403.
 */
@OptIn(ExperimentalTime::class)
class CodexSignInTest {

    private val server = Server(
        id = "c",
        displayName = "Codex",
        baseUrl = "https://codex.test/codex/",
        type = ServerType.CODEX,
        authMode = AuthMode.NATIVE,
        username = "admin",
    )
    private val requests: MutableList<HttpRequestData> = Collections.synchronizedList(mutableListOf())

    private fun MockRequestHandleScope.reply(body: String, status: HttpStatusCode = HttpStatusCode.OK) =
        respond(body, status, headersOf(HttpHeaders.ContentType, "application/json"))

    private fun MockRequestHandleScope.signedIn() = respond(
        """{"detail":"Login successful"}""",
        HttpStatusCode.OK,
        headersOf(
            HttpHeaders.ContentType to listOf("application/json"),
            HttpHeaders.SetCookie to listOf(
                "csrftoken=newcsrf; expires=Sat, 04 Dec 2027 15:00:00 GMT; Max-Age=31449600; Path=/; SameSite=Lax",
                "sessionid=abc123; expires=Tue, 02 Feb 2027 15:00:00 GMT; HttpOnly; Max-Age=5184000; Path=/; SameSite=Lax",
            ),
        ),
    )

    private fun client(handler: suspend MockRequestHandleScope.(HttpRequestData) -> HttpResponseData) =
        HttpClient(MockEngine { requests += it; handler(it) }) {
            expectSuccess = true
            install(ContentNegotiation) { json(Json { ignoreUnknownKeys = true; explicitNulls = false }) }
        }

    private fun codexServer() = client { request ->
        when (request.url.encodedPath) {
            "/codex/api/v4/version" -> reply("""{"data":{"installed":"2.8.3","latest":"2.8.3"},"meta":{},"errors":[]}""")
            "/codex/api/v4/auth/csrf" -> reply("""{"data":{"csrfToken":"tok"},"meta":{},"errors":[]}""")
            "/codex/api/v4/auth/login" -> signedIn()
            else -> reply("<html></html>", HttpStatusCode.NotFound)
        }
    }

    @Test
    fun aPasswordSignInKeepsTheSessionCookieAndItsLifetime() = runTest {
        val auth = NativeAuthClient(NativeAuthApi(codexServer()))
        val before = Clock.System.now().toEpochMilliseconds()

        val result = auth.login(server, "admin", "pw") as Outcome.Success

        assertThat(requests.map { it.url.encodedPath })
            .containsExactly("/codex/api/v4/auth/csrf", "/codex/api/v4/auth/login").inOrder()
        val login = requests.last()
        assertThat(login.headers[NativeAuthApi.CODEX_CSRF_HEADER]).isEqualTo("tok")
        assertThat(login.headers[HttpHeaders.Origin]).isEqualTo("https://codex.test")
        assertThat((login.body as io.ktor.http.content.TextContent).text).isEqualTo("""{"login":"admin","password":"pw"}""")
        // The CSRF token is asked for bare: there's no session to sign it with yet.
        assertThat(requests.first().headers[NO_AUTH_HEADER]).isEqualTo("1")
        assertThat(result.value.accessToken).isEqualTo("abc123")
        assertThat(result.value.refreshToken).isNull()
        // Sixty days, less the usual skew.
        assertThat(result.value.expiresAtMillis).isAtLeast(before + 5_184_000_000L - 30_000)
        assertThat(result.value.expiresAtMillis).isAtMost(Clock.System.now().toEpochMilliseconds() + 5_184_000_000L - 30_000)
    }

    @Test
    fun aWrongPasswordIs400AndCountsAsRefused() = runTest {
        val http = client { request ->
            if (request.url.encodedPath.endsWith("/csrf")) {
                reply("""{"data":{"csrfToken":"tok"}}""")
            } else {
                reply("""{"detail":"Login or password invalid."}""", HttpStatusCode.BadRequest)
            }
        }

        val result = NativeAuthClient(NativeAuthApi(http)).login(server, "admin", "nope")

        assertThat((result as Outcome.Failure).error).isInstanceOf(DexxiconError.Unauthorized::class.java)
    }

    @Test
    fun noCsrfTokenStillSignsIn() = runTest {
        val http = client { request ->
            if (request.url.encodedPath.endsWith("/csrf")) reply("", HttpStatusCode.NotFound) else signedIn()
        }

        val result = NativeAuthClient(NativeAuthApi(http)).login(server, "admin", "pw") as Outcome.Success

        assertThat(requests.last().headers[NativeAuthApi.CODEX_CSRF_HEADER]).isNull()
        assertThat(result.value.accessToken).isEqualTo("abc123")
    }

    @Test
    fun theSessionCookieIsFoundWhenCookiesAreFoldedIntoOneHeader() {
        // iOS hands Set-Cookie headers over joined with commas, expiry dates and all.
        val folded = listOf(
            "csrftoken=c1; expires=Sat, 04 Dec 2027 15:00:00 GMT; Max-Age=31449600; Path=/, " +
                "sessionid=s1; expires=Tue, 02 Feb 2027 15:00:00 GMT; HttpOnly; Max-Age=5184000; Path=/",
        )

        assertThat(NativeAuthClient.codexCookie(folded, "sessionid")).isEqualTo("s1")
        assertThat(NativeAuthClient.codexCookie(folded, "csrftoken")).isEqualTo("c1")
        assertThat(NativeAuthClient.codexSessionMaxAgeSeconds(folded)).isEqualTo(5_184_000L)
        assertThat(NativeAuthClient.codexCookie(listOf("other=1"), "sessionid")).isNull()
        // A sign-out's emptied cookie isn't a session.
        assertThat(NativeAuthClient.codexCookie(listOf("sessionid=\"\"; Max-Age=0; Path=/"), "sessionid")).isNull()
    }

    @Test
    fun theProberRecognisesCodexBeforeSendingAnyPassword() = runTest {
        val http = codexServer()
        val prober = ServerProber(NativeAuthClient(NativeAuthApi(http)), Dispatchers.Unconfined, codex = CodexApi(http))

        val result = prober.probe("https://codex.test/codex", "admin", "pw") as ServerProbeResult.Success

        assertThat(result.detectedType).isEqualTo(ServerType.CODEX)
        assertThat(result.detectedAuthMode).isEqualTo(AuthMode.NATIVE)
        assertThat(result.serverVersion).isEqualTo("2.8.3")
        assertThat(requests.map { it.url.encodedPath })
            .containsExactly("/codex/api/v4/version", "/codex/api/v4/auth/csrf", "/codex/api/v4/auth/login").inOrder()
        assertThat(requests.first().headers[NO_AUTH_HEADER]).isEqualTo("1")
    }

    @Test
    fun aRefusedPasswordIsReportedAsSuch() = runTest {
        val http = client { request ->
            when {
                request.url.encodedPath.endsWith("/version") -> reply("""{"data":{"installed":"2.8.3"}}""")
                request.url.encodedPath.endsWith("/csrf") -> reply("""{"data":{"csrfToken":"tok"}}""")
                else -> reply("""{"detail":"Login or password invalid."}""", HttpStatusCode.BadRequest)
            }
        }
        val prober = ServerProber(NativeAuthClient(NativeAuthApi(http)), Dispatchers.Unconfined, codex = CodexApi(http))

        val result = prober.probe("https://codex.test", "admin", "wrong")

        assertThat(result).isInstanceOf(ServerProbeResult.InvalidCredentials::class.java)
        assertThat((result as ServerProbeResult.InvalidCredentials).message).contains("Codex")
    }

    @Test
    fun anotherServerIsNotTakenForCodex() = runTest {
        // A web app's catch-all page answers every path; Codex's version is enveloped JSON.
        val http = client { reply("<html>app</html>") }

        val version = runCatching { CodexApi(http).version("https://other.test/api/v4/version") }.getOrNull()

        assertThat(version?.installed).isNull()
    }

    /** A provider that hands out "Bearer old" and, once asked to refresh it, "Bearer new". */
    private class SessionProvider(private val rejects: (Int) -> Boolean) : AuthHeaderProvider {
        var refreshes = 0
        private var current = "Bearer old"
        override fun authHeader(url: Url, method: String) = current
        override fun refreshAuthHeader(url: Url, rejected: String?): String {
            refreshes++
            current = "Bearer new"
            return current
        }
        override fun isAuthRejection(url: Url, status: Int) = rejects(status)
    }

    private fun lapsedSessionEngine() = MockEngine { request ->
        requests += request
        if (request.headers[HttpHeaders.Authorization] == "Bearer new") {
            respond("""{"data":{}}""", HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json"))
        } else {
            respond("""{"detail":"Authentication credentials were not provided."}""", HttpStatusCode.Forbidden)
        }
    }

    @Test
    fun aForbiddenAnswerSignsInAgainWhereTheServerSaysSo() = runTest {
        val provider = SessionProvider { it == 401 || it == 403 }
        val http = createHttpClient(lapsedSessionEngine(), provider)

        val body = http.get("https://codex.test/api/v4/browse/publishers").bodyAsText()

        assertThat(body).isEqualTo("""{"data":{}}""")
        assertThat(provider.refreshes).isEqualTo(1)
        assertThat(requests.map { it.headers[HttpHeaders.Authorization] }).containsExactly("Bearer old", "Bearer new").inOrder()
    }

    @Test
    fun aForbiddenAnswerIsLeftAloneElsewhere() = runTest {
        val provider = SessionProvider { it == 401 }
        val http = createHttpClient(lapsedSessionEngine(), provider)

        val failure = runCatching { http.get("https://other.test/api/thing") }.exceptionOrNull()

        assertThat((failure as ResponseException).response.status).isEqualTo(HttpStatusCode.Forbidden)
        assertThat(provider.refreshes).isEqualTo(0)
    }
}

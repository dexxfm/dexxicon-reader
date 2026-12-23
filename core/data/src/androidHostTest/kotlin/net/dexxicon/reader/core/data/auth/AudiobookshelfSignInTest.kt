package net.dexxicon.reader.core.data.auth

import com.google.common.truth.Truth.assertThat
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockRequestHandleScope
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.request.HttpRequestData
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headers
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
import net.dexxicon.reader.core.serverapi.auth.NativeAuthApi
import net.dexxicon.reader.core.serverapi.auth.NativeAuthClient
import net.dexxicon.reader.core.serverapi.browse.AudiobookshelfBrowseApi
import net.dexxicon.reader.core.serverapi.oidc.OidcApi
import net.dexxicon.reader.core.serverapi.oidc.OidcClient
import net.dexxicon.reader.core.serverapi.oidc.OidcHandshake
import org.junit.Test

/** issue #352 — signing in to Audiobookshelf: password, token refresh and single sign-on. */
@OptIn(ExperimentalTime::class, ExperimentalEncodingApi::class)
class AudiobookshelfSignInTest {

    private val server = Server(
        id = "a",
        displayName = "ABS",
        baseUrl = "https://abs.test",
        type = ServerType.AUDIOBOOKSHELF,
        authMode = AuthMode.NATIVE,
        username = "tester",
    )
    private val requests: MutableList<HttpRequestData> = Collections.synchronizedList(mutableListOf())
    private val expiry = Clock.System.now().epochSeconds + 3600

    private fun jwt(id: String): String {
        val encoder = Base64.UrlSafe.withPadding(Base64.PaddingOption.ABSENT)
        return "h." + encoder.encode("""{"jti":"$id","exp":$expiry}""".encodeToByteArray()) + ".s"
    }

    private fun MockRequestHandleScope.reply(body: String, status: HttpStatusCode = HttpStatusCode.OK) =
        respond(body, status, headersOf(HttpHeaders.ContentType, "application/json"))

    private fun MockRequestHandleScope.session(access: String, refresh: String) =
        reply("""{"user":{"username":"tester","accessToken":"$access","refreshToken":"$refresh"}}""")

    private fun client(handler: suspend MockRequestHandleScope.(HttpRequestData) -> io.ktor.client.request.HttpResponseData) =
        HttpClient(MockEngine { requests += it; handler(it) }) {
            expectSuccess = true
            install(ContentNegotiation) { json(Json { ignoreUnknownKeys = true; explicitNulls = false }) }
        }

    @Test
    fun aPasswordSignInAsksForTheTokensAndReadsTheExpiryFromThem() = runTest {
        val auth = NativeAuthClient(NativeAuthApi(client { session(jwt("one"), "r1") }))

        val result = auth.login(server, "tester", "pw") as Outcome.Success

        assertThat(requests.single().url.toString()).isEqualTo("https://abs.test/login")
        assertThat(requests.single().headers["x-return-tokens"]).isEqualTo("true")
        assertThat(result.value.accessToken).isEqualTo(jwt("one"))
        assertThat(result.value.refreshToken).isEqualTo("r1")
        assertThat(result.value.expiresAtMillis).isEqualTo(expiry * 1000 - 30_000)
    }

    @Test
    fun aRefreshSendsTheTokenAsAHeaderAndKeepsItsReplacement() = runTest {
        val auth = NativeAuthClient(NativeAuthApi(client { session(jwt("two"), "r2") }))

        val result = auth.refresh(server, "r1") as Outcome.Success

        assertThat(requests.single().url.toString()).isEqualTo("https://abs.test/auth/refresh")
        assertThat(requests.single().headers["x-refresh-token"]).isEqualTo("r1")
        assertThat(result.value.refreshToken).isEqualTo("r2")
    }

    @Test
    fun theProberRecognisesAudiobookshelfBeforeSendingAnyPassword() = runTest {
        val http = client { request ->
            when (request.url.encodedPath) {
                "/status" -> reply("""{"app":"audiobookshelf","serverVersion":"2.38.0","authMethods":["local"]}""")
                "/login" -> session(jwt("one"), "r1")
                else -> reply("{}", HttpStatusCode.NotFound)
            }
        }
        val prober = ServerProber(
            NativeAuthClient(NativeAuthApi(http)), Dispatchers.Unconfined, audiobookshelf = AudiobookshelfBrowseApi(http),
        )

        val result = prober.probe("https://abs.test", "tester", "pw") as ServerProbeResult.Success

        assertThat(result.detectedType).isEqualTo(ServerType.AUDIOBOOKSHELF)
        assertThat(result.detectedAuthMode).isEqualTo(AuthMode.NATIVE)
        assertThat(requests.map { it.url.encodedPath }).containsExactly("/status", "/login").inOrder()
    }

    @Test
    fun aRefusedPasswordIsReportedAsSuch() = runTest {
        val http = client { request ->
            if (request.url.encodedPath == "/status") reply("""{"app":"audiobookshelf"}""")
            else reply("Unauthorized", HttpStatusCode.Unauthorized)
        }
        val prober = ServerProber(
            NativeAuthClient(NativeAuthApi(http)), Dispatchers.Unconfined, audiobookshelf = AudiobookshelfBrowseApi(http),
        )

        val result = prober.probe("https://abs.test", "tester", "nope")

        assertThat(result).isInstanceOf(ServerProbeResult.InvalidCredentials::class.java)
    }

    private fun ssoClient(authorize: suspend MockRequestHandleScope.() -> io.ktor.client.request.HttpResponseData) =
        client { request ->
            when (request.url.encodedPath) {
                "/status" -> reply("""{"app":"audiobookshelf","authMethods":["local","openid"]}""")
                "/auth/openid" -> authorize()
                "/auth/openid/callback" -> session(jwt("sso"), "r-sso")
                else -> reply("{}", HttpStatusCode.NotFound)
            }
        }

    @Test
    fun singleSignOnStartsAtTheServerAndSendsItsCookiesBackWithTheCode() = runTest {
        val oidc = OidcClient(
            OidcApi(
                ssoClient {
                    respond(
                        "",
                        HttpStatusCode.Found,
                        headers {
                            append(HttpHeaders.Location, "https://idp.test/authorize?client_id=abs&state=st-1")
                            append(HttpHeaders.SetCookie, "connect.sid=s%3Aabc.def; Path=/; HttpOnly")
                            append(HttpHeaders.SetCookie, "auth_method=openid-mobile; Max-Age=60; Path=/")
                        },
                    )
                },
            ),
        )

        val handshake = (oidc.beginHandshake(server, "challenge-1") as Outcome.Success<OidcHandshake>).value
        val session = oidc.exchange(handshake, "code-1", "verifier-1", "nonce") as Outcome.Success

        val start = requests.first { it.url.encodedPath == "/auth/openid" }.url.parameters
        assertThat(start["code_challenge"]).isEqualTo("challenge-1")
        assertThat(start["redirect_uri"]).isEqualTo("dexxicon://oauth")
        assertThat(start["response_type"]).isEqualTo("code")
        assertThat(handshake.authorizeUrl).isEqualTo("https://idp.test/authorize?client_id=abs&state=st-1")
        assertThat(handshake.state).isEqualTo("st-1")
        // The provider's page isn't fetched by the app: that's the web view's job.
        assertThat(requests.map { it.url.host }.distinct()).containsExactly("abs.test")
        val callback = requests.last()
        assertThat(callback.url.parameters["code"]).isEqualTo("code-1")
        assertThat(callback.url.parameters["code_verifier"]).isEqualTo("verifier-1")
        assertThat(callback.url.parameters["state"]).isEqualTo("st-1")
        assertThat(callback.headers[HttpHeaders.Cookie])
            .isEqualTo("connect.sid=s%3Aabc.def; auth_method=openid-mobile")
        assertThat(session.value.accessToken).isEqualTo(jwt("sso"))
        assertThat(session.value.refreshToken).isEqualTo("r-sso")
    }

    @Test
    fun aServerThatDoesntAllowTheAppsRedirectSaysWhatToAdd() = runTest {
        val oidc = OidcClient(OidcApi(ssoClient { reply("Invalid redirect_uri", HttpStatusCode.BadRequest) }))

        val result = oidc.beginHandshake(server, "c") as Outcome.Failure

        assertThat(result.error.message).contains("dexxicon://oauth")
        assertThat(result.error.message).contains("Allowed Mobile Redirect URIs")
    }

    @Test
    fun aServerWithoutSingleSignOnSaysSo() = runTest {
        val oidc = OidcClient(OidcApi(client { reply("""{"app":"audiobookshelf","authMethods":["local"]}""") }))

        val result = oidc.beginHandshake(server, "c") as Outcome.Failure

        assertThat(result.error.message).contains("not enabled")
    }
}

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
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.TextContent
import io.ktor.http.headersOf
import io.ktor.serialization.kotlinx.json.json
import java.util.Collections
import kotlinx.coroutines.test.runTest
import kotlinx.io.IOException
import kotlinx.serialization.json.Json
import net.dexxicon.reader.core.common.DexxiconError
import net.dexxicon.reader.core.common.Outcome
import net.dexxicon.reader.core.model.Server
import net.dexxicon.reader.core.model.ServerType
import net.dexxicon.reader.core.serverapi.oidc.OidcApi
import net.dexxicon.reader.core.serverapi.oidc.OidcClient
import org.junit.Test

/** issue #867 — the app's own SSO redirects, which Apple's sign-in sheet can catch on iPhone. */
class OidcAppRedirectTest {

    private val requests: MutableList<HttpRequestData> = Collections.synchronizedList(mutableListOf())

    private fun MockRequestHandleScope.json(body: String, status: HttpStatusCode = HttpStatusCode.OK) =
        respond(body, status, headersOf(HttpHeaders.ContentType, "application/json"))

    private fun client(handler: suspend MockRequestHandleScope.(HttpRequestData) -> HttpResponseData) =
        OidcClient(
            OidcApi(
                HttpClient(MockEngine { requests += it; handler(it) }) {
                    expectSuccess = true
                    install(ContentNegotiation) { json(Json { ignoreUnknownKeys = true; explicitNulls = false }) }
                },
            ),
        )

    private fun server(type: ServerType) = Server(id = "s", displayName = "S", baseUrl = "https://books.test", type = type)

    private val grimmory = client { request ->
        when (request.url.encodedPath) {
            "/api/v1/public-settings" -> json(
                """{"oidcEnabled":true,"oidcProviderDetails":{"clientId":"c","issuerUri":"https://idp.test/app","providerName":"Authentik"}}""",
            )
            "/app/.well-known/openid-configuration" -> json(
                """{"authorization_endpoint":"https://idp.test/authorize","token_endpoint":"https://idp.test/token"}""",
            )
            "/api/v1/auth/oidc/state" -> json("""{"state":"st"}""")
            "/api/v1/auth/oidc/callback" -> json("""{"accessToken":"a","refreshToken":"r","expires":7200}""")
            else -> json("{}", HttpStatusCode.NotFound)
        }
    }

    @Test
    fun grimmoryKeepsItsWebCallbackAndOffersItsAppRedirect() = runTest {
        val handshake = (grimmory.beginHandshake(server(ServerType.GRIMMORY), "ch") as Outcome.Success).value

        assertThat(handshake.redirectUri).isEqualTo("https://books.test/oauth2-callback")
        assertThat(handshake.redirectsToApp).isFalse()
        val app = handshake.usingAppRedirect()!!
        assertThat(app.redirectUri).isEqualTo("grimmory://oauth2-callback")
        assertThat(app.redirectsToApp).isTrue()
        assertThat(app.state).isEqualTo(handshake.state)
    }

    @Test
    fun theCodeExchangeSendsTheRedirectTheSignInUsed() = runTest {
        val handshake = (grimmory.beginHandshake(server(ServerType.GRIMMORY), "ch") as Outcome.Success).value
        requests.clear()

        grimmory.exchange(handshake.usingAppRedirect()!!, code = "c", codeVerifier = "v", nonce = "n")

        val body = (requests.single().body as TextContent).text
        assertThat(body).contains("\"redirectUri\":\"grimmory://oauth2-callback\"")
    }

    @Test
    fun bookOrbitOffersItsNativeRedirect() = runTest {
        val bookOrbit = client { request ->
            when (request.url.encodedPath) {
                "/api/v1/app-settings/oidc/providers/public" ->
                    json("""[{"slug":"authentik","enabled":true,"clientId":"c","scopes":"openid"}]""")
                "/api/v1/auth/oidc/authentik/state" ->
                    json("""{"state":"st","authorizationEndpoint":"https://idp.test/authorize"}""")
                else -> json("{}", HttpStatusCode.NotFound)
            }
        }

        val handshake = (bookOrbit.beginHandshake(server(ServerType.BOOKORBIT), "ch") as Outcome.Success).value

        assertThat(handshake.redirectUri).isEqualTo("https://books.test/oauth2-callback")
        assertThat(handshake.usingAppRedirect()!!.redirectUri).isEqualTo("bookorbit://oauth2-callback")
    }

    @Test
    fun theProviderAcceptsTheRedirectWhenItSendsTheBrowserOnToSignIn() = runTest {
        val idp = client { respond("", HttpStatusCode.Found, headersOf(HttpHeaders.Location, "https://idp.test/flow")) }

        assertThat(idp.providerAcceptsRedirect("https://idp.test/authorize?redirect_uri=grimmory%3A%2F%2Foauth2-callback"))
            .isTrue()
        // Not followed: the answer itself is what counts.
        assertThat(requests).hasSize(1)
    }

    @Test
    fun aSignInPageCountsAsAccepted() = runTest {
        assertThat(client { respond("<html/>", HttpStatusCode.OK) }.providerAcceptsRedirect("https://idp.test/a")).isTrue()
    }

    @Test
    fun theProviderRefusesAnUnknownRedirectWithAnErrorPage() = runTest {
        val idp = client { respond("Redirect URI Error", HttpStatusCode.BadRequest) }

        assertThat(idp.providerAcceptsRedirect("https://idp.test/authorize")).isFalse()
    }

    @Test
    fun anUnreachableProviderMeansTheWebView() = runTest {
        val idp = client { throw IOException("offline") }

        assertThat(idp.providerAcceptsRedirect("https://idp.test/authorize")).isFalse()
    }

    @Test
    fun aServerThatRefusesTheAppRedirectIsRecognised() {
        // Grimmory's and BookOrbit's answers, as the exchange reports them.
        assertThat(
            OidcClient.isRedirectRefusal(DexxiconError.Network("SSO exchange failed (HTTP 400) — {\"message\":\"Invalid redirect URI\"}")),
        ).isTrue()
        assertThat(
            OidcClient.isRedirectRefusal(
                DexxiconError.Network("SSO exchange failed (HTTP 400) — {\"message\":\"Redirect URI is not allowed: x\"}"),
            ),
        ).isTrue()
    }

    @Test
    fun otherSignInFailuresAreNotRedirectRefusals() {
        assertThat(
            OidcClient.isRedirectRefusal(DexxiconError.Network("SSO exchange failed (HTTP 400) — Invalid or expired OIDC state parameter")),
        ).isFalse()
        assertThat(
            OidcClient.isRedirectRefusal(DexxiconError.Network("SSO exchange failed (HTTP 502) — redirect_uri mismatch at provider")),
        ).isFalse()
        assertThat(OidcClient.isRedirectRefusal(DexxiconError.Network("Network error"))).isFalse()
    }
}

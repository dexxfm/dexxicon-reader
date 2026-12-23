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
import io.ktor.http.content.OutgoingContent
import io.ktor.http.headersOf
import io.ktor.serialization.kotlinx.json.json
import java.util.Collections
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
import net.dexxicon.reader.core.serverapi.browse.StorytellerApi
import org.junit.Test

/**
 * issue #354 — signing in to Storyteller: recognised by its OPDS sign-in document, then a form
 * post for a bearer token that lasts 30 days and has no refresh.
 */
@OptIn(ExperimentalTime::class)
class StorytellerSignInTest {

    private val requests: MutableList<HttpRequestData> = Collections.synchronizedList(mutableListOf())

    private fun MockRequestHandleScope.reply(body: String, status: HttpStatusCode = HttpStatusCode.OK, type: String = "application/json") =
        respond(body, status, headersOf(HttpHeaders.ContentType, type))

    private fun client(handler: suspend MockRequestHandleScope.(HttpRequestData) -> HttpResponseData) =
        HttpClient(MockEngine { requests += it; handler(it) }) {
            expectSuccess = true
            install(ContentNegotiation) { json(Json { ignoreUnknownKeys = true; explicitNulls = false }) }
        }

    /** The document Storyteller 2.14 serves, with the library renamed. */
    private val authDocument = """
        {"id":"/opds/auth/auth.json","title":"Family books",
         "description":"Enter your email or username and password to access your library.",
         "links":[{"rel":"logo","href":"/Storyteller_Logo.png","type":"image/png"}],
         "authentication":[{"type":"http://opds-spec.org/auth/oauth/implicit","links":[{"rel":"authenticate","href":"/opds/authorize","type":"text/html"}]}]}
    """.trimIndent()

    private fun storyteller(acceptPassword: String = "right") = client { request ->
        when (request.url.encodedPath) {
            "/opds/auth/auth.json" -> reply(authDocument, type = "application/opds-authentication+json")
            "/api/v2/token" -> {
                val form = (request.body as OutgoingContent.ByteArrayContent).bytes().decodeToString()
                if ("password=$acceptPassword" in form) {
                    // expires_in is the server's miscalculation: milliseconds times a thousand.
                    reply("""{"access_token":"5f0c-session","expires_in":1767225600000000,"token_type":"bearer"}""")
                } else {
                    respond("", HttpStatusCode.Unauthorized)
                }
            }
            else -> respond("", HttpStatusCode.NotFound)
        }
    }

    private fun prober(http: HttpClient) =
        ServerProber(NativeAuthClient(NativeAuthApi(http)), Dispatchers.Unconfined, storyteller = StorytellerApi(http))

    @Test
    fun aStorytellerServerIsRecognisedAndSignedIn() = runTest {
        val result = prober(storyteller()).probe("https://st.test", "reader", "right")

        assertThat(result).isInstanceOf(ServerProbeResult.Success::class.java)
        result as ServerProbeResult.Success
        assertThat(result.detectedType).isEqualTo(ServerType.STORYTELLER)
        assertThat(result.detectedAuthMode).isEqualTo(AuthMode.NATIVE)
        assertThat(result.serverName).isEqualTo("Family books")
        // Nothing was sent before the server said it was Storyteller, and the sign-in went bare.
        val document = requests.first { it.url.encodedPath == "/opds/auth/auth.json" }
        assertThat(document.headers[NO_AUTH_HEADER]).isEqualTo("1")
        val token = requests.single { it.url.encodedPath == "/api/v2/token" }
        assertThat(token.method).isEqualTo(HttpMethod.Post)
        assertThat(token.headers[NO_AUTH_HEADER]).isEqualTo("1")
        val form = (token.body as OutgoingContent.ByteArrayContent).bytes().decodeToString()
        assertThat(form).isEqualTo("usernameOrEmail=reader&password=right")
    }

    @Test
    fun aWrongPasswordSaysSo() = runTest {
        val result = prober(storyteller()).probe("https://st.test", "reader", "wrong")

        assertThat(result).isInstanceOf(ServerProbeResult.InvalidCredentials::class.java)
    }

    @Test
    fun anotherServersSignInDocumentIsNotStoryteller() = runTest {
        val other = client { request ->
            if (request.url.encodedPath == "/opds/auth/auth.json") {
                reply("""{"id":"urn:uuid:1","title":"Other","links":[{"rel":"logo","href":"/logo.png"}]}""")
            } else {
                respond("", HttpStatusCode.NotFound)
            }
        }

        prober(other).probe("https://other.test", "reader", "right")

        assertThat(requests.none { it.url.encodedPath == "/api/v2/token" }).isTrue()
    }

    @Test
    fun theTokenLastsAlmostThirtyDaysWithNoRefresh() = runTest {
        val server = Server(id = "s", displayName = "Storyteller", baseUrl = "https://st.test", type = ServerType.STORYTELLER)
        val before = Clock.System.now().toEpochMilliseconds()

        val session = (NativeAuthClient(NativeAuthApi(storyteller())).login(server, "reader", "right") as Outcome.Success).value

        assertThat(session.accessToken).isEqualTo("5f0c-session")
        assertThat(session.refreshToken).isNull()
        val days = (session.expiresAtMillis - before) / (24 * 60 * 60 * 1000.0)
        assertThat(days).isWithin(0.01).of(29.0)
    }
}

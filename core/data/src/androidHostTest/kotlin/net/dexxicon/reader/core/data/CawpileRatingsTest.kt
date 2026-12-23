package net.dexxicon.reader.core.data

import com.google.common.truth.Truth.assertThat
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockRequestHandleScope
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.request.HttpRequestData
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.OutgoingContent
import io.ktor.http.headersOf
import io.ktor.serialization.kotlinx.json.json
import java.util.Collections
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import net.dexxicon.reader.core.model.AuthMode
import net.dexxicon.reader.core.model.CawpileKind
import net.dexxicon.reader.core.model.Server
import net.dexxicon.reader.core.model.ServerType
import net.dexxicon.reader.core.serverapi.review.BookOrbitCawpile
import net.dexxicon.reader.core.serverapi.review.BookOrbitCawpileApi
import org.junit.Test

/** issue #783 — CAWPILE on BookOrbit: who has it, and what is sent and read back. */
class CawpileRatingsTest {

    private val bookOrbit = Server(
        id = "bo",
        displayName = "Library",
        baseUrl = "https://bo.test",
        type = ServerType.BOOKORBIT,
        authMode = AuthMode.NATIVE,
        username = "tester",
    )
    private val grimmory = bookOrbit.copy(id = "gr", type = ServerType.GRIMMORY)
    private val requests: MutableList<HttpRequestData> = Collections.synchronizedList(mutableListOf())
    private val bodies: MutableList<String> = Collections.synchronizedList(mutableListOf())

    private fun MockRequestHandleScope.reply(body: String, status: HttpStatusCode = HttpStatusCode.OK) =
        respond(body, status, headersOf(HttpHeaders.ContentType, "application/json"))

    private fun ratings(handler: MockRequestHandleScope.(HttpRequestData) -> io.ktor.client.request.HttpResponseData): CawpileRatings {
        val client = HttpClient(
            MockEngine { request ->
                requests += request
                bodies += (request.body as? OutgoingContent.ByteArrayContent)?.bytes()?.decodeToString().orEmpty()
                handler(request)
            },
        ) {
            expectSuccess = true
            install(ContentNegotiation) { json(Json { ignoreUnknownKeys = true; explicitNulls = false }) }
        }
        return CawpileRatings(BookOrbitCawpileApi(client), { id -> listOf(bookOrbit, grimmory).firstOrNull { it.id == id } })
    }

    @Test
    fun `scores map to C A W P I L E and back`() {
        val save = bookOrbitCawpileSave(CawpileKind.NONFICTION, listOf(1, 2, 3, 4, 5, 6, 7))
        assertThat(save.variant).isEqualTo("nonfiction")
        assertThat(save.scores).containsExactly("c", 1, "a", 2, "w", 3, "p", 4, "i", 5, "l", 6, "e", 7).inOrder()

        val rating = bookOrbitCawpile(BookOrbitCawpile("nonfiction", save.scores, 4.0))!!
        assertThat(rating.kind).isEqualTo(CawpileKind.NONFICTION)
        assertThat(rating.scores).containsExactly(1, 2, 3, 4, 5, 6, 7).inOrder()
        assertThat(rating.score).isEqualTo(4.0)
    }

    @Test
    fun `a missing score or variant is handled`() {
        assertThat(bookOrbitCawpile(null)).isNull()
        assertThat(bookOrbitCawpile(BookOrbitCawpile("fiction", mapOf("c" to 5), 5.0))).isNull()
        val noVariant = bookOrbitCawpile(BookOrbitCawpile(null, "cawpile".associate { it.toString() to 7 }, null))!!
        assertThat(noVariant.kind).isEqualTo(CawpileKind.FICTION)
        // No score sent: worked out here.
        assertThat(noVariant.score).isEqualTo(7.0)
    }

    @Test
    fun `access needs the feature and the reader's setting`() = runTest {
        val r = ratings { request ->
            when (request.url.encodedPath) {
                "/api/v1/app-info" -> reply("""{"version":"3.13.0","features":["cawpile-ratings","cawpile-rules"]}""")
                "/api/v1/auth/me" -> reply("""{"id":1,"settings":{"cawpileRatings":true,"theme":"dark"}}""")
                else -> reply("{}", HttpStatusCode.NotFound)
            }
        }
        val access = r.load("bo")
        assertThat(access.supported).isTrue()
        assertThat(access.on).isTrue()
        // Asked once per run.
        r.load("bo")
        assertThat(requests).hasSize(2)
    }

    @Test
    fun `no setting means off, an older server has none, and Grimmory is never asked`() = runTest {
        var features = """["cawpile-ratings"]"""
        val r = ratings { request ->
            when (request.url.encodedPath) {
                "/api/v1/app-info" -> reply("""{"features":$features}""")
                "/api/v1/auth/me" -> reply("""{"id":1,"settings":{}}""")
                else -> reply("{}", HttpStatusCode.NotFound)
            }
        }
        val off = r.load("bo")
        assertThat(off.supported).isTrue()
        assertThat(off.on).isFalse()

        features = "[]"
        assertThat(r.load("bo", refresh = true).supported).isFalse()

        requests.clear()
        assertThat(r.load("gr").on).isFalse()
        assertThat(requests).isEmpty()
    }

    @Test
    fun `an unanswered server keeps what was known`() = runTest {
        var up = true
        val r = ratings { request ->
            if (!up) return@ratings reply("{}", HttpStatusCode.BadGateway)
            when (request.url.encodedPath) {
                "/api/v1/app-info" -> reply("""{"features":["cawpile-ratings"]}""")
                else -> reply("""{"settings":{"cawpileRatings":true}}""")
            }
        }
        assertThat(r.load("bo").on).isTrue()
        up = false
        assertThat(r.load("bo", refresh = true).on).isTrue()
    }

    @Test
    fun `turning it on patches the reader's settings`() = runTest {
        val r = ratings { reply("""{"settings":{"cawpileRatings":true}}""") }
        assertThat(r.setEnabled("bo", true).isSuccess).isTrue()
        assertThat(requests.single().method).isEqualTo(HttpMethod.Patch)
        assertThat(requests.single().url.encodedPath).isEqualTo("/api/v1/users/me/settings")
        assertThat(bodies.single()).isEqualTo("""{"settings":{"cawpileRatings":true}}""")
        assertThat(r.access("bo").first()?.on).isTrue()
    }

    @Test
    fun `saving sends all seven and takes the stars from the server's answer`() = runTest {
        val r = ratings {
            reply(
                """{"id":12,"title":"T","rating":4,"cawpile":{"variant":"fiction",
                "scores":{"c":8,"a":9,"w":8,"p":8,"i":9,"l":8,"e":9},"score":8.4}}""",
            )
        }
        val edit = r.save("bo", "12~audiobook", CawpileKind.FICTION, listOf(8, 9, 8, 8, 9, 8, 9)).getOrThrow()
        val request = requests.single()
        assertThat(request.method).isEqualTo(HttpMethod.Put)
        // An audiobook half saves on its book.
        assertThat(request.url.encodedPath).isEqualTo("/api/v1/books/12/cawpile")
        assertThat(bodies.single()).isEqualTo("""{"variant":"fiction","scores":{"c":8,"a":9,"w":8,"p":8,"i":9,"l":8,"e":9}}""")
        assertThat(edit.stars).isEqualTo(4)
        assertThat(edit.cawpile?.score).isEqualTo(8.4)
        assertThat(r.edit("bo", "12").first()).isEqualTo(edit)
    }

    @Test
    fun `removing keeps the stars`() = runTest {
        val r = ratings { reply("""{"id":12,"title":"T","rating":3}""") }
        val edit = r.remove("bo", "12", stars = 4).getOrThrow()
        assertThat(requests.single().method).isEqualTo(HttpMethod.Delete)
        assertThat(edit.cawpile).isNull()
        assertThat(edit.stars).isEqualTo(3)
    }

    @Test
    fun `a refused save fails`() = runTest {
        val r = ratings { reply("""{"message":"locked"}""", HttpStatusCode.Forbidden) }
        assertThat(r.save("bo", "12", CawpileKind.FICTION, List(7) { 5 }).isFailure).isTrue()
        assertThat(r.edit("bo", "12").first()).isNull()
        assertThat(r.saveCount.value).isEqualTo(0)
    }

    @Test
    fun `every save and removal is counted, the same scores again too`() = runTest {
        val r = ratings { reply("""{"id":12,"title":"T","rating":4}""") }
        assertThat(r.saveCount.value).isEqualTo(0)
        r.save("bo", "12", CawpileKind.FICTION, List(7) { 8 }).getOrThrow()
        r.save("bo", "12", CawpileKind.FICTION, List(7) { 8 }).getOrThrow()
        assertThat(r.saveCount.value).isEqualTo(2)
        r.remove("bo", "12", stars = 4).getOrThrow()
        assertThat(r.saveCount.value).isEqualTo(3)
    }
}

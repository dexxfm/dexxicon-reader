package net.dexxicon.reader.core.data

import com.google.common.truth.Truth.assertThat
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.ResponseException
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import io.ktor.serialization.kotlinx.json.json
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.serialization.json.Json
import net.dexxicon.reader.core.database.entity.HighlightEntity
import net.dexxicon.reader.core.model.Server
import net.dexxicon.reader.core.model.ServerType
import net.dexxicon.reader.core.serverapi.annotation.AnnotationApi
import org.junit.Test

/** Issue #453 — a Grimmory pull also drops the highlights deleted on the server. */
class GrimmoryAnnotationSyncTest {
    private val server = Server("s", "Grimmory", "https://example.test", type = ServerType.GRIMMORY)
    private val json = Json { ignoreUnknownKeys = true; explicitNulls = false }

    @Test
    fun `a highlight deleted on the server is removed from the device`() = runBlocking<Unit> {
        val dao = FakeHighlightDao(row("kept", remoteId = "1"), row("gone", remoteId = "2"))

        syncGrimmoryAnnotations(dao, api("""[{"id":1,"text":"text"}]"""), Mutex(), server, "42")

        assertThat(dao.find("kept")).isNotNull()
        assertThat(dao.find("gone")).isNull()
    }

    @Test
    fun `a local edit not yet pushed is kept`() = runBlocking<Unit> {
        val dao = FakeHighlightDao(row("edited", remoteId = "2", dirty = true, note = "mine"))

        syncGrimmoryAnnotations(dao, api("[]"), Mutex(), server, "42")

        assertThat(dao.find("edited")!!.note).isEqualTo("mine")
        assertThat(dao.find("edited")!!.dirty).isTrue()
    }

    @Test
    fun `a local delete the server has already made is cleared`() = runBlocking<Unit> {
        val dao = FakeHighlightDao(row("deleted", remoteId = "2", dirty = true).copy(deleted = true))

        syncGrimmoryAnnotations(dao, api("[]"), Mutex(), server, "42")

        assertThat(dao.find("deleted")).isNull()
    }

    @Test
    fun `highlights never uploaded, and other books and servers, are untouched`() = runBlocking<Unit> {
        val dao = FakeHighlightDao(
            row("local", remoteId = null, dirty = true),
            row("otherBook", remoteId = "7").copy(bookId = "43"),
            row("otherServer", remoteId = "8").copy(serverId = "other"),
        )

        syncGrimmoryAnnotations(dao, api("[]"), Mutex(), server, "42")

        assertThat(dao.find("local")).isNotNull()
        assertThat(dao.find("otherBook")).isNotNull()
        assertThat(dao.find("otherServer")).isNotNull()
    }

    @Test
    fun `a failed pull removes nothing`() = runBlocking<Unit> {
        val dao = FakeHighlightDao(row("kept", remoteId = "1"))
        val api = api(MockEngine { respond("[]", HttpStatusCode.ServiceUnavailable) })

        assertThat(runCatching { syncGrimmoryAnnotations(dao, api, Mutex(), server, "42") }.exceptionOrNull())
            .isInstanceOf(ResponseException::class.java)
        assertThat(dao.find("kept")).isNotNull()
    }

    @Test
    fun `a list with an entry missing its id removes nothing but still merges`() = runBlocking<Unit> {
        val dao = FakeHighlightDao(row("kept", remoteId = "1"))

        syncGrimmoryAnnotations(dao, api("""[{"text":"no id"},{"id":5,"text":"new"}]"""), Mutex(), server, "42")

        assertThat(dao.find("kept")).isNotNull()
        assertThat(dao.forBook("s", "42").map { it.remoteId }).containsExactly("1", "5")
    }

    @Test
    fun `new and changed server highlights still merge in`() = runBlocking<Unit> {
        val dao = FakeHighlightDao(row("h", remoteId = "1", note = "old"))

        syncGrimmoryAnnotations(
            dao,
            api("""[{"id":1,"note":"from the web","color":"#FB923C"},{"id":2,"text":"added on the web"}]"""),
            Mutex(),
            server,
            "42",
        )

        assertThat(dao.find("h")!!.note).isEqualTo("from the web")
        assertThat(dao.forBook("s", "42").first { it.remoteId == "2" }.text).isEqualTo("added on the web")
    }

    private fun api(body: String): AnnotationApi = api(MockEngine { request ->
        assertThat(request.url.encodedPath).isEqualTo("/api/v1/annotations/book/42")
        respond(body, HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json"))
    })

    private fun api(engine: MockEngine): AnnotationApi = AnnotationApi(
        HttpClient(engine) {
            expectSuccess = true
            install(ContentNegotiation) { json(json) }
        },
    )

    private fun row(id: String, remoteId: String?, dirty: Boolean = false, note: String? = null) = HighlightEntity(
        id = id, serverId = "s", bookId = "42", locatorJson = "{}", progression = 0.0,
        text = "text", note = note, color = "YELLOW", chapterTitle = null,
        createdAt = 1, updatedAt = 1, remoteId = remoteId, dirty = dirty,
    )
}

package net.dexxicon.reader.core.data

import com.google.common.truth.Truth.assertThat
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.toByteArray
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.plugins.ResponseException
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import io.ktor.serialization.kotlinx.json.json
import java.util.Collections
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import net.dexxicon.reader.core.database.dao.HighlightDao
import net.dexxicon.reader.core.database.entity.HighlightEntity
import net.dexxicon.reader.core.model.HighlightColor
import net.dexxicon.reader.core.model.Server
import net.dexxicon.reader.core.model.ServerType
import net.dexxicon.reader.core.serverapi.annotation.AnnotationApi
import org.junit.Test

class BookOrbitAnnotationPushTest {
    private val server = Server("s", "BookOrbit", "https://example.test", type = ServerType.BOOKORBIT)
    private val json = Json { ignoreUnknownKeys = true; explicitNulls = false }

    @Test
    fun `file identity must be an acquisition from the same BookOrbit server`() {
        assertThat(bookOrbitFileId(server, "https://example.test/api/v1/books/files/99/serve?token=x")).isEqualTo(99L)
        assertThat(bookOrbitFileId(server, "https://other.test/api/v1/books/files/99/serve")).isNull()
        assertThat(bookOrbitFileId(server, "https://example.test/api/v1/books/files/99/other")).isNull()
        assertThat(bookOrbitFileId(server, "file:///books/book.epub")).isNull()
    }

    @Test
    fun `clearing a note sends explicit null without changing color or style`() = runBlocking {
        val dao = FakeHighlightDao(row(note = null, pendingNote = true))
        var body = ""
        val api = api(MockEngine { request ->
            assertThat(request.method).isEqualTo(HttpMethod.Patch)
            assertThat(request.url.encodedPath).isEqualTo("/api/v1/books/42/annotations/123")
            body = request.body.toByteArray().decodeToString()
            respond("{}", HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json"))
        })

        BookOrbitAnnotationPush(dao, api, Mutex()).push(server)

        assertThat(json.parseToJsonElement(body).toString()).isEqualTo("""{"note":null}""")
        assertThat(dao.find("h")!!.dirty).isFalse()
        assertThat(dao.find("h")!!.pendingNote).isFalse()
    }

    @Test
    fun `an edit made while a request is in flight remains pending`() = runBlocking {
        val dao = FakeHighlightDao(row(note = "first", pendingNote = true))
        val api = api(MockEngine {
            dao.upsert(dao.find("h")!!.copy(note = "newer", pendingNote = true, dirty = true))
            respond("{}", HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json"))
        })

        BookOrbitAnnotationPush(dao, api, Mutex()).push(server)

        assertThat(dao.find("h")!!.note).isEqualTo("newer")
        assertThat(dao.find("h")!!.pendingNote).isTrue()
        assertThat(dao.find("h")!!.dirty).isTrue()
    }

    @Test
    fun `color edits do not overwrite remote note or style`() = runBlocking {
        val dao = FakeHighlightDao(row().copy(color = "BLUE", pendingColor = true))
        var body = ""
        val api = api(MockEngine { request ->
            body = request.body.toByteArray().decodeToString()
            respond("{}", HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json"))
        })

        BookOrbitAnnotationPush(dao, api, Mutex()).push(server)

        assertThat(json.parseToJsonElement(body).toString())
            .isEqualTo("""{"color":"${HighlightColor.BLUE.serverHex}"}""")
        assertThat(dao.find("h")!!.dirty).isFalse()
    }

    @Test
    fun `style edits only patch style and retain concurrent edits`() = runBlocking {
        val dao = FakeHighlightDao(row().copy(style = "underline", pendingStyle = true))
        var body = ""
        val api = api(MockEngine { request ->
            body = request.body.toByteArray().decodeToString()
            dao.upsert(dao.find("h")!!.copy(style = "squiggly", pendingStyle = true))
            respond("{}", HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json"))
        })

        BookOrbitAnnotationPush(dao, api, Mutex()).push(server)

        assertThat(json.parseToJsonElement(body).toString()).isEqualTo("""{"style":"underline"}""")
        assertThat(dao.find("h")!!.style).isEqualTo("squiggly")
        assertThat(dao.find("h")!!.pendingStyle).isTrue()
        assertThat(dao.find("h")!!.dirty).isTrue()
    }

    @Test
    fun `remote styles merge unless a local style edit is pending`() = runBlocking {
        val dao = FakeHighlightDao(row().copy(style = "underline", pendingStyle = true))
        val api = api(MockEngine {
            respond("""[{"id":123,"style":"squiggly","color":"#FB923C"}]""",
                HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json"))
        })
        syncBookOrbitAnnotations(dao, api, Mutex(), server, "42")
        assertThat(dao.find("h")!!.style).isEqualTo("underline")
        assertThat(dao.find("h")!!.color).isEqualTo("ORANGE")
        dao.upsert(dao.find("h")!!.copy(pendingStyle = false, dirty = false))
        syncBookOrbitAnnotations(dao, api, Mutex(), server, "42")
        assertThat(dao.find("h")!!.style).isEqualTo("squiggly")
    }

    @Test
    fun `new styles are sent on create and concurrent style changes remain pending`() = runBlocking {
        val dao = FakeHighlightDao(newRow().copy(style = "underline"))
        var body = ""
        val api = api(MockEngine { request ->
            if (request.method == HttpMethod.Get) {
                respond("[]", HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json"))
            } else {
                body = request.body.toByteArray().decodeToString()
                dao.upsert(dao.find("h")!!.copy(style = "invert", pendingStyle = true))
                respond("""{"id":456}""", HttpStatusCode.Created, headersOf(HttpHeaders.ContentType, "application/json"))
            }
        })
        BookOrbitAnnotationPush(dao, api, Mutex()).push(server)
        assertThat(body).contains(""""style":"underline"""")
        assertThat(dao.find("h")!!.pendingStyle).isTrue()
        assertThat(dao.find("h")!!.dirty).isTrue()
    }

    @Test
    fun `an older unclassified edit uploads its note and color once`() = runBlocking {
        val dao = FakeHighlightDao(row(note = "local").copy(color = "ORANGE", pendingUnclassified = true))
        val bodies: MutableList<String> = Collections.synchronizedList(mutableListOf())
        val api = api(MockEngine { request ->
            assertThat(request.method).isEqualTo(HttpMethod.Patch)
            bodies += request.body.toByteArray().decodeToString()
            respond("{}", HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json"))
        })
        val push = BookOrbitAnnotationPush(dao, api, Mutex())

        push.push(server)
        push.push(server)

        assertThat(bodies).hasSize(1)
        assertThat(json.parseToJsonElement(bodies.single()).toString())
            .isEqualTo("""{"note":"local","color":"#FB923C"}""")
        assertThat(dao.find("h")!!.pendingUnclassified).isFalse()
        assertThat(dao.find("h")!!.dirty).isFalse()
    }

    @Test
    fun `an edit made during an unclassified upload stays pending`() = runBlocking {
        val dao = FakeHighlightDao(row(note = "local").copy(pendingUnclassified = true))
        val api = api(MockEngine {
            dao.upsert(dao.find("h")!!.copy(note = "newer", pendingNote = true, dirty = true))
            respond("{}", HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json"))
        })

        BookOrbitAnnotationPush(dao, api, Mutex()).push(server)

        assertThat(dao.find("h")!!.note).isEqualTo("newer")
        assertThat(dao.find("h")!!.pendingNote).isTrue()
        assertThat(dao.find("h")!!.dirty).isTrue()
    }

    @Test
    fun `successful remote deletion removes the local tombstone`() = runBlocking {
        val dao = FakeHighlightDao(row().copy(deleted = true))
        val api = api(MockEngine { request ->
            assertThat(request.method).isEqualTo(HttpMethod.Delete)
            respond("", HttpStatusCode.NoContent)
        })

        BookOrbitAnnotationPush(dao, api, Mutex()).push(server)

        assertThat(dao.find("h")).isNull()
    }

    @Test
    fun `failed note update stays pending and is retried`() = runBlocking {
        val dao = FakeHighlightDao(row(pendingNote = true))
        var calls = 0
        val warnings = mutableListOf<String>()
        val api = api(MockEngine {
            calls++
            respond("{}", if (calls == 1) HttpStatusCode.ServiceUnavailable else HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json"))
        })
        val push = BookOrbitAnnotationPush(dao, api, Mutex(), warnings::add)

        push.push(server)
        assertThat(dao.find("h")!!.pendingNote).isTrue()
        assertThat(dao.find("h")!!.dirty).isTrue()
        assertThat(warnings.single()).contains("503")

        push.push(server)
        assertThat(dao.find("h")!!.dirty).isFalse()
        assertThat(calls).isEqualTo(2)
    }

    @Test
    fun `failed deletion keeps its tombstone`() = runBlocking {
        val dao = FakeHighlightDao(row().copy(deleted = true))
        val warnings = mutableListOf<String>()
        val api = api(MockEngine { respond("{}", HttpStatusCode.ServiceUnavailable) })

        BookOrbitAnnotationPush(dao, api, Mutex(), warnings::add).push(server)

        assertThat(dao.find("h")!!.deleted).isTrue()
        assertThat(warnings.single()).contains("503")
    }

    @Test
    fun `local highlights without remote ids are not uploaded or marked clean`() = runBlocking {
        val dao = FakeHighlightDao(
            row().copy(id = "no-position", remoteId = null, bookOrbitFileId = 99),
            row().copy(id = "no-file", remoteId = null, cfi = "epubcfi(/6/2!/4,/1:0,/1:4)"),
        )
        val api = api(MockEngine { error("A positionless highlight must not be uploaded") })

        BookOrbitAnnotationPush(dao, api, Mutex()).push(server)

        assertThat(dao.find("no-position")!!.dirty).isTrue()
        assertThat(dao.find("no-file")!!.dirty).isTrue()
    }

    @Test
    fun `new highlight uploads its exact range and file identity`() = runBlocking {
        val dao = FakeHighlightDao(newRow())
        var body = ""
        val api = api(MockEngine { request ->
            if (request.method == HttpMethod.Get) {
                respond("[]", HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json"))
            } else {
                assertThat(request.method).isEqualTo(HttpMethod.Post)
                assertThat(request.url.encodedPath).isEqualTo("/api/v1/books/42/annotations")
                body = request.body.toByteArray().decodeToString()
                respond("""{"id":456}""", HttpStatusCode.Created, headersOf(HttpHeaders.ContentType, "application/json"))
            }
        })

        BookOrbitAnnotationPush(dao, api, Mutex()).push(server)

        val payload = json.parseToJsonElement(body).toString()
        assertThat(payload).contains(""""cfi":"epubcfi(/6/4!/4/2,/1:1,/1:5)"""")
        assertThat(payload).contains(""""bookFileId":99""")
        assertThat(payload).contains(""""text":"text"""")
        assertThat(payload).contains(""""note":"note"""")
        assertThat(payload).contains(""""color":"${HighlightColor.YELLOW.serverHex}"""")
        assertThat(dao.find("h")!!.remoteId).isEqualTo("456")
        assertThat(dao.find("h")!!.dirty).isFalse()
        assertThat(dao.find("h")!!.bookOrbitCreatePending).isFalse()
    }

    @Test
    fun `an uncertain creation is not automatically repeated`() = runBlocking {
        val dao = FakeHighlightDao(newRow())
        var posts = 0
        val warnings = mutableListOf<String>()
        val api = api(MockEngine { request ->
            if (request.method == HttpMethod.Get) {
                respond("[]", HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json"))
            } else {
                posts++
                respond("{}", HttpStatusCode.ServiceUnavailable)
            }
        })
        val push = BookOrbitAnnotationPush(dao, api, Mutex(), warnings::add)

        push.push(server)
        push.push(server)

        assertThat(posts).isEqualTo(1)
        assertThat(dao.find("h")!!.bookOrbitCreatePending).isTrue()
        assertThat(dao.find("h")!!.dirty).isTrue()
        assertThat(warnings.single()).contains("503")
    }

    @Test
    fun `a malformed create response stays ambiguous and is not retried`() = runBlocking {
        val dao = FakeHighlightDao(newRow())
        var posts = 0
        val warnings = mutableListOf<String>()
        val api = api(MockEngine { request ->
            if (request.method == HttpMethod.Get) {
                respond("[]", HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json"))
            } else {
                posts++
                respond("not json", HttpStatusCode.Created, headersOf(HttpHeaders.ContentType, "application/json"))
            }
        })
        val push = BookOrbitAnnotationPush(dao, api, Mutex(), warnings::add)

        push.push(server)
        push.push(server)

        assertThat(posts).isEqualTo(1)
        assertThat(dao.find("h")!!.bookOrbitCreatePending).isTrue()
        assertThat(warnings.single()).contains("could not be read")
    }

    @Test
    fun `cancellation after sending remains ambiguous across a new push instance`() = runBlocking {
        val dao = FakeHighlightDao(newRow())
        var posts = 0
        val api = api(MockEngine { request ->
            if (request.method == HttpMethod.Get) {
                respond("[]", HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json"))
            } else {
                posts++
                throw CancellationException("request interrupted")
            }
        })
        try {
            BookOrbitAnnotationPush(dao, api, Mutex()).push(server)
            error("Expected cancellation")
        } catch (_: CancellationException) {
            // The persisted attempt must survive cancellation and a new process.
        }
        BookOrbitAnnotationPush(dao, api, Mutex()).push(server)
        assertThat(posts).isEqualTo(1)
        assertThat(dao.find("h")!!.bookOrbitCreatePending).isTrue()
    }

    @Test
    fun `an offline preflight leaves a new highlight eligible for retry`() = runBlocking {
        val dao = FakeHighlightDao(newRow())
        var offline = true
        val api = api(MockEngine { request ->
            when {
                offline -> respond("{}", HttpStatusCode.ServiceUnavailable)
                request.method == HttpMethod.Get -> respond("[]", HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json"))
                else -> respond("""{"id":456}""", HttpStatusCode.Created, headersOf(HttpHeaders.ContentType, "application/json"))
            }
        })
        val push = BookOrbitAnnotationPush(dao, api, Mutex()) {}

        push.push(server)
        assertThat(dao.find("h")!!.bookOrbitCreatePending).isFalse()
        offline = false
        push.push(server)
        assertThat(dao.find("h")!!.remoteId).isEqualTo("456")
    }

    @Test
    fun `an edit made during creation remains pending after acknowledgement`() = runBlocking {
        val dao = FakeHighlightDao(newRow())
        val api = api(MockEngine { request ->
            if (request.method == HttpMethod.Get) {
                respond("[]", HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json"))
            } else {
                dao.upsert(dao.find("h")!!.copy(note = "newer", pendingNote = true))
                respond("""{"id":456}""", HttpStatusCode.Created, headersOf(HttpHeaders.ContentType, "application/json"))
            }
        })

        BookOrbitAnnotationPush(dao, api, Mutex()).push(server)

        assertThat(dao.find("h")!!.remoteId).isEqualTo("456")
        assertThat(dao.find("h")!!.note).isEqualTo("newer")
        assertThat(dao.find("h")!!.pendingNote).isTrue()
        assertThat(dao.find("h")!!.dirty).isTrue()
    }

    @Test
    fun `complete snapshot reconciles remote deletions without discarding local edits`() = runBlocking {
        val dao = FakeHighlightDao(
            row().copy(id = "removed", remoteId = "1", dirty = false),
            row().copy(id = "edited", remoteId = "2", pendingNote = true),
            row().copy(id = "deleted", remoteId = "3", deleted = true),
            row().copy(id = "local", remoteId = null),
            row().copy(id = "other", serverId = "other", remoteId = "4", dirty = false),
        )
        val api = api(MockEngine { request ->
            assertThat(request.url.encodedPath).isEqualTo("/api/v1/books/42/annotations")
            assertThat(request.url.parameters.isEmpty()).isTrue()
            respond("[]", HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json"))
        })

        syncBookOrbitAnnotations(dao, api, Mutex(), server, "42")

        assertThat(dao.find("removed")).isNull()
        assertThat(dao.find("deleted")).isNull()
        assertThat(dao.find("edited")!!.pendingNote).isTrue()
        assertThat(dao.find("local")).isNotNull()
        assertThat(dao.find("other")).isNotNull()
    }

    @Test
    fun `a pull merges remote fields without overwriting a pending note`() = runBlocking {
        val dao = FakeHighlightDao(row(note = "local note", pendingNote = true))
        val api = api(MockEngine {
            respond(
                """[{"id":123,"note":"remote note","color":"${HighlightColor.BLUE.serverHex}"}]""",
                HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json"),
            )
        })

        syncBookOrbitAnnotations(dao, api, Mutex(), server, "42")

        assertThat(dao.find("h")!!.note).isEqualTo("local note")
        assertThat(dao.find("h")!!.color).isEqualTo("BLUE")
        assertThat(dao.find("h")!!.pendingNote).isTrue()
    }

    @Test
    fun `a pull preserves both fields of an unclassified edit`() = runBlocking {
        val dao = FakeHighlightDao(row(note = "local").copy(pendingUnclassified = true))
        val api = api(MockEngine {
            respond(
                """[{"id":123,"note":"remote","color":"${HighlightColor.BLUE.serverHex}"}]""",
                HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json"),
            )
        })

        syncBookOrbitAnnotations(dao, api, Mutex(), server, "42")

        assertThat(dao.find("h")!!.note).isEqualTo("local")
        assertThat(dao.find("h")!!.color).isEqualTo("YELLOW")
        assertThat(dao.find("h")!!.dirty).isTrue()
    }

    @Test
    fun `an edit made during a pull survives a remote deletion`() = runBlocking {
        val dao = FakeHighlightDao(row().copy(dirty = false))
        val mutex = Mutex()
        val api = api(MockEngine {
            mutex.withLock { dao.upsert(dao.find("h")!!.copy(note = "new", dirty = true, pendingNote = true)) }
            respond("[]", HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json"))
        })

        syncBookOrbitAnnotations(dao, api, mutex, server, "42")

        assertThat(dao.find("h")!!.note).isEqualTo("new")
        assertThat(dao.find("h")!!.pendingNote).isTrue()
    }

    @Test
    fun `a deletion returning not found is cleared only after a successful absent snapshot`() = runBlocking {
        val dao = FakeHighlightDao(row().copy(deleted = true))
        val warnings = mutableListOf<String>()
        val api = api(MockEngine { request ->
            if (request.method == HttpMethod.Delete) {
                respond("{}", HttpStatusCode.NotFound)
            } else {
                respond("[]", HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json"))
            }
        })
        val mutex = Mutex()

        BookOrbitAnnotationPush(dao, api, mutex, warnings::add).push(server)
        assertThat(dao.find("h")!!.deleted).isTrue()
        syncBookOrbitAnnotations(dao, api, mutex, server, "42")
        assertThat(dao.find("h")).isNull()
        assertThat(warnings.single()).contains("404")
    }

    @Test
    fun `a failed or invalid snapshot does not remove local highlights`() = runBlocking {
        val dao = FakeHighlightDao(row().copy(dirty = false))
        val replies = listOf(
            HttpStatusCode.ServiceUnavailable to "[]",
            HttpStatusCode.OK to """[{"text":"missing id"}]""",
            HttpStatusCode.OK to """[{"id":0}]""",
            HttpStatusCode.OK to """[{"id":1},{"id":1}]""",
        )
        var call = 0
        val api = api(MockEngine {
            val (status, body) = replies[call++]
            respond(body, status, headersOf(HttpHeaders.ContentType, "application/json"))
        })

        assertThat(runCatching { syncBookOrbitAnnotations(dao, api, Mutex(), server, "42") }.exceptionOrNull())
            .isInstanceOf(ResponseException::class.java)
        repeat(3) {
            assertThat(runCatching { syncBookOrbitAnnotations(dao, api, Mutex(), server, "42") }.exceptionOrNull())
                .isInstanceOf(IllegalArgumentException::class.java)
        }
        assertThat(dao.find("h")).isNotNull()
    }

    @Test
    fun `the complete response imports more than one page of annotations`() = runBlocking {
        val dao = FakeHighlightDao()
        val body = (1..105).joinToString(prefix = "[", postfix = "]") { """{"id":$it,"text":"highlight"}""" }
        val api = api(MockEngine {
            respond(body, HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json"))
        })

        syncBookOrbitAnnotations(dao, api, Mutex(), server, "42")

        assertThat(dao.forBook("s", "42")).hasSize(105)
    }

    private fun api(engine: MockEngine): AnnotationApi = AnnotationApi(
        HttpClient(engine) {
            expectSuccess = true
            install(ContentNegotiation) { json(json) }
        },
    )

    private fun row(note: String? = "note", pendingNote: Boolean = false) = HighlightEntity(
        id = "h", serverId = "s", bookId = "42", locatorJson = "{}", progression = 0.0,
        text = "text", note = note, color = "YELLOW", chapterTitle = null,
        createdAt = 1, updatedAt = 1, remoteId = "123", dirty = true, pendingNote = pendingNote,
    )

    private fun newRow() = row().copy(
        remoteId = null,
        cfi = "epubcfi(/6/4!/4/2,/1:1,/1:5)",
        bookOrbitFileId = 99,
    )
}

internal class FakeHighlightDao(vararg initial: HighlightEntity) : HighlightDao {
    private val rows = initial.associateBy { it.id }.toMutableMap()

    override fun observeForBook(serverId: String, bookId: String): Flow<List<HighlightEntity>> =
        flowOf(rows.values.filter { it.serverId == serverId && it.bookId == bookId && !it.deleted })

    override suspend fun forBook(serverId: String, bookId: String): List<HighlightEntity> =
        rows.values.filter { it.serverId == serverId && it.bookId == bookId && !it.deleted }

    override suspend fun forBookIncludingDeleted(serverId: String, bookId: String): List<HighlightEntity> =
        rows.values.filter { it.serverId == serverId && it.bookId == bookId }

    override suspend fun find(id: String): HighlightEntity? = rows[id]
    override suspend fun createdBetween(from: Long, to: Long): List<HighlightEntity> =
        rows.values.filter { !it.deleted && it.createdAt >= from && it.createdAt < to }
    override suspend fun pending(): List<HighlightEntity> = rows.values.filter { it.dirty || it.deleted }
    override suspend fun upsert(entity: HighlightEntity) { rows[entity.id] = entity }
    override suspend fun markDeleted(id: String, now: Long) {
        rows[id]?.let { rows[id] = it.copy(deleted = true, dirty = true, updatedAt = now) }
    }
    override suspend fun hardDelete(id: String) { rows.remove(id) }
    override suspend fun deleteForServer(serverId: String) { rows.entries.removeAll { it.value.serverId == serverId } }
    override suspend fun deleteOrphaned() = Unit
    override suspend fun allKept(): List<HighlightEntity> = rows.values.filter { !it.deleted }
    override suspend fun deleteAll() { rows.clear() }
    override suspend fun bookCounts(): List<net.dexxicon.reader.core.database.dao.HighlightBookCount> =
        rows.values.filter { !it.deleted }.groupBy { it.serverId to it.bookId }.map { (k, v) ->
            net.dexxicon.reader.core.database.dao.HighlightBookCount(k.first, k.second, v.size, v.count { !it.note.isNullOrBlank() })
        }
}

package net.dexxicon.reader.core.data

import com.google.common.truth.Truth.assertThat
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.toByteArray
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import io.ktor.serialization.kotlinx.json.json
import java.lang.reflect.Proxy
import java.security.Provider
import java.security.Security
import java.util.Collections
import kotlin.coroutines.Continuation
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import net.dexxicon.reader.core.data.auth.TokenManager
import net.dexxicon.reader.core.data.download.DownloadRepository
import net.dexxicon.reader.core.database.dao.BookmarkDao
import net.dexxicon.reader.core.database.dao.HighlightDao
import net.dexxicon.reader.core.database.dao.ReadingProgressDao
import net.dexxicon.reader.core.database.dao.SavedWordDao
import net.dexxicon.reader.core.database.dao.ServerDao
import net.dexxicon.reader.core.database.entity.BookmarkEntity
import net.dexxicon.reader.core.database.entity.ServerEntity
import net.dexxicon.reader.core.model.AuthMode
import net.dexxicon.reader.core.model.ContentFormat
import net.dexxicon.reader.core.model.FormatCopy
import net.dexxicon.reader.core.model.Server
import net.dexxicon.reader.core.model.ServerType
import net.dexxicon.reader.core.security.CredentialStore
import net.dexxicon.reader.core.security.CryptoStore
import net.dexxicon.reader.core.serverapi.auth.NativeAuthApi
import net.dexxicon.reader.core.serverapi.auth.NativeAuthClient
import net.dexxicon.reader.core.serverapi.bookmark.BookOrbitBookFile
import net.dexxicon.reader.core.serverapi.bookmark.BookOrbitBookFiles
import net.dexxicon.reader.core.serverapi.bookmark.BookmarkApi
import net.dexxicon.reader.core.serverapi.user.NativeUserApi
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** issue #785 — PDF bookmarks as BookOrbit 3.13.0 page bookmarks. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class BookOrbitPageBookmarksTest {

    // ---- Mapping ----

    @Test
    fun `a PDF bookmark's page comes from its locator, nothing else has one`() {
        assertThat(pdfPageOf(pdf(12))).isEqualTo(12)
        assertThat(pdfPageOf("""{"href":"ch1.xhtml","type":"application/xhtml+xml","locations":{"position":12}}""")).isNull()
        assertThat(pdfPageOf("""{"href":"sync","type":"application/pdf","locations":{}}""")).isNull()
        assertThat(pdfPageOf("{}")).isNull()
        assertThat(pdfPageOf("not json")).isNull()
    }

    @Test
    fun `a server page bookmark opens at its page, one-based`() {
        val locator = Json.parseToJsonElement(pageBookmarkLocator(pageIndex = 4, pageCount = 10)).jsonObject
        assertThat(locator["href"]!!.jsonPrimitive.content).isEqualTo("sync")
        assertThat(pdfPageOf(locator.toString())).isEqualTo(5)
        assertThat(locator["locations"]!!.jsonObject["totalProgression"]!!.jsonPrimitive.content).isEqualTo("0.4")
        // The page a locator names round-trips to the same zero-based page.
        assertThat(pdfPageOf(pageBookmarkLocator(0, null))!! - 1).isEqualTo(0)
        // A server page locator is never taken for one saved before Readium 3.4.0.
        assertThat(isLegacyPdfiumLocator(locator.toString())).isFalse()
    }

    @Test
    fun `an untitled page bookmark is called by its page`() {
        assertThat(pageBookmarkTitle(null, 0)).isEqualTo("Page 1")
        assertThat(pageBookmarkTitle("  ", 8)).isEqualTo("Page 9")
        assertThat(pageBookmarkTitle("Map of the coast", 8)).isEqualTo("Map of the coast")
    }

    @Test
    fun `the book's PDF is its primary PDF file, else its first`() {
        val primary = BookOrbitBookFiles(
            pageCount = 300,
            files = listOf(
                BookOrbitBookFile(1, "pdf", "alternative"),
                BookOrbitBookFile(2, "PDF", "primary"),
            ),
        )
        assertThat(pdfFileOf(primary)).isEqualTo(PdfFile(2, 300))
        assertThat(pdfFileOf(BookOrbitBookFiles(files = listOf(BookOrbitBookFile(3, "epub", "primary"), BookOrbitBookFile(4, "pdf")))))
            .isEqualTo(PdfFile(4, null))
        assertThat(pdfFileOf(BookOrbitBookFiles(files = listOf(BookOrbitBookFile(3, "epub", "primary"))))).isNull()
    }

    // ---- Sync ----

    @Test
    fun `a new PDF bookmark is made a page bookmark of the opened PDF`() = runBlocking<Unit> {
        val mock = MockBookOrbit()
        val repo = repository(mock)

        repo.add("s", "42", pdf(12), 0.11, "Page 12")

        assertThat(mock.created).hasSize(1)
        assertThat(mock.created.single()).isEqualTo("""{"page":11,"bookFileId":9,"title":"Page 12"}""")
        assertThat(dao.forBook("s", "42").single().remoteId).isEqualTo("500")
        assertThat(dao.forBook("s", "42").single().dirty).isFalse()
    }

    @Test
    fun `an EPUB bookmark keeps the packed cfi`() = runBlocking<Unit> {
        val mock = MockBookOrbit()
        repository(mock).add("s", "42", EPUB, 0.3, "Chapter 2")

        assertThat(mock.created.single()).contains("\"cfi\"")
        assertThat(mock.created.single()).doesNotContain("\"page\"")
    }

    @Test
    fun `an older BookOrbit server keeps the packed cfi for PDFs`() = runBlocking<Unit> {
        val mock = MockBookOrbit(features = null)
        val repo = repository(mock)

        repo.add("s", "42", pdf(12), 0.11, "Page 12")
        repo.syncFromServer("s", "42")

        assertThat(mock.created.single()).contains("\"cfi\"")
        assertThat(mock.requests).doesNotContain("GET /api/v1/books/42/bookmarks?kind=page")
        assertThat(mock.deleted).isEmpty()
    }

    @Test
    fun `a Grimmory server keeps the packed cfi for PDFs`() = runBlocking<Unit> {
        val mock = MockBookOrbit()
        repository(mock, type = ServerType.GRIMMORY).add("s", "42", pdf(12), 0.11, "Page 12")

        assertThat(mock.requests).containsExactly("POST /api/v1/bookmarks")
    }

    @Test
    fun `the feature is asked once per server`() = runBlocking<Unit> {
        val mock = MockBookOrbit()
        val repo = repository(mock)
        repo.add("s", "42", pdf(1), 0.0, "Page 1")
        repo.add("s", "42", pdf(2), 0.01, "Page 2")
        repo.syncFromServer("s", "42")

        assertThat(mock.requests.count { it == "GET /api/v1/app-info" }).isEqualTo(1)
        assertThat(mock.requests.count { it == "GET /api/v1/books/42" }).isEqualTo(1)
    }

    @Test
    fun `page bookmarks from the web reader come in, deduped by page`() = runBlocking<Unit> {
        val mock = MockBookOrbit(pageMarks = mutableListOf(page(70, 4, "Map"), page(71, 11, ""), page(72, 2, null)))
        dao.upsert(entity("mine", pdf(12), remoteId = null, dirty = true)) // unsent: page 12 = index 11
        val repo = repository(mock, failCreates = true)

        repo.syncFromServer("s", "42")

        val rows = dao.forBook("s", "42").associateBy { pdfPageOf(it.locatorJson) }
        assertThat(rows.keys).containsExactly(5, 12, 3)
        assertThat(rows[5]!!.title).isEqualTo("Map")
        assertThat(rows[5]!!.remoteId).isEqualTo("70")
        assertThat(rows[3]!!.title).isEqualTo("Page 3")
        // The local page-12 bookmark is linked to the server's, not doubled.
        assertThat(rows[12]!!.id).isEqualTo("mine")
        assertThat(rows[12]!!.remoteId).isEqualTo("71")
        assertThat(rows[12]!!.dirty).isFalse()
    }

    @Test
    fun `each format of a book takes only its own bookmarks, from the book's own address`() = runBlocking<Unit> {
        // issue #932
        val mock = MockBookOrbit(
            cfiMarks = mutableListOf(cfiMark(11, EPUB, "Chapter 2")),
            pageMarks = mutableListOf(page(70, 4, "Map")),
        )
        val repo = repository(mock)
        val epub = FormatCopy.idOf("42", ContentFormat.EPUB)

        repo.syncFromServer("s", epub, ContentFormat.EPUB)
        repo.syncFromServer("s", "42", ContentFormat.PDF)

        assertThat(dao.forBook("s", epub).map { it.remoteId }).containsExactly("11")
        assertThat(dao.forBook("s", "42").map { it.remoteId }).containsExactly("70")

        repo.add("s", epub, EPUB, 0.3, "Chapter 2")
        assertThat(mock.requests).contains("POST /api/v1/books/42/bookmarks")
        assertThat(mock.requests.filter { "~" in it }).isEmpty()
    }

    @Test
    fun `old packed-cfi PDF bookmarks are moved once`() = runBlocking<Unit> {
        val mock = MockBookOrbit(cfiMarks = mutableListOf(cfiMark(10, pdf(7), "Page 7"), cfiMark(11, EPUB, "Chapter 2")))
        dao.upsert(entity("pdf", pdf(7), remoteId = "10", title = "Page 7"))
        dao.upsert(entity("epub", EPUB, remoteId = "11"))
        val repo = repository(mock)

        repo.syncFromServer("s", "42")

        assertThat(mock.created).containsExactly("""{"page":6,"bookFileId":9,"title":"Page 7"}""")
        assertThat(mock.deleted).containsExactly("10")
        assertThat(dao.find("pdf")!!.remoteId).isEqualTo("500")
        assertThat(dao.find("epub")!!.remoteId).isEqualTo("11")

        // Once: the next sync finds nothing to move.
        repo.syncFromServer("s", "42")
        assertThat(mock.created).hasSize(1)
        assertThat(mock.deleted).hasSize(1)
        assertThat(dao.forBook("s", "42")).hasSize(2)
    }

    @Test
    fun `a move whose old copy was left behind is finished`() = runBlocking<Unit> {
        // The page bookmark was made, but the old one wasn't removed.
        val mock = MockBookOrbit(
            cfiMarks = mutableListOf(cfiMark(10, pdf(7), "Page 7")),
            pageMarks = mutableListOf(page(80, 6, "Page 7")),
        )
        dao.upsert(entity("pdf", pdf(7), remoteId = "10"))
        val repo = repository(mock)

        repo.syncFromServer("s", "42")

        assertThat(mock.created).isEmpty()
        assertThat(mock.deleted).containsExactly("10")
        assertThat(dao.forBook("s", "42").single().remoteId).isEqualTo("80")
    }

    @Test
    fun `another device's old copy of a page here is removed, not added`() = runBlocking<Unit> {
        val mock = MockBookOrbit(
            cfiMarks = mutableListOf(cfiMark(10, pdf(7), "Page 7")),
            pageMarks = mutableListOf(page(80, 6, "Page 7")),
        )
        dao.upsert(entity("pdf", pdf(7), remoteId = "80"))
        val repo = repository(mock)

        repo.syncFromServer("s", "42")

        assertThat(mock.deleted).containsExactly("10")
        assertThat(dao.forBook("s", "42").single().remoteId).isEqualTo("80")
    }

    @Test
    fun `an Android bookmark still a page high isn't moved until it's corrected`() = runBlocking<Unit> {
        val legacy = """{"href":"/book.pdf","type":"application/pdf","locations":{"position":8}}"""
        val mock = MockBookOrbit(cfiMarks = mutableListOf(cfiMark(10, legacy, "Page 8")))
        dao.upsert(entity("pdf", legacy, remoteId = "10"))

        repository(mock, legacyLocators = true).syncFromServer("s", "42")

        assertThat(mock.created).isEmpty()
        assertThat(mock.deleted).isEmpty()
        assertThat(dao.find("pdf")!!.remoteId).isEqualTo("10")
    }

    @Test
    fun `a refused page bookmark falls back to the packed cfi`() = runBlocking<Unit> {
        val mock = MockBookOrbit(refusePages = true)
        repository(mock).add("s", "42", pdf(12), 0.11, "Page 12")

        assertThat(mock.created.last()).contains("\"cfi\"")
        assertThat(dao.forBook("s", "42").single().remoteId).isEqualTo("500")
    }

    // ---- Fakes ----

    private val dao = FakeBookmarkDao()

    private fun repository(
        mock: MockBookOrbit,
        type: ServerType = ServerType.BOOKORBIT,
        failCreates: Boolean = false,
        legacyLocators: Boolean = false,
    ): BookmarkRepository {
        mock.failCreates = failCreates
        val server = Server("s", "BookOrbit", "https://example.test", type = type, authMode = AuthMode.NATIVE)
        val client = HttpClient(MockEngine { mock.answer(this, it) }) {
            expectSuccess = true
            install(ContentNegotiation) { json(Json { ignoreUnknownKeys = true; explicitNulls = false }) }
        }
        val servers = ServerRepository(
            serverDao = fake<ServerDao> { if (it == "findById") ServerEntity.fromDomain(server) else Unit },
            credentialStore = secrets,
            tokenManager = TokenManager(NativeAuthClient(NativeAuthApi(client)), secrets),
            nativeUserApi = NativeUserApi(client),
            io = Dispatchers.Unconfined,
            bookmarkDao = dao,
            highlightDao = fake<HighlightDao>(),
            readingProgressDao = fake<ReadingProgressDao>(),
            savedWordDao = fake<SavedWordDao>(),
            downloadRepository = fake<DownloadRepository>(),
        )
        return BookmarkRepository(dao, BookmarkApi(client), servers, Dispatchers.Unconfined, pdfLocatorsMayBeLegacy = legacyLocators)
    }

    private val secrets = run {
        Security.addProvider(object : Provider("AndroidKeyStore", 1.0, "") {
            init { put("KeyStore.AndroidKeyStore", "sun.security.pkcs12.PKCS12KeyStore") }
        })
        CredentialStore(RuntimeEnvironment.getApplication(), CryptoStore())
    }

    /** A BookOrbit 3.13.0 server's bookmark routes for book 42, whose PDF is file 9 of 100 pages. */
    private class MockBookOrbit(
        val features: List<String>? = listOf("pdf-page-bookmarks"),
        val cfiMarks: MutableList<String> = mutableListOf(),
        val pageMarks: MutableList<String> = mutableListOf(),
        val refusePages: Boolean = false,
    ) {
        val requests: MutableList<String> = Collections.synchronizedList(mutableListOf())
        val created: MutableList<String> = Collections.synchronizedList(mutableListOf())
        val deleted: MutableList<String> = Collections.synchronizedList(mutableListOf())
        var failCreates = false
        private var nextId = 500

        suspend fun answer(scope: io.ktor.client.engine.mock.MockRequestHandleScope, request: io.ktor.client.request.HttpRequestData) =
            with(scope) {
                val query = request.url.encodedQuery.takeIf { it.isNotEmpty() }?.let { "?$it" }.orEmpty()
                val path = request.url.encodedPath
                requests += "${request.method.value} $path$query"
                when {
                    path == "/api/v1/app-info" ->
                        if (features == null) respond("", HttpStatusCode.NotFound)
                        else ok("""{"version":"3.13.0","features":[${features.joinToString { "\"$it\"" }}]}""")
                    path == "/api/v1/books/42" && request.method == HttpMethod.Get ->
                        ok("""{"id":42,"pageCount":100,"files":[{"id":7,"format":"epub","role":"alternative"},{"id":9,"format":"pdf","role":"primary"}]}""")
                    path.endsWith("/bookmarks") && request.method == HttpMethod.Get ->
                        ok("[" + (if (query == "?kind=page") pageMarks else cfiMarks).joinToString(",") + "]")
                    request.method == HttpMethod.Post -> {
                        val body = request.body.toByteArray().decodeToString()
                        if (failCreates) return@with respond("", HttpStatusCode.ServiceUnavailable)
                        if (refusePages && "\"page\"" in body) return@with respond("""{"message":"not a PDF"}""", HttpStatusCode.BadRequest)
                        created += body
                        val id = nextId++
                        if ("\"page\"" in body) {
                            val index = Json.parseToJsonElement(body).jsonObject["page"]!!.jsonPrimitive.content.toInt()
                            pageMarks += page(id.toLong(), index, null)
                        } else {
                            cfiMarks += """{"id":$id,"cfi":"x"}"""
                        }
                        ok("""{"id":$id}""")
                    }
                    request.method == HttpMethod.Delete -> {
                        val id = path.substringAfterLast('/')
                        deleted += id
                        cfiMarks.removeAll { it.startsWith("{\"id\":$id,") }
                        respond("", HttpStatusCode.NoContent)
                    }
                    else -> respond("", HttpStatusCode.NotFound)
                }
            }

        private fun io.ktor.client.engine.mock.MockRequestHandleScope.ok(body: String) =
            respond(body, HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json"))
    }

    private class FakeBookmarkDao : BookmarkDao {
        private val rows = linkedMapOf<String, BookmarkEntity>()
        override suspend fun allKept() = rows.values.filter { !it.deleted }
        override suspend fun deleteAll() = rows.clear()
        override fun observeForBook(serverId: String, bookId: String): Flow<List<BookmarkEntity>> = flowOf(emptyList())
        override suspend fun forBook(serverId: String, bookId: String) =
            rows.values.filter { it.serverId == serverId && it.bookId == bookId && !it.deleted }.sortedBy { it.progression }
        override suspend fun find(id: String) = rows[id]
        override suspend fun pending() = rows.values.filter { it.dirty || it.deleted }
        override suspend fun upsert(entity: BookmarkEntity) { rows[entity.id] = entity }
        override suspend fun markDeleted(id: String) { rows[id]?.let { rows[id] = it.copy(deleted = true, dirty = true) } }
        override suspend fun hardDelete(id: String) { rows.remove(id) }
        override suspend fun deleteForServer(serverId: String) { rows.values.removeAll { it.serverId == serverId } }
        override suspend fun deleteOrphaned() = Unit
    }

    private inline fun <reified T> fake(crossinline answer: (String) -> Any? = { Unit }): T =
        Proxy.newProxyInstance(T::class.java.classLoader, arrayOf(T::class.java)) { _, method, args ->
            answer(method.name).takeIf { args?.lastOrNull() is Continuation<*> || method.returnType == Any::class.java }
        } as T

    private companion object {
        const val EPUB = """{"href":"ch2.xhtml","type":"application/xhtml+xml","locations":{"progression":0.5}}"""

        /** The locator Android's PDF reader saves (stamped) for 1-based [page]. */
        fun pdf(page: Int) =
            """{"href":"/book.pdf","type":"application/pdf","locations":{"position":$page,"totalProgression":${(page - 1) / 100.0},"dexxiconPdfiumFixed":true}}"""

        fun page(id: Long, index: Int, title: String?) =
            """{"id":$id,"bookId":42,"cfi":null,"title":${title?.let { "\"$it\"" } ?: "null"},"bookFileId":9,"pageIndex":$index}"""

        fun cfiMark(id: Long, locator: String, title: String) =
            """{"id":$id,"bookId":42,"cfi":${JsonPrimitive("""{"l":$locator,"p":0.1}""")},"title":"$title"}"""

        fun entity(id: String, locator: String, remoteId: String?, dirty: Boolean = false, title: String = "Page") = BookmarkEntity(
            id = id, serverId = "s", bookId = "42", locatorJson = locator, progression = 0.1, title = title,
            foreignCfi = null, createdAt = 0, remoteId = remoteId, dirty = dirty,
        )
    }
}

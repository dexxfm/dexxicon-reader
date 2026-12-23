package net.dexxicon.reader.core.data.sync

import com.google.common.truth.Truth.assertThat
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.request.HttpRequestData
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.TextContent
import io.ktor.http.headersOf
import io.ktor.serialization.kotlinx.json.json
import java.util.Collections
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import net.dexxicon.reader.core.model.AuthMode
import net.dexxicon.reader.core.model.ContentFormat
import net.dexxicon.reader.core.model.ReadingStatus
import net.dexxicon.reader.core.model.Server
import net.dexxicon.reader.core.model.ServerType
import net.dexxicon.reader.core.serverapi.browse.CodexApi
import net.dexxicon.reader.core.serverapi.browse.CodexBookmark
import net.dexxicon.reader.core.serverapi.browse.CodexBrowseSettings
import net.dexxicon.reader.core.serverapi.browse.CodexReaderBook
import org.junit.Test

/** issue #511 — what's read from and written to a Codex comic's bookmark. */
class CodexProgressTest {

    private fun reader(page: Int?, finished: Boolean?, maxPage: Int = 5) =
        CodexReaderBook(pk = 2, bookmark = CodexBookmark(page, finished), maxPage = maxPage)

    private fun json(text: String) = Json.parseToJsonElement(text).jsonObject

    @Test
    fun aBookmarkedPageIsThatPageCountedFromOne() {
        // Codex's page 2 of a six-page comic (pages 0-5) is the app's page 3 of 6.
        val progress = reader(page = 2, finished = false).toNativeProgress(ContentFormat.COMIC)!!

        assertThat(progress.page).isEqualTo(3)
        // issue #656 — at the start of page 3, as the app saves it: 2/6.
        assertThat(progress.percent).isEqualTo(2.0 / 6)
        assertThat(reader(page = 2, finished = false).toNativeProgress(ContentFormat.PDF)!!.page).isEqualTo(3)
    }

    @Test
    fun finishedIsTheWholeBookAndTheFirstPageSaysNothing() {
        assertThat(reader(page = 3, finished = true).toNativeProgress(ContentFormat.COMIC)!!.percent).isEqualTo(1.0)
        assertThat(reader(page = 0, finished = false).toNativeProgress(ContentFormat.COMIC)).isNull()
        assertThat(CodexReaderBook(pk = 2, bookmark = null, maxPage = 5).toNativeProgress(ContentFormat.COMIC)).isNull()
        // Codex doesn't clamp a page; the app does.
        assertThat(reader(page = 9, finished = false).toNativeProgress(ContentFormat.COMIC)!!.page).isEqualTo(6)
    }

    @Test
    fun aPageIsSentFromZeroAndTheEndFinishes() {
        assertThat(codexBookmark(0.5, "3")).isEqualTo(json("""{"page":2}"""))
        assertThat(codexBookmark(1.0, "6")).isEqualTo(json("""{"page":5,"finished":true}"""))
        assertThat(codexBookmark(0.996, null)).isEqualTo(json("""{"finished":true}"""))
        // Page 1 is a real 0%.
        assertThat(codexBookmark(0.0, "1")).isEqualTo(json("""{"page":0}"""))
        assertThat(codexBookmark(0.3, null)).isNull()
    }

    @Test
    fun theLastPageFinishesTheComic() {
        // A comic reader puts page 6 of 6 at 5/6 of the way through.
        assertThat(codexBookmark(5.0 / 6, "6", pageCount = 6)).isEqualTo(json("""{"page":5,"finished":true}"""))
        assertThat(codexBookmark(4.0 / 6, "5", pageCount = 6)).isEqualTo(json("""{"page":4}"""))
        // Without the page count the page alone goes.
        assertThat(codexBookmark(5.0 / 6, "6")).isEqualTo(json("""{"page":5}"""))
        // Marked unread on the last page still clears the finish.
        assertThat(codexBookmark(0.0, "6", pageCount = 6)).isEqualTo(json("""{"finished":false}"""))
    }

    @Test
    fun markedUnreadClearsTheFinishRatherThanSendingTheOldPage() {
        // The row keeps its last page beside the 0 (see pushKomga).
        assertThat(codexBookmark(0.0, "4")).isEqualTo(json("""{"finished":false}"""))
        assertThat(codexStatusBookmark(ReadingStatus.UNREAD)).isEqualTo(json("""{"finished":false}"""))
        assertThat(codexStatusBookmark(ReadingStatus.READ)).isEqualTo(json("""{"finished":true}"""))
        assertThat(codexStatusBookmark(ReadingStatus.READING)).isNull()
    }

    @Test
    fun onlyRememberedSearchesAndFiltersInUseNarrow() {
        val idle = CodexBrowseSettings(
            search = "",
            filters = json("""{"bookmark":"","genres":[],"matchAll":["genres"]}"""),
        )
        val (noClear, noRestore) = idle.narrowing()
        assertThat(noClear).isEmpty()
        assertThat(noRestore).isEmpty()

        val busy = CodexBrowseSettings(
            search = "orbit",
            filters = json("""{"bookmark":"UNREAD","genres":[3],"fileType":[],"matchAll":["genres"]}"""),
        )
        val (clear, restore) = busy.narrowing()
        assertThat(clear).isEqualTo(json("""{"search":"","filters":{"bookmark":"","genres":[]}}"""))
        assertThat(restore).isEqualTo(json("""{"search":"orbit","filters":{"bookmark":"UNREAD","genres":[3]}}"""))
    }

    private val server = Server(
        id = "c",
        displayName = "Codex",
        baseUrl = "https://codex.test",
        type = ServerType.CODEX,
        authMode = AuthMode.NATIVE,
    )

    private fun api(settings: String, requests: MutableList<HttpRequestData>): CodexApi {
        val engine = MockEngine { request ->
            requests += request
            val body = when {
                request.url.encodedPath.endsWith("/auth/csrf") -> """{"data":{"csrfToken":"tok"}}"""
                request.url.encodedPath.endsWith("/settings") && request.method == HttpMethod.Get -> """{"data":$settings}"""
                else -> """{"data":{}}"""
            }
            respond(body, HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json"))
        }
        return CodexApi(
            HttpClient(engine) {
                expectSuccess = true
                install(ContentNegotiation) { json(Json { ignoreUnknownKeys = true }) }
            },
        )
    }

    private fun HttpRequestData.json(): JsonObject = Json.parseToJsonElement((body as TextContent).text).jsonObject

    @Test
    fun aWriteSetsTheWebAppsSearchAsideAndPutsItBack() = runTest {
        val requests: MutableList<HttpRequestData> = Collections.synchronizedList(mutableListOf())
        val codex = api("""{"search":"orbit","filters":{"bookmark":""}}""", requests)

        codex.writeBookmark(server, "2", json("""{"page":2}"""))

        assertThat(requests.map { "${it.method.value} ${it.url.encodedPath}" }).containsExactly(
            "GET /api/v4/auth/csrf",
            "GET /api/v4/browse/comics/settings",
            "PATCH /api/v4/browse/comics/settings",
            "PATCH /api/v4/comics/2/bookmark",
            "PATCH /api/v4/browse/comics/settings",
        ).inOrder()
        assertThat(requests[2].json()).isEqualTo(json("""{"search":""}"""))
        assertThat(requests[3].json()).isEqualTo(json("""{"page":2}"""))
        assertThat(requests[4].json()).isEqualTo(json("""{"search":"orbit"}"""))
        // Every write carries Django's CSRF token and the server's own origin.
        requests.filter { it.method == HttpMethod.Patch }.forEach {
            assertThat(it.headers["X-CSRFToken"]).isEqualTo("tok")
            assertThat(it.headers[HttpHeaders.Origin]).isEqualTo("https://codex.test")
        }
    }

    @Test
    fun aWriteWithNothingRememberedIsJustTheWrite() = runTest {
        val requests: MutableList<HttpRequestData> = Collections.synchronizedList(mutableListOf())
        val codex = api("""{"search":"","filters":{"bookmark":"","genres":[]}}""", requests)

        codex.writeBookmark(server, "2", json("""{"finished":true}"""))

        assertThat(requests.map { "${it.method.value} ${it.url.encodedPath}" }).containsExactly(
            "GET /api/v4/auth/csrf",
            "GET /api/v4/browse/comics/settings",
            "PATCH /api/v4/comics/2/bookmark",
        ).inOrder()
    }
}

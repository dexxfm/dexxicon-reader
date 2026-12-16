package net.dexxicon.reader.core.data.catalog

import com.google.common.truth.Truth.assertThat
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.toByteArray
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import io.ktor.serialization.kotlinx.json.json
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import net.dexxicon.reader.core.common.Outcome
import net.dexxicon.reader.core.model.BookSort
import net.dexxicon.reader.core.model.ContentFormat
import net.dexxicon.reader.core.model.Server
import net.dexxicon.reader.core.model.ServerType
import net.dexxicon.reader.core.serverapi.browse.BookOrbitBrowseApi
import org.junit.Test

/**
 * BookOrbit's `POST /api/v1/books/query` validates `sort[].field` against its `SortField`
 * union and answers **HTTP 400** for anything else. "Sort by series" must therefore send
 * `series` (+ `seriesIndex`), never `seriesName` — that mistake shipped a broken series sort.
 */
class BookOrbitCatalogSourceTest {

    private val json = Json { ignoreUnknownKeys = true; isLenient = true; explicitNulls = false }
    private lateinit var lastRequestBody: String

    private fun sourceFor(response: String): BookOrbitCatalogSource {
        val engine = MockEngine { request ->
            lastRequestBody = request.body.toByteArray().decodeToString()
            respond(
                content = response,
                status = HttpStatusCode.OK,
                headers = headersOf(HttpHeaders.ContentType, "application/json"),
            )
        }
        val client = HttpClient(engine) {
            install(ContentNegotiation) { json(json) }
        }
        return BookOrbitCatalogSource(BookOrbitBrowseApi(client))
    }

    private fun testServer() = Server(
        id = "bo",
        displayName = "BookOrbit",
        baseUrl = "https://bookorbit.example.test",
        type = ServerType.BOOKORBIT,
    )

    private fun sortFieldsFor(sort: BookSort): List<String> = runBlocking {
        val source = sourceFor("""{"items":[],"total":0,"page":0,"size":50}""")
        val outcome = source.books(testServer(), shelfId = null, query = null, sort = sort, page = 0, pageSize = 50)
        assertThat(outcome).isInstanceOf(Outcome.Success::class.java)
        json.parseToJsonElement(lastRequestBody)
            .jsonObject.getValue("sort").jsonArray
            .map { it.jsonObject.getValue("field").jsonPrimitive.content }
    }

    @Test
    fun `series sort sends the fields BookOrbit accepts, not seriesName`() {
        val fields = sortFieldsFor(BookSort.SERIES)
        assertThat(fields).containsExactly("series", "seriesIndex").inOrder()
        assertThat(fields).doesNotContain("seriesName")
    }

    @Test
    fun `recent and title sorts send their own valid fields`() {
        assertThat(sortFieldsFor(BookSort.RECENT)).containsExactly("addedAt")
        assertThat(sortFieldsFor(BookSort.TITLE)).containsExactly("title")
    }

    /** issue #192 — the manifest route only exists on server 2.10+; [manifestJson] null means
     * it 404s, simulating a pre-2.10 server. */
    private fun detailSourceFor(bookJson: String, manifestJson: String?): BookOrbitCatalogSource {
        val engine = MockEngine { request ->
            if (request.url.encodedPath.contains("/manifest")) {
                if (manifestJson != null) {
                    respond(
                        content = manifestJson,
                        status = HttpStatusCode.OK,
                        headers = headersOf(HttpHeaders.ContentType, "application/json"),
                    )
                } else {
                    respond(
                        content = """{"message":"not found"}""",
                        status = HttpStatusCode.NotFound,
                        headers = headersOf(HttpHeaders.ContentType, "application/json"),
                    )
                }
            } else {
                respond(
                    content = bookJson,
                    status = HttpStatusCode.OK,
                    headers = headersOf(HttpHeaders.ContentType, "application/json"),
                )
            }
        }
        val client = HttpClient(engine) {
            expectSuccess = true
            install(ContentNegotiation) { json(json) }
        }
        return BookOrbitCatalogSource(BookOrbitBrowseApi(client))
    }

    private val audiobookJson = """
        {"id":42,"title":"A Book","files":[{"id":999,"format":"m4b","sizeBytes":12345}]}
    """.trimIndent()

    @Test
    fun `detail streams audiobooks from the 2_10+ manifest asset, not the deprecated file route`() = runBlocking {
        val manifestJson = """
            {"revision":"abc123","assets":[{"assetId":"aud_11111111-1111-1111-1111-111111111111","sequence":0}]}
        """.trimIndent()
        val source = detailSourceFor(audiobookJson, manifestJson)

        val outcome = source.detail(testServer(), "42")

        assertThat(outcome).isInstanceOf(Outcome.Success::class.java)
        val detail = (outcome as Outcome.Success).value
        assertThat(detail.summary.format).isEqualTo(ContentFormat.AUDIOBOOK)
        assertThat(detail.acquisitions).hasSize(1)
        assertThat(detail.acquisitions.single().href).isEqualTo(
            "https://bookorbit.example.test/api/v1/audiobooks/42/assets/aud_11111111-1111-1111-1111-111111111111/content",
        )
    }

    @Test
    fun `detail falls back to the deprecated file route when the manifest 404s (pre-2_10 server)`() = runBlocking {
        val source = detailSourceFor(audiobookJson, manifestJson = null)

        val outcome = source.detail(testServer(), "42")

        assertThat(outcome).isInstanceOf(Outcome.Success::class.java)
        val detail = (outcome as Outcome.Success).value
        assertThat(detail.acquisitions.single().href)
            .isEqualTo("https://bookorbit.example.test/api/v1/books/files/999/serve")
    }

    // ---- issue #640: a book made of several files ----

    private val multiFileBookJson = """
        {"id":42,"title":"A Book","audioMetadata":{"durationSeconds":95,"chapters":[]},
         "files":[{"id":1,"format":"mp3","role":"primary","filename":"01 Departure.mp3","sizeBytes":100,"durationSeconds":30},
                  {"id":2,"format":"mp3","filename":"02 Arrival.mp3","sizeBytes":200,"durationSeconds":65}]}
    """.trimIndent()

    private fun twoAssets(chapters: String = "[]", secondDuration: String = "65000") = """
        {"revision":"r","totalDurationMs":95000,"chapters":$chapters,"assets":[
          {"assetId":"aud_2","fileId":2,"sequence":1,"format":"mp3","durationMs":$secondDuration,"sizeBytes":200},
          {"assetId":"aud_1","fileId":1,"sequence":0,"format":"mp3","durationMs":30000,"sizeBytes":100}]}
    """.trimIndent()

    private fun detailOf(bookJson: String, manifestJson: String) = runBlocking {
        (detailSourceFor(bookJson, manifestJson).detail(testServer(), "42") as Outcome.Success).value
    }

    @Test
    fun `a book made of several files plays every file in order`() {
        val detail = detailOf(multiFileBookJson, twoAssets())
        val audio = detail.audio!!

        assertThat(audio.tracks.map { it.url }).containsExactly(
            "https://bookorbit.example.test/api/v1/audiobooks/42/assets/aud_1/content",
            "https://bookorbit.example.test/api/v1/audiobooks/42/assets/aud_2/content",
        ).inOrder()
        assertThat(audio.tracks.map { it.startMs }).containsExactly(0L, 30_000L).inOrder()
        assertThat(audio.tracks.map { it.durationMs }).containsExactly(30_000L, 65_000L).inOrder()
        assertThat(audio.tracks.first().fileExtension).isEqualTo("mp3")
        assertThat(audio.durationMs).isEqualTo(95_000L)
        // With no chapters of its own, each file is a chapter named after it.
        assertThat(audio.chapters.map { it.title }).containsExactly("01 Departure", "02 Arrival").inOrder()
        assertThat(audio.chapters.map { it.startMs }).containsExactly(0L, 30_000L).inOrder()
        // The book's acquisition is its first file; the size is the whole book's.
        assertThat(detail.acquisitions.single().href).isEqualTo(audio.tracks.first().url)
        assertThat(detail.fileSizeBytes).isEqualTo(300L)
    }

    @Test
    fun `the manifest's chapters run across the whole book`() {
        val chapters = """[{"title":"Two","startMs":40000},{"title":"One","startMs":0}]"""
        val audio = detailOf(multiFileBookJson, twoAssets(chapters)).audio!!

        assertThat(audio.chapters.map { it.title }).containsExactly("One", "Two").inOrder()
        assertThat(audio.chapters.map { it.startMs }).containsExactly(0L, 40_000L).inOrder()
    }

    @Test
    fun `a file the manifest could not measure takes its length from the book's file list`() {
        val audio = detailOf(multiFileBookJson, twoAssets(secondDuration = "null")).audio!!
        assertThat(audio.tracks.map { it.durationMs }).containsExactly(30_000L, 65_000L).inOrder()
    }

    @Test
    fun `a book whose file lengths are unknown keeps playing its first file`() {
        val noLengths = multiFileBookJson.replace(",\"durationSeconds\":65", "")
        val detail = detailOf(noLengths, twoAssets(secondDuration = "null"))

        assertThat(detail.audio!!.tracks).isEmpty()
        assertThat(detail.acquisitions.single().href)
            .isEqualTo("https://bookorbit.example.test/api/v1/audiobooks/42/assets/aud_1/content")
    }

    @Test
    fun `a book with one file is unchanged`() {
        val one = """{"revision":"r","assets":[{"assetId":"aud_1","fileId":1,"sequence":0,"durationMs":30000}]}"""
        val detail = detailOf(multiFileBookJson, one)

        assertThat(detail.audio!!.tracks).isEmpty()
        assertThat(detail.audio!!.durationMs).isEqualTo(95_000L)
        assertThat(detail.fileSizeBytes).isEqualTo(100L)
    }

    @Test
    fun `a MOBI book that has an EPUB too opens the EPUB`() {
        // issue #620 — the EPUB is read; a MOBI-only book opens its MOBI (converted).
        val both = """
            {"id":42,"title":"A Book","files":[
              {"id":7,"format":"mobi","role":"primary","sizeBytes":100},
              {"id":8,"format":"epub","role":"alternate","sizeBytes":200}]}
        """.trimIndent()
        val detail = detailOf(both, """{"revision":"r","assets":[]}""")
        assertThat(detail.summary.format).isEqualTo(ContentFormat.EPUB)
        assertThat(detail.acquisitions.single().href).endsWith("/api/v1/books/files/8/serve")
        assertThat(detail.acquisitions.single().format).isEqualTo(ContentFormat.EPUB)
        assertThat(detail.fileExtension).isEqualTo("epub")
        assertThat(detail.fileSizeBytes).isEqualTo(200L)

        val mobiOnly = """{"id":42,"title":"A Book","files":[{"id":7,"format":"azw3","role":"primary","sizeBytes":100}]}"""
        val only = detailOf(mobiOnly, """{"revision":"r","assets":[]}""")
        assertThat(only.summary.format).isEqualTo(ContentFormat.AZW3)
        assertThat(only.acquisitions.single().href).endsWith("/api/v1/books/files/7/serve")
    }

    @Test
    fun `a primary PDF is still read as the PDF`() {
        val pdf = """
            {"id":42,"title":"A Book","files":[
              {"id":7,"format":"pdf","role":"primary"},
              {"id":8,"format":"epub","role":"alternate"}]}
        """.trimIndent()
        assertThat(detailOf(pdf, """{"revision":"r","assets":[]}""").summary.format).isEqualTo(ContentFormat.PDF)
    }
}

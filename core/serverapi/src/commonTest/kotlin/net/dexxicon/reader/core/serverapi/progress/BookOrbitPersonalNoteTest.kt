package net.dexxicon.reader.core.serverapi.progress

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.request.HttpRequestData
import io.ktor.content.TextContent
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.headersOf
import io.ktor.serialization.kotlinx.json.json
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import net.dexxicon.reader.core.serverapi.browse.BookOrbitBrowseApi
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** issue #551 — BookOrbit's personal note: read with the book, written with its own PATCH. */
class BookOrbitPersonalNoteTest {

    private val requests = mutableListOf<HttpRequestData>()

    // The app's own JSON settings drop nulls, which is why the note body is built by hand.
    private fun client(body: String) = HttpClient(
        MockEngine {
            requests += it
            respond(content = body, headers = headersOf(HttpHeaders.ContentType, "application/json"))
        },
    ) {
        install(ContentNegotiation) { json(Json { ignoreUnknownKeys = true; explicitNulls = false }) }
    }

    @Test
    fun aNoteIsSentAsTextAndNoNoteAsAnExplicitNull() {
        assertEquals("""{"note":"Worth it for Rebecca."}""", personalNoteBody("Worth it for Rebecca.").toString())
        assertEquals("""{"note":null}""", personalNoteBody(null).toString())
    }

    @Test
    fun savingPatchesThePersonalNoteRoute() = runTest {
        val api = NativeProgressApi(client("""{"id":7}"""))

        val response = api.bookOrbitSetPersonalNote("https://books.test/api/v1/books/7/personal-note", null)

        assertTrue(response.isSuccessful)
        val request = requests.single()
        assertEquals(HttpMethod.Patch, request.method)
        assertEquals("/api/v1/books/7/personal-note", request.url.encodedPath)
        assertEquals("""{"note":null}""", (request.body as TextContent).text)
    }

    @Test
    fun theBookDetailCarriesTheNoteAndWhenItChanged() = runTest {
        val api = BookOrbitBrowseApi(
            client("""{"id":7,"title":"Ivanhoe","personalNote":"Worth it.","personalNoteUpdatedAt":"2026-12-03T10:15:00.000Z"}"""),
        )

        val book = api.book("https://books.test/api/v1/books/7")

        assertEquals("Worth it.", book.personalNote)
        assertEquals("2026-12-03T10:15:00.000Z", book.personalNoteUpdatedAt)
        val bare = BookOrbitBrowseApi(client("""{"id":8}""")).book("https://books.test/api/v1/books/8")
        assertNull(bare.personalNote)
    }
}

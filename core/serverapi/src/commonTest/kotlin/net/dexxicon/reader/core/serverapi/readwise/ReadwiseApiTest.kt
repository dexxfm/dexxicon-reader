package net.dexxicon.reader.core.serverapi.readwise

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.HttpRequestData
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.OutgoingContent
import io.ktor.http.content.TextContent
import io.ktor.http.headers
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** issue #796 — Readwise's REST answers, as readwise.io/api_deets describes them. */
class ReadwiseApiTest {

    private val requests = mutableListOf<HttpRequestData>()

    private class Reply(val body: String, val status: HttpStatusCode = HttpStatusCode.OK, val extra: Map<String, String> = emptyMap())

    /** Answers with [replies] in turn, repeating the last one. */
    private fun api(vararg replies: Reply) = ReadwiseApi(
        HttpClient(
            MockEngine { request ->
                requests += request
                val reply = replies[(requests.size - 1).coerceAtMost(replies.size - 1)]
                respond(
                    reply.body,
                    reply.status,
                    headers {
                        append(HttpHeaders.ContentType, "application/json")
                        reply.extra.forEach { (k, v) -> append(k, v) }
                    },
                )
            },
        ),
    )

    private fun sentJson(request: HttpRequestData): JsonObject {
        val text = (request.body as? TextContent)?.text ?: (request.body as OutgoingContent.ByteArrayContent).bytes().decodeToString()
        return Json.parseToJsonElement(text).jsonObject
    }

    @Test
    fun theTokenGoesAsTokenAndAnEmpty204MeansItWorks() = runTest {
        assertTrue(api(Reply("", HttpStatusCode.NoContent)).checkToken("abc123"))
        val r = requests.single()
        assertEquals("https://readwise.io/api/v2/auth/", r.url.toString())
        assertEquals("Token abc123", r.headers[HttpHeaders.Authorization])
    }

    @Test
    fun aTurnedDownTokenIsAnAuthError() = runTest {
        assertFailsWith<ReadwiseAuthException> { api(Reply("""{"detail":"Invalid token."}""", HttpStatusCode.Unauthorized)).checkToken("bad") }
        assertFailsWith<ReadwiseAuthException> { api(Reply("{}", HttpStatusCode.Forbidden)).checkToken("bad") }
    }

    @Test
    fun aBusyAnswerCarriesRetryAfter() = runTest {
        val e = assertFailsWith<ReadwiseApiException> {
            api(Reply("{}", HttpStatusCode.TooManyRequests, mapOf(HttpHeaders.RetryAfter to "37"))).checkToken("t")
        }
        assertEquals(429, e.status)
        assertEquals(37, e.retryAfterSeconds)
    }

    @Test
    fun createSendsTheHighlightsAndReadsTheBooksTouched() = runTest {
        val answer = """[{"id":111,"title":"The Salt Road","author":"Elena Marsh","category":"books","source":"api_book",
            "num_highlights":2,"modified_highlights":[1337,1338]}]"""
        val books = api(Reply(answer)).createHighlights(
            "t",
            listOf(
                RwNewHighlight(
                    text = "Every road out of the town began at the harbour.",
                    title = "The Salt Road",
                    author = "Elena Marsh",
                    sourceType = Readwise.SOURCE_TYPE,
                    category = "books",
                    note = "Opening image. .themes",
                    location = 12,
                    locationType = "page",
                    highlightedAt = "2026-03-03T10:00:00Z",
                    highlightUrl = "dexxicon://highlight/h1",
                ),
                RwNewHighlight(text = "Salt keeps things.", title = "The Salt Road"),
            ),
        )
        assertEquals(listOf(RwBookResult(111, "The Salt Road", "Elena Marsh", listOf(1337, 1338))), books)
        val r = requests.single()
        assertEquals(HttpMethod.Post, r.method)
        assertEquals("https://readwise.io/api/v2/highlights/", r.url.toString())
        val first = sentJson(r)["highlights"]!!.jsonArray[0].jsonObject
        assertEquals("page", first["location_type"]!!.jsonPrimitive.content)
        assertEquals("dexxicon_reader", first["source_type"]!!.jsonPrimitive.content)
        assertEquals("dexxicon://highlight/h1", first["highlight_url"]!!.jsonPrimitive.content)
        assertEquals("Opening image. .themes", first["note"]!!.jsonPrimitive.content)
        assertEquals(12, first["location"]!!.jsonPrimitive.content.toInt())
        // Fields left out stay out, rather than going as null.
        val second = sentJson(r)["highlights"]!!.jsonArray[1].jsonObject
        assertEquals(setOf("text", "title"), second.keys)
    }

    @Test
    fun aBooksHighlightsAreReadPageByPage() = runTest {
        val api = api(
            Reply("""{"count":2,"next":"https://readwise.io/api/v2/highlights/?book_id=111&page=2&page_size=1000","previous":null,
                "results":[{"id":1,"text":"a","note":"","url":"dexxicon://highlight/h1","book_id":111,"color":"yellow","tags":[]}]}"""),
            Reply("""{"count":2,"next":null,"previous":null,"results":[{"id":2,"text":"b","url":null,"book_id":111}]}"""),
        )
        val listed = api.bookHighlights("t", 111)
        assertEquals(listOf(1L, 2L), listed.map { it.id })
        assertEquals("dexxicon://highlight/h1", listed[0].url)
        assertEquals("https://readwise.io/api/v2/highlights/?book_id=111&page_size=1000", requests[0].url.toString())
        assertEquals(2, requests.size)
    }

    @Test
    fun anEditPatchesOnlyWhatItCarries() = runTest {
        api(Reply("""{"id":5}""")).updateHighlight("t", 5, RwHighlightPatch(note = "", color = "pink"))
        val r = requests.single()
        assertEquals(HttpMethod.Patch, r.method)
        assertEquals("https://readwise.io/api/v2/highlights/5/", r.url.toString())
        assertEquals(setOf("note", "color"), sentJson(r).keys)
    }

    @Test
    fun deletingOneReadwiseNoLongerHasIsFine() = runTest {
        api(Reply("", HttpStatusCode.NotFound)).deleteHighlight("t", 9)
        assertEquals(HttpMethod.Delete, requests.single().method)
        assertFailsWith<ReadwiseApiException> { api(Reply("", HttpStatusCode.InternalServerError)).deleteHighlight("t", 9) }
    }

    @Test
    fun theCoverGoesAsADataUri() = runTest {
        api(Reply("""{"id":111}""")).setBookCover("t", 111, "data:image/jpeg;base64,AAAA")
        val r = requests.single()
        assertEquals("https://readwise.io/api/v2/books/111/", r.url.toString())
        assertEquals("data:image/jpeg;base64,AAAA", sentJson(r)["cover_image"]!!.jsonPrimitive.content)
    }

    @Test
    fun aLocalStandInCanTakeReadwisesPlace() = runTest {
        val api = ReadwiseApi(
            HttpClient(MockEngine { request -> requests += request; respond("", HttpStatusCode.NoContent) }),
            baseUrl = { "http://127.0.0.1:8796/api/v2/" },
        )
        api.checkToken("t")
        assertEquals("http://127.0.0.1:8796/api/v2/auth/", requests.single().url.toString())
    }
}

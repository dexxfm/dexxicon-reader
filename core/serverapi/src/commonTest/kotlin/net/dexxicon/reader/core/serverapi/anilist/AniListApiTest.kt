package net.dexxicon.reader.core.serverapi.anilist

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.request.HttpRequestData
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.OutgoingContent
import io.ktor.http.content.TextContent
import io.ktor.http.headersOf
import io.ktor.serialization.kotlinx.json.json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** issue #602 — manga reviews from AniList, found by MyAnimeList id, now that Jikan is gone. */
class AniListApiTest {

    private val requests = mutableListOf<HttpRequestData>()

    private fun client(status: HttpStatusCode = HttpStatusCode.OK, body: String) = HttpClient(
        MockEngine { request ->
            requests += request
            respond(body, status, headersOf(HttpHeaders.ContentType, "application/json"))
        },
    ) {
        install(ContentNegotiation) { json(Json { ignoreUnknownKeys = true; explicitNulls = false }) }
    }

    private fun sent(): String = requests.single().body.let { (it as? TextContent)?.text ?: (it as OutgoingContent.ByteArrayContent).bytes().decodeToString() }

    @Test
    fun reviewsAreAskedForByMyAnimeListIdAndRead() = runTest {
        val api = AniListApi(
            client(
                body = """{"data":{"Media":{"siteUrl":"https://anilist.co/manga/118586","reviews":{"nodes":[
                    {"id":10229,"siteUrl":"https://anilist.co/review/10229","score":85,"rating":170,"ratingAmount":177,
                     "summary":"  An immortal's journey  ","body":"Quiet and __sad__.\n\n~!She never says it.!~",
                     "user":{"name":"lanternfish","siteUrl":"https://anilist.co/user/1","avatar":{"medium":"https://cdn/a.png"}}},
                    {"id":2,"score":0,"rating":null,"body":"Fine.","user":{"name":"","avatar":{"medium":""}}}
                  ]}}}}""",
            ),
        )
        val found = api.reviewsByMalId(126287, count = 3)
        val request = requests.single()
        assertEquals(HttpMethod.Post, request.method)
        val variables = Json.parseToJsonElement(sent()).jsonObject["variables"]!!.jsonObject
        assertEquals(126287, variables["mal"]!!.jsonPrimitive.int)
        assertEquals(3, variables["count"]!!.jsonPrimitive.int)
        assertTrue("idMal" in sent() && "RATING_DESC" in sent())

        assertEquals("https://anilist.co/manga/118586", found.mediaUrl)
        val first = found.reviews.first()
        assertEquals("lanternfish", first.username)
        assertEquals("An immortal's journey", first.summary)
        assertEquals("Quiet and sad.\n\nShe never says it.", first.text)
        assertTrue(first.spoiler)
        assertEquals(170, first.helpful)
        assertEquals(177, first.votes)
        assertEquals("8.5/10", first.scoreLabel)

        val second = found.reviews[1]
        assertNull(second.score)
        assertNull(second.scoreLabel)
        assertNull(second.avatarUrl)
        assertFalse(second.spoiler)
        assertEquals("AniList reader", second.username)
    }

    @Test
    fun aMangaAniListDoesntHaveHasNoReviews() = runTest {
        val api = AniListApi(client(HttpStatusCode.NotFound, """{"errors":[{"message":"Not Found.","status":404}],"data":{"Media":null}}"""))
        val found = api.reviewsByMalId(999999999)
        assertNull(found.mediaUrl)
        assertTrue(found.reviews.isEmpty())
    }

    @Test
    fun itsRequestLimitAndOtherErrorsAreSaid() = runTest {
        val busy = assertFailsWith<AniListApiException> { AniListApi(client(HttpStatusCode.TooManyRequests, "{}")).reviewsByMalId(1) }
        assertEquals(429, busy.status)
        val graph = assertFailsWith<AniListApiException> {
            AniListApi(client(body = """{"errors":[{"message":"Validation error"}],"data":null}""")).reviewsByMalId(1)
        }
        assertEquals("Validation error", graph.message)
    }

    @Test
    fun aniListMarkdownBecomesPlainText() {
        val body = "___\n###~~~__Spoilers ahead!__~~~\n<br>\nimg220(https://x/y.png)\n" +
            "It's *great*, see [the wiki](https://w) &amp; more.\n\n\n\nyoutube(abc)\n~~old~~ snake_case stays."
        assertEquals("Spoilers ahead!\n\nIt's great, see the wiki & more.\n\nold snake_case stays.", AniListText.plain(body))
        assertFalse(AniListText.hasSpoilers(body))
    }
}

package net.dexxicon.reader.core.serverapi.mal

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.request.HttpRequestData
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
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

/** issue #585 — Jikan's MAL reviews, friends and friends' updates. */
class JikanApiTest {

    private val requests = mutableListOf<HttpRequestData>()

    private fun client(status: HttpStatusCode = HttpStatusCode.OK, body: String) = HttpClient(
        MockEngine { request ->
            requests += request
            respond(body, status, headersOf(HttpHeaders.ContentType, "application/json"))
        },
    ) {
        install(ContentNegotiation) { json(Json { ignoreUnknownKeys = true; explicitNulls = false }) }
    }

    @Test
    fun reviewsAskForSpoilersAndPreliminaryAndReadTheReview() = runTest {
        val api = JikanApi(
            client(
                body = """{"pagination":{"last_visible_page":3,"has_next_page":true},"data":[
                    {"mal_id":101,"url":"https://myanimelist.net/reviews.php?id=101","type":"manga",
                     "reactions":{"overall":12,"nice":10,"love_it":2,"funny":0,"confusing":0,"informative":0,"well_written":0,"creative":0},
                     "date":"2026-11-01T00:00:00+00:00","review":"  A classic.  ","score":10,"tags":["Recommended"],
                     "is_spoiler":false,"is_preliminary":true,
                     "user":{"username":"guts","url":"https://myanimelist.net/profile/guts","images":{"jpg":{"image_url":"https://cdn/u.jpg"}}}},
                    {"mal_id":102,"reactions":{"nice":1,"funny":2},"review":"Hmm","score":0,"tags":["Mixed Feelings"],
                     "is_spoiler":true,"is_preliminary":false,"user":{"username":"casca","images":{"jpg":{"image_url":null}}}}
                  ]}""",
            ),
        )
        val page = api.reviewPage(2, page = 2)
        assertTrue(page.hasNextPage)
        val url = requests.single().url
        assertEquals("/v4/manga/2/reviews", url.encodedPath)
        assertEquals("2", url.parameters["page"])
        assertEquals("true", url.parameters["spoilers"])
        assertEquals("true", url.parameters["preliminary"])

        val first = page.items.first()
        assertEquals(101, first.id)
        assertEquals("guts", first.username)
        assertEquals("https://cdn/u.jpg", first.avatarUrl)
        assertEquals(10, first.score)
        assertEquals(listOf("Recommended"), first.tags)
        assertEquals("A classic.", first.text)
        assertTrue(first.preliminary)
        assertFalse(first.spoiler)
        assertEquals(12, first.reactions)

        val second = page.items[1]
        assertNull(second.score)
        assertNull(second.avatarUrl)
        assertTrue(second.spoiler)
        // No overall count: the kinds added up.
        assertEquals(3, second.reactions)
    }

    @Test
    fun friendsReadTheUsers() = runTest {
        val api = JikanApi(
            client(
                body = """{"pagination":{"has_next_page":false},"data":[
                    {"user":{"username":"griffith","url":"https://myanimelist.net/profile/griffith","images":{"jpg":{"image_url":"https://cdn/g.jpg"}}},
                     "last_online":"2026-12-06T00:00:00+00:00","friends_since":"2020-01-01T00:00:00+00:00"},
                    {"user":{"username":"","images":{}}}]}""",
            ),
        )
        val friends = api.friends("a b")
        assertEquals(listOf(JikanFriend("griffith", "https://cdn/g.jpg")), friends)
        assertEquals("/v4/users/a%20b/friends", requests.single().url.encodedPath)
    }

    @Test
    fun updatesReadTheMangaSide() = runTest {
        val api = JikanApi(
            client(
                body = """{"data":{"manga":[
                    {"entry":{"mal_id":2,"title":"Berserk","url":"https://myanimelist.net/manga/2/Berserk",
                      "images":{"jpg":{"image_url":"https://cdn/b.jpg","large_image_url":"https://cdn/bl.jpg"}}},
                     "score":0,"status":"Reading","chapters_read":40,"chapters_total":0,"volumes_read":null,"volumes_total":0,
                     "date":"2026-12-05T10:00:00+00:00"}],
                  "anime":[{"entry":{"mal_id":9,"title":"Anime"},"score":7,"status":"Watching"}]}}""",
            ),
        )
        val update = api.mangaUpdates("guts").single()
        assertEquals("/v4/users/guts/userupdates", requests.single().url.encodedPath)
        assertEquals(2, update.mangaId)
        assertEquals("Berserk", update.title)
        assertEquals("https://cdn/bl.jpg", update.coverUrl)
        assertEquals("Reading", update.status)
        assertNull(update.score)
        assertEquals(40, update.chaptersRead)
        assertNull(update.volumesRead)
        assertEquals("2026-12-05T10:00:00+00:00", update.date)
    }

    @Test
    fun theRequestLimitAndServerErrorsCarryTheirStatus() = runTest {
        val busy = assertFailsWith<JikanApiException> {
            JikanApi(client(HttpStatusCode.TooManyRequests, """{"status":429,"type":"RateLimitException"}""")).reviews(2)
        }
        assertEquals(429, busy.status)
        val down = assertFailsWith<JikanApiException> { JikanApi(client(HttpStatusCode.InternalServerError, "")).friends("guts") }
        assertEquals(500, down.status)
        val missing = assertFailsWith<JikanApiException> { JikanApi(client(HttpStatusCode.NotFound, "{}")).mangaUpdates("nobody") }
        assertEquals(404, missing.status)
    }
}

package net.dexxicon.reader.core.serverapi.mal

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.request.HttpRequestData
import io.ktor.client.request.forms.FormDataContent
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.Url
import io.ktor.http.headersOf
import io.ktor.serialization.kotlinx.json.json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json

/** issue #585 — MyAnimeList's sign-in and its API answers. */
class MalApiTest {

    private val requests = mutableListOf<HttpRequestData>()

    private fun client(status: HttpStatusCode = HttpStatusCode.OK, body: String) = client { status to body }

    private fun client(answer: (HttpRequestData) -> Pair<HttpStatusCode, String>) = HttpClient(
        MockEngine { request ->
            requests += request
            val (status, body) = answer(request)
            respond(body, status, headersOf(HttpHeaders.ContentType, "application/json"))
        },
    ) {
        install(ContentNegotiation) { json(Json { ignoreUnknownKeys = true; explicitNulls = false }) }
    }

    private fun HttpRequestData.form() = (body as FormDataContent).formData

    private val verifier = "v".repeat(43)

    @Test
    fun authorizeUrlUsesPlainPkceTheStateAndTheAppsRedirect() {
        val url = Url(MalOAuth.authorizeUrl("s1", verifier, clientId = "cid"))
        assertEquals("https://myanimelist.net/v1/oauth2/authorize", url.toString().substringBefore('?'))
        assertEquals("code", url.parameters["response_type"])
        assertEquals("cid", url.parameters["client_id"])
        assertEquals(verifier, url.parameters["code_challenge"])
        assertEquals("plain", url.parameters["code_challenge_method"])
        assertEquals("s1", url.parameters["state"])
        assertEquals("dexxicon://myanimelist", url.parameters["redirect_uri"])
    }

    @Test
    fun theRegisteredAppIsUsedByDefault() {
        assertTrue(MalOAuth.isConfigured)
        assertEquals(MalOAuth.CLIENT_ID, Url(MalOAuth.authorizeUrl("s1", verifier)).parameters["client_id"])
    }

    @Test
    fun authorizeUrlRefusesAShortVerifierOrNoClientId() {
        assertFailsWith<IllegalArgumentException> { MalOAuth.authorizeUrl("s1", "short", clientId = "cid") }
        assertFailsWith<IllegalArgumentException> { MalOAuth.authorizeUrl("s1", verifier, clientId = "") }
    }

    @Test
    fun redirectGivesTheCodeOnlyWithTheRightState() {
        assertEquals(MalRedirect.Code("abc"), MalOAuth.readRedirect("dexxicon://myanimelist?code=abc&state=s1", "s1"))
        assertIs<MalRedirect.Failed>(MalOAuth.readRedirect("dexxicon://myanimelist?code=abc&state=other", "s1"))
        assertIs<MalRedirect.Failed>(MalOAuth.readRedirect("dexxicon://myanimelist?state=s1", "s1"))
        assertEquals(MalRedirect.Cancelled, MalOAuth.readRedirect("dexxicon://myanimelist?error=access_denied&state=s1", "s1"))
    }

    @Test
    fun webAddresses() {
        assertEquals("https://myanimelist.net/manga/2", MalOAuth.mangaUrl(2))
        assertEquals("https://myanimelist.net/manga/2/_/reviews", MalOAuth.reviewsUrl(2))
        assertEquals("https://myanimelist.net/profile/a%20b", MalOAuth.profileUrl(" a b "))
    }

    @Test
    fun exchangeSendsTheCodeVerifierAndNoSecret() = runTest {
        val auth = MalAuthApi(
            client(body = """{"token_type":"Bearer","expires_in":2678400,"access_token":"at1","refresh_token":"rt1"}"""),
            clientId = "cid",
        )
        val tokens = auth.exchange("code1", verifier)
        assertEquals("at1", tokens.accessToken)
        assertEquals("rt1", tokens.refreshToken)
        assertEquals(2678400L, tokens.expiresIn)
        val request = requests.single()
        assertEquals(HttpMethod.Post, request.method)
        assertEquals(MalOAuth.TOKEN_URL, request.url.toString())
        val form = request.form()
        assertEquals("authorization_code", form["grant_type"])
        assertEquals("cid", form["client_id"])
        assertEquals("code1", form["code"])
        assertEquals(verifier, form["code_verifier"])
        assertEquals("dexxicon://myanimelist", form["redirect_uri"])
        assertNull(form["client_secret"])
    }

    @Test
    fun refreshSendsTheRefreshToken() = runTest {
        val auth = MalAuthApi(client(body = """{"access_token":"at2","refresh_token":"rt2"}"""), clientId = "cid")
        assertEquals("rt2", auth.refresh("rt1").refreshToken)
        val form = requests.single().form()
        assertEquals("refresh_token", form["grant_type"])
        assertEquals("rt1", form["refresh_token"])
        assertEquals("cid", form["client_id"])
    }

    @Test
    fun aTurnedAwayTokenRequestIsAnAuthError() = runTest {
        assertFailsWith<MalAuthException> { MalAuthApi(client(HttpStatusCode.Unauthorized, "{}"), clientId = "cid").refresh("rt") }
        assertFailsWith<MalAuthException> {
            MalAuthApi(client(HttpStatusCode.BadRequest, """{"error":"invalid_grant"}"""), clientId = "cid").exchange("c", verifier)
        }
        val down = assertFailsWith<MalApiException> { MalAuthApi(client(HttpStatusCode.BadGateway, ""), clientId = "cid").refresh("rt") }
        assertEquals(502, down.status)
    }

    @Test
    fun meSendsTheTokenAndReadsTheUser() = runTest {
        val api = MalApi(client(body = """{"id":42,"name":"reader","picture":"https://cdn/p.jpg"}"""))
        val me = api.me("tok")
        assertEquals(MalUser(42, "reader", "https://cdn/p.jpg"), me)
        val request = requests.single()
        assertEquals("Bearer tok", request.headers[HttpHeaders.Authorization])
        assertEquals(MalApi.USER_AGENT_VALUE, request.headers[HttpHeaders.UserAgent])
        assertEquals("/v2/users/@me", request.url.encodedPath)
        assertEquals("id,name,picture", request.url.parameters["fields"])
    }

    @Test
    fun anExpiredTokenIsAnAuthError() = runTest {
        val api = MalApi(client(HttpStatusCode.Unauthorized, """{"error":"invalid_token"}"""))
        assertFailsWith<MalAuthException> { api.me("tok") }
    }

    @Test
    fun otherFailuresCarryTheirStatus() = runTest {
        val busy = assertFailsWith<MalApiException> { MalApi(client(HttpStatusCode.TooManyRequests, "{}")).me("tok") }
        assertEquals(429, busy.status)
        val down = assertFailsWith<MalApiException> { MalApi(client(HttpStatusCode.ServiceUnavailable, "")).me("tok") }
        assertEquals(503, down.status)
        val bad = assertFailsWith<MalApiException> {
            MalApi(client(HttpStatusCode.BadRequest, """{"error":"bad_request","message":"invalid q"}""")).manga("tok", 1)
        }
        assertEquals(400, bad.status)
        assertEquals("invalid q", bad.message)
    }

    @Test
    fun searchReadsTheNodesAndSkipsShortQueries() = runTest {
        val api = MalApi(
            client(
                body = """{"data":[
                    {"node":{"id":2,"title":"Berserk","main_picture":{"medium":"https://cdn/m.jpg","large":"https://cdn/l.jpg"},
                      "alternative_titles":{"synonyms":["Berserk: The Prototype"],"en":"Berserk","ja":"ベルセルク"},
                      "mean":9.47,"media_type":"manga","status":"currently_publishing","num_volumes":0,"num_chapters":0}},
                    {"node":{"id":3,"title":"Other","main_picture":{"medium":"https://cdn/o.jpg"}}}
                  ],"paging":{"next":"https://api.myanimelist.net/v2/manga?offset=2"}}""",
            ),
        )
        val results = api.search("tok", "  berserk ", limit = 2)
        assertEquals(listOf(2, 3), results.map { it.id })
        val berserk = results.first()
        assertEquals("https://cdn/l.jpg", berserk.coverUrl)
        assertEquals(9.47, berserk.mean)
        assertEquals("currently_publishing", berserk.publishing)
        // MAL's 0 is "not known yet".
        assertNull(berserk.volumes)
        assertNull(berserk.chapters)
        assertEquals("https://cdn/o.jpg", results[1].coverUrl)
        val url = requests.single().url
        assertEquals("berserk", url.parameters["q"])
        assertEquals("2", url.parameters["limit"])
        assertTrue(url.parameters["fields"]!!.contains("authors{first_name,last_name}"))

        assertTrue(api.search("tok", "ab").isEmpty())
        assertEquals(1, requests.size)
    }

    @Test
    fun mangaReadsAuthorsTitlesAndYourStatus() = runTest {
        val api = MalApi(
            client(
                body = """{"id":2,"title":"Berserk","main_picture":{"medium":"https://cdn/m.jpg"},
                    "alternative_titles":{"synonyms":["","Berserk: The Prototype"],"en":"","ja":"ベルセルク"},
                    "mean":9.47,"rank":1,"popularity":2,"num_list_users":700000,"num_scoring_users":350000,
                    "media_type":"manga","status":"currently_publishing","num_volumes":42,"num_chapters":380,
                    "authors":[{"node":{"id":1868,"first_name":"Kentarou","last_name":"Miura"},"role":"Story & Art"},
                               {"node":{"id":49592,"first_name":"","last_name":"Studio Gaga"},"role":"Art"},
                               {"node":{"id":1868,"first_name":"Kentarou","last_name":"Miura"},"role":"Story"}],
                    "synopsis":"Guts.",
                    "my_list_status":{"status":"reading","score":0,"num_volumes_read":3,"num_chapters_read":30,
                      "is_rereading":false,"updated_at":"2026-12-01T10:00:00+00:00"}}""",
            ),
        )
        val manga = api.manga("tok", 2)
        assertEquals("/v2/manga/2", requests.single().url.encodedPath)
        assertEquals(listOf("Kentarou Miura", "Studio Gaga"), manga.authors)
        assertNull(manga.englishTitle)
        assertEquals("ベルセルク", manga.japaneseTitle)
        assertEquals(listOf("Berserk: The Prototype"), manga.synonyms)
        assertEquals("https://cdn/m.jpg", manga.coverUrl)
        assertEquals(1, manga.rank)
        assertEquals(700000, manga.members)
        assertEquals(42, manga.volumes)
        assertEquals("Guts.", manga.synopsis)
        val mine = manga.myStatus!!
        assertEquals(MalStatus.READING, mine.status)
        assertEquals(0, mine.score)
        assertEquals(30, mine.chaptersRead)
        // No tags field at all: an empty list.
        assertTrue(mine.tags.isEmpty())
    }

    @Test
    fun myListFollowsPagingToTheEnd() = runTest {
        val api = MalApi(
            client { request ->
                val offset = request.url.parameters["offset"]
                HttpStatusCode.OK to if (offset == "0") {
                    """{"data":[{"node":{"id":1,"title":"One"},"list_status":{"status":"reading","score":8,
                        "num_volumes_read":1,"num_chapters_read":5,"is_rereading":false,"updated_at":"2026-12-02","tags":["fav"]}}],
                      "paging":{"next":"https://api.myanimelist.net/v2/users/@me/mangalist?offset=1000"}}"""
                } else {
                    """{"data":[{"node":{"id":2,"title":"Two"},"list_status":{"status":"weird","score":0,
                        "num_volumes_read":0,"num_chapters_read":0,"is_rereading":true}}],"paging":{}}"""
                }
            },
        )
        val list = api.myList("tok", MalStatus.READING)
        assertEquals(listOf(1, 2), list.map { it.manga.id })
        assertEquals(listOf("0", "1000"), requests.map { it.url.parameters["offset"] })
        requests.forEach {
            assertEquals("/v2/users/@me/mangalist", it.url.encodedPath)
            assertEquals("reading", it.url.parameters["status"])
            assertEquals("list_updated_at", it.url.parameters["sort"])
            assertEquals("1000", it.url.parameters["limit"])
            assertTrue(it.url.parameters["fields"]!!.contains("tags"))
        }
        val first = list.first().status
        assertEquals(MalStatus.READING, first.status)
        assertEquals(8, first.score)
        assertEquals(listOf("fav"), first.tags)
        assertEquals(first, list.first().manga.myStatus)
        // An unknown status stays readable, just without a status.
        assertNull(list[1].status.status)
        assertTrue(list[1].status.rereading)
    }

    @Test
    fun updateSendsOnlyTheGivenFields() = runTest {
        val api = MalApi(
            client(
                body = """{"status":"completed","score":9,"num_volumes_read":3,"num_chapters_read":40,"is_rereading":false,
                    "updated_at":"2026-12-07T10:00:00+00:00","priority":0,"num_times_reread":0,"reread_value":0,
                    "tags":["fav","re read"],"comments":""}""",
            ),
        )
        val status = api.updateMyStatus(
            "tok", 2,
            MalStatusUpdate(status = MalStatus.COMPLETED, score = 9, tags = listOf("fav", "re,read", " ")),
        )
        val request = requests.single()
        assertEquals(HttpMethod.Patch, request.method)
        assertEquals("/v2/manga/2/my_list_status", request.url.encodedPath)
        val form = request.form()
        assertEquals(setOf("status", "score", "tags"), form.names())
        assertEquals("completed", form["status"])
        assertEquals("9", form["score"])
        assertEquals("fav,re read", form["tags"])
        assertEquals(MalStatus.COMPLETED, status.status)
        assertEquals(listOf("fav", "re read"), status.tags)

        api.updateMyStatus("tok", 2, MalStatusUpdate(chaptersRead = 41))
        assertEquals(setOf("num_chapters_read"), requests.last().form().names())
        assertFailsWith<IllegalArgumentException> { api.updateMyStatus("tok", 2, MalStatusUpdate(score = 11)) }
    }

    @Test
    fun removingSomethingNotOnTheListIsFine() = runTest {
        MalApi(client(HttpStatusCode.NotFound, """{"error":"not_found"}""")).removeFromList("tok", 2)
        assertEquals(HttpMethod.Delete, requests.single().method)
        assertEquals("/v2/manga/2/my_list_status", requests.single().url.encodedPath)
        MalApi(client(HttpStatusCode.OK, "")).removeFromList("tok", 2)
        assertFailsWith<MalAuthException> { MalApi(client(HttpStatusCode.Unauthorized, "")).removeFromList("tok", 2) }
        val down = assertFailsWith<MalApiException> { MalApi(client(HttpStatusCode.InternalServerError, "")).removeFromList("tok", 2) }
        assertEquals(500, down.status)
    }

    @Test
    fun rankingReadsTheRankAndSendsTheType() = runTest {
        val api = MalApi(
            client(
                body = """{"data":[{"node":{"id":2,"title":"Berserk"},"ranking":{"rank":21}},
                    {"node":{"id":1,"title":"Monster"}}],"paging":{}}""",
            ),
        )
        val ranked = api.ranking("tok", MalRankingType.NOVELS, limit = 2, offset = 20)
        assertEquals(listOf(21, 22), ranked.map { it.rank })
        assertEquals("Berserk", ranked.first().manga.title)
        val url = requests.single().url
        assertEquals("/v2/manga/ranking", url.encodedPath)
        assertEquals("novels", url.parameters["ranking_type"])
        assertEquals("2", url.parameters["limit"])
        assertEquals("20", url.parameters["offset"])
        assertFalse(url.parameters["fields"]!!.contains("synopsis"))
    }
}

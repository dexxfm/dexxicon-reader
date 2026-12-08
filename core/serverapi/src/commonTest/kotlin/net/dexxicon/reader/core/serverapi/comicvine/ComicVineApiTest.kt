package net.dexxicon.reader.core.serverapi.comicvine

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

/** issue #586 — Comic Vine's envelope, its error codes, and what the app reads from it. */
class ComicVineApiTest {

    private val requests = mutableListOf<HttpRequestData>()

    /** [answer] gives the body for each request (by path), so one test can answer several. */
    private fun client(status: HttpStatusCode = HttpStatusCode.OK, answer: (HttpRequestData) -> String) = HttpClient(
        MockEngine { request ->
            requests += request
            respond(answer(request), status, headersOf(HttpHeaders.ContentType, "application/json; charset=utf-8"))
        },
    ) {
        install(ContentNegotiation) { json(Json { ignoreUnknownKeys = true; explicitNulls = false }) }
    }

    private fun client(status: HttpStatusCode = HttpStatusCode.OK, body: String) = client(status) { body }

    private fun ok(results: String) =
        """{"error":"OK","limit":100,"offset":0,"number_of_page_results":1,"number_of_total_results":1,"status_code":1,"results":$results}"""

    private val issueJson = """{
        "id":12345,"name":"The Fall","issue_number":"7","cover_date":"2013-01-01","store_date":"2012-11-14",
        "volume":{"id":49901,"name":"Saga"},
        "image":{"small_url":"https://cv/s.jpg","medium_url":"https://cv/m.jpg","original_url":"https://cv/o.jpg"},
        "deck":null,
        "description":"<p>Marko &amp; Alana <em>run</em>.</p><p>Page&nbsp;two&#39;s &lt;fight&gt;</p><br/><h2>Credits</h2>",
        "person_credits":[{"id":1,"name":"Brian K. Vaughan","role":"writer"},{"id":2,"name":"Fiona Staples","role":"artist, cover"},{"id":3,"name":"","role":"letterer"}],
        "character_credits":[{"id":10,"name":"Hazel"},{"id":11,"name":"Prince Robot IV"}],
        "story_arc_credits":[{"id":55,"name":"Chapter Seven"}],
        "first_appearance_characters":null,
        "has_staff_review":false,
        "site_detail_url":"https://comicvine.gamespot.com/saga-7/4000-12345/"
    }"""

    @Test
    fun everyRequestCarriesTheKeyFormatFieldsAndATypedPath() = runTest {
        val api = ComicVineApi(client(body = ok(issueJson)))
        api.issue("k3y", 12345)
        val request = requests.single()
        assertEquals("/api/issue/4000-12345/", request.url.encodedPath)
        assertEquals("comicvine.gamespot.com", request.url.host)
        assertEquals("k3y", request.url.parameters["api_key"])
        assertEquals("json", request.url.parameters["format"])
        val fields = request.url.parameters["field_list"].orEmpty().split(',')
        assertTrue("person_credits" in fields && "has_staff_review" in fields && "issue_number" in fields)
        assertEquals(ComicVine.USER_AGENT, request.headers[HttpHeaders.UserAgent])
        assertTrue(ComicVine.USER_AGENT.isNotBlank())
    }

    @Test
    fun aTurnedDownKeyIsAKeyException() = runTest {
        val body = """{"error":"Invalid API Key","limit":0,"offset":0,"number_of_page_results":0,"number_of_total_results":0,"status_code":100,"results":[]}"""
        assertFailsWith<ComicVineKeyException> { ComicVineApi(client(body = body)).checkKey("bad") }
        // Comic Vine also sends it with HTTP 401.
        assertFailsWith<ComicVineKeyException> { ComicVineApi(client(HttpStatusCode.Unauthorized, body)).checkKey("bad") }
        assertEquals("/api/types/", requests.first().url.encodedPath)
    }

    @Test
    fun aWorkingKeyChecksOut() = runTest {
        assertTrue(ComicVineApi(client(body = ok("""[{"id":4000}]"""))).checkKey("good"))
    }

    @Test
    fun theRequestLimitIs429HoweverItComes() = runTest {
        val envelope = """{"error":"Rate limit exceeded.  Slow down cowboy.","status_code":107,"results":[]}"""
        val inBody = assertFailsWith<ComicVineApiException> { ComicVineApi(client(body = envelope)).searchVolumes("k", "Saga") }
        assertEquals(429, inBody.status)
        val http420 = assertFailsWith<ComicVineApiException> {
            ComicVineApi(client(HttpStatusCode(420, "Enhance Your Calm"), "")).searchVolumes("k", "Saga")
        }
        assertEquals(429, http420.status)
        val http429 = assertFailsWith<ComicVineApiException> {
            ComicVineApi(client(HttpStatusCode.TooManyRequests, "<html>slow down</html>")).searchVolumes("k", "Saga")
        }
        assertEquals(429, http429.status)
    }

    @Test
    fun notFoundAndOtherErrorsCarryTheirStatus() = runTest {
        val missing = assertFailsWith<ComicVineApiException> {
            ComicVineApi(client(HttpStatusCode.NotFound, """{"error":"Object Not Found","status_code":101,"results":[]}""")).issue("k", 1)
        }
        assertEquals(404, missing.status)
        val filter = assertFailsWith<ComicVineApiException> {
            ComicVineApi(client(body = """{"error":"Filter Error","status_code":104,"results":[]}""")).volumesNamed("k", "x")
        }
        assertNull(filter.status)
        assertEquals("Filter Error", filter.message)
        val down = assertFailsWith<ComicVineApiException> { ComicVineApi(client(HttpStatusCode.BadGateway, "")).issue("k", 1) }
        assertEquals(502, down.status)
    }

    @Test
    fun searchReadsVolumesAndCapsThePageAtTen() = runTest {
        val api = ComicVineApi(
            client(
                body = ok(
                    """[
                    {"resource_type":"volume","id":49901,"name":"Saga","start_year":"2012","publisher":{"id":9,"name":"Image"},
                     "count_of_issues":66,"image":{"medium_url":"https://cv/saga.jpg"},"site_detail_url":"https://comicvine.gamespot.com/saga/4050-49901/"},
                    {"resource_type":"volume","id":2,"name":"Saga of the Swamp Thing","start_year":"????","publisher":null,
                     "count_of_issues":"20","image":"","site_detail_url":""},
                    {"resource_type":"issue","id":3,"name":"Not a volume"}
                    ]""",
                ),
            ),
        )
        val volumes = api.searchVolumes("k", "Saga", limit = 50)
        val params = requests.single().url.parameters
        assertEquals("/api/search/", requests.single().url.encodedPath)
        assertEquals("Saga", params["query"])
        assertEquals("volume", params["resources"])
        assertEquals("10", params["limit"])
        assertEquals(listOf(49901, 2), volumes.map { it.id })
        val saga = volumes[0]
        assertEquals(2012, saga.startYear)
        assertEquals("Image", saga.publisher)
        assertEquals(66, saga.issueCount)
        assertEquals("https://cv/saga.jpg", saga.coverUrl)
        assertEquals("https://comicvine.gamespot.com/saga/4050-49901/", saga.webUrl)
        val swamp = volumes[1]
        assertNull(swamp.startYear)
        assertNull(swamp.publisher)
        assertEquals(20, swamp.issueCount)
        assertNull(swamp.coverUrl)
        assertNull(swamp.webUrl)
    }

    @Test
    fun volumesNamedFiltersByName() = runTest {
        val api = ComicVineApi(client(body = ok("""[{"id":5,"name":"Batman, Inc.","start_year":"2011"}]""")))
        val volumes = api.volumesNamed("k", "Batman, Inc.")
        assertEquals("/api/volumes/", requests.single().url.encodedPath)
        // A comma would start a second filter, so it goes.
        assertEquals("name:Batman  Inc.", requests.single().url.parameters["filter"])
        assertEquals("Batman, Inc.", volumes.single().name)
    }

    @Test
    fun issuesOfFiltersByVolumeAndNumber() = runTest {
        val api = ComicVineApi(
            client(body = ok("""[{"id":12345,"name":null,"issue_number":"7","volume":{"id":49901,"name":"Saga"},"cover_date":"2013-01-01","image":null}]""")),
        )
        val issues = api.issuesOf("k", 49901, "7")
        api.issuesOf("k", 49901)
        assertEquals("/api/issues/", requests[0].url.encodedPath)
        assertEquals("volume:49901,issue_number:7", requests[0].url.parameters["filter"])
        assertEquals("volume:49901", requests[1].url.parameters["filter"])
        val issue = issues.single()
        assertEquals(12345, issue.id)
        assertNull(issue.name)
        assertEquals("7", issue.issueNumber)
        assertEquals(49901, issue.volumeId)
        assertEquals("Saga", issue.volumeName)
        assertNull(issue.coverUrl)
    }

    @Test
    fun anIssueReadsCreditsArcsAndPlainText() = runTest {
        val issue = ComicVineApi(client(body = ok(issueJson))).issue("k", 12345)
        assertEquals("The Fall", issue.summary.name)
        assertEquals("https://cv/m.jpg", issue.summary.coverUrl)
        assertEquals(
            listOf(CvCredit("Brian K. Vaughan", listOf("writer")), CvCredit("Fiona Staples", listOf("artist", "cover"))),
            issue.creators,
        )
        assertEquals(listOf("Hazel", "Prince Robot IV"), issue.characters)
        assertEquals(listOf(CvArcRef(55, "Chapter Seven")), issue.storyArcs)
        assertTrue(issue.firstAppearances.isEmpty())
        assertFalse(issue.hasStaffReview)
        assertEquals("Marko & Alana run.\nPage two's <fight>\n\nCredits", issue.description)
    }

    @Test
    fun aStaffReviewObjectAndFirstAppearancesAreRead() = runTest {
        val body = ok(
            """{"id":1,"issue_number":"1","volume":{"id":2,"name":"V"},
            "has_staff_review":{"api_detail_url":"https://cv/review/1","id":99,"name":"Review"},
            "first_appearance_characters":[{"id":10,"name":"Hazel"},{"id":12,"name":"The Will"}],
            "person_credits":"","character_credits":[],"story_arc_credits":null,"description":"","deck":"Short summary."}""",
        )
        val issue = ComicVineApi(client(body = body)).issue("k", 1)
        assertTrue(issue.hasStaffReview)
        assertEquals(listOf("Hazel", "The Will"), issue.firstAppearances)
        assertTrue(issue.creators.isEmpty())
        assertTrue(issue.storyArcs.isEmpty())
        // No description: the deck stands in.
        assertEquals("Short summary.", issue.description)
        // A single object instead of a list also reads.
        val single = ComicVineApi(client(body = ok("""{"id":1,"first_appearance_characters":{"id":10,"name":"Hazel"}}"""))).issue("k", 1)
        assertEquals(listOf("Hazel"), single.firstAppearances)
    }

    @Test
    fun aStoryArcFetchesItsIssuesInOneBatchAndKeepsItsOrder() = runTest {
        val api = ComicVineApi(
            client { request ->
                when (request.url.encodedPath) {
                    "/api/story_arc/4045-55/" -> ok(
                        """{"id":55,"name":"Court of Owls","deck":"Owls attack.","description":"<p>Long</p>",
                        "publisher":{"name":"DC Comics"},"image":{"original_url":"https://cv/owls.jpg"},
                        "site_detail_url":"https://comicvine.gamespot.com/court-of-owls/4045-55/",
                        "issues":[{"id":30,"name":"Knife Trick","site_detail_url":"https://cv/30"},
                                  {"id":10,"name":"Trust Fall"},{"id":20,"name":"Gone"},{"id":10,"name":"dup"}]}""",
                    )
                    "/api/issues/" -> ok(
                        """[{"id":10,"name":"Trust Fall","issue_number":"2","volume":{"id":1,"name":"Batman"},"cover_date":"2011-12-01"},
                            {"id":30,"name":"Knife Trick","issue_number":"1","volume":{"id":1,"name":"Batman"},"cover_date":"2011-11-01"}]""",
                    )
                    else -> error("unexpected ${request.url}")
                }
            },
        )
        val arc = api.storyArc("k", 55)
        assertEquals(2, requests.size)
        val batch = requests[1]
        assertEquals("/api/issues/", batch.url.encodedPath)
        assertEquals("id:30|10|20", batch.url.parameters["filter"])
        assertEquals("k", batch.url.parameters["api_key"])
        assertEquals(listOf(30, 10, 20), arc.issues.map { it.id })
        assertEquals(listOf("1", "2", null), arc.issues.map { it.issueNumber })
        assertEquals("Batman", arc.issues[0].volumeName)
        // An issue the batch left out keeps the arc's own name.
        assertEquals("Gone", arc.issues[2].name)
        assertEquals("Court of Owls", arc.name)
        assertEquals("Owls attack.", arc.about)
        assertEquals("DC Comics", arc.publisher)
        assertEquals("https://cv/owls.jpg", arc.coverUrl)
        assertEquals("https://comicvine.gamespot.com/court-of-owls/4045-55/", arc.webUrl)
    }

    @Test
    fun anArcWithNoIssuesAsksOnce() = runTest {
        val arc = ComicVineApi(client(body = ok("""{"id":7,"name":"Empty","issues":""}"""))).storyArc("k", 7)
        assertTrue(arc.issues.isEmpty())
        assertEquals(1, requests.size)
    }

    @Test
    fun plainTextDecodesEntitiesAndDropsEmptyResults() {
        assertEquals("A — B “c” é", cvPlainText("<div>A &mdash; B &ldquo;c&rdquo; &#xE9;</div>"))
        assertNull(cvPlainText("<p> </p><br>"))
        assertEquals("one\n\ntwo", cvPlainText("<p>one</p>\n\n\n<p>two</p>"))
    }
}

package net.dexxicon.reader.core.serverapi.metron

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
import io.ktor.http.headers
import io.ktor.serialization.kotlinx.json.json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json

/** issue #587 — Metron's REST answers, paging and limits. */
class MetronApiTest {

    private val requests = mutableListOf<HttpRequestData>()

    private class Reply(val body: String, val status: HttpStatusCode = HttpStatusCode.OK, val extra: Map<String, String> = emptyMap())

    /** Answers with [replies] in turn, repeating the last one. */
    private fun client(vararg replies: Reply) = HttpClient(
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
    ) {
        install(ContentNegotiation) { json(Json { ignoreUnknownKeys = true; explicitNulls = false }) }
    }

    private fun api(vararg replies: Reply) = MetronApi(client(*replies))

    private fun sentBody(request: HttpRequestData): String =
        (request.body as? TextContent)?.text ?: (request.body as OutgoingContent.ByteArrayContent).bytes().decodeToString()

    private val issueRow = """{"id":50,"series":{"id":15,"name":"Asgardians of the Galaxy","volume":1,"year_began":2018},
        "number":"1","issue":"Asgardians of the Galaxy (2018) #1","cover_date":"2018-11-01","store_date":"2018-09-05",
        "image":"https://static.metron.cloud/media/issue/2018/11/15/6594966-01.jpg","cover_hash":"c585eb18bf1e5423",
        "modified":"2024-12-28T13:27:10.206628-05:00"}"""

    @Test
    fun everyCallSendsTheBearerTokenAndSaysWhoWeAre() = runTest {
        assertTrue(api(Reply("""{"count":0,"next":null,"previous":null,"results":[]}""")).checkToken("tok"))
        val request = requests.single()
        assertEquals("Bearer tok", request.headers[HttpHeaders.Authorization])
        assertEquals(Metron.USER_AGENT_VALUE, request.headers[HttpHeaders.UserAgent])
        assertEquals("https://metron.cloud/api/series_type/", request.url.toString())
    }

    @Test
    fun findIssuesSendsTheFiltersAndReadsTheRows() = runTest {
        val api = api(Reply("""{"count":1,"next":null,"previous":null,"results":[$issueRow]}"""))
        val found = api.findIssues("tok", seriesName = "Asgardians of the Galaxy", number = "1", coverYear = 2018, cvId = 650_000)
        val url = requests.single().url
        assertEquals("/api/issue/", url.encodedPath)
        assertEquals("Asgardians of the Galaxy", url.parameters["series_name"])
        assertEquals("1", url.parameters["number"])
        assertEquals("2018", url.parameters["cover_year"])
        assertEquals("650000", url.parameters["cv_id"])
        val issue = found.single()
        assertEquals(50, issue.id)
        assertEquals(MtSeriesRef(15, "Asgardians of the Galaxy", 2018), issue.series)
        assertEquals("2018-09-05", issue.storeDate)
        assertEquals("https://static.metron.cloud/media/issue/2018/11/15/6594966-01.jpg", issue.coverUrl)
        assertNull(issue.cvId)
    }

    @Test
    fun findIssuesWithNoFilterAsksNothing() = runTest {
        assertTrue(api(Reply("{}")).findIssues("tok", seriesName = "  ").isEmpty())
        assertTrue(requests.isEmpty())
    }

    @Test
    fun anIssueHasItsCreditsCharactersArcsAndPage() = runTest {
        val api = api(
            Reply(
                """{"id":50,"publisher":{"id":1,"name":"Marvel"},
                "series":{"id":15,"name":"Asgardians of the Galaxy","sort_name":"Asgardians","volume":1,"year_began":2018,
                  "series_type":{"id":1,"name":"Ongoing Series"},"genres":[]},
                "number":"1","cover_date":"2018-11-01","store_date":"2018-09-05","image":null,"cv_id":650000,"gcd_id":null,
                "credits":[{"id":1,"creator":"Cullen Bunn","role":[{"id":1,"name":"Writer"}]},
                           {"id":2,"creator":"Matteo Lolli","role":[{"id":2,"name":"Penciller"},{"id":3,"name":"Inker"}]}],
                "characters":[{"id":7,"name":"Thor","modified":"2024-01-01T00:00:00Z"}],
                "arcs":[{"id":9,"name":"War of the Realms","modified":"2024-01-01T00:00:00Z"}],
                "resource_url":"https://metron.cloud/issue/asgardians-of-the-galaxy-2018-1/"}""",
            ),
        )
        val issue = api.issue("tok", 50)
        assertEquals("https://metron.cloud/api/issue/50/", requests.single().url.toString())
        assertEquals(650000, issue.summary.cvId)
        assertNull(issue.summary.coverUrl)
        assertEquals(listOf("Cullen Bunn" to listOf("Writer"), "Matteo Lolli" to listOf("Penciller", "Inker")), issue.creators)
        assertEquals(listOf("Thor"), issue.characters)
        assertEquals(listOf(9 to "War of the Realms"), issue.arcs)
        assertEquals("https://metron.cloud/issue/asgardians-of-the-galaxy-2018-1/", issue.webUrl)
    }

    @Test
    fun scrobbleSendsTheIssueDateAndRatingAndReadsTheItem() = runTest {
        val api = api(
            Reply(
                """{"id":789,"issue":{"id":12345,"series":{"id":3,"name":"Amazing Spider-Man","volume":1,"year_began":1963},
                "number":"300","cover_date":"1988-05-01","modified":"2026-01-08T14:30:00Z"},"is_read":true,
                "date_read":"2026-01-08T12:00:00Z","rating":4,"created":true,"modified":"2026-01-08T14:30:00Z"}""",
                HttpStatusCode.Created,
            ),
        )
        val item = api.scrobble("tok", 12345, "2026-01-08", 4)
        val request = requests.single()
        assertEquals(HttpMethod.Post, request.method)
        assertEquals("https://metron.cloud/api/collection/scrobble/", request.url.toString())
        val sent = sentBody(request)
        assertTrue("\"issue_id\":12345" in sent)
        assertTrue("\"date_read\":\"2026-01-08T12:00:00Z\"" in sent)
        assertTrue("\"rating\":4" in sent)
        assertEquals(MtCollectionItem(id = 789, issueId = 12345, read = true, dateRead = "2026-01-08T12:00:00Z", rating = 4), item)
    }

    @Test
    fun scrobbleLeavesOutWhatIsntGiven() = runTest {
        api(Reply("""{"id":1,"issue":{"id":2},"is_read":true,"created":false}""")).scrobble("tok", 2, null, null)
        val sent = sentBody(requests.single())
        assertEquals("{\"issue_id\":2}", sent)
    }

    @Test
    fun scrobbleDatesBecomeDateTimes() {
        assertEquals("2026-12-07T12:00:00Z", scrobbleDate("2026-12-07"))
        assertEquals("2026-12-07T21:30:00+01:00", scrobbleDate("2026-12-07T21:30:00+01:00"))
        assertNull(scrobbleDate(" "))
        assertNull(scrobbleDate(null))
    }

    @Test
    fun setRatingPatchesOnlyTheRatingAndCanClearIt() = runTest {
        val api = api(Reply("""{"id":789,"rating":5,"modified":"x"}"""), Reply("""{"id":789,"rating":null,"modified":"x"}"""))
        assertEquals(5, api.setRating("tok", 789, 5))
        assertNull(api.setRating("tok", 789, null))
        assertEquals(HttpMethod.Patch, requests[0].method)
        assertEquals("https://metron.cloud/api/collection/789/", requests[0].url.toString())
        assertEquals("{\"rating\":5}", sentBody(requests[0]))
        assertEquals("{\"rating\":null}", sentBody(requests[1]))
    }

    @Test
    fun collectionItemForListsTheSeriesAndPicksTheIssue() = runTest {
        val api = api(
            Reply(
                """{"count":2,"next":null,"previous":null,"results":[
                {"id":1,"user":{"id":5,"username":"me"},"issue":{"id":10,"series":{"id":3,"name":"X","volume":1,"year_began":1963},"number":"1"},
                 "is_read":false,"read_dates":[],"rating":null},
                {"id":2,"user":{"id":5,"username":"me"},"issue":{"id":11,"series":{"id":3,"name":"X","volume":1,"year_began":1963},"number":"2"},
                 "is_read":true,"read_dates":[{"id":8,"read_date":"2026-03-20T19:30:00Z","created_on":"x"},{"id":7,"read_date":"2026-01-15T14:00:00Z","created_on":"x"}],
                 "rating":3}]}""",
            ),
        )
        val item = api.collectionItemFor("tok", issueId = 11, seriesId = 3)
        assertEquals("3", requests.single().url.parameters["issue__series"])
        assertEquals(MtCollectionItem(id = 2, issueId = 11, read = true, dateRead = "2026-03-20T19:30:00Z", rating = 3), item)
        assertNull(api.collectionItemFor("tok", issueId = 99, seriesId = 3))
    }

    @Test
    fun havingAListAsksTheListRoutesThatOnlyRead() = runTest {
        // issue #594 — pull_list/series/ and wish_list/items/ make the list; these routes don't.
        val none = api(Reply("""{"count":0,"next":null,"previous":null,"results":[]}"""))
        assertEquals(false, none.hasPullList("tok"))
        assertEquals(false, none.hasWishList("tok"))
        assertEquals(listOf("/api/pull_list/", "/api/wish_list/"), requests.map { it.url.encodedPath })
        requests.clear()
        val one = api(Reply("""{"count":1,"next":null,"previous":null,"results":[{"id":4,"series_count":2,"modified":"x"}]}"""))
        assertTrue(one.hasPullList("tok"))
        assertEquals(HttpMethod.Get, requests.single().method)
    }

    @Test
    fun aSeriesYouCollectNoneOfHasNoItems() = runTest {
        val api = api(Reply("""{"count":0,"next":null,"previous":null,"results":[]}"""))
        assertTrue(api.collectionForSeries("tok", 3).isEmpty())
        assertEquals("3", requests.single().url.parameters["issue__series"])
    }

    @Test
    fun readingListItemsFollowNextInOrder() = runTest {
        val api = api(
            Reply(
                """{"count":3,"next":"https://metron.cloud/api/reading_list/4/items/?page=2","previous":null,"results":[
                {"id":1,"issue":{"id":100,"series":{"id":1,"name":"A","volume":1,"year_began":2000},"number":"1","cv_id":11},"order":1,"issue_type":"Core"},
                {"id":2,"issue":{"id":101,"series":{"id":1,"name":"A","volume":1,"year_began":2000},"number":"2"},"order":2,"issue_type":"Core"}]}""",
            ),
            Reply(
                """{"count":3,"next":null,"previous":"https://metron.cloud/api/reading_list/4/items/","results":[
                {"id":3,"issue":{"id":200,"series":{"id":2,"name":"B","volume":1,"year_began":2001},"number":"7"},"order":null,"issue_type":"Tie-In"}]}""",
            ),
        )
        val items = api.readingListItems("tok", 4)
        assertEquals("https://metron.cloud/api/reading_list/4/items/", requests[0].url.toString())
        assertEquals("https://metron.cloud/api/reading_list/4/items/?page=2", requests[1].url.toString())
        assertEquals(listOf(100, 101, 200), items.map { it.issue.id })
        assertEquals(listOf(1, 2, 3), items.map { it.order })
        assertEquals(11, items.first().issue.cvId)
    }

    @Test
    fun wishListFollowsNextAndReadsStatusAndPriority() = runTest {
        val api = api(
            Reply(
                """{"count":2,"next":"https://metron.cloud/api/wish_list/items/?page=2","previous":null,"results":[
                {"id":42,"issue":{"id":5001,"series":{"id":789,"name":"Amazing Fantasy","volume":1,"year_began":1962},"number":"15","cover_date":"1962-08-01"},
                 "status":"Wanted","priority":1,"desired_grade":"6.0","modified":"x"}]}""",
            ),
            Reply(
                """{"count":2,"next":null,"previous":null,"results":[
                {"id":43,"issue":{"id":5002,"series":{"id":789,"name":"Amazing Fantasy","volume":1,"year_began":1962},"number":"16"},
                 "status":"Found","priority":3,"modified":"x"}]}""",
            ),
        )
        val wishes = api.wishList("tok")
        assertEquals(2, requests.size)
        assertEquals(listOf(42, 43), wishes.map { it.id })
        assertEquals(listOf("Wanted", "Found"), wishes.map { it.status })
        assertEquals(listOf(1, 3), wishes.map { it.priority })
        assertEquals("Amazing Fantasy", wishes.first().issue.series?.name)
    }

    @Test
    fun pagingStopsAtTheCapAndAtAnotherHost() = runTest {
        val endless = api(Reply("""{"count":9999,"next":"https://metron.cloud/api/wish_list/items/?page=2","results":[]}"""))
        endless.wishList("tok")
        assertEquals(Metron.MAX_PAGES, requests.size)
        requests.clear()
        val elsewhere = api(Reply("""{"count":2,"next":"https://evil.example/steal?page=2","results":[]}"""))
        elsewhere.wishList("tok")
        assertEquals(1, requests.size)
    }

    @Test
    fun aNextLinkOnPlainHttpStaysOnHttps() = runTest {
        val api = api(
            Reply("""{"count":0,"next":"http://metron.cloud/api/pull_list/series/?page=2","results":[]}"""),
            Reply("""{"count":0,"next":null,"results":[]}"""),
        )
        api.pullListSeries("tok")
        assertEquals("https://metron.cloud/api/pull_list/series/?page=2", requests[1].url.toString())
    }

    @Test
    fun pullListIssuesSendTheStoreDates() = runTest {
        val api = api(Reply("""{"count":1,"next":null,"previous":null,"results":[$issueRow]}"""))
        val issues = api.pullListIssues("tok", after = "2026-12-01", before = "2026-12-31")
        val url = requests.single().url
        assertEquals("/api/pull_list/issues/", url.encodedPath)
        assertEquals("2026-12-01", url.parameters["store_date_after"])
        assertEquals("2026-12-31", url.parameters["store_date_before"])
        assertEquals(50, issues.single().id)
        requests.clear()
        api.pullListIssues("tok", after = null, before = null)
        assertTrue(requests.single().url.parameters.isEmpty())
    }

    @Test
    fun pullListSeriesReadTheNameFromSeries() = runTest {
        val api = api(
            Reply(
                """{"count":1,"next":null,"previous":null,"results":[{"id":7,"series":{"id":123,"series":"Amazing Spider-Man (1963)",
                "year_began":1963,"year_end":null,"volume":1,"modified":"x"},"added_on":"x"}]}""",
            ),
        )
        assertEquals(listOf(MtSeriesRef(123, "Amazing Spider-Man (1963)", 1963)), api.pullListSeries("tok"))
    }

    @Test
    fun pullAndWishListWritesUseTheirSlashedPaths() = runTest {
        val api = api(Reply("""{"id":7}""", HttpStatusCode.Created), Reply("", HttpStatusCode.NoContent))
        api.addToPullList("tok", 123)
        api.removeFromPullList("tok", 123)
        api.addToWishList("tok", 5001)
        api.removeFromWishList("tok", 42)
        assertEquals(
            listOf(
                "POST https://metron.cloud/api/pull_list/series/add/",
                "DELETE https://metron.cloud/api/pull_list/series/123/remove/",
                "POST https://metron.cloud/api/wish_list/items/add/",
                "DELETE https://metron.cloud/api/wish_list/items/42/remove/",
            ),
            requests.map { "${it.method.value} ${it.url}" },
        )
        assertEquals("{\"series_id\":123}", sentBody(requests[0]))
        assertEquals("{\"issue_id\":5001}", sentBody(requests[2]))
    }

    @Test
    fun readingListsKeepOnlyTheOwnersExactName() = runTest {
        val api = api(
            Reply(
                """{"count":2,"next":null,"previous":null,"results":[
                {"id":1,"name":"Civil War","slug":"civil-war","user":{"id":5,"username":"Dexx"},"list_type":"Event","is_private":true,
                 "attribution_source":"","average_rating":null,"rating_count":0,"modified":"x"},
                {"id":2,"name":"Other","slug":"other","user":{"id":6,"username":"dexxfan"},"list_type":"Story","is_private":false,
                 "attribution_source":"CBRO","average_rating":4.5,"rating_count":2,"modified":"x"}]}""",
            ),
        )
        val lists = api.readingLists("tok", owner = "dexx")
        assertEquals("dexx", requests.single().url.parameters["username"])
        val list = lists.single()
        assertEquals("Civil War", list.name)
        assertEquals("Dexx", list.owner)
        assertTrue(list.isPrivate)
        assertNull(list.source)
        assertEquals("https://metron.cloud/reading-lists/civil-war/", Metron.readingListUrl(list.slug!!))
    }

    @Test
    fun collectionStatsAndMissingIssues() = runTest {
        val api = api(
            Reply("""{"total_items":1234,"total_quantity":1350,"total_value":"1.00","read_count":890,"unread_count":344,"by_format":[]}"""),
            Reply("""{"count":1,"next":null,"previous":null,"results":[{"id":9,"series":{"id":3,"name":"X","volume":1,"year_began":1963},"number":"4","cover_date":"1963-09-01"}]}"""),
        )
        assertEquals(MtCollectionStats(1234, 890, 344), api.collectionStats("tok"))
        assertEquals(listOf(9), api.missingIssues("tok", 3).map { it.id })
        assertEquals("https://metron.cloud/api/collection/missing_issues/3/", requests[1].url.toString())
    }

    @Test
    fun aTurnedDownTokenIsAnAuthError() = runTest {
        val unauthorized = api(Reply("""{"detail":"Invalid token."}""", HttpStatusCode.Unauthorized))
        val e = assertFailsWith<MetronAuthException> { unauthorized.checkToken("bad") }
        assertEquals("Invalid token.", e.message)
        assertFailsWith<MetronAuthException> { api(Reply("{}", HttpStatusCode.Forbidden)).wishList("tok") }
    }

    @Test
    fun theRequestLimitCarriesRetryAfter() = runTest {
        val busy = api(Reply("""{"detail":"Request was throttled."}""", HttpStatusCode.TooManyRequests, mapOf(HttpHeaders.RetryAfter to "42")))
        val e = assertFailsWith<MetronApiException> { busy.issue("tok", 1) }
        assertEquals(429, e.status)
        assertEquals(42, e.retryAfterSeconds)
        assertNull(retryAfterSeconds(null))
        assertEquals(2, retryAfterSeconds("1.2"))
    }

    @Test
    fun otherFailuresCarryTheirStatusAndDetail() = runTest {
        val missing = assertFailsWith<MetronApiException> {
            api(Reply("""{"detail":"Issue with id 9 not found."}""", HttpStatusCode.NotFound)).scrobble("tok", 9, null, null)
        }
        assertEquals(404, missing.status)
        assertEquals("Issue with id 9 not found.", missing.message)
        assertNull(missing.retryAfterSeconds)
        val down = assertFailsWith<MetronApiException> { api(Reply("", HttpStatusCode.BadGateway)).collectionStats("tok") }
        assertEquals(502, down.status)
    }

    @Test
    fun webLinksUseTheIdRedirects() {
        assertEquals("https://metron.cloud/issue/50/", Metron.issueUrl(50))
        assertEquals("https://metron.cloud/series/15/", Metron.seriesUrl(15))
    }
}

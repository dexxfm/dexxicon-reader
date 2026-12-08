package net.dexxicon.reader.core.serverapi.hardcover

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.request.HttpRequestData
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.OutgoingContent
import io.ktor.http.content.TextContent
import io.ktor.http.headersOf
import io.ktor.serialization.kotlinx.json.json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json

/** issue #568 — Hardcover's sign-in redirect, and its GraphQL answers. */
class HardcoverApiTest {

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
    fun redirectGivesTheCodeOnlyWithTheRightStateAndIssuer() {
        val ok = HardcoverOAuth.readRedirect("dexxicon://hardcover?code=abc&state=s1&iss=https%3A%2F%2Fapi.hardcover.app", "s1")
        assertEquals(HardcoverRedirect.Code("abc"), ok)
        assertIs<HardcoverRedirect.Failed>(HardcoverOAuth.readRedirect("dexxicon://hardcover?code=abc&state=other", "s1"))
        assertIs<HardcoverRedirect.Failed>(
            HardcoverOAuth.readRedirect("dexxicon://hardcover?code=abc&state=s1&iss=https%3A%2F%2Fevil.example", "s1"),
        )
        assertEquals(HardcoverRedirect.Cancelled, HardcoverOAuth.readRedirect("dexxicon://hardcover?error=access_denied&state=s1", "s1"))
    }

    @Test
    fun authorizeUrlAsksForPkceAndTheAppsRedirect() {
        val url = HardcoverOAuth.authorizeUrl("s1", "challenge")
        assertTrue(url.startsWith("https://hardcover.app/oauth2/authorize?"))
        assertTrue("code_challenge_method=S256" in url)
        assertTrue("redirect_uri=dexxicon%3A%2F%2Fhardcover" in url)
        assertTrue("client_id=${HardcoverOAuth.CLIENT_ID}" in url)
    }

    @Test
    fun queriesSendTheTokenAndReadTopReviews() = runTest {
        val api = HardcoverApi(
            client(
                body = """{"data":{"user_books":[{"id":1,"rating":4.5,"likes_count":3,"review_has_spoilers":true,
                    "review_raw":"Good","reviewed_at":"2021-10-08T00:00:00","user":{"username":"ek","name":null}}]}}""",
            ),
        )
        val reviews = api.topReviews("tok", 188628)
        assertEquals("Bearer tok", requests.single().headers[HttpHeaders.Authorization])
        val sent = ((requests.single().body as? TextContent)?.text ?: (requests.single().body as OutgoingContent.ByteArrayContent).bytes().decodeToString())
        assertTrue("\"b\":188628" in sent)
        assertEquals(4.5, reviews.single().rating)
        assertTrue(reviews.single().hasSpoilers)
        assertNull(reviews.single().user?.name)
    }

    @Test
    fun anExpiredTokenIsAnAuthError() = runTest {
        val api = HardcoverApi(client(body = """{"errors":[{"message":"Could not verify JWT: JWTExpired","extensions":{"code":"invalid-jwt"}}]}"""))
        assertFailsWith<HardcoverAuthException> { api.me("tok") }
        val unauthorized = HardcoverApi(client(HttpStatusCode.Unauthorized, "{}"))
        assertFailsWith<HardcoverAuthException> { unauthorized.me("tok") }
    }

    @Test
    fun aMutationErrorIsReported() = runTest {
        val api = HardcoverApi(client(body = """{"data":{"update_user_book":{"id":null,"error":"Not allowed"}}}"""))
        val e = assertFailsWith<HardcoverApiException> { api.updateUserBook("tok", 9, kotlinx.serialization.json.JsonObject(emptyMap())) }
        assertEquals("Not allowed", e.message)
        assertNull(e.status)
    }

    @Test
    fun theRequestLimitAndServerErrorsCarryTheirStatus() = runTest {
        val busy = assertFailsWith<HardcoverApiException> { HardcoverApi(client(HttpStatusCode.TooManyRequests, "{}")).me("tok") }
        assertEquals(429, busy.status)
        val down = assertFailsWith<HardcoverApiException> { HardcoverApi(client(HttpStatusCode.BadGateway, "")).me("tok") }
        assertEquals(502, down.status)
    }

    @Test
    fun searchReadsTypesenseHits() = runTest {
        val api = HardcoverApi(
            client(
                body = """{"data":{"search":{"results":{"hits":[{"document":{"id":"33437","title":"Ivanhoe",
                    "author_names":["Sir Walter Scott"],"pages":528,"users_count":493,"release_year":1819,"slug":"ivanhoe"}}]}}}}""",
            ),
        )
        val hit = api.searchBooks("tok", "Ivanhoe Walter Scott").single()
        assertEquals(33437, hit.bookId)
        assertEquals(listOf("Sir Walter Scott"), hit.authors)
        assertEquals(528, hit.pages)
    }

    /** issue #569 */
    @Test
    fun friendsBooksAskForYourFollowsAndReadEachLatest() = runTest {
        val api = HardcoverApi(
            client(
                body = """{"data":{"me":[{"followed_users":[
                    {"followed_user":{"id":7,"username":"mayar","name":"Maya R.","image":null,"user_books":[
                      {"id":9,"status_id":2,"rating":null,"review_raw":null,"has_review":false,"review_has_spoilers":false,
                       "reviewed_at":null,"updated_at":"2026-12-03T10:00:00+00:00",
                       "book":{"id":188628,"title":"Middlemarch","slug":"middlemarch","image":{"url":"https://img/m.jpg"},
                         "contributions":[{"author":{"name":"George Eliot"}}]},
                       "user_book_reads":[{"id":3,"progress":41.2,"started_at":"2026-11-30","finished_at":null}]}]}},
                    {"followed_user":{"id":8,"username":"theo","name":null,"user_books":[
                      {"id":10,"status_id":3,"updated_at":"2026-12-05T10:00:00+00:00","book":{"id":5,"title":"Emma"}}]}}]}]}}""",
            ),
        )
        val rows = api.friendsBooks("tok", bookId = 188628)
        val sent = ((requests.single().body as? TextContent)?.text ?: (requests.single().body as OutgoingContent.ByteArrayContent).bytes().decodeToString())
        assertTrue("\"book_id\":{\"_eq\":188628}" in sent)
        assertTrue("\"has_review\":{\"_eq\":true}" in sent)
        // Newest first across everyone you follow.
        assertEquals(listOf("theo", "mayar"), rows.map { it.user.username })
        val row = rows.last()
        assertEquals("mayar", row.user.username)
        assertEquals("George Eliot", row.book.contributions.single().author?.name)
        assertEquals(2, row.userBook.statusId)
        assertEquals(41.2, row.userBook.reads.single().progress)
    }

    @Test
    fun followingGivesTheCountAndThePeople() = runTest {
        val api = HardcoverApi(
            client(
                body = """{"data":{"me":[{"followed_users_count":12,"followed_users":[
                    {"followed_user":{"id":7,"username":"mayar","name":"Maya R.","image":{"url":"https://img/a.jpg"}}}]}]}}""",
            ),
        )
        val following = api.following("tok")
        assertEquals(12, following.count)
        assertEquals("Maya R.", following.users.single().name)
        assertEquals("https://img/a.jpg", following.users.single().image?.url)
    }

    @Test
    fun aReadersProfileIsTheirAtNameOnHardcover() {
        assertEquals("https://hardcover.app/@mayar", HardcoverOAuth.profileUrl("mayar"))
        assertEquals("https://hardcover.app/@theo", HardcoverOAuth.profileUrl(" @theo "))
        assertEquals("https://hardcover.app/@a%20b", HardcoverOAuth.profileUrl("a b"))
    }

    @Test
    fun aRotatedRefreshTokenComesBack() = runTest {
        val auth = HardcoverAuthApi(client(body = """{"access_token":"hc_at_2","refresh_token":"hc_rt_2","expires_in":604800,"token_type":"Bearer"}"""))
        val tokens = auth.refresh("hc_rt_1")
        assertEquals("hc_rt_2", tokens.refreshToken)
        val form = (requests.single().body as OutgoingContent).let { (it as? io.ktor.client.request.forms.FormDataContent)?.formData }
        assertEquals("refresh_token", form?.get("grant_type"))
        assertEquals(HardcoverOAuth.CLIENT_ID, form?.get("client_id"))
    }

    @Test
    fun aTurnedAwayRefreshIsAnAuthError() = runTest {
        val auth = HardcoverAuthApi(client(HttpStatusCode.BadRequest, """{"error":"invalid_grant"}"""))
        assertFailsWith<HardcoverAuthException> { auth.refresh("hc_rt_old") }
    }

    @Test
    fun trendingSendsThePeriodAndPageAndReadsTheIds() = runTest {
        val api = HardcoverApi(client(body = """{"data":{"books_trending":{"ids":[3,1,2],"error":null}}}"""))
        val ids = api.trending("tok", HardcoverTrendingPeriod.THREE_MONTHS, limit = 20, offset = 40)
        assertEquals(listOf(3, 1, 2), ids)
        val sent = ((requests.single().body as? TextContent)?.text ?: (requests.single().body as OutgoingContent.ByteArrayContent).bytes().decodeToString())
        assertTrue("\"d\":\"three_month\"" in sent)
        assertTrue("\"n\":20" in sent)
        assertTrue("\"o\":40" in sent)
    }

    @Test
    fun trendingWithAnErrorFails() = runTest {
        val api = HardcoverApi(client(body = """{"data":{"books_trending":{"ids":[],"error":"Too many"}}}"""))
        assertFailsWith<HardcoverApiException> { api.trending("tok", HardcoverTrendingPeriod.WEEK, 20, 0) }
    }

    @Test
    fun booksByIdsKeepTheAskedOrderAndTheFirstAuthor() = runTest {
        val api = HardcoverApi(
            client(
                body = """{"data":{"books":[
                    {"id":1,"title":"One","release_year":2021,"image":{"url":"https://x/1.jpg"},
                     "contributions":[{"contribution":"Narrator","author":{"name":"Reader"}},{"contribution":null,"author":{"name":"Writer"}}]},
                    {"id":3,"title":"Three","contributions":[]}
                ]}}""",
            ),
        )
        val books = api.booksByIds("tok", listOf(3, 2, 1))
        assertEquals(listOf(3, 1), books.map { it.id })
        assertEquals("Writer", books[1].author)
        assertEquals(2021, books[1].releaseYear)
        assertEquals("https://x/1.jpg", books[1].image?.url)
        assertNull(books[0].author)
        assertTrue(api.booksByIds("tok", emptyList()).isEmpty())
        assertEquals(1, requests.size)
    }

    /** issue #583 — shapes as Hardcover sent them on 7 Dec 2026 (read-only probes). */
    @Test
    fun nextAboutReadsGenresSeriesAndLists() = runTest {
        val api = HardcoverApi(
            client(
                body = """{"data":{"books":[{"id":427578,
                    "cached_tags":{"Tag":[{"tag":"Plot driven","count":134}],
                      "Genre":[{"tag":"Science Fiction","count":69,"tagSlug":"science-fiction"},{"tag":"Space","count":15}]},
                    "book_series":[{"position":1.0,"series_id":1026},{"position":null,"series_id":7}],
                    "list_books":[{"list":{"list_books":[{"book_id":1},{"book_id":2}]}},{"list":{"list_books":[]}}]}]}}""",
            ),
        )
        val about = api.nextAbout("tok", 427578)!!
        assertEquals(listOf(HardcoverGenre("Science Fiction", 69), HardcoverGenre("Space", 15)), about.genres)
        assertEquals(listOf(HardcoverSeriesPlace(1026, 1.0), HardcoverSeriesPlace(7, null)), about.series)
        assertEquals(listOf(listOf(1, 2), emptyList()), about.lists)
        assertNull(HardcoverApi(client(body = """{"data":{"books":[]}}""")).nextAbout("tok", 1))
    }

    @Test
    fun seriesEntriesKeepPositionAndReaders() = runTest {
        val api = HardcoverApi(
            client(
                body = """{"data":{"book_series":[
                    {"position":1,"book_id":10,"book":{"users_count":7899}},
                    {"position":1.5,"book_id":15,"book":{"users_count":1420}},
                    {"position":2,"book_id":20,"book":null}
                ]}}""",
            ),
        )
        assertEquals(
            listOf(HardcoverSeriesEntry(1.0, 10, 7899), HardcoverSeriesEntry(1.5, 15, 1420), HardcoverSeriesEntry(2.0, 20, 0)),
            api.seriesEntries("tok", 1026),
        )
    }

    @Test
    fun genreFilterGenreBooksAndMyStatuses() = runTest {
        val filter = HardcoverApi(client(body = """{"data":{"books":[{"id":377938},{"id":427578}]}}"""))
        assertEquals(setOf(377938, 427578), filter.inGenres("tok", listOf(1, 377938, 427578), listOf("Science Fiction")))
        assertTrue(filter.inGenres("tok", emptyList(), listOf("x")).isEmpty())
        val genre = HardcoverApi(client(body = """{"data":{"books":[{"id":5},{"id":6}]}}"""))
        assertEquals(listOf(5, 6), genre.genreBooks("tok", "Science Fiction", 10))
        val mine = HardcoverApi(client(body = """{"data":{"me":[{"user_books":[{"book_id":427578,"status_id":3}]}]}}"""))
        assertEquals(mapOf(427578 to 3), mine.myStatuses("tok", listOf(427578, 377938)))
    }

    /** issue #573 — your lists, Owned left out; a new list's id and slug; the scopes asked for. */
    @Test
    fun myListsLeaveOutOwnedAndKeepTheBooksInOrder() = runTest {
        val api = HardcoverApi(
            client(
                body = """{"data":{"me":[{"lists":[
                    {"id":1,"name":"Owned","slug":"owned","privacy_setting_id":1,"ranked":false,"books_count":12,"list_books":[]},
                    {"id":7,"name":"Gothic winter","slug":"gothic-winter","description":"Long nights.","privacy_setting_id":3,
                     "ranked":true,"books_count":2,"list_books":[
                       {"id":70,"position":1,"book_id":11,"book":{"id":11,"slug":"uncle-silas","title":"Uncle Silas","image":{"url":"u"},
                        "contributions":[{"contribution":null,"author":{"name":"J. S. Le Fanu"}}]}},
                       {"id":71,"position":2,"book_id":12,"book":{"id":12,"title":"Carmilla"}}]}]}]}}""",
            ),
        )
        val lists = api.myLists("tok")
        assertEquals(listOf(7), lists.map { it.id })
        val gothic = lists.single()
        assertEquals(3, gothic.privacy)
        assertTrue(gothic.ranked)
        assertEquals(listOf(11, 12), gothic.books.map { it.bookId })
        assertEquals("J. S. Le Fanu", gothic.books.first().book?.author)
    }

    @Test
    fun insertListGivesItsIdAndSlug() = runTest {
        val api = HardcoverApi(client(body = """{"data":{"insert_list":{"id":42,"errors":null,"list":{"slug":"sea-stories"}}}}"""))
        assertEquals(42 to "sea-stories", api.insertList("tok", "Sea stories", null, 3, ranked = true))
        val sent = ((requests.single().body as? TextContent)?.text ?: (requests.single().body as OutgoingContent.ByteArrayContent).bytes().decodeToString())
        assertTrue("\"privacy_setting_id\":3" in sent)
        assertTrue("\"ranked\":true" in sent)
    }

    @Test
    fun signInAsksForLists() {
        assertTrue("read:lists" in HardcoverOAuth.SCOPES.split(" "))
        assertTrue("write:lists" in HardcoverOAuth.SCOPES.split(" "))
    }
}

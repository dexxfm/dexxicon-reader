package net.dexxicon.reader.core.serverapi.review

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
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** issue #569 — what Kavita shares between readers, as the app reads it. */
class KavitaSocialApiTest {

    private val requests = mutableListOf<HttpRequestData>()

    private fun api(status: HttpStatusCode = HttpStatusCode.OK, body: String) = KavitaSocialApi(
        HttpClient(
            MockEngine { request ->
                requests += request
                respond(body, status, headersOf(HttpHeaders.ContentType, "application/json"))
            },
        ) { install(ContentNegotiation) { json(Json { ignoreUnknownKeys = true; explicitNulls = false }) } },
    )

    @Test
    fun youAreAnAdminWhenKavitaSaysSo() = runTest {
        val me = api(body = """{"id":1,"username":"admin","roles":["Admin","Login","Download"],"token":"x"}""").me("https://k/api/Account/refresh-account")
        assertTrue(me.body()!!.isAdmin)
        assertEquals(1, me.body()!!.id)
        val reader = api(body = """{"id":4,"username":"sam","roles":["Login","Read Only"]}""").me("https://k/api/Account/refresh-account")
        assertFalse(reader.body()!!.isAdmin)
    }

    @Test
    fun aReadersReviewsComeWithTheirSeries() = runTest {
        val reviews = api(
            body = """[{"id":11,"body":"<p>Lovely.</p>","seriesId":12,"chapterId":null,"libraryId":2,"username":"sam","rating":4.5,
                "series":{"id":12,"name":"Saga","libraryId":2,"pages":300},"createdUtc":"2026-12-02T08:30:00.1234567",
                "writers":[{"id":1,"name":"Brian K. Vaughan"}]}]""",
        ).reviewsBy("https://k/api/Review/all?userId=4").body()!!
        assertEquals("Saga", reviews.single().series?.name)
        assertEquals(4.5f, reviews.single().rating)
        assertEquals("Brian K. Vaughan", reviews.single().writers.single().name)
    }

    @Test
    fun theSeriesPageListsReviewsWithWhoWroteThem() = runTest {
        val detail = api(
            body = """{"reviews":[{"body":"x","bodyJustText":"x","seriesId":12,"username":"sam","userId":4,"rating":3,"isExternal":false},
                {"body":"y","seriesId":12,"username":"AniList user","userId":0,"isExternal":true,"provider":1}],"ratings":[]}""",
        ).seriesDetailPlus("https://k/api/Metadata/series-detail-plus?seriesId=12&libraryType=2").body()!!
        assertEquals(listOf(4, 0), detail.reviews.map { it.userId })
        assertTrue(detail.reviews.last().isExternal)
    }

    @Test
    fun preferencesGoBackWhole() = runTest {
        val api = api(body = """{"locale":"en","socialPreferences":{"shareReviews":true}}""")
        val prefs = JsonObject(mapOf("locale" to JsonPrimitive("en"), "socialPreferences" to JsonObject(mapOf("shareReviews" to JsonPrimitive(true)))))
        val saved = api.savePreferences("https://k/api/Users/update-preferences", prefs)
        assertTrue(saved.isSuccessful)
        val sent = (requests.single().body as? TextContent)?.text ?: (requests.single().body as OutgoingContent.ByteArrayContent).bytes().decodeToString()
        assertTrue("\"locale\":\"en\"" in sent)
        assertTrue("\"shareReviews\":true" in sent)
    }

    @Test
    fun anAdminOnlyListIsTurnedAwayForOthers() = runTest {
        val members = api(HttpStatusCode.Forbidden, "").members("https://k/api/Users")
        assertEquals(403, members.code())
    }
}

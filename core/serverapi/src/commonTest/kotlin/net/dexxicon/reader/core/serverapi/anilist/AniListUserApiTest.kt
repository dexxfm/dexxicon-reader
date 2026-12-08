package net.dexxicon.reader.core.serverapi.anilist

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
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** issue #603 — AniList as the signed-in reader: sign-in redirect, list saves, lists and follows. */
class AniListUserApiTest {

    private val requests = mutableListOf<HttpRequestData>()

    private fun api(status: HttpStatusCode = HttpStatusCode.OK, body: String) = AniListUserApi(
        AniListApi(
            HttpClient(
                MockEngine { request ->
                    requests += request
                    respond(body, status, headersOf(HttpHeaders.ContentType, "application/json"))
                },
            ) {
                install(ContentNegotiation) { json(Json { ignoreUnknownKeys = true; explicitNulls = false }) }
            },
        ),
    )

    private fun sent() = Json.parseToJsonElement(
        requests.last().body.let { (it as? TextContent)?.text ?: (it as OutgoingContent.ByteArrayContent).bytes().decodeToString() },
    ).jsonObject

    @Test
    fun theTokenComesBackInTheFragment() {
        val r = AniListOAuth.readRedirect("dexxicon://anilist#access_token=abc.def&token_type=Bearer&expires_in=31536000")
        assertEquals(AniListRedirect.Token("abc.def", 31_536_000), r)
        assertEquals(AniListRedirect.Cancelled, AniListOAuth.readRedirect("dexxicon://anilist?error=access_denied&error_description=no"))
        assertTrue(AniListOAuth.readRedirect("dexxicon://anilist") is AniListRedirect.Failed)
        assertEquals(
            "https://anilist.co/api/v2/oauth/authorize?client_id=59363&response_type=token",
            AniListOAuth.authorizeUrl(),
        )
    }

    @Test
    fun theViewerIsAskedWithTheToken() = runTest {
        val viewer = api(
            body = """{"data":{"Viewer":{"id":42,"name":"reader","siteUrl":"https://anilist.co/user/reader",
                "avatar":{"medium":"https://cdn/a.png"},
                "mediaListOptions":{"scoreFormat":"POINT_10","mangaList":{"customLists":["Sunday manga"]}}}}}""",
        ).viewer("tok")
        assertEquals("Bearer tok", requests.single().headers[HttpHeaders.Authorization])
        assertEquals(AniListViewer(42, "reader", "https://cdn/a.png", "https://anilist.co/user/reader", "POINT_10", listOf("Sunday manga")), viewer)
    }

    @Test
    fun aRefusedTokenSaysSignInAgain() = runTest {
        val api = api(HttpStatusCode.BadRequest, """{"errors":[{"message":"Invalid token","status":400}],"data":null}""")
        assertFailsWith<AniListAuthException> { api.viewer("old") }
    }

    @Test
    fun aSaveSendsOnlyWhatChanges() = runTest {
        val saved = api(
            body = """{"data":{"SaveMediaListEntry":{"id":9,"mediaId":30002,"status":"CURRENT","score":90.0,"progress":0,
                "progressVolumes":6,"customLists":[{"name":"Sunday manga","enabled":true},{"name":"Other","enabled":false}],"updatedAt":1796697213}}}""",
        ).save("tok", 30002, AniListEntryUpdate(status = AniListStatus.CURRENT, scoreRaw = 90, progressVolumes = 6))
        val body = sent()
        val query = body["query"]!!.jsonPrimitive.content
        val variables = body["variables"]!!.jsonObject
        assertTrue("\$scoreRaw: Int" in query && "progressVolumes: \$progressVolumes" in query)
        assertFalse("progress:" in query.replace("progressVolumes:", ""))
        assertFalse("customLists" in variables)
        assertEquals("CURRENT", variables["status"]!!.jsonPrimitive.content)
        assertEquals(listOf("Sunday manga"), saved.customLists)
        assertEquals(90, saved.score)
    }

    @Test
    fun customListsGoAsTheWholeSet() = runTest {
        api(body = """{"data":{"SaveMediaListEntry":{"id":9,"mediaId":1,"customLists":{"Sunday manga":true}}}}""")
            .save("tok", 1, AniListEntryUpdate(customLists = listOf("Sunday manga", "Comfort")))
        assertEquals(2, sent()["variables"]!!.jsonObject["customLists"]!!.jsonArray.size)
    }

    @Test
    fun listsAreReadWithStatusAndOwnListsApart() = runTest {
        val groups = api(
            body = """{"data":{"MediaListCollection":{"hasNextChunk":false,"lists":[
                {"name":"Reading","isCustomList":false,"status":"CURRENT","entries":[
                  {"id":1,"mediaId":30002,"status":"CURRENT","score":0,"progress":112,"progressVolumes":0,"customLists":null,
                   "media":{"id":30002,"idMal":2,"title":{"userPreferred":"Berserk"},"volumes":null,"siteUrl":"https://anilist.co/manga/30002",
                   "coverImage":{"large":"https://cdn/c.jpg"},"staff":{"nodes":[{"name":{"full":"Kentarou Miura"}}]}}}]},
                {"name":"Sunday manga","isCustomList":true,"status":null,"entries":[]}]}}}""",
        ).lists("tok", 42)
        assertEquals(2, groups.size)
        assertEquals(AniListStatus.CURRENT, groups[0].status)
        assertEquals("Berserk", groups[0].entries.single().manga.title)
        assertEquals(listOf("Kentarou Miura"), groups[0].entries.single().manga.authors)
        assertEquals(112, groups[0].entries.single().entry.progress)
        assertTrue(groups[1].isCustom)
    }

    @Test
    fun followingActivityIsMangaListUpdates() = runTest {
        val page = api(
            body = """{"data":{"Page":{"pageInfo":{"hasNextPage":true},"activities":[
                {"id":5,"status":"read chapter","progress":"110 - 112","createdAt":1796697213,"siteUrl":"https://anilist.co/activity/5",
                 "user":{"id":7,"name":"Kenji","avatar":{"medium":null}},
                 "media":{"id":154587,"idMal":126287,"title":{"userPreferred":"Sousou no Frieren"}}},
                {}]}}}""",
        ).followingActivity("tok", 1)
        assertTrue(page.hasMore)
        val a = page.items.single()
        assertEquals("Kenji", a.user.name)
        assertEquals("110 - 112", a.progress)
        assertEquals(126287, a.manga.idMal)
        assertTrue("isFollowing: true" in sent()["query"]!!.jsonPrimitive.content)
    }

    @Test
    fun aMangaAniListHasNotGotIsNull() = runTest {
        assertNull(api(HttpStatusCode.NotFound, """{"errors":[{"message":"Not Found.","status":404}],"data":{"Media":null}}""").mangaByMalId("tok", 1))
    }
}

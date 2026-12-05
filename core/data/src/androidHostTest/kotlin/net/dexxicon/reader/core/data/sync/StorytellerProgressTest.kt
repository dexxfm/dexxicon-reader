package net.dexxicon.reader.core.data.sync

import com.google.common.truth.Truth.assertThat
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.request.HttpRequestData
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.TextContent
import io.ktor.http.headersOf
import io.ktor.serialization.kotlinx.json.json
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import net.dexxicon.reader.core.model.ReadingStatus
import net.dexxicon.reader.core.serverapi.browse.StorytellerApi
import org.junit.Test

/** issue #354 — what's read from and written to a Storyteller book's position and status. */
class StorytellerProgressTest {

    private fun json(text: String) = Json.parseToJsonElement(text).jsonObject

    /** A locator as the app's Readium reader saves it. */
    private val readerLocator = """
        {"href":"OEBPS/ch3.xhtml","type":"application/xhtml+xml","title":"Chapter 3",
         "locations":{"progression":0.5,"position":41,"totalProgression":0.31,"otherLocations":{"cssSelector":"#p4"},"fragments":["p4"]},
         "text":{"before":"It was","highlight":"the moon","after":"that blew up","extra":1}}
    """.trimIndent()

    @Test
    fun theReadersLocatorIsSentAsStorytellerKeepsIt() {
        val sent = storytellerLocatorToSend(readerLocator, 0.31)!!

        assertThat(sent).isEqualTo(
            json(
                """
                {"href":"OEBPS/ch3.xhtml","type":"application/xhtml+xml","title":"Chapter 3",
                 "locations":{"progression":0.5,"position":41,"totalProgression":0.31,"fragments":["p4"]},
                 "text":{"before":"It was","highlight":"the moon","after":"that blew up"}}
                """.trimIndent(),
            ),
        )
    }

    @Test
    fun aLocatorWithoutAWholeBookProgressionGetsThePercent() {
        val sent = storytellerLocatorToSend("""{"href":"/ch1.xhtml","locations":{"progression":0.2}}""", 0.05)!!

        // Older Storyteller apps wrote a leading slash; Readium's hrefs are relative.
        assertThat(sent).isEqualTo(
            json("""{"href":"ch1.xhtml","type":"application/xhtml+xml","locations":{"progression":0.2,"totalProgression":0.05}}"""),
        )
    }

    @Test
    fun theStartOfTheBookOrNoLocatorSendsNothing() {
        // "Mark as unread" leaves the old locator beside a 0; the status says unread instead.
        assertThat(storytellerLocatorToSend(readerLocator, 0.0)).isNull()
        assertThat(storytellerLocatorToSend(null, 0.4)).isNull()
        assertThat(storytellerLocatorToSend("""{"locations":{"totalProgression":0.4}}""", 0.4)).isNull()
        assertThat(storytellerLocatorToSend("not json", 0.4)).isNull()
    }

    @Test
    fun aStoredPositionIsItsProgressionAndItsLocator() {
        val progress = storytellerProgress(ReadingStatus.READING, json(readerLocator), 1_764_900_000_000)!!

        assertThat(progress.percent).isEqualTo(0.31)
        assertThat(progress.updatedAtMillis).isEqualTo(1_764_900_000_000)
        assertThat(json(progress.locator!!)["href"].toString()).isEqualTo("\"OEBPS/ch3.xhtml\"")
        assertThat(json(progress.locator!!).containsKey("locations")).isTrue()
    }

    @Test
    fun toReadIsTheStartAndReadIsTheEnd() {
        // Storyteller can't drop a position, so "To read" wins over one left behind.
        val unread = storytellerProgress(ReadingStatus.UNREAD, json(readerLocator), 5)!!
        assertThat(unread.percent).isEqualTo(0.0)
        assertThat(unread.locator).isNull()

        val read = storytellerProgress(ReadingStatus.READ, json(readerLocator), 5)!!
        assertThat(read.percent).isEqualTo(1.0)
        assertThat(read.locator).isNull()

        assertThat(storytellerProgress(ReadingStatus.READING, null, null)).isNull()
        assertThat(storytellerProgress(null, json("""{"href":"a.xhtml"}"""), null)).isNull()
    }

    // ---- The API's requests ----

    private val requests = mutableListOf<HttpRequestData>()

    private fun api(status: HttpStatusCode = HttpStatusCode.OK, body: String = ""): StorytellerApi {
        val engine = MockEngine { request ->
            requests += request
            respond(body, status, headersOf(HttpHeaders.ContentType, "application/json"))
        }
        return StorytellerApi(
            HttpClient(engine) {
                expectSuccess = true
                install(ContentNegotiation) { json(Json { ignoreUnknownKeys = true }) }
            },
        )
    }

    private fun HttpRequestData.json(): JsonObject = Json.parseToJsonElement((body as TextContent).text).jsonObject

    @Test
    fun aPositionIsPostedWithItsTimestamp() = runTest {
        val locator = json("""{"href":"a.xhtml","type":"application/xhtml+xml","locations":{"totalProgression":0.4}}""")

        val saved = api(HttpStatusCode.NoContent).savePosition("https://st.test/api/v2/books/b1/positions", locator, 1_765_000_000_000)

        assertThat(saved).isTrue()
        val request = requests.single()
        assertThat(request.method).isEqualTo(HttpMethod.Post)
        assertThat(request.json()).isEqualTo(json("""{"locator":${locator},"timestamp":1765000000000}"""))
    }

    @Test
    fun aLaterPositionOnTheServerIsAConflictNotAFailure() = runTest {
        val saved = api(HttpStatusCode.Conflict, """{"message":"Position already exists with a later timestamp"}""")
            .savePosition("https://st.test/api/v2/books/b1/positions", json("""{"href":"a.xhtml"}"""), 1)

        assertThat(saved).isFalse()
    }

    @Test
    fun noPositionYetIsNull() = runTest {
        assertThat(api(HttpStatusCode.NotFound, """{"message":"No position found"}""").position("https://st.test/p")).isNull()
    }

    @Test
    fun aStatusIsSetByItsUuid() = runTest {
        api(HttpStatusCode.NoContent).setStatus("https://st.test/api/v2/books/b1/status", "uuid-read")

        val request = requests.single()
        assertThat(request.method).isEqualTo(HttpMethod.Put)
        assertThat(request.json()).isEqualTo(json("""{"status":"uuid-read"}"""))
    }

    @Test
    fun sqliteFlagsAndTextLocatorsAreRead() {
        assertThat(StorytellerApi.flag(Json.parseToJsonElement("1"))).isTrue()
        assertThat(StorytellerApi.flag(Json.parseToJsonElement("0"))).isFalse()
        assertThat(StorytellerApi.flag(Json.parseToJsonElement("true"))).isTrue()
        assertThat(StorytellerApi.flag(null)).isFalse()
        assertThat(StorytellerApi.locatorObject(Json.parseToJsonElement("\"{\\\"href\\\":\\\"a.xhtml\\\"}\"")))
            .isEqualTo(json("""{"href":"a.xhtml"}"""))
        assertThat(StorytellerApi.locatorObject(Json.parseToJsonElement("\"nope\""))).isNull()
    }
}

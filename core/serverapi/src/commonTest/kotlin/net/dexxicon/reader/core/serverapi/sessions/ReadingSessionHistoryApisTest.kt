package net.dexxicon.reader.core.serverapi.sessions

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import io.ktor.serialization.kotlinx.json.json
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import net.dexxicon.reader.core.serverapi.stats.BookOrbitStatsApi
import net.dexxicon.reader.core.serverapi.stats.GrimmoryStatsApi
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** issue #535 — reading sessions and personal stats as the servers send them. */
class ReadingSessionHistoryApisTest {

    private fun client(body: String) = HttpClient(MockEngine {
        respond(body, HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json"))
    }) {
        expectSuccess = true
        install(ContentNegotiation) { json(Json { ignoreUnknownKeys = true }) }
    }

    @Test
    fun grimmoryClassicPageShape() {
        val page = grimmoryPage(
            Json.parseToJsonElement(
                """{"content":[{"id":7,"bookId":42,"bookTitle":"Ivanhoe","bookType":"EPUB","startTime":"2026-12-05T21:12:00Z","endTime":"2026-12-05T22:00:00Z","durationSeconds":2880,"startProgress":55.0,"endProgress":62.0,"progressDelta":7.0}],"totalElements":9,"last":false,"number":0}""",
            ),
        )
        assertEquals(1, page.items.size)
        assertEquals(9L, page.total)
        assertFalse(page.last)
        assertEquals(62.0, page.items.single().endProgress)
    }

    @Test
    fun grimmoryNewerPageShapeKeepsItsNumbersUnderPage() {
        val page = grimmoryPage(
            Json.parseToJsonElement("""{"content":[{"id":1,"startTime":"2026-12-01T10:00:00Z","durationSeconds":60}],"page":{"size":100,"number":1,"totalElements":101,"totalPages":2}}"""),
        )
        assertEquals(101L, page.total)
        assertTrue(page.last)
    }

    @Test
    fun bookOrbitSessionPageReadsItsStats() = runTest {
        val api = BookOrbitSessionHistoryApi(
            client(
                """{"items":[{"id":31,"bookFileId":5,"startedAt":"2026-12-05T21:12:00.000Z","endedAt":"2026-12-05T22:00:00.000Z","durationSeconds":2880,"progressDelta":7.2,"endProgress":62.4,"format":"EPUB","source":"koreader","attemptId":null,"device":{"deviceId":"x","model":"Kobo","name":"Libra"}}],"total":9,"page":1,"pageSize":100,"stats":{"totalSessions":9,"totalSeconds":24000,"avgDurationSeconds":2666,"firstSessionAt":"2026-11-24T13:10:00.000Z","lastSessionAt":null,"dailySummary":[],"bySource":[]}}""",
            ),
        )
        val page = api.bookSessions("https://bo.example.test/api/v1/books/1/sessions")
        assertEquals(9, page.stats.totalSessions)
        assertEquals(24000L, page.stats.totalSeconds)
        assertEquals("koreader", page.items.single().source)
        assertEquals("Libra", page.items.single().device?.name)
    }

    @Test
    fun bookOrbitOverviewWithoutAGoal() = runTest {
        val api = BookOrbitStatsApi(client("""{"snapshot":{"currentStreak":6,"longestStreak":19,"completedBooksYtd":14},"goal":{"year":2026,"goalBooks":null,"completedBooks":14}}"""))
        val overview = api.activityOverview("https://bo.example.test/api/v1/user-statistics/activity-overview")
        assertEquals(6, overview.snapshot.currentStreak)
        assertNull(overview.goal?.goalBooks)
    }

    @Test
    fun bookOrbitTimelineItemsComeFromTheWeekObject() = runTest {
        val api = BookOrbitStatsApi(
            client("""{"year":2026,"week":49,"weekStart":"2026-11-30","weekEnd":"2026-12-06","items":[{"sessionId":31,"bookId":1,"bookTitle":"Ivanhoe","bookFormat":"EPUB","bookSource":"android","startedAt":"2026-12-05T21:12:00Z","endedAt":"2026-12-05T22:00:00Z","durationSeconds":2880}]}"""),
        )
        val items = api.sessionTimeline("https://bo.example.test/api/v1/user-statistics/session-timeline?year=2026&week=49")
        assertEquals(31L, items.single().sessionId)
        assertEquals("android", items.single().bookSource)
    }

    @Test
    fun grimmoryStreakAndDistributions() = runTest {
        val streak = GrimmoryStatsApi(client("""{"currentStreak":2,"longestStreak":5,"totalReadingDays":40,"last52Weeks":[{"date":"2026-12-04","active":true},{"date":"2026-12-05","active":false}]}"""))
            .streak("https://gr.example.test/api/v1/user-stats/reading/streak")
        assertEquals(5, streak.longestStreak)
        assertTrue(streak.last52Weeks.first().active)
        val dist = GrimmoryStatsApi(client("""{"ratingDistribution":[{"rating":5,"count":6},{"rating":4,"count":9}],"progressDistribution":[],"statusDistribution":[]}"""))
            .bookDistributions("https://gr.example.test/api/v1/user-stats/reading/book-distributions")
        assertEquals(listOf(5 to 6L, 4 to 9L), dist.ratingDistribution.map { it.rating to it.count })
    }
}

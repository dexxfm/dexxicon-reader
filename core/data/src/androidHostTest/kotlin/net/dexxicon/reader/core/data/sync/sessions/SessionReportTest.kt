package net.dexxicon.reader.core.data.sync.sessions

import com.google.common.truth.Truth.assertThat
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonPrimitive
import net.dexxicon.reader.core.database.entity.ReadingSessionEntity
import net.dexxicon.reader.core.serverapi.sessions.GrimmorySessionReport
import net.dexxicon.reader.core.serverapi.sessions.ReadingSessionReportApi
import org.junit.Test

class SessionReportTest {
    // 2026-12-05T10:00:00Z and 10:12:34Z.
    private val start = 1_796_464_800_000L
    private val end = start + 754_000L

    private fun row(
        format: String = "EPUB",
        kind: String = "READ",
        bookId: String = "42",
        startPercent: Double? = 12.5,
        endPercent: Double? = 20.25,
        startLocation: String? = "epubcfi(/6/4!/4/2)",
        endLocation: String? = "epubcfi(/6/8!/4/2)",
    ) = ReadingSessionEntity(
        id = "8a3f0a54-0a1b-4c3d-9e8f-001122334455",
        serverId = "s1",
        bookId = bookId,
        format = format,
        kind = kind,
        fileUrl = null,
        startedAt = start,
        endedAt = end,
        durationSeconds = 754,
        startPercent = startPercent,
        endPercent = endPercent,
        startLocation = startLocation,
        endLocation = endLocation,
        closed = true,
        processToken = null,
        sentSeconds = 0,
        attempts = 0,
        updatedAt = end,
    )

    @Test
    fun `BookOrbit gets exactly its own keys`() {
        val json = bookOrbitReport(row(), SessionSource.ANDROID).toJson()
        assertThat(json.keys).containsExactly(
            "sessionId", "startedAt", "endedAt", "durationSeconds",
            "progressDelta", "endProgress", "sessionType", "source",
        )
        assertThat(json["sessionId"]).isEqualTo(JsonPrimitive("8a3f0a54-0a1b-4c3d-9e8f-001122334455"))
        assertThat(json["startedAt"]).isEqualTo(JsonPrimitive("2026-12-05T10:00:00Z"))
        assertThat(json["endedAt"]).isEqualTo(JsonPrimitive("2026-12-05T10:12:34Z"))
        assertThat(json["durationSeconds"]).isEqualTo(JsonPrimitive(754))
        assertThat(json["progressDelta"]).isEqualTo(JsonPrimitive(7.75))
        assertThat(json["endProgress"]).isEqualTo(JsonPrimitive(20.25))
        assertThat(json["sessionType"]).isEqualTo(JsonPrimitive("read"))
        assertThat(json["source"]).isEqualTo(JsonPrimitive("android"))
    }

    @Test
    fun `BookOrbit leaves out progress it doesn't know, and names listening and iOS`() {
        val json = bookOrbitReport(row(kind = "LISTEN", startPercent = null, endPercent = null), SessionSource.IOS).toJson()
        assertThat(json.keys).containsExactly("sessionId", "startedAt", "endedAt", "durationSeconds", "sessionType", "source")
        assertThat(json["sessionType"]).isEqualTo(JsonPrimitive("listen"))
        assertThat(json["source"]).isEqualTo(JsonPrimitive("ios"))
    }

    @Test
    fun `Grimmory gets its request's keys`() {
        val json = grimmoryReport(row())!!.toJson()
        assertThat(json.keys).containsExactly(
            "bookId", "bookType", "startTime", "endTime", "durationSeconds", "durationFormatted",
            "startProgress", "endProgress", "progressDelta", "startLocation", "endLocation",
        )
        assertThat(json["bookId"]).isEqualTo(JsonPrimitive(42L))
        assertThat(json["bookType"]).isEqualTo(JsonPrimitive("EPUB"))
        assertThat(json["startTime"]).isEqualTo(JsonPrimitive("2026-12-05T10:00:00Z"))
        assertThat(json["endTime"]).isEqualTo(JsonPrimitive("2026-12-05T10:12:34Z"))
        assertThat(json["durationSeconds"]).isEqualTo(JsonPrimitive(754))
        assertThat(json["durationFormatted"]).isEqualTo(JsonPrimitive("12m 34s"))
        assertThat(json["startProgress"]).isEqualTo(JsonPrimitive(12.5))
        assertThat(json["endProgress"]).isEqualTo(JsonPrimitive(20.25))
        assertThat(json["progressDelta"]).isEqualTo(JsonPrimitive(7.75))
        assertThat(json["startLocation"]).isEqualTo(JsonPrimitive("epubcfi(/6/4!/4/2)"))
        assertThat(json["endLocation"]).isEqualTo(JsonPrimitive("epubcfi(/6/8!/4/2)"))
    }

    @Test
    fun `Grimmory leaves out what's unknown and cuts long locations`() {
        val long = "x".repeat(600)
        val json = grimmoryReport(row(startPercent = null, startLocation = null, endLocation = long))!!.toJson()
        assertThat(json.keys).containsExactly(
            "bookId", "bookType", "startTime", "endTime", "durationSeconds", "durationFormatted",
            "endProgress", "endLocation",
        )
        assertThat(json["endLocation"]!!.jsonPrimitive.content).hasLength(GrimmorySessionReport.MAX_LOCATION)
    }

    @Test
    fun `a book id Grimmory can't have isn't sent there`() {
        assertThat(grimmoryReport(row(bookId = "abc"))).isNull()
    }

    @Test
    fun `Grimmory book types`() {
        assertThat(grimmoryBookType("EPUB")).isEqualTo("EPUB")
        assertThat(grimmoryBookType("PDF")).isEqualTo("PDF")
        assertThat(grimmoryBookType("COMIC")).isEqualTo("CBX")
        assertThat(grimmoryBookType("FB2")).isEqualTo("FB2")
        assertThat(grimmoryBookType("MOBI")).isEqualTo("MOBI")
        assertThat(grimmoryBookType("AZW3")).isEqualTo("AZW3")
        assertThat(grimmoryBookType("AUDIOBOOK")).isEqualTo("AUDIOBOOK")
        assertThat(grimmoryBookType("EPUB", "LISTEN")).isEqualTo("AUDIOBOOK")
        assertThat(grimmoryBookType("SOMETHING_NEW")).isEqualTo("EPUB")
    }

    @Test
    fun `durations and listening positions are written the servers' way`() {
        assertThat(formatSessionDuration(5)).isEqualTo("5s")
        assertThat(formatSessionDuration(65)).isEqualTo("1m 5s")
        assertThat(formatSessionDuration(3_725)).isEqualTo("1h 2m 5s")
        assertThat(formatSessionDuration(3_600)).isEqualTo("1h 0m 0s")
        assertThat(listeningLocation(0L)).isEqualTo("0:00:00")
        assertThat(listeningLocation(3_725_400L)).isEqualTo("1:02:05")
        assertThat(listeningLocation(-5L)).isEqualTo("0:00:00")
    }

    @Test
    fun `routes`() {
        assertThat(ReadingSessionReportApi.bookOrbitPath(17L)).isEqualTo("/api/v1/books/files/17/sessions")
        assertThat(ReadingSessionReportApi.GRIMMORY_PATH).isEqualTo("/api/v1/reading-sessions")
    }

    @Test
    fun `send outcomes by status`() {
        assertThat(sendOutcomeOf(204)).isEqualTo(SendOutcome.SENT)
        assertThat(sendOutcomeOf(202)).isEqualTo(SendOutcome.SENT)
        assertThat(sendOutcomeOf(401)).isEqualTo(SendOutcome.SIGNED_OUT)
        assertThat(sendOutcomeOf(400)).isEqualTo(SendOutcome.REJECTED)
        assertThat(sendOutcomeOf(404)).isEqualTo(SendOutcome.REJECTED)
        assertThat(sendOutcomeOf(408)).isEqualTo(SendOutcome.FAILED)
        assertThat(sendOutcomeOf(429)).isEqualTo(SendOutcome.FAILED)
        assertThat(sendOutcomeOf(500)).isEqualTo(SendOutcome.FAILED)
        assertThat(sendOutcomeOf(503)).isEqualTo(SendOutcome.FAILED)
    }
}

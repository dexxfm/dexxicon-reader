package net.dexxicon.reader.core.serverapi.sessions

import io.ktor.client.HttpClient
import io.ktor.client.request.setBody
import io.ktor.http.ContentType
import io.ktor.http.HttpMethod
import io.ktor.http.contentType
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import net.dexxicon.reader.core.network.ApiResponse
import net.dexxicon.reader.core.network.apiResponse

/**
 * issue #534 — reports a reading or listening session to the server, the way its own web
 * reader does. Read-back of sessions is elsewhere (#535); this file only sends.
 */
class ReadingSessionReportApi(private val client: HttpClient) {

    /** BookOrbit: `POST /api/v1/books/files/{fileId}/sessions`, 204. */
    suspend fun bookOrbitSaveSession(url: String, body: BookOrbitSessionReport): ApiResponse<Unit> =
        client.apiResponse(url) {
            method = HttpMethod.Post
            contentType(ContentType.Application.Json)
            setBody(body.toJson())
        }

    /** Grimmory: `POST /api/v1/reading-sessions`, 202. Every call adds a session. */
    suspend fun grimmoryRecordSession(url: String, body: GrimmorySessionReport): ApiResponse<Unit> =
        client.apiResponse(url) {
            method = HttpMethod.Post
            contentType(ContentType.Application.Json)
            setBody(body.toJson())
        }

    companion object {
        fun bookOrbitPath(fileId: Long): String = "/api/v1/books/files/$fileId/sessions"
        const val GRIMMORY_PATH = "/api/v1/reading-sessions"
    }
}

/**
 * BookOrbit's `SaveReadingSessionDto`. It refuses any field it doesn't name (a 400), so the body
 * carries exactly these keys, and leaves out an optional one that has no value. The same
 * [sessionId] sent again with a longer [durationSeconds] replaces the earlier copy, which makes
 * checkpoints and retries safe. Percentages are 0–100.
 */
data class BookOrbitSessionReport(
    val sessionId: String,
    /** ISO-8601. */
    val startedAt: String,
    /** ISO-8601. */
    val endedAt: String,
    /** Active time; the server caps it at the span between the two times. */
    val durationSeconds: Int,
    val progressDelta: Double? = null,
    val endProgress: Double? = null,
    /** `read`, `tts` or `listen`. */
    val sessionType: String? = null,
    /** `android` or `ios`. */
    val source: String? = null,
) {
    fun toJson(): JsonObject = buildJsonObject {
        put("sessionId", sessionId)
        put("startedAt", startedAt)
        put("endedAt", endedAt)
        put("durationSeconds", durationSeconds)
        progressDelta?.let { put("progressDelta", it) }
        endProgress?.let { put("endProgress", it) }
        sessionType?.let { put("sessionType", it) }
        source?.let { put("source", it) }
    }
}

/**
 * Grimmory's `ReadingSessionRequest`. [bookType] is its `BookFileType`: `EPUB`, `PDF`, `CBX`,
 * `FB2`, `MOBI`, `AZW3` or `AUDIOBOOK`. Percentages are 0–100; locations are at most 500
 * characters.
 */
data class GrimmorySessionReport(
    val bookId: Long,
    val bookType: String,
    /** ISO-8601 instant, UTC. */
    val startTime: String,
    /** ISO-8601 instant, UTC. */
    val endTime: String,
    val durationSeconds: Int,
    val durationFormatted: String? = null,
    val startProgress: Double? = null,
    val endProgress: Double? = null,
    val progressDelta: Double? = null,
    val startLocation: String? = null,
    val endLocation: String? = null,
) {
    fun toJson(): JsonObject = buildJsonObject {
        put("bookId", bookId)
        put("bookType", bookType)
        put("startTime", startTime)
        put("endTime", endTime)
        put("durationSeconds", durationSeconds)
        durationFormatted?.let { put("durationFormatted", it) }
        startProgress?.let { put("startProgress", it) }
        endProgress?.let { put("endProgress", it) }
        progressDelta?.let { put("progressDelta", it) }
        startLocation?.let { put("startLocation", it.take(MAX_LOCATION)) }
        endLocation?.let { put("endLocation", it.take(MAX_LOCATION)) }
    }

    companion object {
        const val MAX_LOCATION = 500
    }
}

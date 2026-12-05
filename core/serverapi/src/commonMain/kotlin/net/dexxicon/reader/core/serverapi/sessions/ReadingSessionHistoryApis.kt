package net.dexxicon.reader.core.serverapi.sessions

import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.request.get
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.longOrNull
import net.dexxicon.reader.core.serverapi.stats.lenientList
import net.dexxicon.reader.core.serverapi.stats.lenientObject

/**
 * issue #535 — reading sessions read back, for a book's "Your reading" and the Me tab's recent
 * sessions. These are the server's own records, so sittings in its web reader, KOReader or Kobo
 * are in them too. Recording sessions (#534) lives elsewhere.
 */
class BookOrbitSessionHistoryApi(private val client: HttpClient) {
    /**
     * `GET /api/v1/books/{bookId}/sessions?page=&pageSize=` (pages from 1, at most 100 a page,
     * newest first). The book id, not a file id: the server gathers every file of the book.
     */
    suspend fun bookSessions(url: String): BookOrbitSessionPage = lenientObject(client.get(url).body())
}

/** `BookReadingSessionListResponse`; [stats] covers every session, not just this page. */
@Serializable
data class BookOrbitSessionPage(
    val items: List<BookOrbitBookSession> = emptyList(),
    val total: Int = 0,
    val page: Int = 1,
    val pageSize: Int = 0,
    val stats: BookOrbitSessionStats = BookOrbitSessionStats(),
)

/**
 * `BookReadingSession`. [progressDelta] and [endProgress] are percent (0–100). [source] is
 * `web`, `ios`, `watchos`, `android`, `koreader`, `manual` or `kobo`.
 */
@Serializable
data class BookOrbitBookSession(
    val id: Long = 0,
    val startedAt: String? = null,
    val endedAt: String? = null,
    val durationSeconds: Long = 0,
    val progressDelta: Double? = null,
    val endProgress: Double? = null,
    val format: String? = null,
    val source: String? = null,
    val sessionType: String? = null,
    val device: BookOrbitSessionDevice? = null,
)

/** The KOReader device that recorded a session, when the server can tell. */
@Serializable
data class BookOrbitSessionDevice(val model: String? = null, val name: String? = null)

@Serializable
data class BookOrbitSessionStats(
    val totalSessions: Int = 0,
    val totalSeconds: Long = 0,
    val firstSessionAt: String? = null,
)

class GrimmorySessionHistoryApi(private val client: HttpClient) {
    /**
     * `GET /api/v1/reading-sessions/book/{bookId}?page=&size=` (pages from 0, at most 100 a page,
     * newest first). Needs no stats permission.
     */
    suspend fun bookSessions(url: String): GrimmorySessionPage = grimmoryPage(client.get(url).body())
}

/** `ReadingSessionResponse`. Progress is percent (0–100); times are instants. */
@Serializable
data class GrimmoryBookSession(
    val id: Long = 0,
    val bookId: Long = 0,
    val bookTitle: String? = null,
    val bookType: String? = null,
    val startTime: String? = null,
    val endTime: String? = null,
    val durationSeconds: Long = 0,
    val startProgress: Double? = null,
    val endProgress: Double? = null,
    val progressDelta: Double? = null,
)

/** One page of a Spring `Page`, with [total] across every page and whether this is the [last]. */
data class GrimmorySessionPage(val items: List<GrimmoryBookSession>, val total: Long, val last: Boolean)

/**
 * A Spring `Page` read either way Spring writes it: the classic flat shape (`content`,
 * `totalElements`, `last`), or the newer one with the numbers under `page`
 * (`page.totalElements`, `page.number`, `page.totalPages`).
 */
fun grimmoryPage(body: JsonElement): GrimmorySessionPage {
    val items = lenientList<GrimmoryBookSession>(body)
    val obj = body as? JsonObject ?: return GrimmorySessionPage(items, items.size.toLong(), last = true)
    fun JsonObject.long(key: String) = (this[key] as? JsonPrimitive)?.longOrNull
    val meta = obj["page"] as? JsonObject
    val total = obj.long("totalElements") ?: meta?.long("totalElements") ?: items.size.toLong()
    val last = (obj["last"] as? JsonPrimitive)?.booleanOrNull
        ?: meta?.let { m ->
            val number = m.long("number") ?: return@let null
            val pages = m.long("totalPages") ?: return@let null
            number + 1 >= pages
        }
        ?: (obj["content"] as? JsonArray)?.isEmpty()
        ?: true
    return GrimmorySessionPage(items, total, last)
}

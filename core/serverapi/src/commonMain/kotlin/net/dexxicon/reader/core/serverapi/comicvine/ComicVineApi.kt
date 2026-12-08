package net.dexxicon.reader.core.serverapi.comicvine

import io.ktor.client.HttpClient
import io.ktor.client.request.parameter
import io.ktor.http.HttpMethod
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import net.dexxicon.reader.core.network.apiResponse
import net.dexxicon.reader.core.serverapi.hardcover.HardcoverApi

/** issue #586 — Comic Vine's addresses. */
object ComicVine {
    const val API_URL = "https://comicvine.gamespot.com/api"
    const val WEB_URL = "https://comicvine.gamespot.com"

    /** Where a signed-in Comic Vine user finds (or asks for) their API key. */
    const val KEY_URL = "https://comicvine.gamespot.com/api/"

    /**
     * issue #586 — Comic Vine blocks blank and library-default user agents, so every request
     * says who it is. Same value as Hardcover's so the app has one name everywhere.
     */
    const val USER_AGENT = HardcoverApi.USER_AGENT_VALUE
}

/**
 * issue #586 — Comic Vine answered but didn't do it. [status] is 404 for "not found", 429 for
 * its request limit, the HTTP status for other HTTP failures, or null for an error Comic Vine
 * reported inside an HTTP 200.
 */
class ComicVineApiException(val status: Int?, message: String) : Exception(message)

/** issue #586 — Comic Vine's status_code 100: the user's API key is wrong or was revoked. */
class ComicVineKeyException : Exception("Comic Vine turned the key down")

/** issue #586 — one volume (a series run, e.g. "Saga (2012)"). */
data class CvVolume(
    val id: Int,
    val name: String,
    val startYear: Int?,
    val publisher: String?,
    val issueCount: Int?,
    val coverUrl: String?,
    val webUrl: String?,
)

/** issue #586 — what a list of issues shows. [issueNumber] is text ("1", "½", "1.MU"). */
data class CvIssueSummary(
    val id: Int,
    val name: String?,
    val issueNumber: String?,
    val volumeId: Int?,
    val volumeName: String?,
    val coverDate: String?,
    val coverUrl: String?,
    val webUrl: String?,
)

/** issue #586 — one creator and what they did on an issue ("writer", "cover", …). */
data class CvCredit(val name: String, val roles: List<String>)

/** issue #586 — a story arc an issue belongs to. */
data class CvArcRef(val id: Int, val name: String)

/** issue #586 — one issue's details. [description] is plain text (Comic Vine sends HTML). */
data class CvIssue(
    val summary: CvIssueSummary,
    val creators: List<CvCredit>,
    val characters: List<String>,
    val storyArcs: List<CvArcRef>,
    val firstAppearances: List<String>,
    val hasStaffReview: Boolean,
    val description: String?,
)

/** issue #586 — a story arc and its issues, in the arc's order. [about] is plain text. */
data class CvStoryArc(
    val id: Int,
    val name: String,
    val about: String?,
    val publisher: String?,
    val coverUrl: String?,
    val webUrl: String?,
    val issues: List<CvIssueSummary>,
)

/**
 * issue #586 — Comic Vine's REST API, with the user's own API key (Comic Vine gives keys to
 * people, not apps, and only for non-commercial use; anything shown from it links back to
 * comicvine.gamespot.com).
 *
 * Limits: 200 requests per resource (issues, volumes, search, …) per hour per key, and it
 * blocks a key for a while when requests come too fast — so every call here is one request
 * where it can be, and asks only for the fields it reads (`field_list`).
 *
 * Every answer is an envelope `{status_code, error, …, results}`; Comic Vine sends `""`, `[]`,
 * `null` and `false` interchangeably for "nothing", so results are read as plain JSON and a
 * surprising type reads as empty rather than failing.
 */
class ComicVineApi(
    private val client: HttpClient,
    private val baseUrl: String = ComicVine.API_URL,
) {
    /**
     * True when the key works (a tiny request); throws [ComicVineKeyException] when it's
     * turned down. Asks the `types` resource so it doesn't spend the hourly budget of the
     * resources the app really uses.
     */
    suspend fun checkKey(key: String): Boolean {
        get(key, "/types/", "limit" to "1", "field_list" to "id")
        return true
    }

    /** Comic Vine's search, volumes only. It allows at most 10 a page. */
    suspend fun searchVolumes(key: String, query: String, limit: Int = 10): List<CvVolume> {
        val results = get(
            key, "/search/",
            "query" to query,
            "resources" to "volume",
            "limit" to limit.coerceIn(1, 10).toString(),
            "field_list" to VOLUME_FIELDS,
        )
        // issue #586 — the search can mix in other kinds despite `resources`; keep volumes.
        return results.asList().mapNotNull { it.asObject() }
            .filter { it.str("resource_type").let { type -> type == null || type == "volume" } }
            .mapNotNull(::volumeOf)
    }

    /** Volumes whose name matches [name] (Comic Vine's `name` filter), up to 100. */
    suspend fun volumesNamed(key: String, name: String): List<CvVolume> {
        val results = get(
            key, "/volumes/",
            "filter" to "name:${filterValue(name)}",
            "limit" to "100",
            "field_list" to VOLUME_FIELDS,
        )
        return results.asList().mapNotNull { it.asObject()?.let(::volumeOf) }
    }

    /**
     * The issues of volume [volumeId] — just issue [issueNumber] when given — oldest first,
     * up to 100 (one request; a longer run needs [issueNumber] to find a later issue).
     */
    suspend fun issuesOf(key: String, volumeId: Int, issueNumber: String? = null): List<CvIssueSummary> {
        val filter = buildString {
            append("volume:").append(volumeId)
            if (!issueNumber.isNullOrBlank()) append(",issue_number:").append(filterValue(issueNumber.trim()))
        }
        val results = get(
            key, "/issues/",
            "filter" to filter,
            "sort" to "cover_date:asc",
            "limit" to "100",
            "field_list" to ISSUE_SUMMARY_FIELDS,
        )
        return results.asList().mapNotNull { it.asObject()?.let(::issueSummaryOf) }
    }

    /** One issue's details. */
    suspend fun issue(key: String, id: Int): CvIssue {
        val results = get(key, "/issue/4000-$id/", "field_list" to ISSUE_FIELDS)
        val issue = results.asObject() ?: throw ComicVineApiException(404, "not found")
        val summary = issueSummaryOf(issue) ?: throw ComicVineApiException(404, "not found")
        return CvIssue(
            summary = summary,
            creators = issue["person_credits"].asList().mapNotNull { credit ->
                val obj = credit.asObject() ?: return@mapNotNull null
                val name = obj.str("name") ?: return@mapNotNull null
                // issue #586 — one person can hold several jobs in one string: "writer, cover".
                val roles = obj.str("role")?.split(',')?.map { it.trim() }?.filter { it.isNotEmpty() }.orEmpty()
                CvCredit(name, roles)
            },
            characters = issue["character_credits"].names(),
            storyArcs = issue["story_arc_credits"].asList().mapNotNull { arc ->
                val obj = arc.asObject() ?: return@mapNotNull null
                val arcId = obj.int("id") ?: return@mapNotNull null
                CvArcRef(arcId, obj.str("name").orEmpty())
            },
            firstAppearances = issue["first_appearance_characters"].names(),
            // issue #586 — `false` when there's none, the review's own object when there is.
            hasStaffReview = when (val review = issue["has_staff_review"]) {
                is JsonObject -> true
                is JsonPrimitive -> review !is JsonNull && review.booleanOrNull == true
                else -> false
            },
            description = issue.str("description")?.let(::cvPlainText) ?: issue.str("deck")?.let(::cvPlainText),
        )
    }

    /**
     * Story arc [id] with its issues in the arc's order. The arc lists only issue ids and
     * names, so their numbers, volumes and covers come from one batched `/issues/` request
     * per 100 issues; an issue that batch doesn't return keeps the arc's own id and name.
     */
    suspend fun storyArc(key: String, id: Int): CvStoryArc {
        val results = get(key, "/story_arc/4045-$id/", "field_list" to ARC_FIELDS)
        val arc = results.asObject() ?: throw ComicVineApiException(404, "not found")
        val listed = arc["issues"].asList().mapNotNull { entry ->
            val obj = entry.asObject() ?: return@mapNotNull null
            val issueId = obj.int("id") ?: return@mapNotNull null
            CvIssueSummary(issueId, obj.str("name"), null, null, null, null, null, obj.str("site_detail_url"))
        }.distinctBy { it.id }
        val details = HashMap<Int, CvIssueSummary>()
        for (chunk in listed.map { it.id }.chunked(100)) {
            val batch = get(
                key, "/issues/",
                "filter" to "id:${chunk.joinToString("|")}",
                "limit" to "100",
                "field_list" to ISSUE_SUMMARY_FIELDS,
            )
            batch.asList().mapNotNull { it.asObject()?.let(::issueSummaryOf) }.forEach { details[it.id] = it }
        }
        return CvStoryArc(
            id = arc.int("id") ?: id,
            name = arc.str("name").orEmpty(),
            // issue #586 — the deck is Comic Vine's one-line summary; the description is a
            // long HTML article, used only when there's no deck.
            about = arc.str("deck")?.let(::cvPlainText) ?: arc.str("description")?.let(::cvPlainText),
            publisher = arc["publisher"].asObject()?.str("name"),
            coverUrl = coverOf(arc["image"]),
            webUrl = arc.str("site_detail_url"),
            issues = listed.map { details[it.id] ?: it },
        )
    }

    /** One GET with the key; returns the envelope's `results`, or throws for its status. */
    private suspend fun get(key: String, path: String, vararg params: Pair<String, String>): JsonElement? {
        val response = client.apiResponse<String>("$baseUrl$path") {
            method = HttpMethod.Get
            headers.append("User-Agent", ComicVine.USER_AGENT)
            parameter("api_key", key)
            parameter("format", "json")
            params.forEach { (name, value) -> parameter(name, value) }
        }
        val code = response.code()
        val text = if (response.isSuccessful) response.body() else response.errorBody()
        val envelope = text?.let { runCatching { lenientJson.parseToJsonElement(it) }.getOrNull() } as? JsonObject
        val statusCode = envelope?.int("status_code")
        when (statusCode) {
            1 -> if (response.isSuccessful) return envelope["results"]
            100 -> throw ComicVineKeyException()
            101 -> throw ComicVineApiException(404, "not found")
            107 -> throw busy()
        }
        // issue #586 — Comic Vine's rate limit can come as HTTP 420 (its own) or 429.
        if (code == 420 || code == 429) throw busy()
        val error = envelope?.str("error")?.takeUnless { it.equals("OK", ignoreCase = true) }
        if (!response.isSuccessful) {
            throw ComicVineApiException(code, error ?: "Comic Vine didn't answer (HTTP $code)")
        }
        throw ComicVineApiException(null, error ?: "Comic Vine sent something unreadable")
    }

    private fun busy() = ComicVineApiException(429, "Comic Vine is busy — try again in a while")

    private companion object {
        val lenientJson = Json { ignoreUnknownKeys = true; isLenient = true }

        const val VOLUME_FIELDS = "id,name,start_year,publisher,count_of_issues,image,site_detail_url"
        const val ISSUE_SUMMARY_FIELDS = "id,name,issue_number,volume,cover_date,image,site_detail_url"
        const val ISSUE_FIELDS = "id,name,issue_number,volume,cover_date,store_date,image,site_detail_url," +
            "deck,description,person_credits,character_credits,story_arc_credits,first_appearance_characters,has_staff_review"
        const val ARC_FIELDS = "id,name,deck,description,image,publisher,issues,site_detail_url"
    }
}

/**
 * issue #586 — Comic Vine filters are `field:value` pairs split on commas, with no way to
 * escape one, so a comma in a name would start a bogus second filter; it becomes a space.
 */
private fun filterValue(value: String): String = value.replace(',', ' ').trim()

private fun volumeOf(obj: JsonObject): CvVolume? {
    val id = obj.int("id") ?: return null
    return CvVolume(
        id = id,
        name = obj.str("name").orEmpty(),
        // issue #586 — a string, and sometimes not a year at all ("????").
        startYear = obj.str("start_year")?.trim()?.toIntOrNull(),
        publisher = obj["publisher"].asObject()?.str("name"),
        issueCount = obj.int("count_of_issues"),
        coverUrl = coverOf(obj["image"]),
        webUrl = obj.str("site_detail_url"),
    )
}

private fun issueSummaryOf(obj: JsonObject): CvIssueSummary? {
    val id = obj.int("id") ?: return null
    val volume = obj["volume"].asObject()
    return CvIssueSummary(
        id = id,
        name = obj.str("name"),
        issueNumber = obj.str("issue_number"),
        volumeId = volume?.int("id"),
        volumeName = volume?.str("name"),
        coverDate = obj.str("cover_date"),
        coverUrl = coverOf(obj["image"]),
        webUrl = obj.str("site_detail_url"),
    )
}

/** issue #586 — the medium size suits both a list row and a detail header. */
private fun coverOf(image: JsonElement?): String? {
    val obj = image.asObject() ?: return null
    return listOf("medium_url", "original_url", "super_url", "small_url", "thumb_url").firstNotNullOfOrNull { obj.str(it) }
}

/** Names from a list of `{id, name}` — or one such object on its own, which Comic Vine sends sometimes. */
private fun JsonElement?.names(): List<String> = when (this) {
    is JsonArray -> mapNotNull { it.asObject()?.str("name") }
    is JsonObject -> str("name")?.let { listOf(it) } ?: values.mapNotNull { it.asObject()?.str("name") }
    else -> emptyList()
}

private fun JsonElement?.asObject(): JsonObject? = this as? JsonObject

/** A list, or nothing for `""`, `null`, `false` and the rest. */
private fun JsonElement?.asList(): List<JsonElement> = this as? JsonArray ?: emptyList()

/** Text, or null for `null`, `false` and blank. */
private fun JsonObject.str(name: String): String? {
    val value = this[name] as? JsonPrimitive ?: return null
    if (value is JsonNull || value.booleanOrNull != null && !value.isString) return null
    return value.contentOrNull?.takeIf { it.isNotBlank() }
}

/** Numbers come as numbers or as strings. */
private fun JsonObject.int(name: String): Int? {
    val value = this[name] as? JsonPrimitive ?: return null
    if (value is JsonNull) return null
    return value.intOrNull ?: value.contentOrNull?.trim()?.toIntOrNull()
}

/**
 * issue #586 — Comic Vine's descriptions are HTML articles; the app shows plain text. Block
 * ends become line breaks, tags go, the common entities are decoded, and runs of blank lines
 * shrink to one. Null when nothing is left.
 */
internal fun cvPlainText(html: String): String? {
    val withBreaks = html
        .replace(Regex("(?i)<br\\s*/?>"), "\n")
        .replace(Regex("(?i)</(p|div|h[1-6]|li|tr|blockquote|figure|table|ul|ol)\\s*>"), "\n")
    val text = withBreaks.replace(Regex("<[^>]*>"), "")
    val decoded = decodeEntities(text)
    return decoded
        .lines()
        .map { it.replace(Regex("[ \\t\\u00A0]+"), " ").trim() }
        .joinToString("\n")
        .replace(Regex("\n{3,}"), "\n\n")
        .trim()
        .takeIf { it.isNotEmpty() }
}

private val namedEntities = mapOf(
    "amp" to "&", "lt" to "<", "gt" to ">", "quot" to "\"", "apos" to "'", "nbsp" to " ",
    "ndash" to "–", "mdash" to "—", "hellip" to "…", "lsquo" to "‘", "rsquo" to "’",
    "ldquo" to "“", "rdquo" to "”",
)

private fun decodeEntities(text: String): String =
    Regex("&(#[0-9]+|#[xX][0-9a-fA-F]+|[a-zA-Z]+);").replace(text) { match ->
        val body = match.groupValues[1]
        val codePoint = when {
            body.startsWith("#x") || body.startsWith("#X") -> body.drop(2).toIntOrNull(16)
            body.startsWith("#") -> body.drop(1).toIntOrNull()
            else -> null
        }
        when {
            codePoint != null && codePoint in 1..0xFFFF -> codePoint.toChar().toString()
            codePoint != null -> match.value
            else -> namedEntities[body.lowercase()] ?: match.value
        }
    }

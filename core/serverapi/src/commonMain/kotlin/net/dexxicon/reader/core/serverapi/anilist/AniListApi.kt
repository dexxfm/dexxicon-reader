package net.dexxicon.reader.core.serverapi.anilist

import io.ktor.client.HttpClient
import io.ktor.client.request.setBody
import io.ktor.http.ContentType
import io.ktor.http.HttpMethod
import io.ktor.http.contentType
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.put
import net.dexxicon.reader.core.network.apiResponse
import net.dexxicon.reader.core.serverapi.mal.MalApi

/**
 * issue #602 — AniList's public GraphQL API, for manga reviews. Jikan, which read MyAnimeList's
 * review pages, is gone, and MyAnimeList's own API has no reviews. AniList knows each manga's
 * MyAnimeList id, so a series matched on MyAnimeList finds its AniList entry without a search.
 * No sign-in: reviews are public.
 *
 * Limits: 90 requests a minute (AniList has been running at 30 for a while), answered with
 * 429 past that.
 */
class AniListApi(
    private val client: HttpClient,
    private val url: String = "https://graphql.anilist.co",
) {
    private val json = Json { ignoreUnknownKeys = true; explicitNulls = false; coerceInputValues = true }

    /**
     * The most helpful reviews (by readers' votes) of the manga MyAnimeList knows as [malId].
     * Empty when AniList doesn't have that manga.
     */
    suspend fun reviewsByMalId(malId: Int, count: Int = 5): AniListReviews {
        val data = query(
            REVIEWS,
            buildJsonObject {
                put("mal", malId)
                put("count", count.coerceIn(1, 25))
            },
        ) ?: return AniListReviews(null, emptyList())
        val media = data["Media"] as? JsonObject ?: return AniListReviews(null, emptyList())
        val dto = json.decodeFromJsonElement<MediaDto>(media)
        return AniListReviews(dto.siteUrl, dto.reviews?.nodes.orEmpty().map { it.toModel() })
    }

    /**
     * One GraphQL query's `data`; null when AniList says the thing asked for doesn't exist.
     * With [token] (issue #603) it's asked as the signed-in reader.
     */
    internal suspend fun query(query: String, variables: JsonObject, token: String? = null): JsonObject? {
        val response = client.apiResponse<JsonObject>(url) {
            method = HttpMethod.Post
            headers.append("User-Agent", MalApi.USER_AGENT_VALUE)
            headers.append("Accept", "application/json")
            if (token != null) headers.append("Authorization", "Bearer $token")
            contentType(ContentType.Application.Json)
            setBody(buildJsonObject {
                put("query", query)
                put("variables", variables)
            })
        }
        val code = response.code()
        // A manga AniList doesn't have comes back as a 404 with "Not Found." in errors.
        if (code == 404) return null
        // issue #603 — a token that was revoked or ran out (they last a year) comes back as 400
        // "Invalid token", or 401.
        if (token != null && (code == 401 || (code == 400 && response.errorBody().orEmpty().contains("token", ignoreCase = true)))) {
            throw AniListAuthException()
        }
        if (code == 429) throw AniListApiException(429, "AniList is busy — try again in a minute")
        if (code >= 500) throw AniListApiException(code, "Couldn't reach AniList (HTTP $code)")
        if (!response.isSuccessful) throw AniListApiException(code, "AniList error (HTTP $code)")
        val body = response.body() ?: throw AniListApiException(code, "AniList sent nothing readable")
        errorMessage(body)?.let { message ->
            if (token != null && message.contains("Unauthorized", ignoreCase = true)) throw AniListAuthException()
            throw AniListApiException(null, message)
        }
        return body["data"] as? JsonObject
    }

    private fun errorMessage(body: JsonObject?): String? {
        val errors = (body?.get("errors") as? JsonArray)?.takeIf { it.isNotEmpty() } ?: return null
        return ((errors.first() as? JsonObject)?.get("message") as? JsonPrimitive)?.content ?: "AniList error"
    }

    private companion object {
        const val REVIEWS = """query (${'$'}mal: Int, ${'$'}count: Int) {
  Media(idMal: ${'$'}mal, type: MANGA) {
    siteUrl
    reviews(sort: RATING_DESC, perPage: ${'$'}count) {
      nodes { id siteUrl score rating ratingAmount summary body(asHtml: false) user { name siteUrl avatar { medium } } }
    }
  }
}"""
    }
}

/** AniList answered but didn't do it: [status] is the HTTP status (429 for its request limit). */
class AniListApiException(val status: Int?, message: String) : Exception(message)

/** issue #603 — AniList turned the saved sign-in down: sign in again. */
class AniListAuthException : Exception("AniList turned the sign-in down")

/** A manga's AniList page ([mediaUrl]; null when AniList doesn't have it) and its reviews. */
data class AniListReviews(val mediaUrl: String?, val reviews: List<AniListReview>)

/**
 * A review on AniList. [score] is the reviewer's own score of the manga out of 100 (null when
 * none). [helpful] of [votes] readers found it helpful. [text] is the review's words as plain
 * text ([AniListText.plain]); [spoiler] when it has spoiler-tagged parts.
 */
data class AniListReview(
    val id: Int,
    val username: String,
    val avatarUrl: String?,
    val profileUrl: String?,
    val url: String?,
    val score: Int?,
    val summary: String?,
    val text: String,
    val spoiler: Boolean,
    val helpful: Int,
    val votes: Int,
) {
    /** "9/10", "8.5/10"; null without a score. */
    val scoreLabel: String? get() = score?.let { s -> if (s % 10 == 0) "${s / 10}/10" else "${s / 10}.${s % 10}/10" }
}

/**
 * AniList writes reviews in its own markdown: `~!spoiler!~`, `~~~centred~~~`, `img220(url)`,
 * `youtube(id)`, headings, `__bold__`, `_italic_`, links and some HTML. The app shows them as
 * plain paragraphs.
 */
object AniListText {

    fun hasSpoilers(body: String): Boolean = "~!" in body

    fun plain(body: String): String {
        var s = body.replace("\r\n", "\n")
        // Pictures and videos: nothing to show in text.
        s = Regex("""(?i)\b(?:img|image|youtube|webm)\d*%?\s*\([^)]*\)""").replace(s, "")
        s = Regex("""!\[[^\]]*]\([^)]*\)""").replace(s, "")
        // Links keep their words.
        s = Regex("""\[([^\]]*)]\([^)]*\)""").replace(s) { it.groupValues[1] }
        s = Regex("""(?i)<br\s*/?>""").replace(s, "\n")
        s = Regex("""<[^>]+>""").replace(s, "")
        s = s.replace("~!", "").replace("!~", "").replace("~~~", "")
        s = Regex("""~~(.+?)~~""").replace(s) { it.groupValues[1] }
        s = Regex("""(?m)^\s*#{1,6}\s*""").replace(s, "")
        s = Regex("""(?m)^\s*(?:[-_*]\s*){3,}$""").replace(s, "")
        s = Regex("""(?m)^\s*>\s?""").replace(s, "")
        s = s.replace("__", "").replace("**", "")
        s = Regex("""(?<![\w*])\*(?!\s)(.+?)(?<!\s)\*(?![\w*])""").replace(s) { it.groupValues[1] }
        s = Regex("""(?<!\w)_(?!\s)(.+?)(?<!\s)_(?!\w)""").replace(s) { it.groupValues[1] }
        s = s.replace("&nbsp;", " ").replace("&amp;", "&").replace("&quot;", "\"").replace("&#39;", "'").replace("&lt;", "<").replace("&gt;", ">")
        return s.lines().joinToString("\n") { it.trim().replace(Regex("""[ \t]{2,}"""), " ") }
            .replace(Regex("""\n{3,}"""), "\n\n")
            .trim()
    }
}

@Serializable
internal data class AvatarDto(val medium: String? = null)

@Serializable
internal data class UserDto(val name: String? = null, val siteUrl: String? = null, val avatar: AvatarDto? = null)

@Serializable
internal data class ReviewDto(
    val id: Int,
    val siteUrl: String? = null,
    val score: Int? = null,
    val rating: Int? = null,
    val ratingAmount: Int? = null,
    val summary: String? = null,
    val body: String? = null,
    val user: UserDto? = null,
) {
    fun toModel(): AniListReview {
        val raw = body.orEmpty()
        return AniListReview(
            id = id,
            username = user?.name?.takeIf { it.isNotBlank() } ?: "AniList reader",
            avatarUrl = user?.avatar?.medium?.takeIf { it.isNotBlank() },
            profileUrl = user?.siteUrl?.takeIf { it.isNotBlank() },
            url = siteUrl?.takeIf { it.isNotBlank() },
            score = score?.takeIf { it > 0 },
            summary = summary?.trim()?.takeIf { it.isNotEmpty() },
            text = AniListText.plain(raw),
            spoiler = AniListText.hasSpoilers(raw),
            helpful = rating ?: 0,
            votes = ratingAmount ?: 0,
        )
    }
}

@Serializable
internal data class ReviewPageDto(val nodes: List<ReviewDto> = emptyList())

@Serializable
internal data class MediaDto(val siteUrl: String? = null, val reviews: ReviewPageDto? = null)

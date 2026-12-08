package net.dexxicon.reader.core.serverapi.mal

import io.ktor.client.HttpClient
import io.ktor.client.request.parameter
import io.ktor.http.encodeURLPathPart
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.decodeFromJsonElement
import net.dexxicon.reader.core.network.apiResponse

/**
 * issue #585 — Jikan (v4), an unofficial, read-only API that reads MyAnimeList's public pages.
 * MAL's own API has no reviews, friends or friends' updates, so those come from here. No
 * sign-in: it only ever sees public profiles.
 *
 * Limits: 3 requests a second and 60 a minute, answered with 429 past that — and MAL can
 * throttle Jikan itself, which also comes back as 429. Answers are cached for 24 hours on
 * Jikan's side, so a review posted today may not show until tomorrow.
 */
class JikanApi(
    private val client: HttpClient,
    private val baseUrl: String = "https://api.jikan.moe/v4",
) {
    private val json = Json { ignoreUnknownKeys = true; explicitNulls = false; coerceInputValues = true }

    /** One page of [mangaId]'s reviews (Jikan's own page size), in the order MAL lists them. */
    suspend fun reviews(mangaId: Int, page: Int = 1): List<JikanReview> = reviewPage(mangaId, page).items

    /**
     * [reviews] with whether there's another page. Spoiler and preliminary reviews are asked
     * for too: Jikan leaves them out otherwise, and a manga still publishing then shows none
     * at all, since every review of it is preliminary.
     */
    suspend fun reviewPage(mangaId: Int, page: Int = 1): JikanPage<JikanReview> {
        val body = get(
            "/manga/$mangaId/reviews",
            listOf("page" to page.coerceAtLeast(1).toString(), "spoilers" to "true", "preliminary" to "true"),
        )
        val answer = json.decodeFromJsonElement<JikanReviewsDto>(body)
        return JikanPage(answer.data.map { it.toModel() }, answer.pagination?.hasNextPage == true)
    }

    /** One page of [username]'s MAL friends (a hidden friends list comes back empty or as an error). */
    suspend fun friends(username: String, page: Int = 1): List<JikanFriend> {
        val body = get("/users/${username.trim().encodeURLPathPart()}/friends", listOf("page" to page.coerceAtLeast(1).toString()))
        return json.decodeFromJsonElement<JikanFriendsDto>(body).data.mapNotNull { row ->
            val user = row.user ?: return@mapNotNull null
            val name = user.username?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            JikanFriend(name, user.images?.jpg?.imageUrl?.takeIf { it.isNotBlank() })
        }
    }

    /** [username]'s latest manga list changes, the few MAL shows on their profile. */
    suspend fun mangaUpdates(username: String): List<JikanMangaUpdate> {
        val body = get("/users/${username.trim().encodeURLPathPart()}/userupdates")
        return json.decodeFromJsonElement<JikanUserUpdatesDto>(body).data?.manga.orEmpty().mapNotNull { row ->
            val entry = row.entry ?: return@mapNotNull null
            JikanMangaUpdate(
                mangaId = entry.malId,
                title = entry.title.orEmpty(),
                coverUrl = (entry.images?.jpg?.largeImageUrl ?: entry.images?.jpg?.imageUrl)?.takeIf { it.isNotBlank() },
                status = row.status?.takeIf { it.isNotBlank() },
                // Jikan sends 0 for "no score".
                score = row.score?.takeIf { it > 0 },
                chaptersRead = row.chaptersRead,
                volumesRead = row.volumesRead,
                date = row.date,
            )
        }
    }

    private suspend fun get(path: String, query: List<Pair<String, String>> = emptyList()): JsonObject {
        val response = client.apiResponse<JsonObject>(baseUrl.trimEnd('/') + path) {
            headers.append("User-Agent", MalApi.USER_AGENT_VALUE)
            query.forEach { (k, v) -> parameter(k, v) }
        }
        val code = response.code()
        if (code == 429) throw JikanApiException(429, "MyAnimeList reviews are busy — try again in a minute")
        if (code >= 500) throw JikanApiException(code, "Couldn't reach MyAnimeList reviews (HTTP $code)")
        if (!response.isSuccessful) throw JikanApiException(code, "MyAnimeList reviews error (HTTP $code)")
        return response.body() ?: throw JikanApiException(code, "MyAnimeList reviews sent nothing readable")
    }
}

/** Jikan answered but didn't do it: [status] is the HTTP status (429 for its request limit). */
class JikanApiException(val status: Int?, message: String) : Exception(message)

/** [items] on one page, and whether Jikan has another. */
data class JikanPage<T>(val items: List<T>, val hasNextPage: Boolean)

/**
 * A review on MAL. [score] is the reviewer's own 1–10 score of the manga (null when none —
 * Jikan's spec calls it a vote count, but it's the score MAL shows on the review). [tags] are
 * MAL's verdict tags ("Recommended", "Mixed Feelings", "Not Recommended", and others MAL may
 * add). [reactions] is the overall count of readers' reactions.
 */
data class JikanReview(
    val id: Int,
    val username: String,
    val avatarUrl: String?,
    val score: Int?,
    val tags: List<String>,
    val text: String,
    val spoiler: Boolean,
    val preliminary: Boolean,
    val date: String?,
    val reactions: Int,
)

data class JikanFriend(val username: String, val avatarUrl: String?)

/** One change to a MAL user's manga list. [status] is MAL's wording, e.g. "Reading", "Completed". */
data class JikanMangaUpdate(
    val mangaId: Int,
    val title: String,
    val coverUrl: String?,
    val status: String?,
    val score: Int?,
    val chaptersRead: Int?,
    val volumesRead: Int?,
    val date: String?,
)

@Serializable
internal data class JikanImageDto(
    @SerialName("image_url") val imageUrl: String? = null,
    @SerialName("large_image_url") val largeImageUrl: String? = null,
)

@Serializable
internal data class JikanImagesDto(val jpg: JikanImageDto? = null)

@Serializable
internal data class JikanUserDto(val username: String? = null, val url: String? = null, val images: JikanImagesDto? = null)

@Serializable
internal data class JikanPaginationDto(@SerialName("has_next_page") val hasNextPage: Boolean = false)

@Serializable
internal data class JikanReactionsDto(
    val overall: Int? = null,
    val nice: Int = 0,
    @SerialName("love_it") val loveIt: Int = 0,
    val funny: Int = 0,
    val confusing: Int = 0,
    val informative: Int = 0,
    @SerialName("well_written") val wellWritten: Int = 0,
    val creative: Int = 0,
) {
    /** The overall count when Jikan sends one, else the kinds added up. */
    val total: Int get() = overall ?: (nice + loveIt + funny + confusing + informative + wellWritten + creative)
}

@Serializable
internal data class JikanReviewDto(
    @SerialName("mal_id") val malId: Int,
    val user: JikanUserDto? = null,
    val date: String? = null,
    val review: String? = null,
    val score: Int? = null,
    val tags: List<String> = emptyList(),
    @SerialName("is_spoiler") val isSpoiler: Boolean = false,
    @SerialName("is_preliminary") val isPreliminary: Boolean = false,
    val reactions: JikanReactionsDto? = null,
) {
    fun toModel() = JikanReview(
        id = malId,
        username = user?.username.orEmpty(),
        avatarUrl = user?.images?.jpg?.imageUrl?.takeIf { it.isNotBlank() },
        score = score?.takeIf { it > 0 },
        tags = tags,
        text = review.orEmpty().trim(),
        spoiler = isSpoiler,
        preliminary = isPreliminary,
        date = date,
        reactions = reactions?.total ?: 0,
    )
}

@Serializable
internal data class JikanReviewsDto(val data: List<JikanReviewDto> = emptyList(), val pagination: JikanPaginationDto? = null)

@Serializable
internal data class JikanFriendDto(
    val user: JikanUserDto? = null,
    @SerialName("last_online") val lastOnline: String? = null,
    @SerialName("friends_since") val friendsSince: String? = null,
)

@Serializable
internal data class JikanFriendsDto(val data: List<JikanFriendDto> = emptyList(), val pagination: JikanPaginationDto? = null)

@Serializable
internal data class JikanEntryDto(
    @SerialName("mal_id") val malId: Int,
    val title: String? = null,
    val url: String? = null,
    val images: JikanImagesDto? = null,
)

@Serializable
internal data class JikanMangaUpdateDto(
    val entry: JikanEntryDto? = null,
    val score: Int? = null,
    val status: String? = null,
    @SerialName("chapters_read") val chaptersRead: Int? = null,
    @SerialName("chapters_total") val chaptersTotal: Int? = null,
    @SerialName("volumes_read") val volumesRead: Int? = null,
    @SerialName("volumes_total") val volumesTotal: Int? = null,
    val date: String? = null,
)

@Serializable
internal data class JikanUpdatesDataDto(val manga: List<JikanMangaUpdateDto> = emptyList())

@Serializable
internal data class JikanUserUpdatesDto(val data: JikanUpdatesDataDto? = null)

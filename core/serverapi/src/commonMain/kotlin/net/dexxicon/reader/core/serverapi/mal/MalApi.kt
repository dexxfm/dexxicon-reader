package net.dexxicon.reader.core.serverapi.mal

import io.ktor.client.HttpClient
import io.ktor.client.request.forms.FormDataContent
import io.ktor.client.request.parameter
import io.ktor.client.request.setBody
import io.ktor.http.HttpMethod
import io.ktor.http.Parameters
import io.ktor.http.parameters
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.decodeFromJsonElement
import net.dexxicon.reader.core.network.ApiResponse
import net.dexxicon.reader.core.network.apiResponse

/**
 * issue #585 — MyAnimeList's official API (v2), signed in as the user with their OAuth token.
 * Only the manga side is used: the reader has no anime.
 *
 * MAL leaves "not set" as 0 in a few places: a score of 0 means no score, and a manga with 0
 * volumes or chapters just hasn't got a known count yet (it's still publishing).
 */
class MalApi(
    private val client: HttpClient,
    private val baseUrl: String = MalOAuth.API_URL,
) {
    private val json = Json { ignoreUnknownKeys = true; explicitNulls = false; coerceInputValues = true }

    /** The signed-in user. */
    suspend fun me(token: String): MalUser {
        val body = checked(send(token, "/users/@me", query = listOf("fields" to "id,name,picture")))
        val user = json.decodeFromJsonElement<MalUserDto>(body)
        return MalUser(user.id, user.name, user.picture?.takeIf { it.isNotBlank() })
    }

    /**
     * MAL's manga search. It turns away a query under 3 characters, so a shorter one finds
     * nothing without asking. `nsfw=true` so a book you own still matches when MAL rates it
     * as adult — MAL otherwise hides those from search.
     */
    suspend fun search(token: String, query: String, limit: Int = 10): List<MalManga> {
        val q = query.trim()
        if (q.length < 3) return emptyList()
        val body = checked(
            send(
                token, "/manga",
                query = listOf("q" to q, "limit" to limit.coerceIn(1, 100).toString(), "fields" to LIST_FIELDS, "nsfw" to "true"),
            ),
        )
        return json.decodeFromJsonElement<MalPageDto>(body).data.map { it.node.toModel() }
    }

    /** One manga's full entry, with your list status if it's on your list. */
    suspend fun manga(token: String, id: Int): MalManga {
        val body = checked(send(token, "/manga/$id", query = listOf("fields" to MANGA_FIELDS)))
        return json.decodeFromJsonElement<MalNodeDto>(body).toModel()
    }

    /**
     * Your whole manga list (or one [status] of it), newest change first. MAL gives at most
     * 1,000 a page, so this keeps asking until it says there's no next page. `nsfw=true` or MAL
     * quietly leaves adult titles out of your own list.
     */
    suspend fun myList(token: String, status: MalStatus? = null): List<MalListEntry> {
        val entries = mutableListOf<MalListEntry>()
        var offset = 0
        repeat(MAX_LIST_PAGES) {
            val query = buildList {
                if (status != null) add("status" to status.apiValue)
                add("sort" to "list_updated_at")
                add("limit" to LIST_PAGE_SIZE.toString())
                add("offset" to offset.toString())
                add("fields" to MY_LIST_FIELDS)
                add("nsfw" to "true")
            }
            val page = json.decodeFromJsonElement<MalPageDto>(checked(send(token, "/users/@me/mangalist", query = query)))
            page.data.forEach { item ->
                val manga = item.node.toModel()
                val listStatus = (item.listStatus ?: item.node.myListStatus)?.toModel() ?: return@forEach
                entries += MalListEntry(manga.copy(myStatus = listStatus), listStatus)
            }
            // The `next` link is the same query with the offset moved on by a page; it's rebuilt
            // here rather than followed, so every request goes to [baseUrl] with our own fields.
            // A page can come back short (MAL drops some titles after paging), so the offset
            // moves by the page size, as MAL's own link does, not by what arrived.
            if (page.paging?.next.isNullOrBlank() || page.data.isEmpty()) return entries
            offset += LIST_PAGE_SIZE
        }
        return entries
    }

    /** Changes your list entry for [mangaId] (adding it if it isn't there). Only given fields change. */
    suspend fun updateMyStatus(token: String, mangaId: Int, update: MalStatusUpdate): MalListStatus {
        update.score?.let { require(it in 0..10) { "A MyAnimeList score is 0–10" } }
        val form = parameters {
            update.status?.let { append("status", it.apiValue) }
            update.score?.let { append("score", it.toString()) }
            update.volumesRead?.let { append("num_volumes_read", it.coerceAtLeast(0).toString()) }
            update.chaptersRead?.let { append("num_chapters_read", it.coerceAtLeast(0).toString()) }
            update.rereading?.let { append("is_rereading", it.toString()) }
            // MAL takes tags as one comma-separated string and replaces the whole set with it,
            // so a comma inside a tag would split it in two.
            update.tags?.let { tags ->
                append("tags", tags.map { it.replace(",", " ").trim() }.filter { it.isNotEmpty() }.joinToString(","))
            }
        }
        val body = checked(send(token, "/manga/$mangaId/my_list_status", HttpMethod.Patch, form = form))
        return json.decodeFromJsonElement<MalListStatusDto>(body).toModel()
    }

    /** Takes [mangaId] off your list. Already not on it (MAL's 404) counts as done. */
    suspend fun removeFromList(token: String, mangaId: Int) {
        val response = send(token, "/manga/$mangaId/my_list_status", HttpMethod.Delete)
        if (response.code() == 404) return
        failIfNot(response)
    }

    /** MAL's top lists, [limit] from [offset]. */
    suspend fun ranking(token: String, type: MalRankingType, limit: Int = 20, offset: Int = 0): List<MalRanked> {
        val body = checked(
            send(
                token, "/manga/ranking",
                query = listOf(
                    "ranking_type" to type.apiValue,
                    "limit" to limit.coerceIn(1, 500).toString(),
                    "offset" to offset.coerceAtLeast(0).toString(),
                    "fields" to LIST_FIELDS,
                ),
            ),
        )
        return json.decodeFromJsonElement<MalPageDto>(body).data.mapIndexed { index, item ->
            MalRanked(item.ranking?.rank ?: (offset + index + 1), item.node.toModel())
        }
    }

    /**
     * issue #608 — manga [id] with the manga its readers recommend after it, most votes first.
     * Public: with no [token] it's asked with the app's client id, so What's next works
     * without signing in to MyAnimeList.
     */
    suspend fun recommendations(token: String?, id: Int): MalRecommendations {
        val body = checked(send(token, "/manga/$id", query = listOf("fields" to RECOMMENDATION_FIELDS)))
        val node = json.decodeFromJsonElement<MalNodeDto>(body)
        return MalRecommendations(
            manga = node.toModel(),
            recommended = node.recommendations.map { MalRecommendation(it.node.toModel(), it.votes) },
        )
    }

    private suspend fun send(
        token: String?,
        path: String,
        verb: HttpMethod = HttpMethod.Get,
        query: List<Pair<String, String>> = emptyList(),
        form: Parameters? = null,
    ): ApiResponse<JsonObject> = client.apiResponse(baseUrl.trimEnd('/') + path) {
        method = verb
        if (token != null) headers.append("Authorization", "Bearer $token") else headers.append("X-MAL-CLIENT-ID", MalOAuth.CLIENT_ID)
        headers.append("User-Agent", USER_AGENT_VALUE)
        query.forEach { (k, v) -> parameter(k, v) }
        if (form != null) setBody(FormDataContent(form))
    }

    private fun checked(response: ApiResponse<JsonObject>): JsonObject {
        failIfNot(response)
        return response.body() ?: throw MalApiException(response.code(), "MyAnimeList sent nothing readable")
    }

    /**
     * An expired or revoked token is a 401 (`WWW-Authenticate: Bearer error="invalid_token"`):
     * that one means signing in again. Anything else keeps its status so callers can tell the
     * request limit (429) and MAL being down (5xx) from a bad request.
     */
    private fun failIfNot(response: ApiResponse<*>) {
        if (response.isSuccessful) return
        val code = response.code()
        if (code == 401) throw MalAuthException("MyAnimeList sign-in expired")
        if (code == 429) throw MalApiException(429, "MyAnimeList is busy — try again in a minute")
        if (code >= 500) throw MalApiException(code, "MyAnimeList didn't answer (HTTP $code)")
        val error = response.errorBody()?.let { runCatching { json.parseToJsonElement(it) as? JsonObject }.getOrNull() }
        val message = error?.string("message")?.takeIf { it.isNotBlank() } ?: error?.string("error")
        throw MalApiException(code, message ?: "MyAnimeList error (HTTP $code)")
    }

    companion object {
        /** Says who's calling, the same way the Hardcover client does. */
        const val USER_AGENT_VALUE = "DexxiconReader (+https://dexxfm.app)"

        /** MAL's largest list page. */
        internal const val LIST_PAGE_SIZE = 1000

        /** A stop for a list that never ends — 100,000 entries is far past any real list. */
        private const val MAX_LIST_PAGES = 100

        internal const val MANGA_FIELDS =
            "id,title,main_picture,alternative_titles,mean,rank,popularity,num_list_users,num_scoring_users," +
                "media_type,status,num_volumes,num_chapters,authors{first_name,last_name},my_list_status,synopsis"

        /** Search and rankings: everything a list row needs, without the synopsis. */
        internal const val LIST_FIELDS =
            "id,title,main_picture,alternative_titles,mean,rank,popularity,num_list_users," +
                "media_type,status,num_volumes,num_chapters,authors{first_name,last_name},my_list_status"

        /** issue #608 — a manga's own kind and volume count, and its readers' recommendations. */
        internal const val RECOMMENDATION_FIELDS =
            "id,title,main_picture,alternative_titles,media_type,status,num_volumes," +
                "recommendations{id,title,main_picture,alternative_titles,media_type,status,num_volumes,authors{first_name,last_name}}"

        /** List status fields are named in full so the tags come along without losing the rest. */
        internal const val MY_LIST_FIELDS =
            "list_status{status,score,num_volumes_read,num_chapters_read,is_rereading,updated_at,tags}," +
                "num_volumes,num_chapters,main_picture,alternative_titles,authors{first_name,last_name},media_type,status"
    }
}

/** MAL answered but didn't do it: [status] is the HTTP status (429 for its request limit), null when there wasn't one. */
class MalApiException(val status: Int?, message: String) : Exception(message)

data class MalUser(val id: Int, val name: String, val pictureUrl: String?)

/**
 * One manga on MAL. [mediaType] is MAL's own value (manga, novel, light_novel, one_shot,
 * doujinshi, manhwa, manhua, oel); [publishing] is its status (finished, currently_publishing,
 * not_yet_published, on_hiatus, discontinued). [volumes] and [chapters] are null while unknown.
 * [members] is how many people have it on their list.
 */
data class MalManga(
    val id: Int,
    val title: String,
    val englishTitle: String?,
    val synonyms: List<String>,
    val japaneseTitle: String?,
    val coverUrl: String?,
    val mean: Double?,
    val rank: Int?,
    val popularity: Int?,
    val members: Int?,
    val mediaType: String?,
    val publishing: String?,
    val volumes: Int?,
    val chapters: Int?,
    val authors: List<String>,
    val synopsis: String?,
    val myStatus: MalListStatus?,
)

/** Your entry for a manga. [score] 0 means you haven't scored it. */
data class MalListStatus(
    val status: MalStatus?,
    val score: Int,
    val volumesRead: Int,
    val chaptersRead: Int,
    val rereading: Boolean,
    val tags: List<String>,
    val updatedAt: String?,
)

enum class MalStatus(val apiValue: String) {
    READING("reading"),
    COMPLETED("completed"),
    ON_HOLD("on_hold"),
    DROPPED("dropped"),
    PLAN_TO_READ("plan_to_read"),
    ;

    companion object {
        fun fromApi(value: String?): MalStatus? = entries.firstOrNull { it.apiValue == value }
    }
}

data class MalListEntry(val manga: MalManga, val status: MalListStatus)

data class MalRanked(val rank: Int, val manga: MalManga)

/** issue #608 — a manga [votes] readers recommend after another. */
data class MalRecommendation(val manga: MalManga, val votes: Int)

/** issue #608 — a manga and what its readers recommend after it, most votes first. */
data class MalRecommendations(val manga: MalManga, val recommended: List<MalRecommendation>)

/** Only non-null fields are sent. tags: the full new tag list (MAL replaces it). */
data class MalStatusUpdate(
    val status: MalStatus? = null,
    val score: Int? = null,
    val volumesRead: Int? = null,
    val chaptersRead: Int? = null,
    val tags: List<String>? = null,
    val rereading: Boolean? = null,
)

/** issue #585 — MAL's manga ranking types, with the name a picker shows. */
enum class MalRankingType(val apiValue: String, val label: String) {
    ALL("all", "Top manga"),
    MANGA("manga", "Manga"),
    NOVELS("novels", "Light novels"),
    ONESHOTS("oneshots", "One-shots"),
    MANHWA("manhwa", "Manhwa"),
    MANHUA("manhua", "Manhua"),
    POPULAR("bypopularity", "Most popular"),
    FAVORITE("favorite", "Most favorited"),
}

private fun JsonObject.string(key: String): String? =
    (this[key] as? JsonPrimitive)?.takeUnless { it is JsonNull }?.contentOrNull

@Serializable
internal data class MalUserDto(val id: Int, val name: String, val picture: String? = null)

@Serializable
internal data class MalPictureDto(val medium: String? = null, val large: String? = null)

@Serializable
internal data class MalAltTitlesDto(
    val synonyms: List<String> = emptyList(),
    val en: String? = null,
    val ja: String? = null,
)

@Serializable
internal data class MalPersonDto(
    val id: Int? = null,
    @SerialName("first_name") val firstName: String? = null,
    @SerialName("last_name") val lastName: String? = null,
)

@Serializable
internal data class MalAuthorDto(val node: MalPersonDto? = null, val role: String? = null)

@Serializable
internal data class MalListStatusDto(
    val status: String? = null,
    val score: Int = 0,
    @SerialName("num_volumes_read") val volumesRead: Int = 0,
    @SerialName("num_chapters_read") val chaptersRead: Int = 0,
    @SerialName("is_rereading") val rereading: Boolean = false,
    @SerialName("updated_at") val updatedAt: String? = null,
    val tags: List<String> = emptyList(),
) {
    fun toModel() = MalListStatus(
        status = MalStatus.fromApi(status),
        score = score,
        volumesRead = volumesRead,
        chaptersRead = chaptersRead,
        rereading = rereading,
        tags = tags,
        updatedAt = updatedAt,
    )
}

@Serializable
internal data class MalNodeDto(
    val id: Int,
    val title: String = "",
    @SerialName("main_picture") val mainPicture: MalPictureDto? = null,
    @SerialName("alternative_titles") val alternativeTitles: MalAltTitlesDto? = null,
    val mean: Double? = null,
    val rank: Int? = null,
    val popularity: Int? = null,
    @SerialName("num_list_users") val numListUsers: Int? = null,
    @SerialName("media_type") val mediaType: String? = null,
    val status: String? = null,
    @SerialName("num_volumes") val numVolumes: Int? = null,
    @SerialName("num_chapters") val numChapters: Int? = null,
    val authors: List<MalAuthorDto> = emptyList(),
    val synopsis: String? = null,
    @SerialName("my_list_status") val myListStatus: MalListStatusDto? = null,
    /** issue #608 — asked for by [MalApi.recommendations] only. */
    val recommendations: List<MalRecommendationDto> = emptyList(),
) {
    fun toModel() = MalManga(
        id = id,
        title = title,
        englishTitle = alternativeTitles?.en?.takeIf { it.isNotBlank() },
        synonyms = alternativeTitles?.synonyms.orEmpty().filter { it.isNotBlank() },
        japaneseTitle = alternativeTitles?.ja?.takeIf { it.isNotBlank() },
        coverUrl = (mainPicture?.large ?: mainPicture?.medium)?.takeIf { it.isNotBlank() },
        mean = mean,
        rank = rank,
        popularity = popularity,
        members = numListUsers,
        mediaType = mediaType,
        publishing = status,
        volumes = numVolumes?.takeIf { it > 0 },
        chapters = numChapters?.takeIf { it > 0 },
        // MAL splits names into first and last (some, like "ONE", have only a last name);
        // the same person can appear twice, once for story and once for art.
        authors = authors.mapNotNull { author ->
            listOfNotNull(author.node?.firstName, author.node?.lastName)
                .map { it.trim() }.filter { it.isNotEmpty() }
                .joinToString(" ").takeIf { it.isNotEmpty() }
        }.distinct(),
        synopsis = synopsis?.takeIf { it.isNotBlank() },
        myStatus = myListStatus?.toModel(),
    )
}

@Serializable
internal data class MalRecommendationDto(val node: MalNodeDto, @SerialName("num_recommendations") val votes: Int = 0)

@Serializable
internal data class MalRankingDto(val rank: Int? = null)

@Serializable
internal data class MalItemDto(
    val node: MalNodeDto,
    @SerialName("list_status") val listStatus: MalListStatusDto? = null,
    val ranking: MalRankingDto? = null,
)

@Serializable
internal data class MalPagingDto(val next: String? = null, val previous: String? = null)

@Serializable
internal data class MalPageDto(val data: List<MalItemDto> = emptyList(), val paging: MalPagingDto? = null)

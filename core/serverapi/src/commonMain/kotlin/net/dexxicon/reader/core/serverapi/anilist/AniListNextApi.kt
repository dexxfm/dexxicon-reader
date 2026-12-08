package net.dexxicon.reader.core.serverapi.anilist

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.put

/** issue #608 — a manga as What's next shows it. [listStatus] is the signed-in reader's, when asked as them. */
data class AniListNextMedia(
    val id: Int,
    val idMal: Int?,
    val title: String,
    /** AniList's format: MANGA, NOVEL, ONE_SHOT. */
    val format: String?,
    /** JP, KR, CN, TW. */
    val country: String?,
    val coverUrl: String?,
    val siteUrl: String,
    val author: String?,
    val listStatus: AniListStatus? = null,
)

/** issue #608 — a manga [votes] AniList readers recommend after another (its rating). */
data class AniListRecommendation(val media: AniListNextMedia, val votes: Int)

/** issue #608 — a tag on a manga; [rank] is how well it fits, 0–100. */
data class AniListTag(val name: String, val rank: Int, val category: String?, val spoiler: Boolean)

/** issue #608 — someone who worked on a manga, with [role] there ("Story & Art"), and their other work. */
data class AniListCredit(val name: String, val role: String, val works: List<Pair<AniListNextMedia, String>>)

/** issue #608 — what What's next needs to know about one manga on AniList. */
data class AniListNextAbout(
    val media: AniListNextMedia,
    /** FINISHED, RELEASING, HIATUS…; null when unknown. */
    val status: String?,
    val volumes: Int?,
    val genres: List<String>,
    val tags: List<AniListTag>,
    val recommendations: List<AniListRecommendation>,
    val staff: List<AniListCredit>,
)

/**
 * issue #608 — AniList for What's next: a manga's recommendations, genres, tags and creators in
 * one query, and the most popular manga with a genre and a tag. Public, so it works without
 * signing in; with a [token] each manga also says whether it's on your list.
 */
class AniListNextApi(private val base: AniListApi) {
    private val json = Json { ignoreUnknownKeys = true; explicitNulls = false; coerceInputValues = true }

    suspend fun about(token: String?, id: Int): AniListNextAbout? {
        val data = base.query(if (token != null) ABOUT_MINE else ABOUT, buildJsonObject { put("id", id) }, token) ?: return null
        val dto = (data["Media"] as? JsonObject)?.let { json.decodeFromJsonElement<NextAboutDto>(it) } ?: return null
        return AniListNextAbout(
            media = dto.toMedia(),
            status = dto.status,
            volumes = dto.volumes?.takeIf { it > 0 },
            genres = dto.genres,
            tags = dto.tags.map { AniListTag(it.name, it.rank ?: 0, it.category, it.isMediaSpoiler == true || it.isGeneralSpoiler == true) },
            recommendations = dto.recommendations?.nodes.orEmpty().mapNotNull { node ->
                node.mediaRecommendation?.let { AniListRecommendation(it.toModel(), node.rating ?: 0) }
            },
            staff = dto.credits?.edges.orEmpty().mapNotNull { edge ->
                val name = edge.node?.name?.full?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
                AniListCredit(
                    name = name,
                    role = edge.role.orEmpty(),
                    works = edge.node?.staffMedia?.edges.orEmpty().mapNotNull { work ->
                        work.node?.let { it.toModel() to work.staffRole.orEmpty() }
                    },
                )
            },
        )
    }

    /** The most popular manga in [genre] with [tag] (ranked [minimumTagRank] or more), of [formats]. */
    suspend fun byGenre(token: String?, genre: String, tag: String?, formats: List<String>, count: Int, minimumTagRank: Int = 80): List<AniListNextMedia> {
        val data = base.query(
            if (token != null) GENRE_MINE else GENRE,
            buildJsonObject {
                put("g", genre)
                tag?.let { put("t", it) }
                put("r", minimumTagRank)
                put("f", JsonArray(formats.map(::JsonPrimitive)))
                put("n", count.coerceIn(1, 50))
            },
            token,
        ) ?: return emptyList()
        val list = (data["Page"] as? JsonObject)?.get("media") as? JsonArray ?: return emptyList()
        return list.mapNotNull { runCatching { json.decodeFromJsonElement<NextNodeDto>(it).toModel() }.getOrNull() }
    }

    private companion object {
        const val NODE = "id idMal format countryOfOrigin title { userPreferred } coverImage { large } siteUrl staff(perPage: 1, sort: RELEVANCE) { nodes { name { full } } }"
        const val NODE_MINE = "$NODE mediaListEntry { status }"

        fun about(node: String) = "query (\$id: Int) { Media(id: \$id, type: MANGA) { $node status volumes genres " +
            "tags { name rank category isMediaSpoiler isGeneralSpoiler } " +
            "recommendations(sort: RATING_DESC, perPage: 25) { nodes { rating mediaRecommendation { $node } } } " +
            "credits: staff(perPage: 6, sort: RELEVANCE) { edges { role node { name { full } " +
            "staffMedia(type: MANGA, perPage: 25, sort: POPULARITY_DESC) { edges { staffRole node { $node } } } } } } } }"

        fun genre(node: String) = "query (\$g: String, \$t: String, \$r: Int, \$f: [MediaFormat], \$n: Int) { Page(perPage: \$n) { " +
            "media(type: MANGA, genre: \$g, tag: \$t, minimumTagRank: \$r, format_in: \$f, sort: POPULARITY_DESC) { $node } } }"

        val ABOUT = about(NODE)
        val ABOUT_MINE = about(NODE_MINE)
        val GENRE = genre(NODE)
        val GENRE_MINE = genre(NODE_MINE)
    }
}

@Serializable
internal data class NextListEntryStatusDto(val status: String? = null)

@Serializable
internal data class NextNodeDto(
    val id: Int,
    val idMal: Int? = null,
    val format: String? = null,
    val countryOfOrigin: String? = null,
    val title: TitleDto? = null,
    val coverImage: CoverDto? = null,
    val siteUrl: String? = null,
    val staff: StaffDto? = null,
    val mediaListEntry: NextListEntryStatusDto? = null,
) {
    fun toModel() = AniListNextMedia(
        id = id,
        idMal = idMal,
        title = title?.userPreferred ?: title?.romaji ?: title?.english ?: "",
        format = format,
        country = countryOfOrigin,
        coverUrl = coverImage?.large?.takeIf { it.isNotBlank() },
        siteUrl = siteUrl ?: "${AniListOAuth.WEB_URL}/manga/$id",
        author = staff?.nodes?.firstNotNullOfOrNull { it.name?.full?.takeIf { n -> n.isNotBlank() } },
        listStatus = AniListStatus.fromApi(mediaListEntry?.status),
    )
}

@Serializable
internal data class NextTagDto(
    val name: String,
    val rank: Int? = null,
    val category: String? = null,
    val isMediaSpoiler: Boolean? = null,
    val isGeneralSpoiler: Boolean? = null,
)

@Serializable
internal data class NextRecNodeDto(val rating: Int? = null, val mediaRecommendation: NextNodeDto? = null)

@Serializable
internal data class NextRecsDto(val nodes: List<NextRecNodeDto> = emptyList())

@Serializable
internal data class NextStaffWorkDto(val staffRole: String? = null, val node: NextNodeDto? = null)

@Serializable
internal data class NextStaffWorksDto(val edges: List<NextStaffWorkDto> = emptyList())

@Serializable
internal data class NextStaffPersonDto(val name: StaffNameDto? = null, val staffMedia: NextStaffWorksDto? = null)

@Serializable
internal data class NextStaffEdgeDto(val role: String? = null, val node: NextStaffPersonDto? = null)

@Serializable
internal data class NextStaffEdgesDto(val edges: List<NextStaffEdgeDto> = emptyList())

@Serializable
internal data class NextAboutDto(
    val id: Int,
    val idMal: Int? = null,
    val format: String? = null,
    val countryOfOrigin: String? = null,
    val title: TitleDto? = null,
    val coverImage: CoverDto? = null,
    val siteUrl: String? = null,
    val credits: NextStaffEdgesDto? = null,
    val mediaListEntry: NextListEntryStatusDto? = null,
    val status: String? = null,
    val volumes: Int? = null,
    val genres: List<String> = emptyList(),
    val tags: List<NextTagDto> = emptyList(),
    val recommendations: NextRecsDto? = null,
) {
    fun toMedia() = AniListNextMedia(
        id = id,
        idMal = idMal,
        title = title?.userPreferred ?: title?.romaji ?: title?.english ?: "",
        format = format,
        country = countryOfOrigin,
        coverUrl = coverImage?.large?.takeIf { it.isNotBlank() },
        siteUrl = siteUrl ?: "${AniListOAuth.WEB_URL}/manga/$id",
        author = null,
        listStatus = AniListStatus.fromApi(mediaListEntry?.status),
    )
}

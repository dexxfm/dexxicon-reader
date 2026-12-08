package net.dexxicon.reader.core.serverapi.anilist

import io.ktor.http.encodeURLPathPart
import io.ktor.http.parseQueryString
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/**
 * issue #603 — "Sign in with AniList". AniList gives apps on a phone the implicit grant: the
 * sign-in page sends the access token straight back in the redirect's fragment, with no code
 * to swap and no client secret. Tokens last a year and can't be refreshed; when one stops
 * working the reader signs in again.
 */
object AniListOAuth {
    /** The app registered on anilist.co/settings/developer. Not a secret: it's in the address. */
    const val CLIENT_ID = "59363"

    /** Caught by the in-app sign-in WebView only; nothing is registered with the OS. */
    const val REDIRECT_URI = "dexxicon://anilist"

    const val AUTHORIZE_URL = "https://anilist.co/api/v2/oauth/authorize"
    const val WEB_URL = "https://anilist.co"

    fun authorizeUrl(clientId: String = CLIENT_ID): String = "$AUTHORIZE_URL?client_id=$clientId&response_type=token"

    /** Reads the redirect the WebView caught: the token is in the fragment, an error in either part. */
    fun readRedirect(url: String): AniListRedirect {
        val query = parseQueryString(url.substringAfter('?', "").substringBefore('#'))
        val fragment = parseQueryString(url.substringAfter('#', ""))
        val error = fragment["error"] ?: query["error"]
        if (error != null) {
            return if (error == "access_denied") {
                AniListRedirect.Cancelled
            } else {
                AniListRedirect.Failed(fragment["error_description"] ?: query["error_description"] ?: error)
            }
        }
        val token = fragment["access_token"]?.takeIf { it.isNotBlank() }
            ?: return AniListRedirect.Failed("AniList didn't send a sign-in. Try again.")
        return AniListRedirect.Token(token, fragment["expires_in"]?.toLongOrNull())
    }

    fun mangaUrl(id: Int): String = "$WEB_URL/manga/$id"

    fun profileUrl(name: String): String = "$WEB_URL/user/${name.trim().encodeURLPathPart()}/"

    /** Where you follow and unfollow: your own profile's social page. */
    fun followingUrl(name: String): String = "$WEB_URL/user/${name.trim().encodeURLPathPart()}/social"
}

sealed interface AniListRedirect {
    /** [expiresInSeconds] is about a year. */
    data class Token(val token: String, val expiresInSeconds: Long?) : AniListRedirect
    data object Cancelled : AniListRedirect
    data class Failed(val message: String) : AniListRedirect
}

/** AniList's list statuses (sent and read by name). */
enum class AniListStatus { CURRENT, PLANNING, COMPLETED, DROPPED, PAUSED, REPEATING;

    companion object {
        fun fromApi(value: String?): AniListStatus? = entries.firstOrNull { it.name == value }
    }
}

/** The signed-in reader. [scoreFormat] is how they score ("POINT_10", "POINT_5"…). */
data class AniListViewer(
    val id: Int,
    val name: String,
    val avatarUrl: String?,
    val siteUrl: String?,
    val scoreFormat: String?,
    /** Their own manga lists ("Sunday manga"), as named on AniList. */
    val customLists: List<String>,
)

data class AniListUser(val id: Int, val name: String, val avatarUrl: String?, val siteUrl: String?)

/** A manga on AniList; [entry] is the signed-in reader's list entry, when asked as them. */
data class AniListManga(
    val id: Int,
    val idMal: Int?,
    val title: String,
    val englishTitle: String?,
    val nativeTitle: String?,
    val synonyms: List<String>,
    val volumes: Int?,
    val chapters: Int?,
    val format: String?,
    val coverUrl: String?,
    val siteUrl: String,
    val authors: List<String>,
    val entry: AniListEntry? = null,
)

/** A list entry. [score] is out of 100, whatever format the reader scores in; 0 is none. */
data class AniListEntry(
    val id: Int,
    val mediaId: Int,
    val status: AniListStatus?,
    val score: Int,
    val progress: Int,
    val progressVolumes: Int,
    /** The reader's own lists this entry is in. */
    val customLists: List<String>,
    /** Seconds since 1970; null when unknown. */
    val updatedAt: Long?,
)

/**
 * What to change on an entry; only non-null fields are sent. [scoreRaw] is out of 100: AniList
 * turns it into the reader's format. [customLists] is the full set of the reader's own lists the
 * entry should be in.
 */
data class AniListEntryUpdate(
    val status: AniListStatus? = null,
    val scoreRaw: Int? = null,
    val progress: Int? = null,
    val progressVolumes: Int? = null,
    val customLists: List<String>? = null,
)

/** One of the reader's lists, status ([status] set) or their own ([isCustom]). */
data class AniListListGroup(val name: String, val isCustom: Boolean, val status: AniListStatus?, val entries: List<AniListListItem>)

data class AniListListItem(val entry: AniListEntry, val manga: AniListManga)

/** "read chapter 12 of", "plans to read", "completed": a list update by someone you follow. */
data class AniListActivity(
    val id: Int,
    val user: AniListUser,
    /** AniList's own words: "read chapter", "plans to read", "completed", "paused reading", "dropped". */
    val status: String,
    /** "12", "10 - 12"; null when the update has no chapter. */
    val progress: String?,
    /** Seconds since 1970. */
    val createdAt: Long,
    val siteUrl: String?,
    val manga: AniListManga,
)

/** Where someone you follow is with a manga. */
data class AniListFriendEntry(
    val user: AniListUser,
    val mediaId: Int,
    val status: AniListStatus?,
    val score: Int,
    val progress: Int,
    val progressVolumes: Int,
)

data class AniListPage<T>(val items: List<T>, val hasMore: Boolean)

/**
 * issue #603 — AniList as the signed-in reader: who they are, their manga list (read, saved,
 * their own lists) and the people they follow. Every call takes the access token from
 * [AniListOAuth]. Shares [AniListApi]'s client and error handling.
 */
class AniListUserApi(private val base: AniListApi) {
    private val json = Json { ignoreUnknownKeys = true; explicitNulls = false; coerceInputValues = true }

    suspend fun viewer(token: String): AniListViewer {
        val data = base.query(VIEWER, JsonObject(emptyMap()), token) ?: throw AniListApiException(null, "AniList didn't say who you are")
        val dto = json.decodeFromJsonElement<ViewerDto>(data["Viewer"] ?: throw AniListApiException(null, "AniList didn't say who you are"))
        return AniListViewer(
            id = dto.id,
            name = dto.name.orEmpty(),
            avatarUrl = dto.avatar?.medium?.takeIf { it.isNotBlank() },
            siteUrl = dto.siteUrl,
            scoreFormat = dto.mediaListOptions?.scoreFormat,
            customLists = dto.mediaListOptions?.mangaList?.customLists.orEmpty(),
        )
    }

    /** The manga MyAnimeList knows as [malId], with your entry when [token] is given; null when AniList hasn't got it. */
    suspend fun mangaByMalId(token: String?, malId: Int): AniListManga? {
        val data = base.query(if (token != null) BY_MAL_MINE else BY_MAL, buildJsonObject { put("mal", malId) }, token) ?: return null
        return (data["Media"] as? JsonObject)?.let { json.decodeFromJsonElement<MediaFullDto>(it).toModel() }
    }

    suspend fun manga(token: String?, id: Int): AniListManga? {
        val data = base.query(if (token != null) BY_ID_MINE else BY_ID, buildJsonObject { put("id", id) }, token) ?: return null
        return (data["Media"] as? JsonObject)?.let { json.decodeFromJsonElement<MediaFullDto>(it).toModel() }
    }

    /** AniList's best title matches for [text], manga and light novels. */
    suspend fun search(token: String?, text: String, count: Int = 10): List<AniListManga> {
        val data = base.query(
            SEARCH,
            buildJsonObject {
                put("q", text)
                put("n", count.coerceIn(1, 50))
            },
            token,
        ) ?: return emptyList()
        return pageItems<MediaFullDto>(data, "media").map { it.toModel() }
    }

    /** MyAnimeList id → AniList manga, for up to 50 ids at once. */
    suspend fun mangaByMalIds(token: String?, malIds: List<Int>): Map<Int, AniListManga> {
        if (malIds.isEmpty()) return emptyMap()
        val data = base.query(
            BY_MAL_IDS,
            buildJsonObject { put("ids", buildJsonArray { malIds.distinct().take(50).forEach { add(JsonPrimitive(it)) } }) },
            token,
        ) ?: return emptyMap()
        return pageItems<MediaFullDto>(data, "media").mapNotNull { dto -> dto.idMal?.let { it to dto.toModel() } }.toMap()
    }

    /** Adds or changes your entry for [mediaId]. */
    suspend fun save(token: String, mediaId: Int, update: AniListEntryUpdate): AniListEntry {
        val args = mutableListOf("\$mediaId: Int")
        val pass = mutableListOf("mediaId: \$mediaId")
        val variables = buildJsonObject {
            put("mediaId", mediaId)
            update.status?.let { put("status", it.name); args += "\$status: MediaListStatus"; pass += "status: \$status" }
            update.scoreRaw?.let { put("scoreRaw", it); args += "\$scoreRaw: Int"; pass += "scoreRaw: \$scoreRaw" }
            update.progress?.let { put("progress", it); args += "\$progress: Int"; pass += "progress: \$progress" }
            update.progressVolumes?.let { put("progressVolumes", it); args += "\$progressVolumes: Int"; pass += "progressVolumes: \$progressVolumes" }
            update.customLists?.let { lists ->
                put("customLists", buildJsonArray { lists.forEach { add(JsonPrimitive(it)) } })
                args += "\$customLists: [String]"
                pass += "customLists: \$customLists"
            }
        }
        val mutation = "mutation (${args.joinToString(", ")}) { SaveMediaListEntry(${pass.joinToString(", ")}) { $ENTRY } }"
        val data = base.query(mutation, variables, token) ?: throw AniListApiException(404, "AniList doesn't have that manga")
        val saved = data["SaveMediaListEntry"] as? JsonObject ?: throw AniListApiException(null, "AniList didn't save it")
        return json.decodeFromJsonElement<EntryDto>(saved).toModel()
    }

    /** Every list of yours, status lists and your own, with their manga. */
    suspend fun lists(token: String, userId: Int): List<AniListListGroup> {
        val groups = linkedMapOf<String, AniListListGroup>()
        var chunk = 1
        while (chunk <= MAX_CHUNKS) {
            val data = base.query(
                LISTS,
                buildJsonObject {
                    put("user", userId)
                    put("chunk", chunk)
                },
                token,
            ) ?: break
            val dto = json.decodeFromJsonElement<CollectionDto>(data["MediaListCollection"] ?: break)
            dto.lists.forEach { g ->
                val name = g.name ?: return@forEach
                val items = g.entries.mapNotNull { e -> e.media?.let { m -> AniListListItem(e.toModel(), m.toModel()) } }
                val before = groups[name]
                groups[name] = before?.copy(entries = before.entries + items)
                    ?: AniListListGroup(name, g.isCustomList == true, AniListStatus.fromApi(g.status), items)
            }
            if (dto.hasNextChunk != true) break
            chunk++
        }
        return groups.values.toList()
    }

    /** People [userId] follows, a page of 50 at a time from 1. */
    suspend fun following(token: String, userId: Int, page: Int): AniListPage<AniListUser> {
        val data = base.query(
            FOLLOWING,
            buildJsonObject {
                put("user", userId)
                put("page", page)
            },
            token,
        ) ?: return AniListPage(emptyList(), false)
        return AniListPage(pageItems<UserFullDto>(data, "following").map { it.toModel() }, hasNext(data))
    }

    /** Manga list updates by the people you follow, newest first; [page] from 1. */
    suspend fun followingActivity(token: String, page: Int, perPage: Int = 25): AniListPage<AniListActivity> {
        val data = base.query(
            ACTIVITY,
            buildJsonObject {
                put("page", page)
                put("n", perPage.coerceIn(1, 50))
            },
            token,
        ) ?: return AniListPage(emptyList(), false)
        val items = pageItems<ActivityDto>(data, "activities").mapNotNull { it.toModel() }
        return AniListPage(items, hasNext(data))
    }

    /** Where the people you follow are with these manga (AniList ids, up to 50). */
    suspend fun followingOn(token: String, mediaIds: List<Int>): List<AniListFriendEntry> {
        if (mediaIds.isEmpty()) return emptyList()
        val data = base.query(
            FRIENDS_ON,
            buildJsonObject { put("ids", buildJsonArray { mediaIds.distinct().take(50).forEach { add(JsonPrimitive(it)) } }) },
            token,
        ) ?: return emptyList()
        return pageItems<FriendEntryDto>(data, "mediaList").mapNotNull { it.toModel() }
    }

    /**
     * Sets your own manga lists to [names] — all of them: a name left out is deleted on
     * AniList. Returns the lists AniList now has.
     */
    suspend fun setCustomLists(token: String, names: List<String>): List<String> {
        val data = base.query(
            SET_LISTS,
            buildJsonObject { put("lists", buildJsonArray { names.distinct().forEach { add(JsonPrimitive(it)) } }) },
            token,
        ) ?: throw AniListApiException(null, "AniList didn't save your lists")
        val user = data["UpdateUser"] ?: throw AniListApiException(null, "AniList didn't save your lists")
        return json.decodeFromJsonElement<ViewerDto>(user).mediaListOptions?.mangaList?.customLists.orEmpty()
    }

    private inline fun <reified T> pageItems(data: JsonObject, field: String): List<T> {
        val list = (data["Page"] as? JsonObject)?.get(field) as? JsonArray ?: return emptyList()
        return list.mapNotNull { runCatching { json.decodeFromJsonElement<T>(it) }.getOrNull() }
    }

    private fun hasNext(data: JsonObject): Boolean =
        (((data["Page"] as? JsonObject)?.get("pageInfo") as? JsonObject)?.get("hasNextPage") as? JsonPrimitive)?.booleanOrNull == true

    private companion object {
        const val MAX_CHUNKS = 20
        const val MEDIA = "id idMal title { userPreferred romaji english native } synonyms volumes chapters format siteUrl coverImage { large } staff(perPage: 2, sort: RELEVANCE) { nodes { name { full } } }"
        const val ENTRY = "id mediaId status score(format: POINT_100) progress progressVolumes customLists(asArray: true) updatedAt"
        const val USER = "id name siteUrl avatar { medium }"
        val VIEWER = "query { Viewer { $USER mediaListOptions { scoreFormat mangaList { customLists } } } }"
        val BY_MAL = "query (\$mal: Int) { Media(idMal: \$mal, type: MANGA) { $MEDIA } }"
        val BY_MAL_MINE = "query (\$mal: Int) { Media(idMal: \$mal, type: MANGA) { $MEDIA mediaListEntry { $ENTRY } } }"
        val BY_ID = "query (\$id: Int) { Media(id: \$id, type: MANGA) { $MEDIA } }"
        val BY_ID_MINE = "query (\$id: Int) { Media(id: \$id, type: MANGA) { $MEDIA mediaListEntry { $ENTRY } } }"
        val SEARCH = "query (\$q: String, \$n: Int) { Page(perPage: \$n) { media(search: \$q, type: MANGA, sort: SEARCH_MATCH) { $MEDIA } } }"
        val BY_MAL_IDS = "query (\$ids: [Int]) { Page(perPage: 50) { media(idMal_in: \$ids, type: MANGA) { $MEDIA } } }"
        val LISTS = "query (\$user: Int, \$chunk: Int) { MediaListCollection(userId: \$user, type: MANGA, forceSingleCompletedList: true, chunk: \$chunk, perChunk: 500, sort: UPDATED_TIME_DESC) { hasNextChunk lists { name isCustomList status entries { $ENTRY media { $MEDIA } } } } }"
        val FOLLOWING = "query (\$user: Int!, \$page: Int) { Page(page: \$page, perPage: 50) { pageInfo { hasNextPage } following(userId: \$user, sort: USERNAME) { $USER } } }"
        val ACTIVITY = "query (\$page: Int, \$n: Int) { Page(page: \$page, perPage: \$n) { pageInfo { hasNextPage } activities(isFollowing: true, type: MANGA_LIST, sort: ID_DESC) { ... on ListActivity { id status progress createdAt siteUrl user { $USER } media { $MEDIA } } } } }"
        val FRIENDS_ON = "query (\$ids: [Int]) { Page(perPage: 50) { mediaList(mediaId_in: \$ids, isFollowing: true, sort: UPDATED_TIME_DESC) { mediaId status score(format: POINT_100) progress progressVolumes user { $USER } } } }"
        val SET_LISTS = "mutation (\$lists: [String]) { UpdateUser(mangaListOptions: { customLists: \$lists }) { $USER mediaListOptions { scoreFormat mangaList { customLists } } } }"
    }
}

@Serializable
internal data class ListOptionsDto(val customLists: List<String>? = null)

@Serializable
internal data class MediaListOptionsDto(val scoreFormat: String? = null, val mangaList: ListOptionsDto? = null)

@Serializable
internal data class ViewerDto(
    val id: Int,
    val name: String? = null,
    val siteUrl: String? = null,
    val avatar: AvatarDto? = null,
    val mediaListOptions: MediaListOptionsDto? = null,
)

@Serializable
internal data class UserFullDto(val id: Int, val name: String? = null, val siteUrl: String? = null, val avatar: AvatarDto? = null) {
    fun toModel() = AniListUser(id, name.orEmpty(), avatar?.medium?.takeIf { it.isNotBlank() }, siteUrl)
}

@Serializable
internal data class TitleDto(val userPreferred: String? = null, val romaji: String? = null, val english: String? = null, val native: String? = null)

@Serializable
internal data class CoverDto(val large: String? = null)

@Serializable
internal data class StaffNameDto(val full: String? = null)

@Serializable
internal data class StaffNodeDto(val name: StaffNameDto? = null)

@Serializable
internal data class StaffDto(val nodes: List<StaffNodeDto> = emptyList())

@Serializable
internal data class EntryDto(
    val id: Int = 0,
    val mediaId: Int = 0,
    val status: String? = null,
    val score: Double? = null,
    val progress: Int? = null,
    val progressVolumes: Int? = null,
    val customLists: JsonElement? = null,
    val updatedAt: Long? = null,
) {
    fun toModel() = AniListEntry(
        id = id,
        mediaId = mediaId,
        status = AniListStatus.fromApi(status),
        score = score?.toInt() ?: 0,
        progress = progress ?: 0,
        progressVolumes = progressVolumes ?: 0,
        customLists = enabledLists(customLists),
        updatedAt = updatedAt?.takeIf { it > 0 },
    )
}

/** `customLists(asArray: true)`: `[{"name": "Sunday manga", "enabled": true}]`; an object by name otherwise. */
internal fun enabledLists(element: JsonElement?): List<String> = when (element) {
    is JsonArray -> element.mapNotNull { item ->
        val o = item as? JsonObject ?: return@mapNotNull null
        val name = (o["name"] as? JsonPrimitive)?.content ?: return@mapNotNull null
        name.takeIf { (o["enabled"] as? JsonPrimitive)?.booleanOrNull == true }
    }
    is JsonObject -> element.mapNotNull { (name, on) -> name.takeIf { runCatching { on.jsonPrimitive.booleanOrNull }.getOrNull() == true } }
    else -> emptyList()
}

@Serializable
internal data class MediaFullDto(
    val id: Int,
    val idMal: Int? = null,
    val title: TitleDto? = null,
    val synonyms: List<String>? = null,
    val volumes: Int? = null,
    val chapters: Int? = null,
    val format: String? = null,
    val siteUrl: String? = null,
    val coverImage: CoverDto? = null,
    val staff: StaffDto? = null,
    val mediaListEntry: EntryDto? = null,
) {
    fun toModel() = AniListManga(
        id = id,
        idMal = idMal,
        title = listOfNotNull(title?.userPreferred, title?.romaji, title?.english, title?.native).firstOrNull { it.isNotBlank() } ?: "Untitled",
        englishTitle = title?.english?.takeIf { it.isNotBlank() },
        nativeTitle = title?.native?.takeIf { it.isNotBlank() },
        synonyms = synonyms.orEmpty().filter { it.isNotBlank() },
        volumes = volumes?.takeIf { it > 0 },
        chapters = chapters?.takeIf { it > 0 },
        format = format,
        coverUrl = coverImage?.large?.takeIf { it.isNotBlank() },
        siteUrl = siteUrl?.takeIf { it.isNotBlank() } ?: AniListOAuth.mangaUrl(id),
        authors = staff?.nodes.orEmpty().mapNotNull { it.name?.full?.takeIf { n -> n.isNotBlank() } },
        entry = mediaListEntry?.toModel(),
    )
}

@Serializable
internal data class GroupDto(
    val name: String? = null,
    val isCustomList: Boolean? = null,
    val status: String? = null,
    val entries: List<GroupEntryDto> = emptyList(),
)

@Serializable
internal data class GroupEntryDto(
    val id: Int = 0,
    val mediaId: Int = 0,
    val status: String? = null,
    val score: Double? = null,
    val progress: Int? = null,
    val progressVolumes: Int? = null,
    val customLists: JsonElement? = null,
    val updatedAt: Long? = null,
    val media: MediaFullDto? = null,
) {
    fun toModel() = EntryDto(id, mediaId, status, score, progress, progressVolumes, customLists, updatedAt).toModel()
}

@Serializable
internal data class CollectionDto(val hasNextChunk: Boolean? = null, val lists: List<GroupDto> = emptyList())

@Serializable
internal data class ActivityDto(
    val id: Int = 0,
    val status: String? = null,
    val progress: String? = null,
    val createdAt: Long = 0,
    val siteUrl: String? = null,
    val user: UserFullDto? = null,
    val media: MediaFullDto? = null,
) {
    fun toModel(): AniListActivity? {
        val u = user ?: return null
        val m = media ?: return null
        return AniListActivity(id, u.toModel(), status.orEmpty(), progress?.takeIf { it.isNotBlank() }, createdAt, siteUrl, m.toModel())
    }
}

@Serializable
internal data class FriendEntryDto(
    val mediaId: Int = 0,
    val status: String? = null,
    val score: Double? = null,
    val progress: Int? = null,
    val progressVolumes: Int? = null,
    val user: UserFullDto? = null,
) {
    fun toModel(): AniListFriendEntry? {
        val u = user ?: return null
        return AniListFriendEntry(u.toModel(), mediaId, AniListStatus.fromApi(status), score?.toInt() ?: 0, progress ?: 0, progressVolumes ?: 0)
    }
}

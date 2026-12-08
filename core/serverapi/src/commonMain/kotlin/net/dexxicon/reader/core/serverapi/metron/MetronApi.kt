package net.dexxicon.reader.core.serverapi.metron

import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.plugins.expectSuccess
import io.ktor.client.request.request
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.URLBuilder
import io.ktor.http.Url
import io.ktor.http.contentType
import io.ktor.http.encodeURLPathPart
import io.ktor.http.isSuccess
import kotlin.math.ceil
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put

/**
 * issue #587 — Metron (metron.cloud), the comics database, with each user's own API token.
 *
 * Checked against Metron's own API docs and server code and the Mokkari client (Dec 2026):
 * the token goes in `Authorization: Bearer <token>` (Metron's Knox prefix is "Bearer", not
 * "Token"). Every route ends in a slash, the write actions too (`pull_list/series/add/`).
 *
 * Limits are per account: at least 20 requests a minute and 5,000 a day (more for donors).
 * A 429 carries `Retry-After` in seconds. So list calls stop after [Metron.MAX_PAGES] pages.
 *
 * Not used here: cover matching is `GET issue/?cover_hash_near=<16 hex pHash>` with optional
 * `cover_hash_max_distance` (0-20, default 10), closest first.
 */
class MetronApi(
    private val client: HttpClient,
    private val baseUrl: String = Metron.API_URL,
) {
    private val json = Json { ignoreUnknownKeys = true; explicitNulls = false; coerceInputValues = true }

    /**
     * The cheapest signed-in call: the short list of series types. True when Metron takes the
     * token; [MetronAuthException] when it turns it down.
     */
    suspend fun checkToken(token: String): Boolean {
        send(token, url("series_type/"))
        return true
    }

    /**
     * Issues matching all the filters given (Metron ANDs them). With no filter at all it
     * returns nothing rather than asking for every issue Metron has. Only the first
     * [FIND_PAGES] pages: a lookup that needs more is too vague to pick from anyway.
     */
    suspend fun findIssues(
        token: String,
        seriesName: String? = null,
        number: String? = null,
        coverYear: Int? = null,
        cvId: Int? = null,
    ): List<MtIssueSummary> {
        val params = buildMap {
            seriesName?.trim()?.takeIf { it.isNotEmpty() }?.let { put("series_name", it) }
            number?.trim()?.takeIf { it.isNotEmpty() }?.let { put("number", it) }
            coverYear?.let { put("cover_year", it.toString()) }
            cvId?.let { put("cv_id", it.toString()) }
        }
        if (params.isEmpty()) return emptyList()
        return pages(token, "issue/", params, maxPages = FIND_PAGES).decodeEach<MtIssueDto>().map { it.toSummary() }
    }

    /** One issue with its credits, characters and arcs. */
    suspend fun issue(token: String, id: Int): MtIssue {
        val body = send(token, url("issue/$id/")) ?: throw MetronApiException(null, "Metron sent no issue")
        val dto = json.decodeFromJsonElement<MtIssueDto>(body)
        return MtIssue(
            summary = dto.toSummary(),
            creators = dto.credits.mapNotNull { credit ->
                credit.creator?.let { it to credit.role.mapNotNull { role -> role.name } }
            },
            characters = dto.characters.mapNotNull { it.name },
            arcs = dto.arcs.mapNotNull { arc -> arc.name?.let { arc.id to it } },
            webUrl = dto.resourceUrl,
        )
    }

    /**
     * Your collection entry for [issueId], or null if it isn't in your collection.
     *
     * Metron's collection list can't be filtered by issue (an unknown filter is ignored and
     * the whole collection comes back), only by series, so this lists that series and picks
     * the issue out. Without [seriesId] it costs one more call to look the issue's series up.
     */
    suspend fun collectionItemFor(token: String, issueId: Int, seriesId: Int? = null): MtCollectionItem? {
        val series = seriesId ?: issue(token, issueId).summary.series?.id ?: return null
        return collectionForSeries(token, series).firstOrNull { it.issueId == issueId }
    }

    /** Every issue of series [seriesId] in your collection (empty when you collect none of it). */
    suspend fun collectionForSeries(token: String, seriesId: Int): List<MtCollectionItem> =
        pages(token, "collection/", mapOf("issue__series" to seriesId.toString()))
            .decodeEach<MtCollectionItemDto>()
            .filter { it.issue != null }.map { it.toItem() }

    /**
     * Whether you have a pull list at all. issue #594 — Metron makes one the first time
     * `pull_list/series/` or `pull_list/issues/` is asked for; this list route only reads.
     */
    suspend fun hasPullList(token: String): Boolean = hasList(token, "pull_list/")

    /** Whether you have a wish list. issue #594 — `wish_list/items/` makes one; this only reads. */
    suspend fun hasWishList(token: String): Boolean = hasList(token, "wish_list/")

    private suspend fun hasList(token: String, path: String): Boolean {
        val page = send(token, url(path)) ?: return false
        val count = (page["count"] as? JsonPrimitive)?.intOrNull
        return (count ?: (page["results"] as? JsonArray)?.size ?: 0) > 0
    }

    /** How many issues you have, read and unread. */
    suspend fun collectionStats(token: String): MtCollectionStats {
        val body = send(token, url("collection/stats/")) ?: throw MetronApiException(null, "Metron sent no stats")
        val dto = json.decodeFromJsonElement<MtStatsDto>(body)
        return MtCollectionStats(totalItems = dto.totalItems, read = dto.readCount, unread = dto.unreadCount)
    }

    /**
     * Marks [issueId] read, adding it to your collection (as digital) if it isn't there.
     * Each scrobble adds a read, so a re-read counts again. [dateRead] is an ISO date-time;
     * a bare date (YYYY-MM-DD) is sent as noon UTC so it stays the same day in nearly every
     * time zone (Metron wants a date-time). Null means now. [rating] is 1-5 or null to leave it.
     */
    suspend fun scrobble(token: String, issueId: Int, dateRead: String?, rating: Int?): MtCollectionItem {
        val body = buildJsonObject {
            put("issue_id", issueId)
            scrobbleDate(dateRead)?.let { put("date_read", it) }
            rating?.let { put("rating", it) }
        }
        val answer = send(token, url("collection/scrobble/"), HttpMethod.Post, body)
            ?: throw MetronApiException(null, "Metron didn't say what it marked read")
        return json.decodeFromJsonElement<MtCollectionItemDto>(answer).toItem()
    }

    /**
     * Sets the rating (1-5) of your collection entry [itemId], or clears it with null.
     * Reading dates can't be changed here; Metron only takes them through [scrobble].
     * Returns the rating Metron now has.
     */
    suspend fun setRating(token: String, itemId: Int, rating: Int?): Int? {
        val answer = send(token, url("collection/$itemId/"), HttpMethod.Patch, buildJsonObject { put("rating", rating) })
        return (answer?.get("rating") as? JsonPrimitive)?.intOrNull
    }

    /** The issues of [seriesId] you don't have, by cover date. */
    suspend fun missingIssues(token: String, seriesId: Int): List<MtIssueSummary> =
        pages(token, "collection/missing_issues/$seriesId/").decodeEach<MtIssueDto>().map { it.toSummary() }

    /**
     * Reading lists you can see: everyone's public ones and your own private ones, by name.
     *
     * Metron has no "my lists" switch and no way to ask who a token belongs to, so [owner]
     * is a Metron username; its filter matches part of a name, so only exact matches are
     * kept. [issueId] is ignored: Metron can't find the lists an issue is on.
     */
    @Suppress("UNUSED_PARAMETER")
    suspend fun readingLists(token: String, owner: String? = null, issueId: Int? = null): List<MtReadingList> {
        val name = owner?.trim()?.takeIf { it.isNotEmpty() }
        val params = if (name != null) mapOf("username" to name) else emptyMap()
        return pages(token, "reading_list/", params).decodeEach<MtReadingListDto>()
            .filter { name == null || it.user?.username.equals(name, ignoreCase = true) }
            .map { it.toList() }
    }

    /** A reading list's issues, in reading order (50 a page, so up to 1,000 here). */
    suspend fun readingListItems(token: String, listId: Int): List<MtReadingListItem> =
        pages(token, "reading_list/$listId/items/").decodeEach<MtReadingListItemDto>().mapIndexedNotNull { index, item ->
            // A missing order keeps the place Metron sent it in.
            item.issue?.let { MtReadingListItem(order = item.order ?: (index + 1), issue = it.toSummary()) }
        }

    /** The series on your pull list, by name. */
    suspend fun pullListSeries(token: String): List<MtSeriesRef> =
        pages(token, "pull_list/series/").decodeEach<MtPullSeriesDto>().mapNotNull { entry ->
            val series = entry.series ?: return@mapNotNull null
            MtSeriesRef(id = series.id, name = series.name.orEmpty(), yearBegan = series.yearBegan)
        }

    /**
     * Issues of your pull list series by store date, between [after] and [before]
     * (YYYY-MM-DD, both inclusive, either may be null).
     */
    suspend fun pullListIssues(token: String, after: String?, before: String?): List<MtIssueSummary> {
        val params = buildMap {
            after?.let { put("store_date_after", it) }
            before?.let { put("store_date_before", it) }
        }
        return pages(token, "pull_list/issues/", params).decodeEach<MtIssueDto>().map { it.toSummary() }
    }

    /** Adds [seriesId] to your pull list (no change if it's already there). */
    suspend fun addToPullList(token: String, seriesId: Int) {
        send(token, url("pull_list/series/add/"), HttpMethod.Post, buildJsonObject { put("series_id", seriesId) })
    }

    /** Takes [seriesId] (the series' own id) off your pull list. */
    suspend fun removeFromPullList(token: String, seriesId: Int) {
        send(token, url("pull_list/series/$seriesId/remove/"), HttpMethod.Delete)
    }

    /** Your wish list, highest priority first as Metron sends it. */
    suspend fun wishList(token: String): List<MtWishItem> =
        pages(token, "wish_list/items/").decodeEach<MtWishItemDto>().mapNotNull { item ->
            item.issue?.let { MtWishItem(id = item.id, issue = it.toSummary(), status = item.status, priority = item.priority) }
        }

    /** Adds [issueId] to your wish list at Metron's default priority (3); no change if it's there. */
    suspend fun addToWishList(token: String, issueId: Int) {
        send(token, url("wish_list/items/add/"), HttpMethod.Post, buildJsonObject { put("issue_id", issueId) })
    }

    /** Removes the wish list entry [itemId] (the entry's id, not the issue's). */
    suspend fun removeFromWishList(token: String, itemId: Int) {
        send(token, url("wish_list/items/$itemId/remove/"), HttpMethod.Delete)
    }

    private fun url(path: String, params: Map<String, String> = emptyMap()): String =
        URLBuilder(baseUrl.trimEnd('/') + "/" + path.trimStart('/')).apply {
            params.forEach { (key, value) -> parameters.append(key, value) }
        }.buildString()

    /**
     * Every row of a list, following `next` for up to [maxPages] pages so one call can't
     * use up the minute's requests. A `next` on another host is not followed, because the
     * token goes with every page, and one on this host is kept on this scheme (https).
     */
    private suspend fun pages(
        token: String,
        path: String,
        params: Map<String, String> = emptyMap(),
        maxPages: Int = Metron.MAX_PAGES,
    ): List<JsonObject> {
        val base = Url(baseUrl)
        val rows = mutableListOf<JsonObject>()
        var next: String? = url(path, params)
        var fetched = 0
        while (next != null && fetched < maxPages) {
            val page = send(token, next) ?: throw MetronApiException(null, "Metron sent an empty page")
            fetched++
            (page["results"] as? JsonArray)?.forEach { row -> (row as? JsonObject)?.let(rows::add) }
            next = page.string("next")?.let { link ->
                val parsed = runCatching { Url(link) }.getOrNull()
                if (parsed == null || parsed.host != base.host) null
                else URLBuilder(link).apply { protocol = base.protocol; port = base.specifiedPort }.buildString()
            }
        }
        return rows
    }

    private inline fun <reified T> List<JsonObject>.decodeEach(): List<T> =
        mapNotNull { row -> runCatching { json.decodeFromJsonElement<T>(row) }.getOrNull() }

    /**
     * One request. Not the shared `apiResponse` helper: that one drops the response headers,
     * and a 429 needs its `Retry-After`. Returns the JSON body (null for an empty 204).
     */
    private suspend fun send(token: String, url: String, method: HttpMethod = HttpMethod.Get, body: JsonObject? = null): JsonObject? {
        val response = client.request(url) {
            expectSuccess = false
            this.method = method
            headers.append(HttpHeaders.Authorization, "Bearer $token")
            // Metron bans addresses that send no User-Agent, so always say who we are.
            headers.append(HttpHeaders.UserAgent, Metron.USER_AGENT_VALUE)
            headers.append(HttpHeaders.Accept, "application/json")
            if (body != null) {
                contentType(ContentType.Application.Json)
                setBody(body)
            }
        }
        val status = response.status.value
        if (response.status.isSuccess()) return runCatching { response.body<JsonObject>() }.getOrNull()
        val detail = runCatching { response.bodyAsText() }.getOrNull()?.let(::detailOf)
        when (status) {
            401, 403 -> throw MetronAuthException(detail ?: "Metron turned down the token")
            429 -> throw MetronApiException(
                429,
                "Metron is busy — try again in a minute",
                retryAfterSeconds = retryAfterSeconds(response.headers[HttpHeaders.RetryAfter]),
            )
            else -> throw MetronApiException(status, detail ?: "Metron didn't answer (HTTP $status)")
        }
    }

    private fun detailOf(text: String): String? =
        runCatching { json.parseToJsonElement(text) as? JsonObject }.getOrNull()?.string("detail")?.takeIf { it.isNotBlank() }

    private companion object {
        /** findIssues reads at most this many pages (100 issues each). */
        const val FIND_PAGES = 3
    }
}

object Metron {
    const val API_URL = "https://metron.cloud/api/"
    const val WEB_URL = "https://metron.cloud"
    /** Account page, "API Tokens" section: where a signed-in user makes a token. */
    const val TOKEN_HELP_URL = "https://metron.cloud/accounts/tokens/"
    /** Metron's site footer licenses its data CC BY-SA 4.0, which asks for credit. */
    const val CREDIT = "Comic data from Metron, licensed under CC BY-SA 4.0"
    const val USER_AGENT_VALUE = "DexxiconReader (+https://dexxfm.app)"
    /** Page cap for one list call: 20 pages is a whole minute's burst allowance. */
    const val MAX_PAGES = 20

    /** Metron's web pages live at slugs, but `/issue/<id>/` and `/series/<id>/` redirect to them. */
    fun issueUrl(id: Int): String = "$WEB_URL/issue/$id/"
    fun seriesUrl(id: Int): String = "$WEB_URL/series/$id/"
    /** Reading lists have no id redirect, so they need the slug. */
    fun readingListUrl(slug: String): String = "$WEB_URL/reading-lists/${slug.trim().encodeURLPathPart()}/"
}

/** issue #587 — Metron turned the token down (401 or 403): it was revoked, mistyped or never valid. */
class MetronAuthException(message: String) : Exception(message)

/**
 * issue #587 — Metron answered but didn't do it. [status] is the HTTP status (null when the
 * answer itself was unusable); on a 429 [retryAfterSeconds] says how long Metron wants us to wait.
 */
class MetronApiException(val status: Int?, message: String, val retryAfterSeconds: Int? = null) : Exception(message)

data class MtSeriesRef(val id: Int, val name: String, val yearBegan: Int?)

/** [coverUrl] only comes with issue searches, missing issues and the pull list; [cvId] with reading lists and the issue itself. */
data class MtIssueSummary(
    val id: Int,
    val series: MtSeriesRef?,
    val number: String?,
    val coverDate: String?,
    val storeDate: String?,
    val coverUrl: String?,
    val cvId: Int?,
)

/** [creators] are (name, roles); [arcs] are (id, name); [webUrl] is the issue's page on metron.cloud. */
data class MtIssue(
    val summary: MtIssueSummary,
    val creators: List<Pair<String, List<String>>>,
    val characters: List<String>,
    val arcs: List<Pair<Int, String>>,
    val webUrl: String?,
)

/** [dateRead] is the latest read (ISO date-time); [rating] 1-5. */
data class MtCollectionItem(val id: Int, val issueId: Int, val read: Boolean, val dateRead: String?, val rating: Int?)

data class MtCollectionStats(val totalItems: Int, val read: Int, val unread: Int)

/** [source] is where the order came from (CBRO, CMRO, ...), null for none. */
data class MtReadingList(
    val id: Int,
    val name: String,
    val slug: String?,
    val owner: String?,
    val listType: String?,
    val isPrivate: Boolean,
    val source: String?,
    val averageRating: Double?,
    val ratingCount: Int?,
)

data class MtReadingListItem(val order: Int, val issue: MtIssueSummary)

/** [status] is Wanted, Found or Acquired; [priority] 1 (highest) to 5. */
data class MtWishItem(val id: Int, val issue: MtIssueSummary, val status: String?, val priority: Int?)

/** issue #587 — a bare date becomes noon UTC; anything else goes as given. */
internal fun scrobbleDate(dateRead: String?): String? {
    val value = dateRead?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    return if (value.length == 10 && value[4] == '-' && value[7] == '-') "${value}T12:00:00Z" else value
}

/** Seconds from `Retry-After`; Metron sends whole seconds, a fraction rounds up. */
internal fun retryAfterSeconds(value: String?): Int? =
    value?.trim()?.toDoubleOrNull()?.takeIf { it >= 0 }?.let { ceil(it).toInt() }

private fun JsonObject.string(key: String): String? =
    (this[key] as? JsonPrimitive)?.takeUnless { it is JsonNull }?.contentOrNull

@Serializable
internal data class MtSeriesDto(
    val id: Int? = null,
    val name: String? = null,
    @SerialName("year_began") val yearBegan: Int? = null,
)

@Serializable
internal data class MtNamedDto(val id: Int = 0, val name: String? = null)

@Serializable
internal data class MtCreditDto(val creator: String? = null, val role: List<MtNamedDto> = emptyList())

/** Every issue shape Metron sends; each endpoint fills only some of these. */
@Serializable
internal data class MtIssueDto(
    val id: Int,
    val series: MtSeriesDto? = null,
    val number: String? = null,
    @SerialName("cover_date") val coverDate: String? = null,
    @SerialName("store_date") val storeDate: String? = null,
    val image: String? = null,
    @SerialName("cv_id") val cvId: Int? = null,
    val credits: List<MtCreditDto> = emptyList(),
    val characters: List<MtNamedDto> = emptyList(),
    val arcs: List<MtNamedDto> = emptyList(),
    @SerialName("resource_url") val resourceUrl: String? = null,
) {
    fun toSummary() = MtIssueSummary(
        id = id,
        series = series?.let { s -> s.id?.let { MtSeriesRef(it, s.name.orEmpty(), s.yearBegan) } },
        number = number,
        coverDate = coverDate,
        storeDate = storeDate,
        coverUrl = image?.takeIf { it.isNotBlank() },
        cvId = cvId,
    )
}

@Serializable
internal data class MtReadDateDto(@SerialName("read_date") val readDate: String? = null)

/** A collection list row or a scrobble answer: the list has `read_dates` (newest first), the scrobble `date_read`. */
@Serializable
internal data class MtCollectionItemDto(
    val id: Int,
    val issue: MtIssueDto? = null,
    @SerialName("is_read") val isRead: Boolean = false,
    @SerialName("date_read") val dateRead: String? = null,
    @SerialName("read_dates") val readDates: List<MtReadDateDto> = emptyList(),
    val rating: Int? = null,
) {
    fun toItem() = MtCollectionItem(
        id = id,
        issueId = issue?.id ?: 0,
        read = isRead,
        dateRead = dateRead ?: readDates.firstOrNull()?.readDate,
        rating = rating,
    )
}

@Serializable
internal data class MtStatsDto(
    @SerialName("total_items") val totalItems: Int = 0,
    @SerialName("read_count") val readCount: Int = 0,
    @SerialName("unread_count") val unreadCount: Int = 0,
)

@Serializable
internal data class MtUserDto(val id: Int? = null, val username: String? = null)

@Serializable
internal data class MtReadingListDto(
    val id: Int,
    val name: String = "",
    val slug: String? = null,
    val user: MtUserDto? = null,
    @SerialName("list_type") val listType: String? = null,
    @SerialName("is_private") val isPrivate: Boolean = false,
    @SerialName("attribution_source") val attributionSource: String? = null,
    @SerialName("average_rating") val averageRating: Double? = null,
    @SerialName("rating_count") val ratingCount: Int? = null,
) {
    fun toList() = MtReadingList(
        id = id,
        name = name,
        slug = slug,
        owner = user?.username,
        listType = listType,
        isPrivate = isPrivate,
        // An empty string means no source.
        source = attributionSource?.takeIf { it.isNotBlank() },
        averageRating = averageRating,
        ratingCount = ratingCount,
    )
}

@Serializable
internal data class MtReadingListItemDto(val issue: MtIssueDto? = null, val order: Int? = null)

/** A pull list series' name comes as `series` ("Amazing Spider-Man (1963)"), not `name`. */
@Serializable
internal data class MtPullSeriesInfoDto(
    val id: Int,
    @SerialName("series") val name: String? = null,
    @SerialName("year_began") val yearBegan: Int? = null,
)

@Serializable
internal data class MtPullSeriesDto(val series: MtPullSeriesInfoDto? = null)

@Serializable
internal data class MtWishItemDto(
    val id: Int,
    val issue: MtIssueDto? = null,
    val status: String? = null,
    val priority: Int? = null,
)

package net.dexxicon.reader.core.serverapi.browse

import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.contentType
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.JsonDecoder
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.PrimitiveSerialDescriptor
import kotlinx.serialization.descriptors.nullable
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import net.dexxicon.reader.core.network.NO_AUTH_HEADER

/**
 * issue #353 — Stump (0.1+) through its own API. Almost everything is GraphQL at
 * `POST /api/graphql`; the rest is plain HTTP:
 *
 *   POST /api/v2/version                 the server's version, no sign-in needed (Add server's check)
 *   POST /api/v2/auth/login?generate_token=true&create_session=false
 *                                        a JWT access token (a day) and refresh token (30 days)
 *   POST /api/v2/auth/refresh-token      a new pair, the refresh token sent as the bearer
 *   GET  /api/v2/media/{id}/file         the book file (needs the DOWNLOAD_FILE permission;
 *                                        honours range requests)
 *   GET  /api/v2/media/{id}/page/{n}     a comic's page `n`, from 1 (no permission needed)
 *   GET  /api/v2/media/{id}/thumbnail, /api/v2/series/{id}/thumbnail   covers
 *
 * Stump writes its own absolute URLs (thumbnails, EPUB positions) from the request's host,
 * which behind a TLS proxy can come back as `http://`, so the app builds its own from the
 * server's address instead.
 */
class StumpApi(private val client: HttpClient) {

    /** The server's version, asked without credentials: anything that isn't Stump fails here. */
    suspend fun version(url: String): StumpVersion =
        LENIENT.decodeFromString(client.post(url) { header(NO_AUTH_HEADER, "1") }.bodyAsText())

    suspend fun libraries(graphql: String): List<StumpLibrary> =
        query(graphql, LIBRARIES, JsonObject(emptyMap()), StumpLibrariesData.serializer()).libraries.nodes

    /** A page of books. [filter] is a `MediaFilterInput`, [orderBy] a list of `MediaOrderBy`; [page] from 1. */
    suspend fun media(graphql: String, filter: JsonObject, orderBy: List<JsonObject>, page: Int, pageSize: Int): StumpMediaPage {
        val variables = buildJsonObject {
            put("filter", filter)
            put("orderBy", JsonArray(orderBy))
            put("page", page)
            put("size", pageSize)
        }
        return query(graphql, MEDIA, variables, StumpMediaData.serializer()).media
    }

    /** One book, with its series' details and whether this account may download files. */
    suspend fun book(graphql: String, id: String): StumpBookData =
        query(graphql, BOOK, buildJsonObject { put("id", id) }, StumpBookData.serializer())

    suspend fun series(graphql: String, filter: JsonObject, page: Int, pageSize: Int): StumpSeriesPage {
        val variables = buildJsonObject {
            put("filter", filter)
            put("page", page)
            put("size", pageSize)
        }
        return query(graphql, SERIES, variables, StumpSeriesData.serializer()).series
    }

    /** The next book of each series the user is reading (Stump's "On Deck"). */
    suspend fun onDeck(graphql: String, pageSize: Int): List<StumpMedia> =
        query(graphql, ON_DECK, buildJsonObject { put("size", pageSize) }, StumpOnDeckData.serializer()).onDeck.nodes

    /** Books part-way through (Stump's "Keep reading"), most recently read first. */
    suspend fun keepReading(graphql: String, pageSize: Int): List<StumpMedia> =
        query(graphql, KEEP_READING, buildJsonObject { put("size", pageSize) }, StumpKeepReadingData.serializer()).keepReading.nodes

    /** Where the user is in one book, and how many pages it has. */
    suspend fun progress(graphql: String, id: String): StumpMedia? =
        query(graphql, PROGRESS, buildJsonObject { put("id", id) }, StumpProgressData.serializer()).mediaById

    /** [input] is a `MediaProgressInput`: `{"paged": {"page": n}}` or `{"epub": {"locator": ..., "percentage": ...}}`. */
    suspend fun saveProgress(graphql: String, id: String, input: JsonObject) {
        query(graphql, SAVE_PROGRESS, buildJsonObject { put("id", id); put("input", input) }, JsonObject.serializer())
    }

    /** Finishes the current read-through: read, or [dnf] for "did not finish". */
    suspend fun finish(graphql: String, id: String, dnf: Boolean) {
        query(graphql, FINISH, buildJsonObject { put("id", id); put("dnf", dnf) }, JsonObject.serializer())
    }

    /** Drops the open read-through: the book is back where it was before it was opened. */
    suspend fun clearProgress(graphql: String, id: String) {
        query(graphql, CLEAR, buildJsonObject { put("id", id) }, JsonObject.serializer())
    }

    /** Back to unread: the open read-through and the finished ones (this account's, for this book) are dropped. */
    suspend fun markUnread(graphql: String, id: String) {
        query(graphql, UNREAD, buildJsonObject { put("id", id) }, JsonObject.serializer())
    }

    /** An EPUB's Readium positions, as Stump's own reader saves them. */
    suspend fun epubPositions(url: String): StumpPositions = LENIENT.decodeFromString(client.get(url).bodyAsText())

    private suspend fun <T> query(url: String, query: String, variables: JsonObject, data: KSerializer<T>): T {
        val response = LENIENT.decodeFromString(
            StumpGraphqlResponse.serializer(),
            client.post(url) {
                contentType(ContentType.Application.Json)
                setBody(buildJsonObject { put("query", query); put("variables", variables) }.toString())
            }.bodyAsText(),
        )
        val body = response.data as? JsonObject
        val message = response.errors?.firstOrNull()?.message
        if (body == null || message != null && body.values.all { it is JsonNull }) {
            throw StumpGraphqlException(message ?: "Stump sent no data")
        }
        return LENIENT.decodeFromJsonElement(data, body)
    }

    companion object {
        const val GRAPHQL_PATH = "/api/graphql"
        const val VERSION_PATH = "/api/v2/version"

        private val LENIENT = Json { ignoreUnknownKeys = true; explicitNulls = false; coerceInputValues = true }

        /** What every book listing asks for. */
        private const val MEDIA_FIELDS = """
            id name resolvedName extension pages size seriesId libraryId seriesPosition createdAt
            metadata { title number writers series }
            series { name }
            readProgress { page percentageCompleted updatedAt locator { locations { totalProgression } } }
            readHistory { completedAt dnf }
        """

        private const val LIBRARIES =
            "{ libraries(orderBy: [], pagination: {none: {unpaginated: true}}) { nodes { id name } } }"

        private const val MEDIA = """
            query(${'$'}filter: MediaFilterInput!, ${'$'}orderBy: [MediaOrderBy!]!, ${'$'}page: Int!, ${'$'}size: Int!) {
              media(filter: ${'$'}filter, orderBy: ${'$'}orderBy, pagination: {offset: {page: ${'$'}page, pageSize: ${'$'}size}}) {
                nodes { $MEDIA_FIELDS }
                pageInfo { ... on OffsetPaginationInfo { totalPages totalItems currentPage } }
              }
            }
        """

        private const val BOOK = """
            query(${'$'}id: ID!) {
              mediaById(id: ${'$'}id) {
                $MEDIA_FIELDS
                metadata { title number writers summary publisher language year month day genres identifierIsbn }
                tags { name }
                series { name metadata { publisher genres summary } }
              }
              me { permissions isServerOwner }
            }
        """

        private const val SERIES = """
            query(${'$'}filter: SeriesFilterInput!, ${'$'}page: Int!, ${'$'}size: Int!) {
              series(filter: ${'$'}filter, orderBy: [{series: {field: NAME, direction: ASC}}],
                     pagination: {offset: {page: ${'$'}page, pageSize: ${'$'}size}}) {
                nodes { id name resolvedName mediaCount libraryId metadata { writers } }
                pageInfo { ... on OffsetPaginationInfo { totalPages totalItems currentPage } }
              }
            }
        """

        private const val ON_DECK = """
            query(${'$'}size: Int!) { onDeck(pagination: {offset: {page: 1, pageSize: ${'$'}size}}) { nodes { $MEDIA_FIELDS } } }
        """

        private const val KEEP_READING = """
            query(${'$'}size: Int!) { keepReading(pagination: {offset: {page: 1, pageSize: ${'$'}size}}) { nodes { $MEDIA_FIELDS } } }
        """

        private const val PROGRESS = """
            query(${'$'}id: ID!) { mediaById(id: ${'$'}id) { $MEDIA_FIELDS } }
        """

        private const val SAVE_PROGRESS = """
            mutation(${'$'}id: ID!, ${'$'}input: MediaProgressInput!) { updateMediaProgress(id: ${'$'}id, input: ${'$'}input) { id } }
        """

        private const val FINISH = """
            mutation(${'$'}id: ID!, ${'$'}dnf: Boolean) { finishMediaProgress(id: ${'$'}id, dnf: ${'$'}dnf) }
        """

        private const val CLEAR = """
            mutation(${'$'}id: ID!) { clearMediaProgress(id: ${'$'}id) }
        """

        private const val UNREAD = """
            mutation(${'$'}id: ID!) { clearMediaProgress(id: ${'$'}id) deleteMediaReadingHistory(id: ${'$'}id) }
        """
    }
}

/** A GraphQL answer that carried errors and no usable data. */
class StumpGraphqlException(message: String) : RuntimeException(message)

@Serializable
private data class StumpGraphqlResponse(
    val data: JsonElement? = null,
    val errors: List<StumpGraphqlError>? = null,
)

@Serializable
private data class StumpGraphqlError(val message: String? = null)

@Serializable
data class StumpVersion(
    val semver: String? = null,
    val rev: String? = null,
)

@Serializable
data class StumpLibrary(val id: String, val name: String)

@Serializable
private data class StumpLibrariesData(val libraries: StumpNodes<StumpLibrary>)

@Serializable
data class StumpNodes<T>(val nodes: List<T> = emptyList())

@Serializable
data class StumpPageInfo(
    val totalPages: Int? = null,
    val totalItems: Int? = null,
    val currentPage: Int? = null,
)

@Serializable
data class StumpMediaPage(
    val nodes: List<StumpMedia> = emptyList(),
    val pageInfo: StumpPageInfo = StumpPageInfo(),
)

@Serializable
private data class StumpMediaData(val media: StumpMediaPage)

@Serializable
private data class StumpOnDeckData(val onDeck: StumpNodes<StumpMedia>)

@Serializable
private data class StumpKeepReadingData(val keepReading: StumpNodes<StumpMedia>)

@Serializable
private data class StumpProgressData(val mediaById: StumpMedia? = null)

@Serializable
data class StumpBookData(
    val mediaById: StumpMedia? = null,
    val me: StumpMe? = null,
)

@Serializable
data class StumpMe(
    val permissions: List<String> = emptyList(),
    val isServerOwner: Boolean = false,
) {
    /** Whether this account may fetch whole book files (`GET /api/v2/media/{id}/file`). */
    val canDownload: Boolean get() = isServerOwner || "DOWNLOAD_FILE" in permissions
}

@Serializable
data class StumpMedia(
    val id: String,
    /** The file's name without its extension. */
    val name: String = "",
    /** The metadata title if there is one, else [name]. */
    val resolvedName: String? = null,
    /** `epub`, `pdf`, `cbz`, `cbr`, `zip`, `rar`… */
    val extension: String = "",
    val pages: Int = 0,
    val size: Long? = null,
    val seriesId: String? = null,
    val libraryId: String? = null,
    /** 1-based place in its series. */
    val seriesPosition: Int? = null,
    val createdAt: String? = null,
    val metadata: StumpMediaMetadata? = null,
    val series: StumpSeriesRef? = null,
    val tags: List<StumpTag> = emptyList(),
    val readProgress: StumpReadProgress? = null,
    val readHistory: List<StumpReadthrough> = emptyList(),
) {
    val title: String
        get() = metadata?.title?.takeIf { it.isNotBlank() } ?: resolvedName?.takeIf { it.isNotBlank() } ?: name
}

@Serializable
data class StumpMediaMetadata(
    val title: String? = null,
    /** The issue or volume number (a decimal). */
    @Serializable(with = StumpDecimal::class) val number: Double? = null,
    val writers: List<String> = emptyList(),
    /** The series named in the file's own metadata. */
    val series: String? = null,
    val summary: String? = null,
    val publisher: String? = null,
    val language: String? = null,
    val year: Int? = null,
    val month: Int? = null,
    val day: Int? = null,
    val genres: List<String> = emptyList(),
    val identifierIsbn: String? = null,
)

@Serializable
data class StumpSeriesRef(
    val name: String? = null,
    val metadata: StumpSeriesMetadata? = null,
)

@Serializable
data class StumpSeriesMetadata(
    val publisher: String? = null,
    val genres: List<String> = emptyList(),
    val summary: String? = null,
)

@Serializable
data class StumpTag(val name: String)

/** The current read-through: [page] for a paged book, [locator] for an EPUB. */
@Serializable
data class StumpReadProgress(
    val page: Int? = null,
    /** 0–1, for an EPUB. */
    @Serializable(with = StumpDecimal::class) val percentageCompleted: Double? = null,
    val updatedAt: String? = null,
    val locator: StumpLocator? = null,
)

@Serializable
data class StumpLocator(val locations: StumpLocations? = null)

@Serializable
data class StumpLocations(@Serializable(with = StumpDecimal::class) val totalProgression: Double? = null)

/** A finished read-through; [dnf] when it was given up. */
@Serializable
data class StumpReadthrough(
    val completedAt: String? = null,
    val dnf: Boolean = false,
)

@Serializable
data class StumpSeries(
    val id: String,
    val name: String = "",
    val resolvedName: String? = null,
    val mediaCount: Int? = null,
    val libraryId: String? = null,
    val metadata: StumpSeriesWriters? = null,
) {
    val title: String get() = resolvedName?.takeIf { it.isNotBlank() } ?: name
}

@Serializable
data class StumpSeriesWriters(val writers: List<String> = emptyList())

@Serializable
data class StumpSeriesPage(
    val nodes: List<StumpSeries> = emptyList(),
    val pageInfo: StumpPageInfo = StumpPageInfo(),
)

@Serializable
private data class StumpSeriesData(val series: StumpSeriesPage)

/** `positions.json`: every Readium position in an EPUB. */
@Serializable
data class StumpPositions(val positions: List<JsonObject> = emptyList())

/** Stump's `Decimal` scalar: a string such as `"1.5"`, or a plain number. */
@OptIn(ExperimentalSerializationApi::class)
internal object StumpDecimal : KSerializer<Double?> {
    override val descriptor = PrimitiveSerialDescriptor("StumpDecimal", PrimitiveKind.DOUBLE).nullable

    override fun deserialize(decoder: Decoder): Double? {
        val element = (decoder as? JsonDecoder)?.decodeJsonElement() ?: return decoder.decodeDouble()
        return (element as? JsonPrimitive)?.takeUnless { it is JsonNull }?.content?.toDoubleOrNull()
    }

    override fun serialize(encoder: Encoder, value: Double?) {
        if (value == null) encoder.encodeNull() else encoder.encodeDouble(value)
    }
}

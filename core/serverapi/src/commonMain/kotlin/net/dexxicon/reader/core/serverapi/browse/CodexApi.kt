package net.dexxicon.reader.core.serverapi.browse

import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.patch
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.contentType
import io.ktor.http.encodeURLParameter
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import net.dexxicon.reader.core.network.NO_AUTH_HEADER
import net.dexxicon.reader.core.serverapi.auth.NativeAuthApi
import net.dexxicon.reader.core.serverapi.auth.serverOrigin

/**
 * issue #511 — Codex (2.x, its `/api/v4`; checked against 2.8.3). Every answer is wrapped as
 * `{"data": ..., "meta": {}, "errors": []}`, in camelCase.
 *
 *   GET   /api/v4/version                        the version, no sign-in needed (Add server's check)
 *   GET   /api/v4/auth/csrf                      a CSRF token, for writes
 *   GET   /api/v4/browse/{collection}[/{ids}]    a level of the browser: the groups (or comics) under
 *                                                the given groups; ids are comma-separated, 0 = all
 *   GET   /api/v4/browse/comics/{pk}/metadata    one comic's details
 *   GET   /api/v4/reader/comics/{pk}             the reader's view of a comic: its bookmark and last page
 *   PATCH /api/v4/comics/{pk}/bookmark           `{page, finished}`
 *   GET/PATCH /api/v4/browse/comics/settings     the account's remembered browser settings
 *   GET   /api/v4/comics/{pk}/pages/{n}          page `n`, from 0 (always says image/jpeg)
 *   GET   /api/v4/comics/{pk}/download/{name}    the file (no range requests: always all of it)
 *   GET   /api/v4/covers/comic/{pk}, /api/v4/covers/custom/{pk}   covers (webp)
 *
 * Traps, all seen on a real server:
 *  - **Browsing is remembered.** Every browse request saves its search, sort and filters as the
 *    account's browser settings — the ones Codex's own web app shows — and a request that leaves
 *    any of them out gets the remembered one. So every request here sends all of them: a blank
 *    `search`, and `filters={}` (which filters nothing and, being empty, saves nothing).
 *  - **A remembered search or filter swallows bookmark writes**: Codex answers 200 and quietly
 *    drops the write when the comic doesn't match. See [BookmarkGuard] in `:core:data`.
 *  - **Bookmark writes land a few seconds later**: Codex queues them for its background worker.
 *  - Writes need Django's CSRF token (header + cookie) and, over HTTPS, an `Origin`/`Referer`
 *    that matches the server — behind a proxy, Codex's `CSRF_TRUSTED_ORIGINS` must allow it.
 *  - A hidden level (imprints and volumes are hidden by default) or a page past the end answers
 *    303 with a JSON body and no `Location`.
 *  - The page size is the server's (an admin setting, 100 by default); a client can't choose.
 *  - Book rows' `issueNumber` is a number; the metadata's is a string ("1.00").
 *  - Covers are content-negotiated: `Accept: application/json` alone is a 406. Group covers are
 *    `/covers/{singular}/{pk}` (`publisher`, not `publishers`), so the rows' `coverPk` is used.
 */
class CodexApi(private val client: HttpClient) {

    /** The installed version, asked without credentials: anything that isn't Codex fails here. */
    suspend fun version(url: String): CodexVersion =
        decode(CodexVersion.serializer(), client.get(url) { header(NO_AUTH_HEADER, "1") }.bodyAsText())

    suspend fun browse(url: String): CodexBrowsePage = decode(CodexBrowsePage.serializer(), client.get(url).bodyAsText())

    suspend fun metadata(url: String): CodexMetadata = decode(CodexMetadata.serializer(), client.get(url).bodyAsText())

    suspend fun reader(url: String): CodexReaderBook? =
        decode(CodexReaderData.serializer(), client.get(url).bodyAsText()).books?.current

    suspend fun csrf(url: String): String? =
        decode(CodexCsrfToken.serializer(), client.get(url).bodyAsText()).csrfToken

    /** The remembered browser settings: only the parts that narrow what a write may touch. */
    suspend fun browseSettings(url: String): CodexBrowseSettings =
        decode(CodexBrowseSettings.serializer(), client.get(url).bodyAsText())

    /** Changes the remembered browser settings; [body] holds only what changes. */
    suspend fun patchBrowseSettings(url: String, body: JsonObject, csrfToken: String?) = patch(url, body, csrfToken)

    /** `{"page": n}` (from 0) and/or `{"finished": bool}`. Applied a few seconds after the 200. */
    suspend fun patchBookmark(url: String, body: JsonObject, csrfToken: String?) = patch(url, body, csrfToken)

    private suspend fun patch(url: String, body: JsonObject, csrfToken: String?) {
        val origin = serverOrigin(url)
        client.patch(url) {
            contentType(ContentType.Application.Json)
            csrfToken?.let { header(NativeAuthApi.CODEX_CSRF_HEADER, it) }
            header(HttpHeaders.Origin, origin)
            header(HttpHeaders.Referrer, "$origin/")
            setBody(body.toString())
        }
    }

    private fun <T> decode(serializer: KSerializer<T>, text: String): T =
        LENIENT.decodeFromJsonElement(CodexEnvelope.serializer(serializer), LENIENT.parseToJsonElement(text)).data
            ?: throw CodexException("Codex sent no data")

    companion object {
        const val VERSION_PATH = "/api/v4/version"
        const val CSRF_PATH = "/api/v4/auth/csrf"
        const val SETTINGS_PATH = "/api/v4/browse/comics/settings"

        private val LENIENT = Json { ignoreUnknownKeys = true; explicitNulls = false; coerceInputValues = true }

        /**
         * A browse URL path and query: the groups (or comics) under [collection] [ids] (none = the
         * top of that collection), on [page] from 1. Search, sort and filters are always sent —
         * see the class doc.
         */
        fun browsePath(
            collection: String,
            ids: List<Int>?,
            page: Int,
            orderBy: String,
            orderReverse: Boolean,
            search: String = "",
        ): String {
            val idPart = ids?.takeIf { it.isNotEmpty() }?.joinToString(",")?.let { "/$it" }.orEmpty()
            return "/api/v4/browse/$collection$idPart?page=$page&search=${search.encodeURLParameter()}" +
                "&filters=${"{}".encodeURLParameter()}&orderBy=$orderBy&orderReverse=$orderReverse"
        }

        /** One comic's details, with the remembered search and filters set aside (else a 404). */
        fun metadataPath(pk: String): String =
            "/api/v4/browse/comics/$pk/metadata?search=&filters=${"{}".encodeURLParameter()}"
    }
}

class CodexException(message: String) : RuntimeException(message)

@Serializable
private data class CodexEnvelope<T>(val data: T? = null)

@Serializable
data class CodexVersion(val installed: String? = null)

@Serializable
data class CodexCsrfToken(val csrfToken: String? = null)

/** One level of Codex's browser. [modelCollection] is what the level lists (`comics` at the bottom). */
@Serializable
data class CodexBrowsePage(
    val modelCollection: String? = null,
    val numPages: Int = 1,
    val count: Int? = null,
    val collections: List<CodexGroup> = emptyList(),
    val books: List<CodexBook> = emptyList(),
)

/** A publisher, imprint, series, volume or folder: [ids] are what a level below is asked by. */
@Serializable
data class CodexGroup(
    val collection: String = "",
    val ids: List<Int> = emptyList(),
    val pk: Int? = null,
    val name: String? = null,
    val childCount: Int? = null,
    /** The comic whose cover stands for the group. */
    val coverPk: Int? = null,
    /** An admin's own cover for the group, when there is one. */
    val coverCustomPk: Int? = null,
)

@Serializable
data class CodexBook(
    val pk: Int,
    /** The bookmark's page, from 0. */
    val page: Int? = null,
    val finished: Boolean? = null,
    val progress: Double? = null,
    val publisherName: String? = null,
    val seriesName: String? = null,
    val volumeName: String? = null,
    val fileName: String? = null,
    val name: String? = null,
    val issueNumber: Double? = null,
    val issueSuffix: String? = null,
    val pageCount: Int = 0,
)

@Serializable
data class CodexMetadata(
    val pk: Int,
    val name: String? = null,
    val fileName: String? = null,
    val fileType: String? = null,
    val summary: String? = null,
    val seriesSummary: String? = null,
    val pageCount: Int = 0,
    val size: Long? = null,
    val page: Int? = null,
    val finished: Boolean? = null,
    /** "1.00" here, though a number in book rows. */
    val issueNumber: String? = null,
    val issueSuffix: String? = null,
    val year: Int? = null,
    val month: Int? = null,
    val day: Int? = null,
    val language: CodexNamed? = null,
    val genres: List<CodexNamed> = emptyList(),
    val tags: List<CodexNamed> = emptyList(),
    /** Role name -> people, e.g. `{"Writer": [{"name": "..."}]}`. */
    val credits: JsonElement? = null,
    val publisherList: List<CodexNamed> = emptyList(),
    val seriesList: List<CodexNamed> = emptyList(),
    val volumeList: List<CodexNamed> = emptyList(),
) {
    /** The people credited in a role whose name contains one of [roles], in order. */
    fun creditedAs(vararg roles: String): List<String> {
        val byRole = credits as? JsonObject ?: return emptyList()
        return byRole.entries
            .filter { (role, _) -> roles.any { role.contains(it, ignoreCase = true) } }
            .flatMap { (_, people) ->
                (people as? JsonArray).orEmpty().mapNotNull { person ->
                    (person as? JsonObject)?.get("name")?.jsonPrimitive?.contentOrNull
                        ?: (person as? JsonPrimitive)?.contentOrNull
                }
            }
            .filter { it.isNotBlank() }
            .distinct()
    }
}

@Serializable
data class CodexNamed(val name: String? = null, val ids: List<Int> = emptyList())

@Serializable
private data class CodexReaderData(val books: CodexReaderBooks? = null)

@Serializable
private data class CodexReaderBooks(val current: CodexReaderBook? = null)

/** The reader's view of a comic: [maxPage] is its last page, from 0. */
@Serializable
data class CodexReaderBook(
    val pk: Int,
    val bookmark: CodexBookmark? = null,
    val maxPage: Int? = null,
    val fileType: String? = null,
)

@Serializable
data class CodexBookmark(val page: Int? = null, val finished: Boolean? = null)

/** The remembered browser settings that narrow a bookmark write. */
@Serializable
data class CodexBrowseSettings(
    val search: String? = null,
    val filters: JsonObject = JsonObject(emptyMap()),
)


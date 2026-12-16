package net.dexxicon.reader.core.serverapi.backup

import io.ktor.client.HttpClient
import io.ktor.client.request.forms.FormDataContent
import io.ktor.client.request.setBody
import io.ktor.http.ContentType
import io.ktor.http.HttpMethod
import io.ktor.http.URLBuilder
import io.ktor.http.Url
import io.ktor.http.content.ByteArrayContent
import io.ktor.http.encodeURLPathPart
import io.ktor.http.parameters
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import net.dexxicon.reader.core.network.ApiResponse
import net.dexxicon.reader.core.network.apiResponse

/*
 * issue #756 — the ids below are the only things left to fill in before Google Drive, OneDrive
 * and iCloud backups work: everything else (sign-in, errors, "Backups have stopped", the
 * immediate backup after a change of place) is built. Each one is blank until the owner has
 * registered the app; until then Settings › Backup lists the place as "Not set up in this
 * version of the app yet". What to register and where each value comes from is in
 * docs/dev/building.md, "Cloud backups".
 */

/**
 * issue #628 — "Back up to Google Drive". Backups go in Drive's hidden app data folder
 * (`drive.appdata`, owner 2026-12-10): only this app can see them, and Google lists the scope as
 * non-sensitive. `email` names the account in Settings.
 *
 * The client ids are the owner's Google Cloud OAuth clients. Neither is a secret (a native app's
 * client id goes out in every sign-in), but only the owner can create them, so they start empty
 * and the app says Google Drive isn't set up until they're filled in:
 *  - [IOS_CLIENT_ID]: an "iOS" client for bundle id `net.dexxicon.reader`. iOS signs in through
 *    the system browser sheet with PKCE and comes back on the reversed client id's scheme.
 *  - [ANDROID_CLIENT_ID]: an "Android" client for package `com.dexxfm.dexxicon_reader` (and
 *    `.debug` for debug builds) with the signing key's SHA-1. Google Play services matches the
 *    app by package and key, so the id itself isn't sent; it only says the client exists.
 */
object GoogleDriveOAuth {
    const val IOS_CLIENT_ID: String = "815543072897-7q3sbaajvevl5ne8r9vntai53iq2rspt.apps.googleusercontent.com"
    const val ANDROID_CLIENT_ID: String = "815543072897-l2icvp6netsviikfk8gchdmrjmfcgthk.apps.googleusercontent.com"

    const val SCOPE_APPDATA = "https://www.googleapis.com/auth/drive.appdata"
    const val SCOPE_EMAIL = "email"
    const val AUTHORIZE_URL = "https://accounts.google.com/o/oauth2/v2/auth"
    const val TOKEN_URL = "https://oauth2.googleapis.com/token"
    const val USERINFO_URL = "https://openidconnect.googleapis.com/v1/userinfo"

    val isConfiguredIos: Boolean get() = IOS_CLIENT_ID.isNotBlank()
    val isConfiguredAndroid: Boolean get() = ANDROID_CLIENT_ID.isNotBlank()

    /** "123-abc.apps.googleusercontent.com" → "com.googleusercontent.apps.123-abc". */
    fun redirectScheme(clientId: String = IOS_CLIENT_ID): String = clientId.split('.').reversed().joinToString(".")

    fun redirectUri(clientId: String = IOS_CLIENT_ID): String = "${redirectScheme(clientId)}:/oauth2redirect"

    fun authorizeUrl(state: String, codeChallenge: String, clientId: String = IOS_CLIENT_ID): String {
        require(clientId.isNotBlank()) { "Google Drive isn't set up in this build yet" }
        return URLBuilder(AUTHORIZE_URL).apply {
            parameters.append("response_type", "code")
            parameters.append("client_id", clientId)
            parameters.append("redirect_uri", redirectUri(clientId))
            parameters.append("scope", "$SCOPE_APPDATA $SCOPE_EMAIL")
            parameters.append("state", state)
            parameters.append("code_challenge", codeChallenge)
            parameters.append("code_challenge_method", "S256")
            // A refresh token, so automatic backups can run without the user.
            parameters.append("access_type", "offline")
            parameters.append("prompt", "consent")
        }.buildString()
    }
}

/**
 * issue #628 — "Back up to OneDrive". Microsoft's sign-in for a public client with PKCE, asking
 * only for `Files.ReadWrite.AppFolder`: the app sees OneDrive › Apps › Dexxicon Reader and
 * nothing else. `offline_access` gives the refresh token automatic backups need.
 *
 * [CLIENT_ID] is the owner's Azure app registration (Application (client) ID), empty until it's
 * made. The sign-in runs in the app's own sign-in WebView, which catches [REDIRECT_URI]; that
 * URI has to be added to the registration under "Mobile and desktop applications".
 */
object OneDriveOAuth {
    const val CLIENT_ID: String = "25bc86a5-75ac-4e45-82fc-a8f6022dfedf"
    const val REDIRECT_URI = "dexxicon://onedrive-backup"
    const val SCOPES = "Files.ReadWrite.AppFolder offline_access"
    const val AUTHORIZE_URL = "https://login.microsoftonline.com/common/oauth2/v2.0/authorize"
    const val TOKEN_URL = "https://login.microsoftonline.com/common/oauth2/v2.0/token"

    val isConfigured: Boolean get() = CLIENT_ID.isNotBlank()

    fun authorizeUrl(state: String, codeChallenge: String, clientId: String = CLIENT_ID): String {
        require(clientId.isNotBlank()) { "OneDrive isn't set up in this build yet" }
        return URLBuilder(AUTHORIZE_URL).apply {
            parameters.append("response_type", "code")
            parameters.append("client_id", clientId)
            parameters.append("redirect_uri", REDIRECT_URI)
            parameters.append("scope", SCOPES)
            parameters.append("state", state)
            parameters.append("code_challenge", codeChallenge)
            parameters.append("code_challenge_method", "S256")
            parameters.append("prompt", "select_account")
        }.buildString()
    }
}

/**
 * issue #756 — iCloud Drive backups on iOS. On since the App ID has iCloud Documents with the
 * container `iCloud.net.dexxicon.reader` and the App Store profile was made again (#696 had them
 * off). The three iCloud keys are in `iosApp/Dexxicon/Dexxicon.entitlements`; turning this off
 * again means removing them too, or the archive fails against a profile without iCloud.
 */
object ICloudBackup {
    const val ENABLED: Boolean = true
}

sealed interface CloudRedirect {
    data class Code(val code: String) : CloudRedirect
    data object Cancelled : CloudRedirect
    data class Failed(val message: String) : CloudRedirect
}

/** Reads a sign-in redirect; a code with the wrong `state` is turned away. */
fun readCloudRedirect(url: String, expectedState: String): CloudRedirect {
    val params = Url(url).parameters
    params["error"]?.let { error ->
        return if (error == "access_denied" || error == "user_cancelled") {
            CloudRedirect.Cancelled
        } else {
            CloudRedirect.Failed(params["error_description"] ?: error)
        }
    }
    if (params["state"] != expectedState) return CloudRedirect.Failed("Security check failed. Try again.")
    val code = params["code"] ?: return CloudRedirect.Failed("No sign-in code came back")
    return CloudRedirect.Code(code)
}

@Serializable
data class CloudTokens(
    @SerialName("access_token") val accessToken: String,
    @SerialName("refresh_token") val refreshToken: String? = null,
    @SerialName("expires_in") val expiresIn: Long? = null,
    /** issue #756 — what was granted, space-separated; Google leaves out a scope whose box wasn't ticked. */
    val scope: String? = null,
) {
    /** False when [scope] is known and [wanted] isn't in it. */
    fun grants(wanted: String): Boolean = scope == null || wanted in scope.split(' ')
}

/** The sign-in has to be done again (a refresh token was revoked or expired, or access was taken back). */
class CloudAuthException(message: String) : Exception(message)

/** issue #756 — signed in, but the box for the app's folder wasn't ticked (or access to it was taken back). */
class CloudAccessDeniedException(message: String) : Exception(message)

/** issue #756 — the place is out of space. */
class CloudStorageFullException(message: String) : Exception(message)

class CloudApiException(val code: Int, message: String) : Exception(message)

/**
 * issue #756 — what each cloud's error answers mean. A full Drive is a 403 like a missing
 * permission, so the reason in the body decides which it is; before this a full Drive asked the
 * user to sign in again.
 */
object CloudErrors {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    /** Every `reason`, `code` and `status` string anywhere in an error body, plus `error` itself when it's a string. */
    fun reasons(body: String?): Set<String> {
        if (body.isNullOrBlank()) return emptySet()
        val root = runCatching { json.parseToJsonElement(body) }.getOrNull() ?: return emptySet()
        val found = mutableSetOf<String>()
        fun walk(e: JsonElement) {
            when (e) {
                is JsonObject -> e.forEach { (key, value) ->
                    if (key in REASON_KEYS && value is JsonPrimitive && value.isString) found += value.content
                    walk(value)
                }
                is JsonArray -> e.forEach(::walk)
                else -> Unit
            }
        }
        walk(root)
        return found
    }

    private val REASON_KEYS = setOf("reason", "code", "status", "error")

    private val GOOGLE_FULL = setOf("storageQuotaExceeded")
    private val GOOGLE_NO_ACCESS = setOf(
        "insufficientPermissions", "insufficientScopes", "ACCESS_TOKEN_SCOPE_INSUFFICIENT", "appNotAuthorizedToFile",
    )
    private val ONEDRIVE_FULL = setOf("quotaLimitReached", "insufficientStorage")
    private val ONEDRIVE_NO_ACCESS = setOf("accessDenied")

    /** Google Drive's answer [code] for [what] ("upload", "list"…), or null when it worked. */
    fun google(code: Int, body: String?, what: String): Exception? {
        if (code in 200..299) return null
        val reasons = reasons(body)
        return when {
            code == 401 -> CloudAuthException("Google Drive needs you to sign in again.")
            reasons.any { it in GOOGLE_FULL } -> CloudStorageFullException("Your Google Drive is full, so the backup wasn't saved.")
            code == 403 && (reasons.any { it in GOOGLE_NO_ACCESS } || body.orEmpty().contains("insufficient authentication scopes", true)) ->
                CloudAccessDeniedException("Google Drive wasn't allowed, so nothing can be saved there.")
            else -> CloudApiException(code, "Google Drive couldn't $what the backup (HTTP $code). Try again later.")
        }
    }

    /** OneDrive's (Microsoft Graph's) answer [code] for [what], or null when it worked. */
    fun oneDrive(code: Int, body: String?, what: String): Exception? {
        if (code in 200..299) return null
        val reasons = reasons(body)
        return when {
            code == 401 -> CloudAuthException("OneDrive needs you to sign in again.")
            code == 507 || reasons.any { it in ONEDRIVE_FULL } -> CloudStorageFullException("Your OneDrive is full, so the backup wasn't saved.")
            code == 403 && reasons.any { it in ONEDRIVE_NO_ACCESS } -> CloudAccessDeniedException("OneDrive wasn't allowed, so nothing can be saved there.")
            else -> CloudApiException(code, "OneDrive couldn't $what the backup (HTTP $code). Try again later.")
        }
    }

    /**
     * A token request's answer: an expired or revoked refresh token (`invalid_grant`) or a 400/401
     * means signing in again; anything else (Google or Microsoft down) is worth trying later.
     */
    fun token(code: Int, body: String?): Exception {
        val reasons = reasons(body)
        return if (code in 400..401 || "invalid_grant" in reasons) {
            CloudAuthException("The sign-in has expired. Sign in again.")
        } else {
            CloudApiException(code, "Sign-in failed (HTTP $code)")
        }
    }
}

/** Token requests for both clouds: public clients, so never a client secret. */
class CloudOAuthApi(private val client: HttpClient) {
    suspend fun exchange(
        tokenUrl: String,
        clientId: String,
        code: String,
        codeVerifier: String,
        redirectUri: String,
        scope: String? = null,
    ): CloudTokens = token(
        tokenUrl,
        "grant_type" to "authorization_code",
        "client_id" to clientId,
        "code" to code,
        "code_verifier" to codeVerifier,
        "redirect_uri" to redirectUri,
        *listOfNotNull(scope?.let { "scope" to it }).toTypedArray(),
    )

    suspend fun refresh(tokenUrl: String, clientId: String, refreshToken: String, scope: String? = null): CloudTokens = token(
        tokenUrl,
        "grant_type" to "refresh_token",
        "client_id" to clientId,
        "refresh_token" to refreshToken,
        *listOfNotNull(scope?.let { "scope" to it }).toTypedArray(),
    )

    private suspend fun token(tokenUrl: String, vararg form: Pair<String, String>): CloudTokens {
        val response = client.apiResponse<CloudTokens>(tokenUrl) {
            method = HttpMethod.Post
            setBody(FormDataContent(parameters { form.forEach { (k, v) -> append(k, v) } }))
        }
        val tokens = response.body()
        if (response.isSuccessful && tokens != null) return tokens
        throw CloudErrors.token(response.code(), response.errorBody())
    }
}

/** A file in a cloud folder, as listed. */
data class CloudFile(val id: String, val name: String, val size: Long?)

/** issue #628 — Drive's app data folder: list, upload, download and delete, nothing else. */
class GoogleDriveApi(private val client: HttpClient, private val baseUrl: String = "https://www.googleapis.com") {
    @Serializable
    private data class DriveFile(val id: String, val name: String, val size: String? = null)

    @Serializable
    private data class DriveList(val files: List<DriveFile> = emptyList(), val nextPageToken: String? = null)

    @Serializable
    private data class UserInfo(val email: String? = null, val name: String? = null)

    suspend fun list(token: String): List<CloudFile> {
        val all = mutableListOf<CloudFile>()
        var page: String? = null
        do {
            val url = URLBuilder("$baseUrl/drive/v3/files").apply {
                parameters.append("spaces", "appDataFolder")
                parameters.append("fields", "nextPageToken,files(id,name,size)")
                parameters.append("pageSize", "1000")
                page?.let { parameters.append("pageToken", it) }
            }.buildString()
            val response = client.apiResponse<DriveList>(url) { bearer(token) }
            check(response, "list")
            val body = response.body() ?: DriveList()
            all += body.files.map { CloudFile(it.id, it.name, it.size?.toLongOrNull()) }
            page = body.nextPageToken
        } while (page != null)
        return all
    }

    suspend fun upload(token: String, name: String, bytes: ByteArray): CloudFile {
        val boundary = "dexxicon-backup-boundary"
        val metadata = buildJsonObject {
            put("name", name)
            putJsonArray("parents") { add("appDataFolder") }
        }.toString()
        val head = "--$boundary\r\nContent-Type: application/json; charset=UTF-8\r\n\r\n$metadata\r\n" +
            "--$boundary\r\nContent-Type: application/json\r\n\r\n"
        val tail = "\r\n--$boundary--\r\n"
        val body = head.encodeToByteArray() + bytes + tail.encodeToByteArray()
        val response = client.apiResponse<DriveFile>("$baseUrl/upload/drive/v3/files?uploadType=multipart&fields=id,name,size") {
            method = HttpMethod.Post
            bearer(token)
            setBody(ByteArrayContent(body, ContentType.parse("multipart/related; boundary=$boundary")))
        }
        check(response, "upload")
        val file = response.body() ?: throw CloudApiException(response.code(), "Google Drive didn't confirm the upload")
        return CloudFile(file.id, file.name, file.size?.toLongOrNull() ?: bytes.size.toLong())
    }

    suspend fun download(token: String, id: String): ByteArray {
        val response = client.apiResponse<ByteArray>("$baseUrl/drive/v3/files/${id.encodeURLPathPart()}?alt=media") { bearer(token) }
        check(response, "download")
        return response.body() ?: ByteArray(0)
    }

    suspend fun delete(token: String, id: String) {
        val response = client.apiResponse<Unit>("$baseUrl/drive/v3/files/${id.encodeURLPathPart()}") {
            method = HttpMethod.Delete
            bearer(token)
        }
        if (response.code() == 404) return
        check(response, "delete")
    }

    /** The signed-in account's email address, for Settings. */
    suspend fun account(token: String): String? =
        client.apiResponse<UserInfo>(GoogleDriveOAuth.USERINFO_URL) { bearer(token) }.body()?.let { it.email ?: it.name }

    private fun check(response: ApiResponse<*>, what: String) {
        CloudErrors.google(response.code(), response.errorBody(), what)?.let { throw it }
    }
}

/** issue #628 — OneDrive's app folder (`special/approot`) through Microsoft Graph. */
class OneDriveApi(private val client: HttpClient, private val baseUrl: String = "https://graph.microsoft.com/v1.0") {
    @Serializable
    private data class Item(val id: String, val name: String, val size: Long? = null)

    @Serializable
    private data class Children(
        val value: List<Item> = emptyList(),
        @SerialName("@odata.nextLink") val nextLink: String? = null,
    )

    @Serializable
    private data class Identity(val displayName: String? = null)

    @Serializable
    private data class IdentitySet(val user: Identity? = null)

    @Serializable
    private data class Drive(val owner: IdentitySet? = null)

    suspend fun list(token: String): List<CloudFile> {
        val all = mutableListOf<CloudFile>()
        var url: String? = "$baseUrl/me/drive/special/approot/children?\$select=id,name,size&\$top=200"
        while (url != null) {
            val response = client.apiResponse<Children>(url) { bearer(token) }
            // A new app folder doesn't exist until something is written to it.
            if (response.code() == 404) return all
            check(response, "list")
            val body = response.body() ?: Children()
            all += body.value.map { CloudFile(it.id, it.name, it.size) }
            url = body.nextLink
        }
        return all
    }

    /** A simple upload: fine below 4 MB, and a backup is about 200 KB. */
    suspend fun upload(token: String, name: String, bytes: ByteArray): CloudFile {
        val response = client.apiResponse<Item>("$baseUrl/me/drive/special/approot:/${name.encodeURLPathPart()}:/content") {
            method = HttpMethod.Put
            bearer(token)
            setBody(ByteArrayContent(bytes, ContentType.Application.Json))
        }
        check(response, "upload")
        val item = response.body() ?: throw CloudApiException(response.code(), "OneDrive didn't confirm the upload")
        return CloudFile(item.id, item.name, item.size ?: bytes.size.toLong())
    }

    suspend fun download(token: String, id: String): ByteArray {
        val response = client.apiResponse<ByteArray>("$baseUrl/me/drive/items/${id.encodeURLPathPart()}/content") { bearer(token) }
        check(response, "download")
        return response.body() ?: ByteArray(0)
    }

    suspend fun delete(token: String, id: String) {
        val response = client.apiResponse<Unit>("$baseUrl/me/drive/items/${id.encodeURLPathPart()}") {
            method = HttpMethod.Delete
            bearer(token)
        }
        if (response.code() == 404) return
        check(response, "delete")
    }

    /** The drive owner's name, for Settings (readable with the app folder scope alone). */
    suspend fun account(token: String): String? =
        client.apiResponse<Drive>("$baseUrl/me/drive?\$select=owner") { bearer(token) }.body()?.owner?.user?.displayName

    private fun check(response: ApiResponse<*>, what: String) {
        CloudErrors.oneDrive(response.code(), response.errorBody(), what)?.let { throw it }
    }
}

private fun io.ktor.client.request.HttpRequestBuilder.bearer(token: String) {
    headers.append("Authorization", "Bearer $token")
}


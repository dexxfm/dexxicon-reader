package net.dexxicon.reader.core.data.backup

import io.ktor.client.HttpClient
import io.ktor.client.plugins.ResponseException
import io.ktor.client.request.delete
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.put
import io.ktor.client.request.request
import io.ktor.client.request.setBody
import io.ktor.client.statement.readRawBytes
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.ByteArrayContent
import io.ktor.util.encodeBase64
import net.dexxicon.reader.core.common.alphabetically
import net.dexxicon.reader.core.datastore.BackupSettings
import net.dexxicon.reader.core.model.Server
import net.dexxicon.reader.core.model.ServerType
import net.dexxicon.reader.core.serverapi.webdav.WebDavClient
import net.dexxicon.reader.core.serverapi.webdav.WebDavPaths

/**
 * issue #628 — backups in a WebDAV folder (Nextcloud, ownCloud, a NAS…), using issue #616's
 * WebDAV client to list the folder. The folder's address and user name are in the backup
 * settings; the password is in the credential store ([password]), never in a backup.
 *
 * Every request carries its own `Authorization` header: the folder needn't be one of the app's
 * servers.
 */
class WebDavBackupFolder(
    private val http: HttpClient,
    private val folderUrl: String,
    private val authorization: String?,
) : BackupDestination {
    private val dav = WebDavClient(http)
    private val folder = if (folderUrl.endsWith("/")) folderUrl else "$folderUrl/"

    private fun fileUrl(name: String) = folder + WebDavPaths.encodeSegment(name)

    private fun io.ktor.client.request.HttpRequestBuilder.signed() {
        authorization?.let { header(HttpHeaders.Authorization, it) }
    }

    override suspend fun list(): List<RemoteBackup> =
        dav.list(folder, authorization)
            .filter { !it.isFolder }
            .mapNotNull { entry ->
                val (at, device) = BackupNames.parse(entry.name) ?: return@mapNotNull null
                RemoteBackup(entry.name, entry.name, at, device, entry.size)
            }
            .sortedByDescending { it.createdAt }

    /** Checks the folder can be reached with these details, making it if it isn't there yet. */
    suspend fun check() {
        if (dav.stat(folder, authorization) == null) {
            http.request(folder) {
                method = MKCOL
                signed()
            }
        }
        dav.list(folder, authorization)
    }

    override suspend fun upload(name: String, bytes: ByteArray) {
        http.put(fileUrl(name)) {
            signed()
            setBody(ByteArrayContent(bytes, ContentType.Application.Json))
        }
    }

    override suspend fun download(backup: RemoteBackup): ByteArray =
        http.get(fileUrl(backup.name)) {
            signed()
            header(HttpHeaders.Accept, "*/*")
        }.readRawBytes()

    override suspend fun delete(backup: RemoteBackup) {
        try {
            http.delete(fileUrl(backup.name)) { signed() }
        } catch (e: ResponseException) {
            if (e.response.status != HttpStatusCode.NotFound) throw e
        }
    }

    companion object {
        val MKCOL = HttpMethod("MKCOL")

        fun basic(user: String?, password: String?): String? =
            if (user.isNullOrBlank()) null else "Basic " + "$user:${password.orEmpty()}".encodeBase64()
    }
}

/**
 * The WebDAV place: its folder for the saved settings, and setting one up.
 *
 * issue #660 — the folder can also be on a WebDAV server already added for books ([servers]).
 * Its requests then carry no `Authorization` of their own: the app's HTTP client signs requests
 * to a known server with that server's saved sign-in, the same way the book browser's are, so
 * the backup settings keep only the server's id and the password stays with the server.
 */
class WebDavBackups(
    private val http: HttpClient,
    private val password: SecretSlot,
    private val servers: suspend () -> List<Server> = { emptyList() },
) {

    suspend fun destination(settings: BackupSettings): BackupDestination {
        settings.webDavServerId?.let { id ->
            val server = servers().firstOrNull { it.id == id }
                ?: throw BackupNotReadyException("The WebDAV server used for backups is no longer in the app. Choose another backup location.")
            return WebDavBackupFolder(http, folderOn(server), authorization = null)
        }
        val url = settings.webDavUrl ?: throw BackupNotReadyException("Choose a WebDAV folder first.")
        return WebDavBackupFolder(http, url, WebDavBackupFolder.basic(settings.webDavUser, password.get()))
    }

    /**
     * issue #660 — backs up to a folder on [server], a WebDAV server already added for books,
     * using its sign-in: the folder is checked (made if needed) and picked as the backup place.
     */
    suspend fun connectServer(manager: BackupManager, server: Server) {
        require(server.type == ServerType.WEBDAV) { "Choose a WebDAV server." }
        val folder = folderOn(server)
        WebDavBackupFolder(http, folder, authorization = null).check()
        // A password typed for an earlier WebDAV address isn't needed any more.
        password.put(null)
        manager.useWebDav(folder, server.username.trim().takeIf { it.isNotEmpty() }, serverId = server.id)
    }

    /**
     * Tries the folder with these details (making it if needed) and, when that works, keeps the
     * password and picks the folder as the backup place.
     */
    suspend fun connect(manager: BackupManager, url: String, user: String?, pass: String?) {
        val clean = url.trim()
        require(clean.startsWith("http://") || clean.startsWith("https://")) { "Enter the folder's full address, starting with https://" }
        WebDavBackupFolder(http, clean, WebDavBackupFolder.basic(user?.trim(), pass)).check()
        password.put(pass)
        manager.useWebDav(clean, user?.trim()?.takeIf { it.isNotEmpty() }, serverId = null)
    }

    suspend fun forget() = password.put(null)

    companion object {
        /** issue #660 — the folder made for backups at the top of a WebDAV book server. */
        const val SERVER_FOLDER = "Dexxicon Reader backups"

        /** The backup folder's address on [server]. */
        fun folderOn(server: Server): String = WebDavPaths.url(server.baseUrl, SERVER_FOLDER, folder = true)

        /** issue #660 — the WebDAV servers the backup place can use, by name. */
        fun choices(servers: List<Server>): List<Server> =
            servers.filter { it.type == ServerType.WEBDAV && it.enabled }.sortedWith(alphabetically { it.displayName })
    }
}

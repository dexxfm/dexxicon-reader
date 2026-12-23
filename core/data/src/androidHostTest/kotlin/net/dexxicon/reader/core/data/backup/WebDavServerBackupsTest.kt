package net.dexxicon.reader.core.data.backup

import com.google.common.truth.Truth.assertThat
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.HttpSend
import io.ktor.client.plugins.plugin
import io.ktor.client.request.HttpRequestData
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import java.io.File
import java.util.Collections
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import net.dexxicon.reader.core.datastore.BackupStore
import net.dexxicon.reader.core.model.AuthMode
import net.dexxicon.reader.core.model.Server
import net.dexxicon.reader.core.model.ServerType
import net.dexxicon.reader.core.serverapi.backup.CloudOAuthApi
import net.dexxicon.reader.core.serverapi.backup.GoogleDriveApi
import net.dexxicon.reader.core.serverapi.backup.OneDriveApi
import org.junit.Test

/** issue #660 — backing up to a WebDAV server already added for books, with its own sign-in. */
class WebDavServerBackupsTest {
    private val serverSignIn = "Basic c2VydmVyOnNlcnZlci1wYXNz"
    private val books = Server(
        id = "w1", displayName = "Home NAS", baseUrl = "https://nas.example.org/dav/",
        type = ServerType.WEBDAV, authMode = AuthMode.BASIC, username = "server",
    )
    private var folderExists = false
    private val seen: MutableList<HttpRequestData> = Collections.synchronizedList(mutableListOf())

    private val http = HttpClient(
        MockEngine { req ->
            seen += req
            if (req.headers[HttpHeaders.Authorization] != serverSignIn) return@MockEngine respond("", HttpStatusCode.Unauthorized)
            when (req.method.value) {
                "PROPFIND" -> if (folderExists) {
                    respond(
                        """<?xml version="1.0"?><d:multistatus xmlns:d="DAV:"><d:response><d:href>/dav/Dexxicon%20Reader%20backups/</d:href>""" +
                            """<d:propstat><d:prop><d:resourcetype><d:collection/></d:resourcetype></d:prop></d:propstat></d:response></d:multistatus>""",
                        HttpStatusCode.MultiStatus,
                    )
                } else {
                    respond("", HttpStatusCode.NotFound)
                }
                "MKCOL" -> { folderExists = true; respond("", HttpStatusCode.Created) }
                else -> respond("", HttpStatusCode.MethodNotAllowed)
            }
        },
    ) { expectSuccess = true }.also { client ->
        // Stands in for the app's auth plugin, which signs requests to a known server with its sign-in.
        client.plugin(HttpSend).intercept { request ->
            if (request.url.buildString().startsWith(books.baseUrl)) request.headers.append(HttpHeaders.Authorization, serverSignIn)
            execute(request)
        }
    }

    private class MemorySlot(var value: String? = null) : SecretSlot {
        override suspend fun get() = value
        override suspend fun put(value: String?) { this.value = value }
    }

    private class NoPlatform : BackupPlatform {
        override val platformName = "android"
        override val deviceName = "Pixel 9"
        override val playServicesGoogle: AccessTokens? = null
        override val iCloud: BackupDestination? = null
        override fun schedule(settings: net.dexxicon.reader.core.datastore.BackupSettings) = Unit
    }

    private val store = BackupStore(File.createTempFile("backup", ".preferences_pb").also { it.delete() }.absolutePath)

    private fun manager(): BackupManager {
        val oauth = CloudOAuthApi(http)
        return BackupManager(
            store = store,
            local = object : BackupLocalData {
                override suspend fun read() = BackupFile()
                override suspend fun apply(plan: RestorePlan) = Unit
            },
            platform = NoPlatform(),
            appVersion = "2.2.0",
            googleRefresh = RefreshTokenSource(MemorySlot(), oauth, "https://t", { "g" }, null) { 0L },
            oneDriveRefresh = RefreshTokenSource(MemorySlot(), oauth, "https://t", { "m" }, "s") { 0L },
            driveApi = GoogleDriveApi(http),
            oneDriveApi = OneDriveApi(http),
            now = { 0L },
        )
    }

    @Test
    fun `the choice lists only WebDAV servers that are turned on, by name`() {
        val list = WebDavBackups.choices(
            listOf(
                books.copy(id = "w2", displayName = "work files"),
                Server(id = "k1", displayName = "Kavita", baseUrl = "https://kavita.example.org", type = ServerType.KAVITA),
                books,
                books.copy(id = "w3", displayName = "Old NAS", enabled = false),
            ),
        )
        assertThat(list.map { it.id }).containsExactly("w1", "w2").inOrder()
    }

    @Test
    fun `the backup folder is at the top of the server`() {
        assertThat(WebDavBackups.folderOn(books)).isEqualTo("https://nas.example.org/dav/Dexxicon%20Reader%20backups/")
    }

    @Test
    fun `picking a server makes its folder with the server's sign-in and keeps no password`() = runTest {
        val slot = MemorySlot("an earlier address's password")
        WebDavBackups(http, slot) { listOf(books) }.connectServer(manager(), books)
        assertThat(folderExists).isTrue()
        assertThat(slot.value).isNull()
        val settings = store.settings.first()
        assertThat(settings.location).isEqualTo("WEBDAV")
        assertThat(settings.webDavServerId).isEqualTo("w1")
        assertThat(settings.webDavUrl).isEqualTo(WebDavBackups.folderOn(books))
        assertThat(settings.toString()).doesNotContain("server-pass")
    }

    @Test
    fun `the destination follows the server and signs only with its sign-in`() = runTest {
        folderExists = true
        val moved = books.copy(baseUrl = "https://nas.example.org/dav")
        val settings = net.dexxicon.reader.core.datastore.BackupSettings(
            location = "WEBDAV", webDavUrl = "https://old.example.org/x/", webDavUser = "server", webDavServerId = "w1",
        )
        WebDavBackups(http, MemorySlot("stale")) { listOf(moved) }.destination(settings).list()
        assertThat(seen.last().url.toString()).isEqualTo("https://nas.example.org/dav/Dexxicon%20Reader%20backups/")
        assertThat(seen.last().headers.getAll(HttpHeaders.Authorization)).containsExactly(serverSignIn)
    }

    @Test
    fun `a server that was removed asks for another place`() = runTest {
        val settings = net.dexxicon.reader.core.datastore.BackupSettings(location = "WEBDAV", webDavServerId = "gone")
        val failure = runCatching { WebDavBackups(http, MemorySlot()) { listOf(books) }.destination(settings) }.exceptionOrNull()
        assertThat(failure).isInstanceOf(BackupNotReadyException::class.java)
    }
}

package net.dexxicon.reader.core.data.backup

import com.google.common.truth.Truth.assertThat
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.HttpRequestData
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.OutgoingContent
import io.ktor.http.headersOf
import java.util.Collections
import kotlinx.coroutines.test.runTest
import net.dexxicon.reader.core.datastore.BackupSettings
import org.junit.Test

/** issue #628 — the WebDAV backup folder: a tiny in-memory WebDAV server behind a MockEngine. */
class WebDavBackupsTest {
    private val base = "https://cloud.example.org/dav/Backups/"
    private val files = linkedMapOf<String, ByteArray>()
    private var folderExists = false
    private val seen: MutableList<HttpRequestData> = Collections.synchronizedList(mutableListOf())

    private fun multistatus(): String = buildString {
        append("""<?xml version="1.0"?><d:multistatus xmlns:d="DAV:">""")
        append("""<d:response><d:href>/dav/Backups/</d:href><d:propstat><d:prop><d:resourcetype><d:collection/></d:resourcetype></d:prop></d:propstat></d:response>""")
        files.forEach { (name, bytes) ->
            append("""<d:response><d:href>/dav/Backups/$name</d:href><d:propstat><d:prop><d:resourcetype/><d:getcontentlength>${bytes.size}</d:getcontentlength></d:prop></d:propstat></d:response>""")
        }
        append("</d:multistatus>")
    }

    private val http = HttpClient(
        MockEngine { req ->
            seen += req
            if (req.headers[HttpHeaders.Authorization] != "Basic cmVhZGVyOnMzY3JldA==") {
                return@MockEngine respond("", HttpStatusCode.Unauthorized)
            }
            val name = req.url.encodedPath.removePrefix("/dav/Backups").trim('/')
            when (req.method.value) {
                "PROPFIND" -> if (folderExists) respond(multistatus(), HttpStatusCode.MultiStatus) else respond("", HttpStatusCode.NotFound)
                "MKCOL" -> { folderExists = true; respond("", HttpStatusCode.Created) }
                "PUT" -> {
                    files[name] = (req.body as OutgoingContent.ByteArrayContent).bytes()
                    respond("", HttpStatusCode.Created)
                }
                "GET" -> files[name]?.let { respond(it, HttpStatusCode.OK) } ?: respond("", HttpStatusCode.NotFound)
                "DELETE" -> { files.remove(name); respond("", HttpStatusCode.NoContent) }
                else -> respond("", HttpStatusCode.MethodNotAllowed, headersOf())
            }
        },
    ) { expectSuccess = true }

    private class MemorySlot : SecretSlot {
        var value: String? = null
        override suspend fun get() = value
        override suspend fun put(value: String?) { this.value = value }
    }

    @Test
    fun `a new folder is made, then backups go in, list, come back and are deleted`() = runTest {
        val folder = WebDavBackupFolder(http, base, WebDavBackupFolder.basic("reader", "s3cret"))
        folder.check()
        assertThat(folderExists).isTrue()
        val name = BackupNames.fileName(1_765_271_520_000L, "Pixel 9")
        folder.upload(name, "{\"kind\":\"x\"}".encodeToByteArray())
        val listed = folder.list()
        assertThat(listed.map { it.name }).containsExactly(name)
        assertThat(listed.single().device).isEqualTo("Pixel 9")
        assertThat(listed.single().sizeBytes).isEqualTo(12)
        assertThat(folder.download(listed.single()).decodeToString()).isEqualTo("{\"kind\":\"x\"}")
        folder.delete(listed.single())
        assertThat(folder.list()).isEmpty()
    }

    @Test
    fun `a wrong password is refused before the folder is picked, and nothing is kept`() = runTest {
        val slot = MemorySlot()
        val backups = WebDavBackups(http, slot)
        val failure = runCatching {
            WebDavBackupFolder(http, base, WebDavBackupFolder.basic("reader", "wrong")).check()
        }.exceptionOrNull()
        assertThat(failure).isNotNull()
        assertThat(BackupErrors.describe(failure!!)).isEqualTo("The server didn't accept the user name or password.")
        assertThat(slot.value).isNull()
        backups.forget()
        assertThat(slot.value).isNull()
    }

    @Test
    fun `the destination signs with the saved password, which is never in the settings`() = runTest {
        folderExists = true
        val slot = MemorySlot().apply { value = "s3cret" }
        val settings = BackupSettings(location = "WEBDAV", webDavUrl = base.removeSuffix("/"), webDavUser = "reader")
        assertThat(settings.toString()).doesNotContain("s3cret")
        WebDavBackups(http, slot).destination(settings).list()
        assertThat(seen.last().headers[HttpHeaders.Authorization]).isEqualTo("Basic cmVhZGVyOnMzY3JldA==")
        assertThat(seen.last().url.toString()).isEqualTo(base)
    }
}

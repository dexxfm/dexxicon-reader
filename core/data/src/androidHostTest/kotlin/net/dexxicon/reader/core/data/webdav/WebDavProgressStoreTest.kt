package net.dexxicon.reader.core.data.webdav

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.OutgoingContent
import io.ktor.http.headersOf
import kotlinx.coroutines.test.runTest
import net.dexxicon.reader.core.data.webdav.WebDavProgressFile.Position
import net.dexxicon.reader.core.data.webdav.WebDavProgressFile.Status
import net.dexxicon.reader.core.model.Server
import net.dexxicon.reader.core.model.ServerType
import net.dexxicon.reader.core.serverapi.webdav.WebDavClient
import kotlin.test.Test
import kotlin.test.assertEquals

/** issue #616 — the progress file is only written when something in it changes. */
class WebDavProgressStoreTest {

    private val server = Server("s1", "Files", "http://nas.local/dav", type = ServerType.WEBDAV)
    private var file: ByteArray? = null
    private var version = 0
    private var puts = 0

    private val store = WebDavProgressStore(
        WebDavClient(
            HttpClient(
                MockEngine { request ->
                    when (request.method) {
                        HttpMethod.Get -> file?.let { respond(it, HttpStatusCode.OK, headersOf(HttpHeaders.ETag, "\"$version\"")) }
                            ?: respond("", HttpStatusCode.NotFound)
                        HttpMethod.Put -> {
                            puts++
                            file = (request.body as OutgoingContent.ByteArrayContent).bytes()
                            version++
                            respond("", HttpStatusCode.Created)
                        }
                        else -> respond("", HttpStatusCode.MethodNotAllowed)
                    }
                },
            ) { expectSuccess = true },
        ),
    )

    private fun place(percent: Double, at: Long) = WebDavProgressFile(book = "a.epub", position = Position(percent, locator = "{\"p\":$percent}", updatedAt = at))

    @Test
    fun savingTheSamePlaceAgainWritesNothing() = runTest {
        store.update(server, "Books/a.epub", place(0.3, 1_000))
        store.update(server, "Books/a.epub", place(0.3, 2_000))
        assertEquals(1, puts, "closing the reader saves the same place again")

        store.update(server, "Books/a.epub", place(0.4, 3_000))
        assertEquals(2, puts)
        assertEquals(0.4, WebDavProgressFile.decode(file!!)?.position?.percent)
    }

    @Test
    fun openingABookWithNothingToKeepWritesNoFile() = runTest {
        store.update(server, "a.epub", WebDavProgressFile(book = "a.epub"))
        assertEquals(0, puts)
    }

    @Test
    fun markingReadAgainAfterReopeningIsStillWritten() = runTest {
        store.update(server, "a.epub", WebDavProgressFile(status = Status("read", 1_000)))
        store.update(server, "a.epub", place(0.2, 2_000))
        store.update(server, "a.epub", WebDavProgressFile(status = Status("read", 3_000)))
        assertEquals(3, puts)
        assertEquals(net.dexxicon.reader.core.model.ReadingStatus.READ, WebDavProgressFile.decode(file!!)?.readingStatus())
    }
}

package net.dexxicon.reader.core.data.catalog

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.test.runTest
import net.dexxicon.reader.core.common.Outcome
import net.dexxicon.reader.core.data.webdav.BookFileDetails
import net.dexxicon.reader.core.data.webdav.WebDavDetailsStore
import net.dexxicon.reader.core.model.BookPage
import net.dexxicon.reader.core.model.BookSort
import net.dexxicon.reader.core.model.BookSummary
import net.dexxicon.reader.core.model.Server
import net.dexxicon.reader.core.model.ServerType
import net.dexxicon.reader.core.network.NetworkStatus
import net.dexxicon.reader.core.serverapi.webdav.FileBookInfo
import net.dexxicon.reader.core.serverapi.webdav.WebDavClient
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** issue #616 — a WebDAV library's books, before and after their details are read. */
class WebDavCatalogSourceTest {

    private val server = Server(id = "s1", displayName = "Files", baseUrl = "http://nas.local/dav", type = ServerType.WEBDAV, libraryPaths = listOf("Books"))

    private val listing = """<?xml version="1.0"?><d:multistatus xmlns:d="DAV:">
<d:response><d:href>/dav/Books/</d:href><d:propstat><d:prop><d:resourcetype><d:collection/></d:resourcetype></d:prop><d:status>HTTP/1.1 200 OK</d:status></d:propstat></d:response>
<d:response><d:href>/dav/Books/persuasion.epub</d:href><d:propstat><d:prop><d:resourcetype/><d:getcontentlength>5000</d:getcontentlength><d:getetag>"e1"</d:getetag></d:prop><d:status>HTTP/1.1 200 OK</d:status></d:propstat></d:response>
<d:response><d:href>/dav/Books/the-time-machine.pdf</d:href><d:propstat><d:prop><d:resourcetype/><d:getcontentlength>900</d:getcontentlength><d:getetag>"e2"</d:getetag></d:prop><d:status>HTTP/1.1 200 OK</d:status></d:propstat></d:response>
</d:multistatus>"""

    private val client = WebDavClient(
        HttpClient(
            MockEngine { request ->
                if (request.method.value == "PROPFIND" && request.url.encodedPath.trimEnd('/') == "/dav/Books") {
                    respond(listing, HttpStatusCode.MultiStatus, headersOf(HttpHeaders.ContentType, "application/xml"))
                } else {
                    respond("", HttpStatusCode.NotFound)
                }
            },
        ) { expectSuccess = true },
    )

    private val store = WebDavDetailsStore(Files.createTempDirectory("webdav").toString())

    private suspend fun books(source: WebDavCatalogSource): Map<String, BookSummary> {
        val page = source.books(server, null, null, BookSort.entries.first(), 0, 50, null, null)
        return assertIs<Outcome.Success<BookPage>>(page).value.books.associateBy { it.title }
    }

    @Test
    fun offWifiABookWithDetailsToReadSaysSoAndAPdfDoesNot() = runTest {
        val source = WebDavCatalogSource(client, store, { NetworkStatus.AVAILABLE }, { false }, backgroundScope)
        val byTitle = books(source)

        val epub = byTitle.getValue("persuasion.epub")
        assertTrue(epub.detailsPending, "its file name stands in until its details are read")
        assertTrue(epub.authors.isEmpty(), "the placeholder is the card's, not an author")
        assertEquals(false, byTitle.getValue("the-time-machine.pdf").detailsPending, "a PDF has no details to wait for")
    }

    @Test
    fun aBookWhoseDetailsAreKeptIsNotPending() = runTest {
        store.put("s1", "Books/persuasion.epub", "e1", BookFileDetails(FileBookInfo(title = "Persuasion", authors = listOf("Jane Austen")), null, null))
        val source = WebDavCatalogSource(client, store, { NetworkStatus.UNAVAILABLE }, { false }, backgroundScope)
        val book = books(source).getValue("Persuasion")
        assertEquals(false, book.detailsPending)
        assertEquals("Jane Austen", book.authorLine)
    }
}

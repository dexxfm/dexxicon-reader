package net.dexxicon.reader.core.serverapi.webdav

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.ResponseException
import io.ktor.client.request.HttpRequestData
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** issue #616 — the WebDAV client: PROPFIND answers, paths, ranges and conditional writes. */
class WebDavClientTest {

    // Nextcloud-style: d: prefix, absolute paths, the folder itself first, a 404 propstat.
    private val nextcloud = """<?xml version="1.0"?>
<d:multistatus xmlns:d="DAV:" xmlns:oc="http://owncloud.org/ns">
 <d:response><d:href>/remote.php/dav/files/reader/Books/</d:href>
  <d:propstat><d:prop><d:resourcetype><d:collection/></d:resourcetype><d:getetag>"f0"</d:getetag></d:prop><d:status>HTTP/1.1 200 OK</d:status></d:propstat>
 </d:response>
 <d:response><d:href>/remote.php/dav/files/reader/Books/Sci%20Fi/</d:href>
  <d:propstat><d:prop><d:resourcetype><d:collection/></d:resourcetype><d:getlastmodified>Tue, 03 Nov 2026 10:15:00 GMT</d:getlastmodified></d:prop><d:status>HTTP/1.1 200 OK</d:status></d:propstat>
  <d:propstat><d:prop><d:getcontentlength/></d:prop><d:status>HTTP/1.1 404 Not Found</d:status></d:propstat>
 </d:response>
 <d:response><d:href>/remote.php/dav/files/reader/Books/Caf%C3%A9%20Stories.epub</d:href>
  <d:propstat><d:prop><d:resourcetype/><d:getcontentlength>123456</d:getcontentlength><d:getetag>"abc"</d:getetag><d:getcontenttype>application/epub+zip; charset=binary</d:getcontenttype></d:prop><d:status>HTTP/1.1 200 OK</d:status></d:propstat>
 </d:response>
</d:multistatus>"""

    // Apache mod_dav-style: D: and lp1: prefixes, full URLs as hrefs.
    private val apache = """<?xml version="1.0" encoding="utf-8"?>
<D:multistatus xmlns:D="DAV:" xmlns:lp1="DAV:">
<D:response><D:href>http://nas.local/dav/</D:href><D:propstat><D:prop><lp1:resourcetype><D:collection/></lp1:resourcetype></D:prop><D:status>HTTP/1.1 200 OK</D:status></D:propstat></D:response>
<D:response><D:href>http://nas.local/dav/comic.cbz</D:href><D:propstat><D:prop><lp1:resourcetype/><lp1:getcontentlength>42</lp1:getcontentlength></D:prop><D:status>HTTP/1.1 200 OK</D:status></D:propstat></D:response>
</D:multistatus>"""

    private val requests = mutableListOf<HttpRequestData>()

    private fun client(handler: suspend (HttpRequestData) -> Triple<HttpStatusCode, ByteArray, Map<String, String>>) = WebDavClient(
        HttpClient(
            MockEngine { request ->
                requests += request
                val (status, body, headers) = handler(request)
                respond(body, status, headersOf(*headers.map { it.key to listOf(it.value) }.toTypedArray()))
            },
        ) { expectSuccess = true },
    )

    private fun ok(xml: String) = Triple(HttpStatusCode.MultiStatus, xml.encodeToByteArray(), mapOf(HttpHeaders.ContentType to "application/xml"))

    @Test
    fun listsAFolderWithoutItselfAndSendsDepthAndAuthorization() = runTest {
        val dav = client { ok(nextcloud) }
        val entries = dav.list("https://cloud.example.org/remote.php/dav/files/reader/Books/", "Basic abc")

        assertEquals(listOf("Sci Fi", "Café Stories.epub"), entries.map { it.name })
        val folder = entries[0]
        assertTrue(folder.isFolder)
        assertNull(folder.size, "a 404 propstat isn't read as a value")
        assertEquals(1793700900000L, folder.modifiedMillis)
        val book = entries[1]
        assertFalse(book.isFolder)
        assertEquals(123456L, book.size)
        assertEquals("\"abc\"", book.etag)
        assertEquals("application/epub+zip", book.contentType)
        assertEquals("https://cloud.example.org/remote.php/dav/files/reader/Books/Caf%C3%A9%20Stories.epub", book.url)

        val sent = requests.single()
        assertEquals("PROPFIND", sent.method.value)
        assertEquals("1", sent.headers["Depth"])
        assertEquals("Basic abc", sent.headers[HttpHeaders.Authorization])
    }

    @Test
    fun readsOtherPrefixesAndFullUrlHrefs() = runTest {
        val entries = client { ok(apache) }.list("http://nas.local/dav/")
        assertEquals(1, entries.size)
        assertEquals("comic.cbz", entries[0].name)
        assertEquals(42L, entries[0].size)
    }

    @Test
    fun aWebPageIsNotAWebDavFolder() = runTest {
        val dav = client { Triple(HttpStatusCode.OK, "<html><body>Hi</body></html>".encodeToByteArray(), mapOf(HttpHeaders.ContentType to "text/html")) }
        assertFailsWith<NotWebDavException> { dav.list("https://example.org/") }
    }

    @Test
    fun wrongPasswordThrowsAResponseException() = runTest {
        val dav = client { Triple(HttpStatusCode.Unauthorized, ByteArray(0), emptyMap()) }
        val e = assertFailsWith<ResponseException> { dav.list("https://example.org/dav/") }
        assertEquals(401, e.response.status.value)
    }

    @Test
    fun readRangeAsksForTheRangeAndCopesWithAWholeFile() = runTest {
        val file = ByteArray(1000) { (it % 251).toByte() }
        val partial = client { req ->
            val range = req.headers[HttpHeaders.Range]!!.removePrefix("bytes=").split('-').map { it.toInt() }
            Triple(HttpStatusCode.PartialContent, file.copyOfRange(range[0], range[1] + 1), emptyMap())
        }
        assertContentEquals(file.copyOfRange(100, 150), partial.readRange("https://h/b.epub", 100, 50))
        assertEquals("bytes=100-149", requests.last().headers[HttpHeaders.Range])

        val whole = client { Triple(HttpStatusCode.OK, file, emptyMap()) }
        assertContentEquals(file.copyOfRange(990, 1000), whole.readRange("https://h/b.epub", 990, 50), "cut at the end of the file")
        assertContentEquals(file.copyOfRange(10, 20), whole.readRange("https://h/b.epub", 10, 10))
    }

    @Test
    fun readFileIsNullWhenMissingAndKeepsTheEtag() = runTest {
        val dav = client { req ->
            if (req.url.encodedPath.endsWith("there.json")) Triple(HttpStatusCode.OK, "{}".encodeToByteArray(), mapOf(HttpHeaders.ETag to "\"e1\""))
            else Triple(HttpStatusCode.NotFound, ByteArray(0), emptyMap())
        }
        assertNull(dav.readFile("https://h/missing.json"))
        val file = dav.readFile("https://h/there.json")!!
        assertEquals("\"e1\"", file.etag)
        assertEquals("{}", file.bytes.decodeToString())
    }

    @Test
    fun writeFileIsConditionalAndReportsConflicts() = runTest {
        var status = HttpStatusCode.Created
        val dav = client { Triple(status, ByteArray(0), emptyMap()) }
        dav.writeFile("https://h/.b.epub.dexxicon.json", "{}".encodeToByteArray(), ifNoneMatch = true)
        assertEquals("PUT", requests.last().method.value)
        assertEquals("*", requests.last().headers[HttpHeaders.IfNoneMatch])

        dav.writeFile("https://h/.b.epub.dexxicon.json", "{}".encodeToByteArray(), ifMatch = "\"e1\"", ifNoneMatch = true)
        assertEquals("\"e1\"", requests.last().headers[HttpHeaders.IfMatch])
        assertNull(requests.last().headers[HttpHeaders.IfNoneMatch])

        status = HttpStatusCode.PreconditionFailed
        assertFailsWith<WebDavConflict> { dav.writeFile("https://h/x", ByteArray(1), ifMatch = "\"old\"") }
    }

    @Test
    fun pathsEncodeEachSegmentAndComeBack() {
        val base = "https://cloud.example.org/remote.php/dav/files/reader"
        assertEquals("$base/", WebDavPaths.url(base, ""))
        assertEquals("$base/Books/Sci%20Fi/", WebDavPaths.url("$base/", "Books/Sci Fi", folder = true))
        assertEquals("$base/A%26B/Caf%C3%A9%20%231.epub", WebDavPaths.url(base, "/A&B/Café #1.epub"))
        assertEquals("Books/Café Stories.epub", WebDavPaths.relative(base, "/remote.php/dav/files/reader/Books/Caf%c3%a9%20Stories.epub"))
        assertEquals("", WebDavPaths.relative(base, "$base/"))
        assertNull(WebDavPaths.relative(base, "/remote.php/dav/files/other/x.epub"))
        assertEquals("/dav/x", WebDavPaths.pathOf("http://nas.local/dav/x?y=1"))
        assertEquals("Sci Fi", WebDavPaths.name("Books/Sci Fi/"))
        assertEquals("Books", WebDavPaths.parent("Books/Sci Fi"))
        assertEquals("Books/Sci Fi", WebDavPaths.join("Books/", "/Sci Fi"))
        assertEquals("100% done", WebDavPaths.decode("100% done"), "a stray % is left alone")
    }

    @Test
    fun httpDates() {
        assertEquals(1793700900000L, HttpDate.parse("Tue, 03 Nov 2026 10:15:00 GMT"))
        assertEquals(1793700900000L, HttpDate.parse("Tuesday, 03-Nov-26 10:15:00 GMT"))
        assertNull(HttpDate.parse("yesterday"))
    }
}

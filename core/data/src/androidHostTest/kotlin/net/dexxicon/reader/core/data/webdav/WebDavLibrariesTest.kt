package net.dexxicon.reader.core.data.webdav

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.get
import io.ktor.http.HttpStatusCode
import java.util.Collections
import kotlinx.coroutines.test.runTest
import net.dexxicon.reader.core.model.ContentFormat
import net.dexxicon.reader.core.network.NetworkStatus
import net.dexxicon.reader.core.model.Server
import net.dexxicon.reader.core.model.ServerType
import net.dexxicon.reader.core.serverapi.webdav.NotWebDavException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** issue #616 — ticked folders as libraries, the Wi-Fi rule for details, and the connection test. */
class WebDavLibrariesTest {

    private fun server(vararg libraries: String) = Server(
        id = "s1",
        displayName = "Home files",
        baseUrl = "https://cloud.example.org/dav",
        type = ServerType.WEBDAV,
        libraryPaths = libraries.toList(),
    )

    @Test
    fun normalizeTidiesAndDropsFoldersInsideOthers() {
        assertEquals(
            listOf("Books", "Comics"),
            WebDavLibraries.normalize(listOf("/Books/", "Books/Sci Fi", "Comics", "Books", "Comics/")),
        )
        assertEquals(listOf("Booksellers", "Books"), WebDavLibraries.normalize(listOf("Booksellers", "Books")), "a shared prefix isn't nesting")
        assertEquals(listOf(""), WebDavLibraries.normalize(listOf("", "Books")), "the top folder holds everything")
    }

    @Test
    fun eachFolderIsALibraryNamedByItsFolder() {
        val s = server("Books", "Comics", "Kids/Books")
        val groups = WebDavLibraries.groups(s, mapOf("Comics" to 5))
        assertEquals(listOf("Books", "Comics", "Kids/Books"), groups.map { it.id })
        assertEquals(listOf("Books", "Comics", "Kids › Books"), groups.map { it.name }, "same names show their path")
        assertEquals(5, groups[1].bookCount)
        assertEquals("Home files", WebDavLibraries.groups(server("")).single().name)
    }

    @Test
    fun aBookBelongsToTheDeepestLibraryHoldingIt() {
        val s = server("Books", "Comics")
        assertEquals("Books", WebDavLibraries.libraryOf(s, "Books/Sci Fi/Dune.epub"))
        assertEquals("Comics", WebDavLibraries.libraryOf(s, "Comics/x.cbz"))
        assertNull(WebDavLibraries.libraryOf(s, "Music/a.mp3"))
    }

    @Test
    fun contentsLines() {
        assertEquals("38 folders, 412 books", WebDavLibraries.contentsLine(38, 412, 3))
        assertEquals("14 folders", WebDavLibraries.contentsLine(14, 0, 0))
        assertEquals("3 folders, 27 files", WebDavLibraries.contentsLine(3, 0, 27))
        assertEquals("1 folder · 1 book", WebDavLibraries.contentsLine(1, 1, 0, " · "))
        assertEquals("Empty", WebDavLibraries.contentsLine(0, 0, 0))
    }

    @Test
    fun formatsFromFileNames() {
        assertEquals(ContentFormat.EPUB, WebDavFormats.formatOf("Dune.EPUB"))
        assertEquals(ContentFormat.COMIC, WebDavFormats.formatOf("a.cbz"))
        assertEquals(ContentFormat.PDF, WebDavFormats.formatOf("a.pdf"))
        assertNull(WebDavFormats.formatOf("notes.txt"))
        assertTrue(WebDavFormats.isHidden(".Dune.epub.dexxicon.json"))
        assertTrue(WebDavFormats.isHidden("._Dune.epub"), "macOS's resource forks aren't books")
        assertEquals("Dune - Frank Herbert", WebDavFormats.titleFromFileName("Dune - Frank Herbert.epub"))
    }

    @Test
    fun detailsAreReadOnWifiAndOnMobileDataOnlyWhenAllowed() {
        assertTrue(WebDavDetailsRule.mayRead(NetworkStatus.UNMETERED, onMobileData = false))
        assertFalse(WebDavDetailsRule.mayRead(NetworkStatus.AVAILABLE, onMobileData = false))
        assertTrue(WebDavDetailsRule.mayRead(NetworkStatus.AVAILABLE, onMobileData = true))
        assertFalse(WebDavDetailsRule.mayRead(NetworkStatus.UNAVAILABLE, onMobileData = true))
    }

    @Test
    fun connectionTestTriesHttpsThenHttpAndSaysWhatWentWrong() = runTest {
        assertEquals(listOf("https://nas.local/dav", "http://nas.local/dav"), WebDavConnection.candidates(" nas.local/dav/ "))
        assertEquals(listOf("http://nas.local"), WebDavConnection.candidates("http://nas.local"))

        val tried: MutableList<String> = Collections.synchronizedList(mutableListOf())
        val ok = WebDavConnection.test("nas.local", null) { url, _ ->
            tried += url
            if (url.startsWith("https")) error("connection refused")
        }
        assertEquals(WebDavConnection.Result.Connected("http://nas.local"), ok)
        assertEquals(2, tried.size)

        val http = HttpClient(MockEngine { respond("", HttpStatusCode.Unauthorized) }) { expectSuccess = true }
        val denied = WebDavConnection.test("https://nas.local", "Basic x") { url, _ -> http.get(url) }
        assertIs<WebDavConnection.Result.Failed>(denied)
        assertEquals("The server didn't accept that username and password.", denied.message)

        val page = WebDavConnection.test("https://example.org", null) { _, _ -> throw NotWebDavException() }
        assertEquals(WebDavConnection.Result.Failed(WebDavConnection.NOT_WEBDAV), page)

        assertEquals("Basic cmVhZGVyOnNlY3JldA==", WebDavConnection.basicAuthorization("reader", "secret"))
        assertNull(WebDavConnection.basicAuthorization(" ", "x"))
    }

    @Test
    fun mobiAzw3AndFb2FilesAreBooks() {
        // issue #620 — opened converted to an EPUB.
        assertEquals(ContentFormat.MOBI, WebDavFormats.formatOf("Lamp.mobi"))
        assertEquals(ContentFormat.AZW3, WebDavFormats.formatOf("Lamp.AZW3"))
        assertEquals(ContentFormat.AZW3, WebDavFormats.formatOf("Lamp.azw"))
        assertEquals(ContentFormat.FB2, WebDavFormats.formatOf("Lamp.fb2"))
        assertEquals(ContentFormat.FB2, WebDavFormats.formatOf("Lamp.fb2.zip"))
        assertNull(WebDavFormats.formatOf("Lamp.zip"))
        assertNull(WebDavFormats.formatOf("Lamp.djvu"))
        assertEquals("Lamp", WebDavFormats.titleFromFileName("Lamp.fb2.zip"))
        assertEquals("application/fb2+zip", WebDavFormats.mediaType(ContentFormat.FB2, "Lamp.fb2.zip"))
        assertEquals(ContentFormat.FB2, ContentFormat.fromMediaType(WebDavFormats.mediaType(ContentFormat.FB2, "Lamp.fb2")))
        assertEquals(ContentFormat.MOBI, ContentFormat.fromMediaType(WebDavFormats.mediaType(ContentFormat.MOBI, "Lamp.mobi")))
    }
}

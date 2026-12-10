package net.dexxicon.reader.core.data.catalog

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.test.runTest
import net.dexxicon.reader.core.common.Outcome
import net.dexxicon.reader.core.data.webdav.AudioFixtures
import net.dexxicon.reader.core.data.webdav.WebDavDetailsStore
import net.dexxicon.reader.core.model.BookDetail
import net.dexxicon.reader.core.model.BookPage
import net.dexxicon.reader.core.model.BookSort
import net.dexxicon.reader.core.model.CatalogFolder
import net.dexxicon.reader.core.model.Chapter
import net.dexxicon.reader.core.model.ContentFormat
import net.dexxicon.reader.core.model.Server
import net.dexxicon.reader.core.model.ServerType
import net.dexxicon.reader.core.network.NetworkStatus
import net.dexxicon.reader.core.serverapi.webdav.WebDavClient
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** issue #642 — audiobooks in a WebDAV library: listed, browsed, and put together to play. */
class WebDavAudiobookCatalogTest {

    private val server = Server(id = "s1", displayName = "Files", baseUrl = "http://nas.local/dav", type = ServerType.WEBDAV, libraryPaths = listOf("Audio"))

    // Two parts of one book (10 s and 5 s at 128 kbps), each tagged with the book's album.
    private val part1 = AudioFixtures.id3(AudioFixtures.id3Text("TALB", "The Long Road"), AudioFixtures.id3Text("TPE1", "Ada Fenwick"), AudioFixtures.id3Text("TIT2", "Departure")) +
        AudioFixtures.mp3Audio(160_000)
    private val part2 = AudioFixtures.id3(AudioFixtures.id3Text("TALB", "The Long Road"), AudioFixtures.id3Text("TIT2", "Arrival")) +
        AudioFixtures.mp3Audio(80_000)
    private val single = AudioFixtures.id3(AudioFixtures.id3Text("TIT2", "Night Ferry")) + AudioFixtures.mp3Audio(16_000)

    private val files = mapOf(
        "/dav/Audio/The%20Long%20Road/01.mp3" to part1,
        "/dav/Audio/The%20Long%20Road/02.mp3" to part2,
        "/dav/Audio/Night%20Ferry.mp3" to single,
        "/dav/Audio/Loose%20Talk.mp3" to single,
    )

    private fun response(href: String, folder: Boolean, size: Int? = null, etag: String? = null) =
        "<d:response><d:href>$href</d:href><d:propstat><d:prop>" +
            (if (folder) "<d:resourcetype><d:collection/></d:resourcetype>" else "<d:resourcetype/>") +
            (size?.let { "<d:getcontentlength>$it</d:getcontentlength>" } ?: "") +
            (etag?.let { "<d:getetag>\"$it\"</d:getetag>" } ?: "") +
            "</d:prop><d:status>HTTP/1.1 200 OK</d:status></d:propstat></d:response>"

    private fun multistatus(vararg responses: String) = "<?xml version=\"1.0\"?><d:multistatus xmlns:d=\"DAV:\">${responses.joinToString("")}</d:multistatus>"

    private val listings = mapOf(
        "/dav/Audio" to multistatus(
            response("/dav/Audio/", true),
            response("/dav/Audio/The%20Long%20Road/", true),
            response("/dav/Audio/Night%20Ferry.mp3", false, single.size, "n1"),
            response("/dav/Audio/Loose%20Talk.mp3", false, single.size, "n2"),
        ),
        "/dav/Audio/The%20Long%20Road" to multistatus(
            response("/dav/Audio/The%20Long%20Road/", true),
            response("/dav/Audio/The%20Long%20Road/01.mp3", false, part1.size, "p1"),
            response("/dav/Audio/The%20Long%20Road/02.mp3", false, part2.size, "p2"),
        ),
    )

    private val ranges = mutableListOf<String>()

    private val client = WebDavClient(
        HttpClient(
            MockEngine { request ->
                val path = request.url.encodedPath
                when {
                    request.method.value == "PROPFIND" && listings.containsKey(path.trimEnd('/')) ->
                        respond(listings.getValue(path.trimEnd('/')), HttpStatusCode.MultiStatus, headersOf(HttpHeaders.ContentType, "application/xml"))
                    request.method.value == "GET" && files.containsKey(path) -> {
                        val bytes = files.getValue(path)
                        val range = request.headers[HttpHeaders.Range]!!.removePrefix("bytes=").split('-').map { it.toLong() }
                        ranges += path
                        val end = minOf(range[1], bytes.size - 1L)
                        respond(bytes.copyOfRange(range[0].toInt(), end.toInt() + 1), HttpStatusCode.PartialContent)
                    }
                    else -> respond("", HttpStatusCode.NotFound)
                }
            },
        ) { expectSuccess = true },
    )

    private val store = WebDavDetailsStore(Files.createTempDirectory("webdav-audio").toString())

    @Test
    fun aFolderOfPartsIsOneAudiobookAndLooseFilesInTheLibraryAreTheirOwn() = runTest {
        val source = WebDavCatalogSource(client, store, { NetworkStatus.AVAILABLE }, { false }, backgroundScope)
        val page = assertIs<Outcome.Success<BookPage>>(source.books(server, null, null, BookSort.TITLE, 0, 50, null, null)).value
        val byId = page.books.associateBy { it.id }
        assertEquals(setOf("Audio/The Long Road", "Audio/Night Ferry.mp3", "Audio/Loose Talk.mp3"), byId.keys)
        val folderBook = byId.getValue("Audio/The Long Road")
        assertEquals(ContentFormat.AUDIOBOOK, folderBook.format)
        assertEquals("The Long Road", folderBook.title, "the folder's name until its tags are read")
        assertTrue(folderBook.detailsPending, "off Wi-Fi, tags wait")
        assertTrue(ranges.isEmpty(), "nothing read off Wi-Fi while listing")
    }

    @Test
    fun onWifiTheFirstFilesTagsNameTheBook() = runTest {
        val source = WebDavCatalogSource(client, store, { NetworkStatus.UNMETERED }, { false }, backgroundScope)
        val page = assertIs<Outcome.Success<BookPage>>(source.books(server, null, null, BookSort.TITLE, 0, 50, null, null)).value
        val book = page.books.first { it.id == "Audio/The Long Road" }
        assertEquals("The Long Road", book.title)
        assertEquals("Ada Fenwick", book.authorLine)
        assertEquals(false, book.detailsPending)
        assertEquals("Night Ferry", page.books.first { it.id == "Audio/Night Ferry.mp3" }.title)
        assertTrue(ranges.none { it.endsWith("02.mp3") }, "only a folder book's first file is read while listing")
    }

    @Test
    fun foldersShowsTheAudiobookFolderAsABookNotAFolder() = runTest {
        val source = WebDavCatalogSource(client, store, { NetworkStatus.AVAILABLE }, { false }, backgroundScope)
        val folder = assertIs<Outcome.Success<CatalogFolder>>(source.folder(server, "dir:Audio")).value
        assertTrue(folder.folders.isEmpty(), "The Long Road has no folders of its own to browse")
        assertEquals(
            setOf("Audio/The Long Road", "Audio/Night Ferry.mp3", "Audio/Loose Talk.mp3"),
            folder.books.books.map { it.id }.toSet(),
        )
    }

    @Test
    fun theDetailPutsTheFilesTogetherEvenOffWifi() = runTest {
        val source = WebDavCatalogSource(client, store, { NetworkStatus.AVAILABLE }, { false }, backgroundScope)
        val detail = assertIs<Outcome.Success<BookDetail>>(source.detail(server, "Audio/The Long Road")).value
        val audio = detail.audio!!
        assertEquals(15_000L, audio.durationMs)
        assertEquals(listOf(0L, 10_000L), audio.tracks.map { it.startMs })
        assertEquals("http://nas.local/dav/Audio/The%20Long%20Road/01.mp3", audio.tracks.first().url)
        assertEquals(listOf(Chapter("Departure", 0), Chapter("Arrival", 10_000)), audio.chapters)
        assertEquals(detail.acquisitions.single().href, audio.tracks.first().url)
        assertEquals(ContentFormat.AUDIOBOOK, detail.summary.format)
        assertEquals("The Long Road", detail.summary.title)
        assertEquals(("Files" to "2"), detail.extraDetails[1])
    }

    @Test
    fun aSingleFileIsItsOwnAcquisition() = runTest {
        val source = WebDavCatalogSource(client, store, { NetworkStatus.UNMETERED }, { false }, backgroundScope)
        val detail = assertIs<Outcome.Success<BookDetail>>(source.detail(server, "Audio/Night Ferry.mp3")).value
        assertEquals(1_000L, detail.audio!!.durationMs)
        assertTrue(detail.audio!!.tracks.isEmpty())
        assertEquals("http://nas.local/dav/Audio/Night%20Ferry.mp3", detail.acquisitions.single().href)
        assertEquals("audio/mpeg", detail.acquisitions.single().mediaType)
        assertEquals("Night Ferry", detail.summary.title)
    }
}

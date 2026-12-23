package net.dexxicon.reader.core.data.catalog

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import java.util.Collections
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import net.dexxicon.reader.core.common.DexxiconError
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

    // A folder of two files from different albums: one book until their tags are read.
    private fun tagged(album: String, title: String, track: Int? = null, seconds: Int = 5) = AudioFixtures.id3(
        *listOfNotNull(AudioFixtures.id3Text("TALB", album), AudioFixtures.id3Text("TIT2", title), track?.let { AudioFixtures.id3Text("TRCK", "$it") }).toTypedArray(),
    ) + AudioFixtures.mp3Audio(16_000 * seconds)
    private val gulls = tagged("Harbor Songs", "Gulls")
    private val rails = tagged("Night Trains", "Rails")

    // A book on two discs, each disc folder numbering its tracks from 1.
    private val shore = tagged("Glass Coast (Disc 1)", "Shore", track = 1)
    private val tide = tagged("Glass Coast (Disc 1)", "Tide", track = 2)
    private val cliff = tagged("Glass Coast (Disc 2)", "Cliff", track = 1, seconds = 2)

    // Part folders: two separate books of a series (each its own album), and one book in two parts.
    private val dawn1 = tagged("Saga Part 1: Dawn", "Dawn 1")
    private val dawn2 = tagged("Saga Part 1: Dawn", "Dawn 2")
    private val dusk1 = tagged("Saga Part 2: Dusk", "Dusk 1")
    private val dusk2 = tagged("Saga Part 2: Dusk", "Dusk 2")
    private val ferry1 = tagged("Ferry", "Outbound")
    private val ferry2 = tagged("Ferry", "Homebound")
    private val series = server.copy(id = "s2", libraryPaths = listOf("Series"))

    private val files = mapOf(
        "/dav/Audio/The%20Long%20Road/01.mp3" to part1,
        "/dav/Audio/The%20Long%20Road/02.mp3" to part2,
        "/dav/Audio/Night%20Ferry.mp3" to single,
        "/dav/Audio/Loose%20Talk.mp3" to single,
        "/dav/Audio/Mixed/a.mp3" to gulls,
        "/dav/Audio/Mixed/b.mp3" to rails,
        "/dav/Audio/Glass%20Coast/CD1/01.mp3" to shore,
        "/dav/Audio/Glass%20Coast/CD1/02.mp3" to tide,
        "/dav/Audio/Glass%20Coast/CD2/01.mp3" to cliff,
        "/dav/Series/Saga/Part%201/1.mp3" to dawn1,
        "/dav/Series/Saga/Part%201/2.mp3" to dawn2,
        "/dav/Series/Saga/Part%202/1.mp3" to dusk1,
        "/dav/Series/Saga/Part%202/2.mp3" to dusk2,
        "/dav/Series/Ferry/Part%20One/1.mp3" to ferry1,
        "/dav/Series/Ferry/Part%20Two/1.mp3" to ferry2,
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
            response("/dav/Audio/Mixed/", true),
            response("/dav/Audio/Glass%20Coast/", true),
        ),
        "/dav/Audio/Mixed" to multistatus(
            response("/dav/Audio/Mixed/", true),
            response("/dav/Audio/Mixed/a.mp3", false, gulls.size, "m1"),
            response("/dav/Audio/Mixed/b.mp3", false, rails.size, "m2"),
        ),
        "/dav/Audio/Glass%20Coast" to multistatus(
            response("/dav/Audio/Glass%20Coast/", true),
            response("/dav/Audio/Glass%20Coast/CD1/", true),
            response("/dav/Audio/Glass%20Coast/CD2/", true),
        ),
        "/dav/Audio/Glass%20Coast/CD1" to multistatus(
            response("/dav/Audio/Glass%20Coast/CD1/", true),
            response("/dav/Audio/Glass%20Coast/CD1/01.mp3", false, shore.size, "g1"),
            response("/dav/Audio/Glass%20Coast/CD1/02.mp3", false, tide.size, "g2"),
        ),
        "/dav/Series" to multistatus(
            response("/dav/Series/", true),
            response("/dav/Series/Saga/", true),
            response("/dav/Series/Ferry/", true),
        ),
        "/dav/Series/Saga" to multistatus(
            response("/dav/Series/Saga/", true),
            response("/dav/Series/Saga/Part%201/", true),
            response("/dav/Series/Saga/Part%202/", true),
        ),
        "/dav/Series/Saga/Part%201" to multistatus(
            response("/dav/Series/Saga/Part%201/", true),
            response("/dav/Series/Saga/Part%201/1.mp3", false, dawn1.size, "d1"),
            response("/dav/Series/Saga/Part%201/2.mp3", false, dawn2.size, "d2"),
        ),
        "/dav/Series/Saga/Part%202" to multistatus(
            response("/dav/Series/Saga/Part%202/", true),
            response("/dav/Series/Saga/Part%202/1.mp3", false, dusk1.size, "k1"),
            response("/dav/Series/Saga/Part%202/2.mp3", false, dusk2.size, "k2"),
        ),
        "/dav/Series/Ferry" to multistatus(
            response("/dav/Series/Ferry/", true),
            response("/dav/Series/Ferry/Part%20One/", true),
            response("/dav/Series/Ferry/Part%20Two/", true),
        ),
        "/dav/Series/Ferry/Part%20One" to multistatus(
            response("/dav/Series/Ferry/Part%20One/", true),
            response("/dav/Series/Ferry/Part%20One/1.mp3", false, ferry1.size, "f1"),
        ),
        "/dav/Series/Ferry/Part%20Two" to multistatus(
            response("/dav/Series/Ferry/Part%20Two/", true),
            response("/dav/Series/Ferry/Part%20Two/1.mp3", false, ferry2.size, "f2"),
        ),
        "/dav/Audio/Glass%20Coast/CD2" to multistatus(
            response("/dav/Audio/Glass%20Coast/CD2/", true),
            response("/dav/Audio/Glass%20Coast/CD2/01.mp3", false, cliff.size, "g3"),
        ),
        "/dav/Audio/The%20Long%20Road" to multistatus(
            response("/dav/Audio/The%20Long%20Road/", true),
            response("/dav/Audio/The%20Long%20Road/01.mp3", false, part1.size, "p1"),
            response("/dav/Audio/The%20Long%20Road/02.mp3", false, part2.size, "p2"),
        ),
    )

    private val ranges: MutableList<String> = Collections.synchronizedList(mutableListOf())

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
        assertEquals(setOf("Audio/The Long Road", "Audio/Night Ferry.mp3", "Audio/Loose Talk.mp3", "Audio/Mixed", "Audio/Glass Coast"), byId.keys)
        val folderBook = byId.getValue("Audio/The Long Road")
        assertEquals(ContentFormat.AUDIOBOOK, folderBook.format)
        assertEquals("The Long Road", folderBook.title, "the folder's name until its tags are read")
        assertTrue(folderBook.detailsPending, "off Wi-Fi, tags wait")
        assertTrue(ranges.isEmpty(), "nothing read off Wi-Fi while listing")
    }

    @Test
    fun onWifiTheFirstFilesTagsNameTheBook() = runTest {
        val source = WebDavCatalogSource(client, store, { NetworkStatus.UNMETERED }, { false }, backgroundScope)
        val page = assertIs<Outcome.Success<BookPage>>(onRealClock { source.books(server, null, null, BookSort.TITLE, 0, 50, null, null) }).value
        val book = page.books.first { it.id == "Audio/The Long Road" }
        assertEquals("The Long Road", book.title)
        assertEquals("Ada Fenwick", book.authorLine)
        assertEquals(false, book.detailsPending)
        assertEquals("Night Ferry", page.books.first { it.id == "Audio/Night Ferry.mp3" }.title)
        assertTrue(ranges.any { it.endsWith("Long%20Road/02.mp3") }, "a folder book's other files are read too, for the album check")
    }

    @Test
    fun foldersShowsTheAudiobookFolderAsABookNotAFolder() = runTest {
        val source = WebDavCatalogSource(client, store, { NetworkStatus.AVAILABLE }, { false }, backgroundScope)
        val folder = assertIs<Outcome.Success<CatalogFolder>>(source.folder(server, "dir:Audio")).value
        assertTrue(folder.folders.isEmpty(), "no folders of their own to browse but disc folders")
        assertEquals(
            setOf("Audio/The Long Road", "Audio/Night Ferry.mp3", "Audio/Loose Talk.mp3", "Audio/Mixed", "Audio/Glass Coast"),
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

    @Test
    fun discFoldersAreOneBookNamedByItsAlbumWithItsIdTheParentFolder() = runTest {
        val source = WebDavCatalogSource(client, store, { NetworkStatus.UNMETERED }, { false }, backgroundScope)
        val page = assertIs<Outcome.Success<BookPage>>(onRealClock { source.books(server, null, null, BookSort.TITLE, 0, 50, null, null) }).value
        val book = page.books.single { it.id.startsWith("Audio/Glass Coast") }
        assertEquals("Audio/Glass Coast", book.id, "the disc folders aren't books of their own")
        assertEquals("Glass Coast", book.title, "the album without its disc number")
        val detail = assertIs<Outcome.Success<BookDetail>>(source.detail(server, "Audio/Glass Coast")).value
        val audio = detail.audio!!
        assertEquals(
            listOf("CD1/01.mp3", "CD1/02.mp3", "CD2/01.mp3").map { "http://nas.local/dav/Audio/Glass%20Coast/$it" },
            audio.tracks.map { it.url },
        )
        assertEquals(listOf(Chapter("Shore", 0), Chapter("Tide", 5_000), Chapter("Cliff", 10_000)), audio.chapters)
        assertEquals(12_000L, audio.durationMs)
        assertEquals("Folder" to "Audio/Glass Coast", detail.extraDetails.first())
    }

    @Test
    fun filesFromTwoAlbumsAreOneBookUntilReadThenEachTheirOwn() = runTest {
        // Off Wi-Fi nothing is read: the folder rule alone makes one book.
        val offWifi = WebDavCatalogSource(client, store, { NetworkStatus.AVAILABLE }, { false }, backgroundScope)
        val before = assertIs<Outcome.Success<BookPage>>(offWifi.books(server, null, null, BookSort.TITLE, 0, 50, null, null)).value
        assertTrue(before.books.any { it.id == "Audio/Mixed" })
        // Opening it reads its files (allowed off Wi-Fi), finds two albums, and won't play it as one.
        val failure = assertIs<Outcome.Failure>(offWifi.detail(server, "Audio/Mixed"))
        assertIs<DexxiconError.NotFound>(failure.error)
        // Listed again, each file is its own book, named by its tags.
        val after = assertIs<Outcome.Success<BookPage>>(offWifi.books(server, null, null, BookSort.TITLE, 0, 50, null, null)).value
        val ids = after.books.map { it.id }
        assertTrue("Audio/Mixed" !in ids)
        assertTrue("Audio/Mixed/a.mp3" in ids && "Audio/Mixed/b.mp3" in ids)
        val folder = assertIs<Outcome.Success<CatalogFolder>>(offWifi.folder(server, "dir:Audio")).value
        assertEquals(listOf("dir:Audio/Mixed"), folder.folders.map { it.url }, "a folder of separate books is browsed as a folder")
    }

    @Test
    fun onWifiTheListingReadsEveryFileAndSplitsDifferentAlbums() = runTest {
        val source = WebDavCatalogSource(client, store, { NetworkStatus.UNMETERED }, { false }, backgroundScope)
        onRealClock { source.books(server, null, null, BookSort.TITLE, 0, 50, null, null) }
        val again = assertIs<Outcome.Success<BookPage>>(onRealClock { source.books(server, null, null, BookSort.TITLE, 0, 50, null, null) }).value
        val titles = again.books.associate { it.id to it.title }
        assertEquals("Gulls", titles["Audio/Mixed/a.mp3"])
        assertEquals("Rails", titles["Audio/Mixed/b.mp3"])
        assertEquals("The Long Road", titles["Audio/The Long Road"], "files of one album stay one book")
    }

    @Test
    fun partFoldersOfOneAlbumAreOneBookAndPartsWithTheirOwnAlbumsSplit() = runTest {
        val source = WebDavCatalogSource(client, store, { NetworkStatus.UNMETERED }, { false }, backgroundScope)
        val first = assertIs<Outcome.Success<BookPage>>(onRealClock { source.books(series, null, null, BookSort.TITLE, 0, 50, null, null) }).value
        assertEquals(setOf("Series/Saga", "Series/Ferry"), first.books.map { it.id }.toSet(), "the folder rule alone, before the tags")
        val again = assertIs<Outcome.Success<BookPage>>(onRealClock { source.books(series, null, null, BookSort.TITLE, 0, 50, null, null) }).value
        val titles = again.books.associate { it.id to it.title }
        assertEquals(
            mapOf("Series/Saga/Part 1" to "Saga Part 1: Dawn", "Series/Saga/Part 2" to "Saga Part 2: Dusk", "Series/Ferry" to "Ferry"),
            titles,
            "each Saga part has its own album, so each is a book; Ferry's parts share one",
        )
        val ferry = assertIs<Outcome.Success<BookDetail>>(source.detail(series, "Series/Ferry")).value.audio!!
        assertEquals(listOf(Chapter("Outbound", 0), Chapter("Homebound", 5_000)), ferry.chapters)
    }

    /**
     * issue #676 — runs a Wi-Fi listing on the real clock. The mock engine answers on real IO
     * threads, while runTest's clock is virtual: idle while waiting for them, it jumped past the
     * listing's 6 s details wait, so the page sometimes came back before the tags were read.
     */
    private suspend fun <T> onRealClock(block: suspend () -> T): T = withContext(Dispatchers.Default) { block() }
}

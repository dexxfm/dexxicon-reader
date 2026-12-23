package net.dexxicon.reader.core.data.catalog

import com.google.common.truth.Truth.assertThat
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.request.HttpRequestData
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import io.ktor.serialization.kotlinx.json.json
import java.util.Collections
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import net.dexxicon.reader.core.common.DexxiconError
import net.dexxicon.reader.core.common.Outcome
import net.dexxicon.reader.core.data.pairing.AudiobookHalf
import net.dexxicon.reader.core.model.BookDetail
import net.dexxicon.reader.core.model.BookSort
import net.dexxicon.reader.core.model.ContentFormat
import net.dexxicon.reader.core.model.ReadingStatus
import net.dexxicon.reader.core.model.Server
import net.dexxicon.reader.core.model.ServerType
import net.dexxicon.reader.core.serverapi.browse.AudiobookshelfBrowseApi
import org.junit.Test

/**
 * issue #873 — an Audiobookshelf item holding an audiobook (an M4B) and an ebook (an EPUB) is
 * listed as its ebook and its audiobook half, as a merged BookOrbit book is (issue #755). Shapes
 * as the server sends them: `numTracks`/`ebookFormat` in lists, `tracks`/`ebookFile` in detail.
 */
class AudiobookshelfMergedItemsTest {

    private val server = Server(id = "a", displayName = "ABS", baseUrl = "https://abs.test", type = ServerType.AUDIOBOOKSHELF)
    private val requests: MutableList<HttpRequestData> = Collections.synchronizedList(mutableListOf())
    private val merged = mutableListOf<List<String>>()

    private fun source(routes: Map<String, String>): AudiobookshelfCatalogSource {
        val engine = MockEngine { request ->
            requests += request
            val body = routes[request.url.encodedPath]
            respond(
                body ?: "Not Found",
                if (body != null) HttpStatusCode.OK else HttpStatusCode.NotFound,
                headersOf(HttpHeaders.ContentType, "application/json"),
            )
        }
        val client = HttpClient(engine) {
            expectSuccess = true
            install(ContentNegotiation) { json(Json { ignoreUnknownKeys = true; isLenient = true; explicitNulls = false }) }
        }
        return AudiobookshelfCatalogSource(AudiobookshelfBrowseApi(client)) { serverId, ids ->
            assertThat(serverId).isEqualTo("a")
            merged += ids
        }
    }

    /** The list ("minified") shape. */
    private fun listItem(id: String, title: String, tracks: Int, ebook: String? = null) = """
        {"id":"$id","libraryId":"lib1","mediaType":"book","addedAt":10,
         "media":{"numTracks":$tracks,"ebookFormat":${ebook?.let { "\"$it\"" } ?: "null"},"duration":120.5,
           "metadata":{"title":"$title","authorName":"Brandon Sanderson"}}}"""

    private fun page(vararg items: String) =
        """{"results":[${items.joinToString(",")}],"total":${items.size},"limit":20,"page":0}"""

    private val m4b = """{"ino":"7","index":1,"startOffset":0,"duration":5400.0,"contentUrl":"/api/items/li1/file/7",
        "mimeType":"audio/mp4","metadata":{"filename":"Wind and Truth.m4b","ext":".m4b","size":900}}"""

    private val epub = """{"ino":"8","ebookFormat":"epub","metadata":{"filename":"Wind and Truth.epub","ext":".epub","size":42}}"""

    /** The detail ("expanded") shape. */
    private fun detail(tracks: String = m4b, ebook: String = epub, progress: String = "null") = """
        {"id":"li1","libraryId":"lib1","mediaType":"book",
         "media":{"duration":5400.0,"tracks":[$tracks],"chapters":[{"title":"Prologue","start":0},{"title":"One","start":600}],
           "ebookFile":$ebook,
           "metadata":{"title":"Wind and Truth","authors":[{"id":"a1","name":"Brandon Sanderson"}],"narrators":["Kate Reading"]}},
         "userMediaProgress":$progress}"""

    private suspend fun AudiobookshelfCatalogSource.open(id: String) = (detail(server, id) as Outcome.Success<BookDetail>).value

    @Test
    fun anItemWithBothIsListedAsItsEbookAndItsAudiobook() = runTest {
        val source = source(
            mapOf(
                "/api/libraries/lib1/items" to page(
                    listItem("li1", "Wind and Truth", tracks = 1, ebook = "epub"),
                    listItem("li2", "The Brothers' War", tracks = 0, ebook = "epub"),
                    listItem("li3", "Audio Only", tracks = 1),
                ),
            ),
        )

        val books = (source.books(server, "lib1", null, BookSort.RECENT, 0, 20, null) as Outcome.Success).value.books

        assertThat(books.map { it.id to it.format }).containsExactly(
            "li1" to ContentFormat.EPUB,
            AudiobookHalf.idOf("li1") to ContentFormat.AUDIOBOOK,
            "li2" to ContentFormat.EPUB,
            "li3" to ContentFormat.AUDIOBOOK,
        ).inOrder()
        // Both halves show the item's one cover.
        assertThat(books[1].coverUrl).isEqualTo("https://abs.test/api/items/li1/cover")
        assertThat(merged).containsExactly(listOf("li1"))
    }

    @Test
    fun anAudiobookWithAnEbookTheAppCannotOpenStaysOneAudiobook() = runTest {
        val source = source(mapOf("/api/libraries/lib1/items" to page(listItem("li1", "Odd", tracks = 1, ebook = "djvu"))))

        val books = (source.books(server, "lib1", null, BookSort.RECENT, 0, 20, null) as Outcome.Success).value.books

        assertThat(books.map { it.id to it.format }).containsExactly("li1" to ContentFormat.AUDIOBOOK)
        assertThat(merged).isEmpty()
    }

    @Test
    fun theItemsOwnIdOpensItsEbookFromTheEbookRoute() = runTest {
        val book = source(
            mapOf("/api/items/li1" to detail(progress = """{"currentTime":600,"ebookProgress":0.3,"isFinished":false}""")),
        ).open("li1")

        assertThat(book.summary.id).isEqualTo("li1")
        assertThat(book.summary.format).isEqualTo(ContentFormat.EPUB)
        assertThat(book.primaryAcquisition!!.href).isEqualTo("https://abs.test/api/items/li1/ebook")
        assertThat(book.acquisitions.map { it.format }).containsExactly(ContentFormat.EPUB)
        assertThat(book.audio).isNull()
        assertThat(book.fileExtension).isEqualTo("epub")
        assertThat(book.fileSizeBytes).isEqualTo(42L)
        assertThat(book.readingStatus).isEqualTo(ReadingStatus.READING)
        assertThat(merged).containsExactly(listOf("li1"))
    }

    @Test
    fun theAudiobookHalfOpensTheItemsAudiobook() = runTest {
        val book = source(mapOf("/api/items/li1" to detail(progress = """{"ebookProgress":0.3}"""))).open(AudiobookHalf.idOf("li1"))

        // The server is asked for the item itself.
        assertThat(requests.single().url.encodedPath).isEqualTo("/api/items/li1")
        assertThat(book.summary.id).isEqualTo(AudiobookHalf.idOf("li1"))
        assertThat(book.summary.format).isEqualTo(ContentFormat.AUDIOBOOK)
        assertThat(book.summary.coverUrl).isEqualTo("https://abs.test/api/items/li1/cover")
        assertThat(book.primaryAcquisition!!.href).isEqualTo("https://abs.test/api/items/li1/file/7")
        assertThat(book.audio!!.durationMs).isEqualTo(5_400_000L)
        assertThat(book.audio!!.chapters.map { it.title }).containsExactly("Prologue", "One").inOrder()
        assertThat(book.fileExtension).isEqualTo("m4b")
        assertThat(book.narrators).containsExactly("Kate Reading")
        // Read, not listened to: the audiobook is still unread.
        assertThat(book.readingStatus).isEqualTo(ReadingStatus.UNREAD)
    }

    @Test
    fun anAudiobookHalfWhoseEbookIsGoneIsNoLongerThere() = runTest {
        val result = source(mapOf("/api/items/li1" to detail(ebook = "null"))).detail(server, AudiobookHalf.idOf("li1"))

        assertThat((result as Outcome.Failure).error).isInstanceOf(DexxiconError.NotFound::class.java)
    }

    @Test
    fun anAudiobookOnlyItemIsStillTheAudiobookUnderItsOwnId() = runTest {
        val book = source(mapOf("/api/items/li1" to detail(ebook = "null"))).open("li1")

        assertThat(book.summary.format).isEqualTo(ContentFormat.AUDIOBOOK)
        assertThat(book.primaryAcquisition!!.href).isEqualTo("https://abs.test/api/items/li1/file/7")
        assertThat(merged).isEmpty()
    }

    @Test
    fun eachHalfGoesByItsOwnPlaceForItsStatus() = runTest {
        val source = source(
            mapOf(
                "/api/libraries/lib1/items" to page(
                    listItem("li1", "Listened", tracks = 1, ebook = "epub"),
                    listItem("li2", "Read", tracks = 1, ebook = "epub"),
                ),
                "/api/me" to """{"mediaProgress":[{"libraryItemId":"li1","currentTime":30},
                    {"libraryItemId":"li2","ebookProgress":0.5}]}""",
            ),
        )

        val books = (source.books(server, "lib1", null, BookSort.RECENT, 0, 20, null, unreadOnly = true) as Outcome.Success).value.books

        assertThat(books.map { it.id to it.readingStatus }).containsExactly(
            "li1" to ReadingStatus.UNREAD,
            AudiobookHalf.idOf("li1") to ReadingStatus.READING,
            "li2" to ReadingStatus.READING,
            AudiobookHalf.idOf("li2") to ReadingStatus.UNREAD,
        ).inOrder()
    }

    @Test
    fun continueListsGiveEachHalfThatHasAPlace() = runTest {
        val source = source(
            mapOf(
                "/api/me/items-in-progress" to """{"libraryItems":[
                    ${listItem("li1", "Both", tracks = 1, ebook = "epub")},
                    ${listItem("li2", "Listened", tracks = 1, ebook = "epub")}]}""",
                "/api/me" to """{"mediaProgress":[
                    {"libraryItemId":"li1","currentTime":30,"progress":0.1,"ebookProgress":0.4},
                    {"libraryItemId":"li2","currentTime":60,"progress":0.2}]}""",
            ),
        )

        val found = source.inProgress(server).map { (book, _) -> book.id to book.format }

        assertThat(found).containsExactly(
            "li1" to ContentFormat.EPUB,
            AudiobookHalf.idOf("li1") to ContentFormat.AUDIOBOOK,
            AudiobookHalf.idOf("li2") to ContentFormat.AUDIOBOOK,
        ).inOrder()
    }

    @Test
    fun searchListsBothHalvesSoTheEbookFindsItsAudiobook() = runTest {
        val source = source(
            mapOf(
                "/api/libraries" to """{"libraries":[{"id":"lib1","name":"Books","mediaType":"book"}]}""",
                "/api/libraries/lib1/search" to """{"book":[{"libraryItem":${detail()}}],"series":[]}""",
            ),
        )

        val found = (source.books(server, null, "wind", BookSort.TITLE, 0, 20, null) as Outcome.Success).value.books

        assertThat(found.map { it.id }).containsExactly("li1", AudiobookHalf.idOf("li1"))
    }
}

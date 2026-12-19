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
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import net.dexxicon.reader.core.common.DexxiconError
import net.dexxicon.reader.core.common.Outcome
import net.dexxicon.reader.core.model.BookDetail
import net.dexxicon.reader.core.model.BookGroup
import net.dexxicon.reader.core.model.BookGroupKind
import net.dexxicon.reader.core.model.BookPage
import net.dexxicon.reader.core.model.BookSort
import net.dexxicon.reader.core.model.ContentFormat
import net.dexxicon.reader.core.model.ReadingStatus
import net.dexxicon.reader.core.model.Server
import net.dexxicon.reader.core.model.ServerType
import net.dexxicon.reader.core.serverapi.browse.AudiobookshelfBrowseApi
import org.junit.Test

/** issue #352 — Audiobookshelf's REST API, mocked with the shapes of its source at v2.38.0. */
class AudiobookshelfCatalogSourceTest {

    private val server = Server(id = "a", displayName = "ABS", baseUrl = "https://abs.test", type = ServerType.AUDIOBOOKSHELF)
    private val requests = mutableListOf<HttpRequestData>()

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
        return AudiobookshelfCatalogSource(AudiobookshelfBrowseApi(client))
    }

    private val libraries = """{"libraries":[
        {"id":"lib1","name":"Audiobooks","mediaType":"book"},
        {"id":"pods","name":"Podcasts","mediaType":"podcast"}]}"""

    private fun listItem(id: String, title: String, tracks: Int, ebook: String? = null, series: String = "") = """
        {"id":"$id","libraryId":"lib1","mediaType":"book","addedAt":10,
         "media":{"numTracks":$tracks,"ebookFormat":${ebook?.let { "\"$it\"" } ?: "null"},"duration":120.5,
           "metadata":{"title":"$title","authorName":"Brandon Sanderson, Someone Else","seriesName":"$series"}}}"""

    private fun page(vararg items: String, total: Int = items.size) =
        """{"results":[${items.joinToString(",")}],"total":$total,"limit":20,"page":0}"""

    private fun track(n: Int, start: Double, length: Double, ext: String = ".mp3") = """
        {"ino":"$n","index":$n,"startOffset":$start,"duration":$length,"contentUrl":"/api/items/i1/file/$n",
         "mimeType":"audio/mpeg","metadata":{"filename":"0$n Part$ext","ext":"$ext","size":100}}"""

    private fun detail(tracks: String, chapters: String = "", ebook: String = "null", progress: String = "null") = """
        {"id":"i1","libraryId":"lib1","mediaType":"book",
         "media":{"duration":90.0,"tracks":[$tracks],"chapters":[$chapters],"ebookFile":$ebook,
           "metadata":{"title":"The Final Empire","authors":[{"id":"a1","name":"Brandon Sanderson"}],
             "narrators":["Michael Kramer"],"series":[{"id":"s1","name":"Mistborn","sequence":"1"}],
             "descriptionPlain":"Ash falls.","publishedYear":"2006","genres":["Fantasy"]}},
         "userMediaProgress":$progress}"""

    private suspend fun AudiobookshelfCatalogSource.library(formats: Set<ContentFormat>? = null, page: Int = 0) =
        (books(server, "lib1", null, BookSort.RECENT, page, 2, formats) as Outcome.Success<BookPage>).value

    private suspend fun AudiobookshelfCatalogSource.open() = (detail(server, "i1") as Outcome.Success<BookDetail>).value

    @Test
    fun podcastLibrariesAreLeftOut() = runTest {
        val groups = source(mapOf("/api/libraries" to libraries)).groups(server, BookGroupKind.LIBRARY) as Outcome.Success

        assertThat(groups.value.map { it.name }).containsExactly("Audiobooks")
    }

    @Test
    fun aLibraryPageMapsAudioAndEbooks() = runTest {
        val items = page(
            listItem("i1", "Audio", tracks = 3, ebook = "epub", series = "Mistborn #2, Cosmere #5"),
            listItem("i2", "Comic", tracks = 0, ebook = "cbz"),
            total = 5,
        )
        val result = source(mapOf("/api/libraries/lib1/items" to items)).library()

        assertThat(result.books.map { it.format }).containsExactly(ContentFormat.AUDIOBOOK, ContentFormat.COMIC).inOrder()
        val audio = result.books.first()
        assertThat(audio.series).isEqualTo("Mistborn")
        assertThat(audio.seriesIndex).isEqualTo(2.0)
        assertThat(audio.authors).containsExactly("Brandon Sanderson", "Someone Else").inOrder()
        assertThat(audio.coverUrl).isEqualTo("https://abs.test/api/items/i1/cover")
        assertThat(result.hasMore).isTrue()
        val sent = requests.single().url.parameters
        assertThat(sent["sort"]).isEqualTo("addedAt")
        assertThat(sent["desc"]).isEqualTo("1")
        assertThat(sent["minified"]).isEqualTo("1")
        assertThat(sent["filter"]).isNull()
    }

    @Test
    fun askingForEbooksOnlyFiltersOnTheServer() = runTest {
        source(mapOf("/api/libraries/lib1/items" to page())).library(formats = setOf(ContentFormat.EPUB))

        assertThat(requests.single().url.parameters["filter"]).isEqualTo("ebooks.ZWJvb2s=")
    }

    @Test
    fun aMultiFileAudiobookCarriesItsTracksAndMakesChaptersFromThem() = runTest {
        val tracks = listOf(track(1, 0.0, 30.0), track(2, 30.0, 60.0)).joinToString(",")
        val book = source(mapOf("/api/items/i1" to detail(tracks, ebook = """{"ebookFormat":"epub"}"""))).open()

        assertThat(book.summary.format).isEqualTo(ContentFormat.AUDIOBOOK)
        assertThat(book.summary.seriesId).isEqualTo("lib1:s1")
        assertThat(book.audio!!.durationMs).isEqualTo(90_000L)
        assertThat(book.audio!!.tracks.map { it.url }).containsExactly(
            "https://abs.test/api/items/i1/file/1", "https://abs.test/api/items/i1/file/2",
        ).inOrder()
        assertThat(book.audio!!.tracks.map { it.startMs }).containsExactly(0L, 30_000L).inOrder()
        assertThat(book.audio!!.chapters.map { it.title to it.startMs })
            .containsExactly("01 Part" to 0L, "02 Part" to 30_000L).inOrder()
        // The audiobook is what's offered; its ebook isn't a second download.
        assertThat(book.acquisitions.map { it.format }).containsExactly(ContentFormat.AUDIOBOOK)
        assertThat(book.fileExtension).isEqualTo("mp3")
        assertThat(book.fileSizeBytes).isEqualTo(200L)
        assertThat(book.narrators).containsExactly("Michael Kramer")
        assertThat(book.readingStatus).isEqualTo(ReadingStatus.UNREAD)
    }

    @Test
    fun aSingleFileAudiobookIsJustItsFileWithTheServersChapters() = runTest {
        val book = source(
            mapOf(
                "/api/items/i1" to detail(
                    track(1, 0.0, 90.0, ".m4b"),
                    chapters = """{"title":"One","start":0},{"title":"Two","start":45.5}""",
                    progress = """{"currentTime":12,"isFinished":false}""",
                ),
            ),
        ).open()

        assertThat(book.audio!!.tracks).isEmpty()
        assertThat(book.audio!!.chapters.map { it.startMs }).containsExactly(0L, 45_500L).inOrder()
        assertThat(book.primaryAcquisition!!.href).isEqualTo("https://abs.test/api/items/i1/file/1")
        assertThat(book.readingStatus).isEqualTo(ReadingStatus.READING)
    }

    @Test
    fun anEbookIsFetchedFromTheEbookRoute() = runTest {
        val book = source(
            mapOf(
                "/api/items/i1" to detail(
                    "", ebook = """{"ebookFormat":"pdf","metadata":{"size":42}}""",
                    progress = """{"isFinished":true,"ebookProgress":1}""",
                ),
            ),
        ).open()

        assertThat(book.summary.format).isEqualTo(ContentFormat.PDF)
        assertThat(book.primaryAcquisition!!.href).isEqualTo("https://abs.test/api/items/i1/ebook")
        assertThat(book.audio).isNull()
        assertThat(book.fileExtension).isEqualTo("pdf")
        assertThat(book.fileSizeBytes).isEqualTo(42L)
        assertThat(book.readingStatus).isEqualTo(ReadingStatus.READ)
    }

    @Test
    fun aSeriesListsItsBooksInOrder() = runTest {
        val source = source(
            mapOf(
                "/api/libraries" to libraries,
                "/api/libraries/lib1/series" to
                    """{"results":[{"id":"s1","name":"Mistborn","books":[${listItem("i1", "One", 1)}]}],"total":1}""",
                "/api/libraries/lib1/items" to page(listItem("i1", "One", 1, series = "Mistborn #1")),
            ),
        )

        val series = (source.series(server, null, 0, 20) as Outcome.Success).value.groups.single()
        source.groupBooks(server, series, null, BookSort.RECENT, 0, 20)

        assertThat(series.id).isEqualTo("lib1:s1")
        assertThat(series.bookCount).isEqualTo(1)
        val sent = requests.last().url.parameters
        assertThat(sent["sort"]).isEqualTo("sequence")
        assertThat(sent["desc"]).isEqualTo("0")
        assertThat(sent["filter"]).isEqualTo("series.czE=")
    }

    @Test
    fun aCollectionListsItsOwnBooks() = runTest {
        val source = source(
            mapOf("/api/collections/c1" to """{"id":"c1","name":"Favourites","books":[${listItem("i1", "One", 1)}]}"""),
        )
        val group = BookGroup(server.id, BookGroupKind.COLLECTION, "lib1:c1", "Favourites")

        val books = (source.groupBooks(server, group, null, BookSort.TITLE, 0, 20) as Outcome.Success).value

        assertThat(books.books.single().title).isEqualTo("One")
        assertThat(books.hasMore).isFalse()
    }

    @Test
    fun searchAsksEachLibraryAndHasOnePage() = runTest {
        val source = source(
            mapOf(
                "/api/libraries" to libraries,
                "/api/libraries/lib1/search" to """{"book":[{"libraryItem":${listItem("i1", "Mist", 1)}}],"series":[]}""",
            ),
        )

        val found = (source.books(server, null, "mist", BookSort.TITLE, 0, 20) as Outcome.Success).value
        val next = (source.books(server, null, "mist", BookSort.TITLE, 1, 20) as Outcome.Success).value

        assertThat(found.books.single().title).isEqualTo("Mist")
        assertThat(found.hasMore).isFalse()
        assertThat(next.books).isEmpty()
    }

    @Test
    fun unreadOnlyAsksForBooksNotFinishedAndReadsEachBooksStatusFromTheAccount() = runTest {
        // issue #832
        val source = source(
            mapOf(
                "/api/libraries/lib1/items" to page(listItem("i1", "Done", 1), listItem("i2", "Half", 1), listItem("i3", "New", 1)),
                "/api/me" to """{"mediaProgress":[{"libraryItemId":"i1","isFinished":true},
                    {"libraryItemId":"i2","currentTime":30}]}""",
            ),
        )

        val books = (source.books(server, "lib1", null, BookSort.RECENT, 0, 20, unreadOnly = true) as Outcome.Success).value.books

        assertThat(books.map { it.readingStatus })
            .containsExactly(ReadingStatus.READ, ReadingStatus.READING, ReadingStatus.UNREAD).inOrder()
        val items = requests.first { it.url.encodedPath == "/api/libraries/lib1/items" }
        assertThat(items.url.parameters["filter"]).isEqualTo("progress.bm90LWZpbmlzaGVk")
    }

    @Test
    fun theItemsListTakesOneFilterSoEbooksOnlyComesFirst() {
        assertThat(AudiobookshelfCatalogSource.itemsFilter(null, unreadOnly = false)).isNull()
        assertThat(AudiobookshelfCatalogSource.itemsFilter(null, unreadOnly = true)).isEqualTo("progress.bm90LWZpbmlzaGVk")
        assertThat(AudiobookshelfCatalogSource.itemsFilter(setOf(ContentFormat.AUDIOBOOK), unreadOnly = true))
            .isEqualTo("progress.bm90LWZpbmlzaGVk")
        assertThat(AudiobookshelfCatalogSource.itemsFilter(setOf(ContentFormat.EPUB), unreadOnly = true)).isEqualTo("ebooks.ZWJvb2s=")
    }

    @Test
    fun withoutUnreadOnlyTheAccountIsNotAsked() = runTest {
        source(mapOf("/api/libraries/lib1/items" to page(listItem("i1", "One", 1)))).library()

        assertThat(requests.map { it.url.encodedPath }).doesNotContain("/api/me")
    }

    @Test
    fun continueListsPairEachBookWithItsProgress() = runTest {
        val source = source(
            mapOf(
                "/api/me/items-in-progress" to """{"libraryItems":[${listItem("i1", "One", 1)}]}""",
                "/api/me" to """{"mediaProgress":[{"libraryItemId":"i1","currentTime":30,"progress":0.25,"lastUpdate":99},
                    {"libraryItemId":"other","currentTime":1}]}""",
            ),
        )

        val (book, progress) = source.inProgress(server).single()

        assertThat(book.id).isEqualTo("i1")
        assertThat(progress.progress).isEqualTo(0.25)
        assertThat(progress.lastUpdate).isEqualTo(99L)
    }

    @Test
    fun aMissingBookIsToldApartFromAnUnreachableServer() = runTest {
        val result = source(emptyMap()).detail(server, "gone") as Outcome.Failure

        assertThat(result.error).isInstanceOf(DexxiconError.NotFound::class.java)
    }
}

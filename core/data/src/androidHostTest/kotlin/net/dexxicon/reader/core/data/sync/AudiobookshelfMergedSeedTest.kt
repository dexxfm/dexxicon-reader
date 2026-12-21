package net.dexxicon.reader.core.data.sync

import com.google.common.truth.Truth.assertThat
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import io.ktor.serialization.kotlinx.json.json
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import net.dexxicon.reader.core.data.catalog.AudiobookshelfCatalogSource
import net.dexxicon.reader.core.data.catalog.KavitaCatalogSource
import net.dexxicon.reader.core.data.pairing.AudiobookHalf
import net.dexxicon.reader.core.model.ContentFormat
import net.dexxicon.reader.core.model.Server
import net.dexxicon.reader.core.model.ServerType
import net.dexxicon.reader.core.serverapi.browse.AudiobookshelfBrowseApi
import net.dexxicon.reader.core.serverapi.browse.BookOrbitBrowseApi
import net.dexxicon.reader.core.serverapi.browse.GrimmoryBrowseApi
import net.dexxicon.reader.core.serverapi.browse.KavitaBrowseApi
import net.dexxicon.reader.core.serverapi.browse.KomgaBrowseApi
import org.junit.Test

/**
 * issue #873 — Audiobookshelf's Continue lists, with an item holding an M4B and an EPUB: the
 * ebook's row reads its place from `ebookProgress`, the audiobook half's from `currentTime`.
 */
class AudiobookshelfMergedSeedTest {

    private val server = Server(id = "abs", displayName = "ABS", baseUrl = "https://abs.test", type = ServerType.AUDIOBOOKSHELF)

    private val both = """{"id":"li1","libraryId":"lib1","mediaType":"book",
        "media":{"numTracks":1,"ebookFormat":"epub","metadata":{"title":"Wind and Truth","authorName":"Brandon Sanderson"}}}"""

    private fun seeder(progress: String): LibrarySeeder {
        val client = HttpClient(
            MockEngine { request ->
                val body = when (request.url.encodedPath) {
                    "/api/me/items-in-progress" -> """{"libraryItems":[$both]}"""
                    else -> """{"mediaProgress":[$progress]}"""
                }
                respond(body, HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json"))
            },
        ) { install(ContentNegotiation) { json(Json { ignoreUnknownKeys = true; explicitNulls = false }) } }
        return LibrarySeeder(
            grimmory = GrimmoryBrowseApi(client),
            bookOrbit = BookOrbitBrowseApi(client),
            komga = KomgaBrowseApi(client),
            kavita = KavitaCatalogSource(KavitaBrowseApi(client)),
            io = Dispatchers.Unconfined,
            audiobookshelf = AudiobookshelfCatalogSource(AudiobookshelfBrowseApi(client)),
        )
    }

    @Test
    fun `an item read and listened to is its ebook and its audiobook half, each with its own place`() = runBlocking<Unit> {
        val rows = seeder("""{"libraryItemId":"li1","currentTime":600,"progress":0.25,"ebookProgress":0.6,"lastUpdate":5}""")
            .inProgress(server)

        assertThat(rows.map { it.bookId to it.format }).containsExactly(
            "li1" to ContentFormat.EPUB,
            AudiobookHalf.idOf("li1") to ContentFormat.AUDIOBOOK,
        ).inOrder()
        val (ebook, half) = rows
        assertThat(ebook.percent).isEqualTo(0.6)
        assertThat(ebook.digestUrl).isEqualTo("https://abs.test/api/items/li1/ebook")
        assertThat(half.percent).isEqualTo(0.25)
        assertThat(half.locator).isEqualTo("{\"position\":600000}")
        assertThat(half.coverUrl).isEqualTo("https://abs.test/api/items/li1/cover")
    }

    @Test
    fun `an item only listened to is only its audiobook half`() = runBlocking<Unit> {
        val rows = seeder("""{"libraryItemId":"li1","currentTime":600,"progress":0.25}""").inProgress(server)

        assertThat(rows.map { it.bookId }).containsExactly(AudiobookHalf.idOf("li1"))
    }
}

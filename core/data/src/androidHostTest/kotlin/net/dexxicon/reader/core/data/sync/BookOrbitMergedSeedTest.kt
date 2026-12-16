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
 * issue #755 — BookOrbit's Continue reading and Continue listening lists, with a book merged
 * with its audiobook: the text from the one, the audiobook half from the other, each once.
 */
class BookOrbitMergedSeedTest {

    private val server = Server(id = "bo", displayName = "BookOrbit", baseUrl = "https://orbit.test", type = ServerType.BOOKORBIT)

    /** Merged, with the audiobook as BookOrbit's primary file. */
    private val merged = """
        {"id":42,"title":"Fall","authors":["Neal Stephenson"],"readingProgress":30.0,
         "files":[{"id":7,"format":"epub","role":"content"},{"id":8,"format":"m4b","role":"primary"}]}
    """.trimIndent()
    private val plainAudiobook = """{"id":44,"title":"Seveneves","readingProgress":10.0,"files":[{"id":11,"format":"m4b","role":"primary"}]}"""

    private fun seeder(reading: String, listening: String): LibrarySeeder {
        val client = HttpClient(
            MockEngine { request ->
                val body = if (request.url.encodedPath.endsWith("/continue-listening")) listening else reading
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
    fun `a merged book is its text in Continue reading and its audiobook half in Continue listening`() = runBlocking<Unit> {
        val rows = seeder("""{"books":[$merged]}""", """{"books":[$merged,$plainAudiobook]}""").inProgress(server)

        assertThat(rows.map { it.bookId to it.format }).containsExactly(
            "42" to ContentFormat.EPUB,
            AudiobookHalf.idOf("42") to ContentFormat.AUDIOBOOK,
            "44" to ContentFormat.AUDIOBOOK,
        ).inOrder()
        val (text, half) = rows
        assertThat(text.digestUrl).isEqualTo("https://orbit.test/api/v1/books/files/7/serve")
        assertThat(text.coverUrl).isEqualTo("https://orbit.test/api/v1/books/42/cover?medium=ebook")
        assertThat(half.digestUrl).isEqualTo("https://orbit.test/api/v1/books/files/8/serve")
        assertThat(half.coverUrl).isEqualTo("https://orbit.test/api/v1/books/42/cover?medium=audio")
        assertThat(rows.last().coverUrl).isEqualTo("https://orbit.test/api/v1/books/44/cover")
    }

    @Test
    fun `a merged book only in Continue listening is only its audiobook half`() = runBlocking<Unit> {
        val rows = seeder("""{"books":[]}""", """{"books":[$merged]}""").inProgress(server)

        assertThat(rows.map { it.bookId }).containsExactly(AudiobookHalf.idOf("42"))
    }
}

package net.dexxicon.reader.core.data

import com.google.common.truth.Truth.assertThat
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import io.ktor.serialization.kotlinx.json.json
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import net.dexxicon.reader.core.common.Outcome
import net.dexxicon.reader.core.data.catalog.BookOrbitCatalogSource
import net.dexxicon.reader.core.data.catalog.GrimmoryCatalogSource
import net.dexxicon.reader.core.data.hardcover.HardcoverMatcher
import net.dexxicon.reader.core.data.pairing.AudiobookHalf
import net.dexxicon.reader.core.model.BookDetail
import net.dexxicon.reader.core.model.ContentFormat
import net.dexxicon.reader.core.model.Download
import net.dexxicon.reader.core.model.DownloadStatus
import net.dexxicon.reader.core.model.FormatCopy
import net.dexxicon.reader.core.model.ReadingProgress
import net.dexxicon.reader.core.model.Server
import net.dexxicon.reader.core.model.ServerType
import net.dexxicon.reader.core.serverapi.browse.BookOrbitBrowseApi
import net.dexxicon.reader.core.serverapi.browse.GrimmoryBrowseApi
import org.junit.Test

/** issue #932 — a book in several formats: what each server offers, and which one it opens in. */
class BookFormatChoicesTest {

    private val chosen = MutableStateFlow(emptySet<String>())
    private val progress = MutableStateFlow(emptyMap<String, ReadingProgress>())
    private val downloads = MutableStateFlow(emptyList<Download>())
    private val choices = BookFormatChoices(
        chosen = chosen,
        store = { key, sameBook -> chosen.value = chosen.value.filterNot(sameBook).toSet() + key },
        progress = progress,
        downloads = downloads,
    )

    private val epubId = FormatCopy.idOf("42", ContentFormat.EPUB)
    private val pdfId = FormatCopy.idOf("42", ContentFormat.PDF)

    private fun client(body: String) = HttpClient(
        MockEngine { respond(body, HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json")) },
    ) { install(ContentNegotiation) { json(Json { ignoreUnknownKeys = true; explicitNulls = false }) } }

    private fun orbit(files: String): BookDetail = runBlocking {
        val server = Server("s", "Orbit", "https://orbit.test", type = ServerType.BOOKORBIT)
        val source = BookOrbitCatalogSource(BookOrbitBrowseApi(client("""{"id":42,"title":"Fall","files":[$files]}""")))
        (source.detail(server, "42") as Outcome.Success).value
    }

    private fun grimmory(primary: String, others: String): BookDetail = runBlocking {
        val server = Server("s", "Grim", "https://grim.test", type = ServerType.GRIMMORY)
        val body = """{"id":42,"metadata":{"title":"Fall"},"primaryFile":$primary,"alternativeFormats":[$others]}"""
        (GrimmoryCatalogSource(GrimmoryBrowseApi(client(body))).detail(server, "42") as Outcome.Success).value
    }

    private val pdfPrimary = """{"id":7,"format":"pdf","role":"primary","sizeBytes":18},{"id":8,"format":"epub","role":"content","sizeBytes":2}"""

    private fun read(id: String, percent: Double?, at: Long) {
        val row = ReadingProgress("s", id, percent = percent, updatedAt = at)
        progress.value += row.key to row
    }

    @Test
    fun `BookOrbit offers each text file, and leaves the book's own id on its primary one`() {
        val book = orbit("$pdfPrimary,{\"id\":9,\"format\":\"jpg\",\"role\":\"cover\"},{\"id\":10,\"format\":\"m4b\",\"role\":\"content\"}")
        assertThat(book.summary.format).isEqualTo(ContentFormat.PDF)
        assertThat(book.formats.map { it.format to it.main })
            .containsExactly(ContentFormat.EPUB to false, ContentFormat.PDF to true).inOrder()
        assertThat(book.formats.first().acquisition.href).isEqualTo("https://orbit.test/api/v1/books/files/8/serve")
        assertThat(orbit("""{"id":7,"format":"epub","role":"primary"}""").formats).isEmpty()
    }

    @Test
    fun `Grimmory offers its other formats by book type`() {
        val book = grimmory("""{"id":1,"bookType":"PDF","fileSizeKb":2}""", """{"id":2,"bookType":"EPUB"},{"id":3,"bookType":"AUDIOBOOK"}""")
        assertThat(book.formats.map { it.acquisition.href }).containsExactly(
            "https://grim.test/api/v1/books/42/content?bookType=EPUB",
            "https://grim.test/api/v1/books/42/content",
        ).inOrder()
        assertThat(book.formats.last().main).isTrue()
    }

    @Test
    fun `a new book opens as its EPUB`() = runBlocking<Unit> {
        assertThat(choices.open(orbit(pdfPrimary)).summary.id).isEqualTo(epubId)
        val epubFirst = orbit("""{"id":7,"format":"pdf","role":"content"},{"id":8,"format":"epub","role":"primary"}""")
        assertThat(choices.open(epubFirst).summary.id).isEqualTo("42")
    }

    @Test
    fun `a book already being read or kept stays in that format`() = runBlocking<Unit> {
        downloads.value = listOf(Download("s", "42", "Fall", format = ContentFormat.PDF, status = DownloadStatus.DONE))
        assertThat(choices.open(orbit(pdfPrimary)).summary.format).isEqualTo(ContentFormat.PDF)
        read("42", 0.2, at = 1)
        read(epubId, 0.1, at = 2)
        assertThat(choices.knownId("s", "42")).isEqualTo(epubId)
        // Opened without a place yet: not started.
        read("42", null, at = 3)
        assertThat(choices.knownId("s", "42")).isEqualTo(epubId)
    }

    @Test
    fun `a pick wins, replaces the last one, and is per book and server`() = runBlocking<Unit> {
        read(epubId, 0.5, at = 9)
        choices.choose("s", epubId)
        choices.choose("s", "42")
        choices.choose("t", pdfId)
        assertThat(chosen.value).containsExactly("s::42", "t::$pdfId")
        assertThat(choices.open(orbit(pdfPrimary)).summary.id).isEqualTo("42")
    }

    @Test
    fun `a picked format the server no longer has gives way to the EPUB`() = runBlocking<Unit> {
        choices.choose("s", FormatCopy.idOf("42", ContentFormat.COMIC))
        assertThat(choices.open(orbit(pdfPrimary)).summary.id).isEqualTo(epubId)
    }

    @Test
    fun `downloads are found in any format`() = runBlocking<Unit> {
        downloads.value = listOf(
            Download("s", pdfId, "Fall", status = DownloadStatus.DONE, format = ContentFormat.PDF),
            Download("s", "42", "Fall", status = DownloadStatus.RUNNING, format = ContentFormat.EPUB),
            Download("s", "4", "Other", status = DownloadStatus.DONE),
        )
        assertThat(choices.downloaded("s", "42")!!.bookId).isEqualTo(pdfId)
        assertThat(choices.downloadIds("s", "42")).containsExactly(pdfId, "42")
    }

    @Test
    fun `servers and sites know the book by its own id`() {
        assertThat(AudiobookHalf.serverBookId(pdfId)).isEqualTo("42")
        assertThat(HardcoverMatcher.key("s", pdfId)).isEqualTo("s::42")
        assertThat(AudiobookHalf.sameBook("s::$epubId", "s::" + AudiobookHalf.idOf("42"))).isTrue()
    }

    @Test
    fun `a bookmark's locator says whether it was made in a PDF`() {
        assertThat(isPdfLocator(pageBookmarkLocator(3, 10))).isTrue()
        assertThat(isPdfLocator("""{"href":"c1.xhtml","type":"application/xhtml+xml"}""")).isFalse()
        assertThat(isPdfLocator(null)).isFalse()
    }
}

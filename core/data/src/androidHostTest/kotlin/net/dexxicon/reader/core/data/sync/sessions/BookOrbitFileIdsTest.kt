package net.dexxicon.reader.core.data.sync.sessions

import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.test.runTest
import net.dexxicon.reader.core.data.pairing.AudiobookHalf
import net.dexxicon.reader.core.database.entity.ReadingSessionEntity
import net.dexxicon.reader.core.model.ContentFormat
import net.dexxicon.reader.core.model.Server
import net.dexxicon.reader.core.model.ServerType
import net.dexxicon.reader.core.serverapi.browse.BookOrbitBook
import net.dexxicon.reader.core.serverapi.browse.BookOrbitFile
import org.junit.Test

class BookOrbitFileIdsTest {
    private val orbit = Server(id = "orbit", displayName = "Orbit", baseUrl = "http://127.0.0.1:3001", type = ServerType.BOOKORBIT)

    private val audioBook = BookOrbitBook(
        id = 42,
        files = listOf(
            BookOrbitFile(id = 70, format = "epub", role = "supplement"),
            BookOrbitFile(id = 71, format = "m4b", role = "primary"),
        ),
    )
    private val mixedBook = BookOrbitBook(
        id = 42,
        files = listOf(
            BookOrbitFile(id = 80, format = "pdf", role = "primary"),
            BookOrbitFile(id = 81, format = "EPUB", role = "alternate"),
            BookOrbitFile(id = 82, format = "mp3", role = "alternate"),
        ),
    )

    private fun row(kind: SessionKind, format: ContentFormat, fileUrl: String? = null) = ReadingSessionEntity(
        id = "x", serverId = orbit.id, bookId = "42", format = format.name, kind = kind.name, fileUrl = fileUrl,
        startedAt = 0, endedAt = 60_000, durationSeconds = 60, startPercent = null, endPercent = null,
        startLocation = null, endLocation = null, closed = true, processToken = null, sentSeconds = 0,
        attempts = 0, updatedAt = 0,
    )

    @Test
    fun `the file id is read from BookOrbit's book file URLs`() {
        assertThat(bookOrbitFileId("http://h/api/v1/books/files/123/download")).isEqualTo(123L)
        assertThat(bookOrbitFileId("http://h/api/v1/books/files/123?token=x")).isEqualTo(123L)
        assertThat(bookOrbitFileId("http://h/api/v1/books/files/123")).isEqualTo(123L)
        assertThat(bookOrbitFileId("/api/v1/books/files/9/stream#t")).isEqualTo(9L)
        assertThat(bookOrbitFileId("http://h/api/v1/audiobooks/42/assets/7/content")).isNull()
        assertThat(bookOrbitFileId("http://h/api/v1/books/files/12abc/download")).isNull()
        assertThat(bookOrbitFileId("file:///data/book.epub")).isNull()
        assertThat(bookOrbitFileId(null)).isNull()
    }

    @Test
    fun `a book's session file is the one in the format read`() {
        assertThat(mixedBook.sessionFileId(ContentFormat.PDF)).isEqualTo(80L)
        assertThat(mixedBook.sessionFileId(ContentFormat.EPUB)).isEqualTo(81L)
        assertThat(mixedBook.sessionFileId(ContentFormat.AUDIOBOOK)).isEqualTo(82L)
        assertThat(audioBook.sessionFileId(ContentFormat.AUDIOBOOK)).isEqualTo(71L)
        // Nothing in that format: the primary file.
        assertThat(audioBook.sessionFileId(ContentFormat.COMIC)).isEqualTo(71L)
        assertThat(BookOrbitBook(id = 1).sessionFileId(ContentFormat.EPUB)).isNull()
    }

    @Test
    fun `the reader's own file URL wins, with no lookups`() = runTest {
        var lookups = 0
        val ids = BookOrbitFileIds(
            knownUrls = { _, _ -> lookups++; listOf("http://h/api/v1/books/files/5/download") },
            book = { _, _ -> lookups++; mixedBook },
        )
        val id = ids.resolve(orbit, row(SessionKind.READ, ContentFormat.EPUB, "http://h/api/v1/books/files/3/download"))
        assertThat(id).isEqualTo(3L)
        assertThat(lookups).isEqualTo(0)
    }

    @Test
    fun `reading falls back to the progress or download URL, then the book`() = runTest {
        var bookCalls = 0
        val ids = BookOrbitFileIds(
            knownUrls = { _, _ -> listOf(null, "file:///x.epub", "http://h/api/v1/books/files/5/download") },
            book = { _, _ -> bookCalls++; mixedBook },
        )
        assertThat(ids.resolve(orbit, row(SessionKind.READ, ContentFormat.EPUB))).isEqualTo(5L)
        assertThat(bookCalls).isEqualTo(0)

        val noUrls = BookOrbitFileIds(knownUrls = { _, _ -> emptyList() }, book = { _, _ -> bookCalls++; mixedBook })
        assertThat(noUrls.resolve(orbit, row(SessionKind.READ, ContentFormat.EPUB))).isEqualTo(81L)
        assertThat(noUrls.resolve(orbit, row(SessionKind.READ, ContentFormat.EPUB))).isEqualTo(81L)
        assertThat(bookCalls).isEqualTo(1)
    }

    @Test
    fun `listening asks the book for its audio file, once, ignoring reading URLs`() = runTest {
        var bookCalls = 0
        val ids = BookOrbitFileIds(
            knownUrls = { _, _ -> listOf("http://h/api/v1/books/files/70/download") },
            book = { _, _ -> bookCalls++; audioBook },
        )
        assertThat(ids.resolve(orbit, row(SessionKind.LISTEN, ContentFormat.AUDIOBOOK))).isEqualTo(71L)
        assertThat(ids.resolve(orbit, row(SessionKind.LISTEN, ContentFormat.AUDIOBOOK))).isEqualTo(71L)
        assertThat(bookCalls).isEqualTo(1)
    }

    @Test
    fun `a merged book's audiobook half is sent as its book's audio file`() = runTest {
        // issue #755 — the half's id is the app's; the server knows the book by its own.
        val asked = mutableListOf<String>()
        val ids = BookOrbitFileIds(knownUrls = { _, _ -> emptyList() }, book = { _, id -> asked += id; mixedBook })
        val half = row(SessionKind.LISTEN, ContentFormat.AUDIOBOOK).copy(bookId = AudiobookHalf.idOf("42"))
        assertThat(ids.resolve(orbit, half)).isEqualTo(82L)
        assertThat(asked).containsExactly("42")
    }
}

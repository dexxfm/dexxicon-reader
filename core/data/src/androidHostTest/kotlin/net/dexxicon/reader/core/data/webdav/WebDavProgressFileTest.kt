package net.dexxicon.reader.core.data.webdav

import net.dexxicon.reader.core.data.webdav.WebDavProgressFile.Bookmark
import net.dexxicon.reader.core.data.webdav.WebDavProgressFile.Highlight
import net.dexxicon.reader.core.data.webdav.WebDavProgressFile.Position
import net.dexxicon.reader.core.data.webdav.WebDavProgressFile.Status
import net.dexxicon.reader.core.model.ContentFormat
import net.dexxicon.reader.core.model.ReadingStatus
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** issue #616 — the progress file beside each WebDAV book: its name, format and merge rules. */
class WebDavProgressFileTest {

    private val day = 24 * 60 * 60 * 1000L
    private val now = 1_800_000_000_000L

    @Test
    fun theFileIsAHiddenDotFileBesideTheBook() {
        assertEquals("Books/Sci Fi/.Dune.epub.dexxicon.json", WebDavProgressFile.pathFor("Books/Sci Fi/Dune.epub"))
        assertEquals(".Top.pdf.dexxicon.json", WebDavProgressFile.pathFor("Top.pdf"))
        assertEquals(true, WebDavFormats.isHidden(WebDavProgressFile.pathFor("A/b.epub").substringAfterLast('/')))
    }

    @Test
    fun encodeAndDecodeRoundTripAndForeignFilesAreIgnored() {
        val file = WebDavProgressFile(
            book = "Dune.epub",
            position = Position(0.42, locator = """{"href":"ch3.xhtml"}""", updatedAt = now),
            status = Status("read", now - 1),
            highlights = listOf(Highlight("h1", "{}", text = "Fear is the mind-killer", updatedAt = now)),
            bookmarks = listOf(Bookmark("b1", "{}", title = "Ch 3", createdAt = now)),
        )
        assertEquals(file, WebDavProgressFile.decode(file.encode()))
        assertNull(WebDavProgressFile.decode("""{"format":"someone-else","version":1}""".encodeToByteArray()))
        assertNull(WebDavProgressFile.decode("not json".encodeToByteArray()))
        val newer = WebDavProgressFile.decode("""{"format":"dexxicon-progress","version":2,"future":true,"book":"x.epub"}""".encodeToByteArray())
        assertEquals("x.epub", newer?.book, "fields from a later version are skipped, not fatal")
    }

    @Test
    fun theNewerPositionAndStatusWinAndOursWinsTies() {
        val ours = WebDavProgressFile(position = Position(0.5, updatedAt = now), status = Status("unread", now - day))
        val theirs = WebDavProgressFile(position = Position(0.7, updatedAt = now + 1), status = Status("read", now - 2 * day))
        val merged = WebDavProgressFile.merge(ours, theirs, now)
        assertEquals(0.7, merged.position?.percent)
        assertEquals("unread", merged.status?.value)

        val tie = WebDavProgressFile.merge(ours, theirs.copy(position = Position(0.9, updatedAt = now)), now)
        assertEquals(0.5, tie.position?.percent)
        assertEquals(ours, WebDavProgressFile.merge(ours, null, now))
    }

    @Test
    fun highlightsAndBookmarksJoinByIdAndOldDeletionsAreDropped() {
        val ours = WebDavProgressFile(
            highlights = listOf(
                Highlight("a", "{}", note = "mine, newer", updatedAt = now),
                Highlight("b", "{}", deleted = true, updatedAt = now),
                Highlight("old", "{}", deleted = true, updatedAt = now - 200 * day),
            ),
            bookmarks = listOf(Bookmark("m1", "{}", createdAt = now - day)),
        )
        val theirs = WebDavProgressFile(
            highlights = listOf(
                Highlight("a", "{}", note = "theirs, older", updatedAt = now - day),
                Highlight("b", "{}", updatedAt = now - day),
                Highlight("c", "{}", text = "only theirs", updatedAt = now - day),
            ),
            bookmarks = listOf(Bookmark("m2", "{}", createdAt = now)),
        )
        val merged = WebDavProgressFile.merge(ours, theirs, now)
        val byId = merged.highlights.associateBy { it.id }
        assertEquals(setOf("a", "b", "c"), byId.keys)
        assertEquals("mine, newer", byId["a"]?.note)
        assertEquals(true, byId["b"]?.deleted, "a recent deletion is kept so other devices drop it too")
        assertEquals(setOf("m1", "m2"), merged.bookmarks.map { it.id }.toSet())
    }

    @Test
    fun toNativeProgressPerFormat() {
        val epub = WebDavProgressFile(position = Position(0.3, locator = "{\"x\":1}", page = 4, updatedAt = now))
        val p = epub.toNativeProgress(ContentFormat.EPUB)!!
        assertEquals(0.3, p.percent)
        assertEquals("{\"x\":1}", p.locator)
        assertNull(p.page)

        val pdf = WebDavProgressFile(position = Position(0.5, page = 12, updatedAt = now)).toNativeProgress(ContentFormat.PDF)!!
        assertEquals(12, pdf.page)
        assertNull(pdf.locator)

        assertNull(WebDavProgressFile().toNativeProgress(ContentFormat.EPUB))
    }

    @Test
    fun aNewerStatusOverridesThePosition() {
        val read = WebDavProgressFile(position = Position(0.3, updatedAt = now - 1), status = Status("read", now))
        assertEquals(1.0, read.toNativeProgress(ContentFormat.EPUB)?.percent)
        assertEquals(ReadingStatus.READ, read.readingStatus())

        val unread = read.copy(status = Status("unread", now))
        assertEquals(0.0, unread.toNativeProgress(ContentFormat.EPUB)?.percent)

        val readThenReopened = read.copy(position = Position(0.1, updatedAt = now + 1))
        assertEquals(0.1, readThenReopened.toNativeProgress(ContentFormat.EPUB)?.percent)
        assertNull(readThenReopened.readingStatus())
    }

    @Test
    fun positionsAreWrittenInTheFormatsField() {
        val epub = webDavPosition(ContentFormat.EPUB, 0.25, null, """{"href":"a"}""", now)
        assertEquals("""{"href":"a"}""", epub.locator)
        assertNull(epub.page)
        val comic = webDavPosition(ContentFormat.COMIC, 1.4, null, "7", now)
        assertEquals(7, comic.page)
        assertEquals(1.0, comic.percent, "clamped")
        assertNull(comic.locator)
        assertEquals("read", webDavStatus(ReadingStatus.READ))
        assertNull(webDavStatus(ReadingStatus.READING))
    }
}

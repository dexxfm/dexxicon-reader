package net.dexxicon.reader.core.data.webdav

import net.dexxicon.reader.core.model.ContentFormat
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** issue #642 — an audiobook's place in the progress file beside it, as for a book (#616). */
class WebDavAudiobookProgressTest {

    @Test
    fun aFolderAudiobooksFileSitsBesideTheFolder() {
        assertEquals("Audio/.The Long Road.dexxicon.json", WebDavProgressFile.pathFor("Audio/The Long Road"))
        assertEquals("Audio/.Night Ferry.m4b.dexxicon.json", WebDavProgressFile.pathFor("Audio/Night Ferry.m4b"))
        // A book on disc folders (CD1, CD2) is its parent folder: the file sits beside that.
        assertEquals("Audio/.Glass Coast.dexxicon.json", WebDavProgressFile.pathFor("Audio/Glass Coast"))
    }

    @Test
    fun theListeningPlaceIsKeptInMillisecondsAndNothingElse() {
        val position = webDavPosition(ContentFormat.AUDIOBOOK, 0.25, 90_000L, "{\"not\":\"a locator\"}", now = 10)
        assertEquals(90_000L, position.positionMs)
        assertNull(position.locator, "an audiobook keeps no EPUB locator")
        assertNull(position.page)
        val back = WebDavProgressFile(position = position).toNativeProgress(ContentFormat.AUDIOBOOK)!!
        assertEquals(90_000L, back.positionMs)
        assertEquals(0.25, back.percent)
    }

    @Test
    fun aNewerPlaceMergesWithWhatIsAlreadyThere() {
        val theirs = WebDavProgressFile(
            book = "The Long Road",
            position = WebDavProgressFile.Position(0.1, positionMs = 30_000, updatedAt = 100),
            bookmarks = listOf(WebDavProgressFile.Bookmark("b1", "{}", createdAt = 50, updatedAt = 50)),
        )
        val ours = WebDavProgressFile(book = "The Long Road", position = WebDavProgressFile.Position(0.3, positionMs = 90_000, updatedAt = 200))
        val merged = WebDavProgressFile.merge(ours, theirs, now = 300)
        assertEquals(90_000L, merged.position!!.positionMs)
        assertEquals(listOf("b1"), merged.bookmarks.map { it.id }, "the other device's marks stay")

        val older = WebDavProgressFile(position = WebDavProgressFile.Position(0.05, positionMs = 10_000, updatedAt = 50))
        assertEquals(30_000L, WebDavProgressFile.merge(older, theirs, now = 300).position!!.positionMs, "an older place loses")
    }

    @Test
    fun markedUnreadAfterListeningStartsOverAndReadIsTheEnd() {
        val file = WebDavProgressFile(
            position = WebDavProgressFile.Position(0.5, positionMs = 60_000, updatedAt = 100),
            status = WebDavProgressFile.Status("unread", updatedAt = 200),
        )
        val unread = file.toNativeProgress(ContentFormat.AUDIOBOOK)!!
        assertEquals(0L, unread.positionMs)
        assertEquals(0.0, unread.percent)
        val read = file.copy(status = WebDavProgressFile.Status("read", updatedAt = 200)).toNativeProgress(ContentFormat.AUDIOBOOK)!!
        assertEquals(1.0, read.percent)
    }

    @Test
    fun savingTheSamePlaceAgainIsNotAChange() {
        val theirs = WebDavProgressFile(position = WebDavProgressFile.Position(0.3, positionMs = 90_000, updatedAt = 100))
        val again = WebDavProgressFile(position = WebDavProgressFile.Position(0.3, positionMs = 90_000, updatedAt = 500))
        assertEquals(theirs, WebDavProgressFile.merge(WebDavProgressFile.settle(again, theirs), theirs, now = 600))
    }
}

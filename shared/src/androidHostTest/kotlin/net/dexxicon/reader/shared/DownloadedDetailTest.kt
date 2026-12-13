package net.dexxicon.reader.shared

import net.dexxicon.reader.core.model.ContentFormat
import net.dexxicon.reader.core.model.Download
import net.dexxicon.reader.core.model.DownloadPart
import net.dexxicon.reader.core.model.DownloadStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** issue #707 — a downloaded book opens from what its download remembers. */
class DownloadedDetailTest {

    private fun download(format: ContentFormat, status: DownloadStatus = DownloadStatus.DONE) = Download(
        serverId = "s", bookId = "1", title = "T", format = format, status = status,
        localPath = "/books/1.epub", sourceUrl = "https://example.com/api/v1/books/files/7/serve",
    )

    @Test
    fun finishedBooksPdfsAndAudiobooksSkipTheServer() {
        assertTrue(download(ContentFormat.EPUB).opensWithoutServer())
        assertTrue(download(ContentFormat.PDF).opensWithoutServer())
        // issue #738 — its chapters come once it plays, but the player needs its length.
        assertTrue(download(ContentFormat.AUDIOBOOK).copy(durationMs = 60_000).opensWithoutServer())
        assertFalse(download(ContentFormat.AUDIOBOOK).opensWithoutServer())
        // A comic's genres say which way it reads.
        assertFalse(download(ContentFormat.COMIC).opensWithoutServer())
        assertFalse(download(ContentFormat.EPUB, DownloadStatus.RUNNING).opensWithoutServer())
    }

    @Test
    fun anAudiobookInSeveralFilesKnowsItsLengthFromThem() {
        val parts = listOf(DownloadPart("1.mp3", 40_000), DownloadPart("2.mp3", 20_000))
        assertTrue(download(ContentFormat.AUDIOBOOK).copy(parts = parts).opensWithoutServer())
    }

    @Test
    fun itsDetailKeepsTheServersAddressForSync() {
        val detail = download(ContentFormat.EPUB).toBookDetail()
        assertTrue(detail.savedCopy)
        assertEquals("https://example.com/api/v1/books/files/7/serve", detail.primaryAcquisition?.href)
        // Downloaded before the address was kept: the file, as it was.
        assertEquals("/books/1.epub", download(ContentFormat.EPUB).copy(sourceUrl = null).toBookDetail().primaryAcquisition?.href)
    }
}

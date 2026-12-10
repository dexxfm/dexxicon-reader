package net.dexxicon.reader.core.data.pairing

import com.google.common.truth.Truth.assertThat
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import net.dexxicon.reader.core.data.ReadAlongRepository
import net.dexxicon.reader.core.data.download.DownloadRepository
import net.dexxicon.reader.core.data.download.EnqueueResult
import net.dexxicon.reader.core.model.BookDetail
import net.dexxicon.reader.core.model.BookSummary
import net.dexxicon.reader.core.model.ContentFormat
import net.dexxicon.reader.core.model.Download
import net.dexxicon.reader.core.model.DownloadStatus
import net.dexxicon.reader.core.model.ReadAlongInfo
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** issue #617 — Listen for narration inside a book's EPUB (Storyteller's read-alongs). */
class EmbeddedNarrationTest {

    @get:Rule val temp = TemporaryFolder()

    private val readAloudHref = "https://st.test/api/v2/books/b2/files?format=readaloud"
    private val ebookHref = "https://st.test/api/v2/books/b2/files?format=ebook"

    private val book = BookDetail(
        summary = BookSummary(id = "b2", serverId = "st", title = "Anathem", format = ContentFormat.EPUB),
        readAlong = ReadAlongInfo(
            fileId = 0,
            durationSeconds = 20.0,
            href = readAloudHref,
            sizeBytes = null,
            textOnlyHref = ebookHref,
            embedded = true,
        ),
    )

    private val ch1Audio = ByteArray(3000) { (it % 251).toByte() }
    private val ch2Audio = ByteArray(2000) { (it % 13).toByte() }

    /** A small narrated EPUB: two chapters, a SMIL and an audio file each, and its contents. */
    private fun epub(): File {
        val file = temp.newFile("anathem.epub")
        ZipOutputStream(file.outputStream()).use { zip ->
            fun put(name: String, bytes: ByteArray) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(bytes)
                zip.closeEntry()
            }
            fun put(name: String, text: String) = put(name, text.trimIndent().toByteArray())
            put("mimetype", "application/epub+zip")
            put(
                "META-INF/container.xml",
                """
                <?xml version="1.0"?>
                <container version="1.0" xmlns="urn:oasis:names:tc:opendocument:xmlns:container">
                  <rootfiles><rootfile full-path="OEBPS/content.opf" media-type="application/oebps-package+xml"/></rootfiles>
                </container>
                """,
            )
            put(
                "OEBPS/content.opf",
                """
                <?xml version="1.0"?>
                <package xmlns="http://www.idpf.org/2007/opf" version="3.0">
                  <manifest>
                    <item id="nav" href="nav.xhtml" media-type="application/xhtml+xml" properties="nav"/>
                    <item id="ch1" href="text/ch1.xhtml" media-type="application/xhtml+xml" media-overlay="ch1s"/>
                    <item id="ch2" href="text/ch2.xhtml" media-type="application/xhtml+xml" media-overlay="ch2s"/>
                    <item id="ch1s" href="text/ch1.smil" media-type="application/smil+xml"/>
                    <item id="ch2s" href="text/ch2.smil" media-type="application/smil+xml"/>
                  </manifest>
                  <spine><itemref idref="ch1"/><itemref idref="ch2"/></spine>
                </package>
                """,
            )
            put(
                "OEBPS/nav.xhtml",
                """
                <?xml version="1.0" encoding="UTF-8"?>
                <html xmlns="http://www.w3.org/1999/xhtml" xmlns:epub="http://www.idpf.org/2007/ops">
                <body>
                <nav epub:type="landmarks"><ol><li><a href="text/ch2.xhtml">Start</a></li></ol></nav>
                <nav epub:type="toc"><ol>
                  <li><a href="text/ch1.xhtml">The   Lamp</a></li>
                  <li><a href="text/ch2.xhtml#top">The Visitor</a></li>
                </ol></nav>
                </body></html>
                """,
            )
            for (n in 1..2) {
                put(
                    "OEBPS/text/ch$n.smil",
                    """
                    <smil xmlns="http://www.w3.org/ns/SMIL" version="3.0"><body><seq>
                      <par><text src="ch$n.xhtml#s1"/><audio src="../audio/ch$n.MP3" clipBegin="0s" clipEnd="4s"/></par>
                      <par><text src="ch$n.xhtml#s2"/><audio src="../audio/ch$n.MP3" clipBegin="4s" clipEnd="10s"/></par>
                    </seq></body></smil>
                    """,
                )
            }
            put("OEBPS/audio/ch1.MP3", ch1Audio)
            put("OEBPS/audio/ch2.MP3", ch2Audio)
        }
        return file
    }

    private class Downloads(private val path: String?, private val source: String?) : DownloadRepository {
        override val supportsDownloads = true
        override val downloads: Flow<List<Download>> = flowOf(emptyList())
        override val usedBytes: Flow<Long> = flowOf(0L)
        override val messages: SharedFlow<String> = MutableSharedFlow()
        override fun download(serverId: String, bookId: String): Flow<Download?> = flowOf(null)
        override suspend fun get(serverId: String, bookId: String) =
            path?.let { Download(serverId, bookId, "Anathem", status = DownloadStatus.DONE, localPath = it, sourceUrl = source) }
        override suspend fun enqueue(detail: BookDetail): EnqueueResult = error("unused")
        override suspend fun updateSeries(serverId: String, bookId: String, series: String?, seriesIndex: Double?) = Unit
        override suspend fun remove(serverId: String, bookId: String) = Unit
        override suspend fun removeAllForServer(serverId: String) = Unit
        override suspend fun removeOrphaned() = Unit
        override suspend fun localFile(serverId: String, bookId: String) = path
    }

    private fun narration(downloads: DownloadRepository, folder: File) =
        EmbeddedNarration(downloads, folder.absolutePath, Dispatchers.Unconfined)

    private val noServer: ReadAlongRepository? = null

    @Test
    fun `the narration plays from the kept EPUB, its audio copied out, a chapter per contents entry`() = runTest {
        val folder = temp.newFolder("narration")
        // Another book's narration, from before: it goes.
        val stale = File(folder, "old").apply { mkdirs(); File(this, "0.mp3").writeText("x") }
        val audiobooks = NarrationAudiobooks(noServer, narration(Downloads(epub().absolutePath, readAloudHref), folder))

        assertThat(audiobooks.needsDownload(book)).isFalse()
        val detail = audiobooks.detail(book)!!

        assertThat(detail.summary.id).isEqualTo(NarrationAudio.idOf("b2"))
        assertThat(detail.summary.format).isEqualTo(ContentFormat.AUDIOBOOK)
        val audio = detail.audio!!
        assertThat(audio.durationMs).isEqualTo(20_000L)
        assertThat(audio.chapters.map { it.title to it.startMs }).containsExactly("The Lamp" to 0L, "The Visitor" to 10_000L).inOrder()
        val files = audio.tracks.map { File(it.url.removePrefix("file://")) }
        assertThat(audio.tracks.map { it.url }.all { it.startsWith("file://") }).isTrue()
        assertThat(files.map { it.readBytes().toList() }).containsExactly(ch1Audio.toList(), ch2Audio.toList()).inOrder()
        assertThat(audio.tracks.map { it.fileExtension }).containsExactly("mp3", "mp3")
        assertThat(detail.acquisitions.single().href).isEqualTo(audio.tracks.first().url)
        assertThat(detail.fileSizeBytes).isEqualTo(5000L)
        assertThat(detail.readAlong).isNull()
        assertThat(stale.exists()).isFalse()

        // Asked again (the player, Home), the copies are kept rather than made again.
        files.forEach { it.setLastModified(1_000L) }
        assertThat(audiobooks.detail(book)!!.audio!!.tracks.map { it.url }).isEqualTo(audio.tracks.map { it.url })
        assertThat(files.map { it.lastModified() }).containsExactly(1_000L, 1_000L)
    }

    @Test
    fun `nothing plays until the EPUB with its narration is kept`() = runTest {
        val folder = temp.newFolder("narration")
        val notKept = NarrationAudiobooks(noServer, narration(Downloads(null, null), folder))
        assertThat(notKept.needsDownload(book)).isTrue()
        assertThat(notKept.detail(book)).isNull()

        // "Book only": the plain ebook is kept, which has no narration.
        val textOnly = NarrationAudiobooks(noServer, narration(Downloads(epub().absolutePath, ebookHref), folder))
        assertThat(textOnly.needsDownload(book)).isTrue()
        assertThat(textOnly.detail(book)).isNull()
    }

    @Test
    fun `narration the server streams needs no download`() = runTest {
        val streamed = book.copy(readAlong = book.readAlong!!.copy(embedded = false))
        val audiobooks = NarrationAudiobooks(noServer, narration(Downloads(null, null), temp.newFolder("n")))
        assertThat(audiobooks.needsDownload(streamed)).isFalse()
    }
}

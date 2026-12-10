package net.dexxicon.reader.core.data.webdav

import net.dexxicon.reader.core.data.webdav.WebDavAudiobooks.Part
import net.dexxicon.reader.core.model.AudioTrack
import net.dexxicon.reader.core.model.Chapter
import net.dexxicon.reader.core.model.ContentFormat
import net.dexxicon.reader.core.serverapi.webdav.WebDavEntry
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** issue #642 — which audio files make one book, and how its files play end to end. */
class WebDavAudiobooksTest {

    private fun file(name: String) = WebDavEntry("http://x/$name", "/$name", name, isFolder = false, size = 100)
    private fun folder(name: String) = WebDavEntry("http://x/$name/", "/$name/", name, isFolder = true)

    @Test
    fun audioFilesAreAudiobooks() {
        listOf("a.mp3", "b.M4B", "c.m4a", "d.flac").forEach {
            assertEquals(ContentFormat.AUDIOBOOK, WebDavFormats.formatOf(it), it)
            assertTrue(WebDavAudiobooks.isAudio(it))
        }
        assertNull(WebDavFormats.formatOf("e.ogg"), "not played on iOS, so not listed")
        assertEquals("audio/mpeg", WebDavFormats.mediaType(ContentFormat.AUDIOBOOK, "a.mp3"))
        assertEquals("audio/mp4", WebDavFormats.mediaType(ContentFormat.AUDIOBOOK, "b.m4b"))
    }

    @Test
    fun aFolderOfTwoOrMoreAudioFilesIsOneBookInNaturalOrder() {
        val entries = listOf(file("10.mp3"), file("2.mp3"), file("1.mp3"), file("cover.jpg"), file("notes.txt"), file("._1.mp3"), folder("Extras"))
        assertEquals(listOf("1.mp3", "2.mp3", "10.mp3"), WebDavAudiobooks.bookParts(entries, isLibraryTop = false).map { it.name })
    }

    @Test
    fun aLibrarysOwnFolderOneFileAndM4bFilesAreNotGrouped() {
        val two = listOf(file("a.mp3"), file("b.mp3"))
        assertTrue(WebDavAudiobooks.bookParts(two, isLibraryTop = true).isEmpty(), "loose files in a library are books of their own")
        assertTrue(WebDavAudiobooks.bookParts(listOf(file("a.mp3")), isLibraryTop = false).isEmpty(), "one file is a book of its own")
        assertTrue(WebDavAudiobooks.bookParts(listOf(file("Book 1.m4b"), file("Book 2.m4b")), isLibraryTop = false).isEmpty(), "M4B files are whole books")
        assertEquals(
            listOf("01.mp3", "02.mp3"),
            WebDavAudiobooks.bookParts(listOf(file("01.mp3"), file("02.mp3"), file("Bonus.m4b")), isLibraryTop = false).map { it.name },
            "an M4B beside a book's files stays a book of its own",
        )
    }

    @Test
    fun aFoldersCoverPicture() {
        assertEquals("Folder.JPG", WebDavAudiobooks.coverImage(listOf(file("art.png"), file("Folder.JPG"), file("1.mp3")))?.name)
        assertEquals("art.png", WebDavAudiobooks.coverImage(listOf(file("art.png"), file("1.mp3")))?.name)
        assertNull(WebDavAudiobooks.coverImage(listOf(file("a.png"), file("b.png"))))
    }

    @Test
    fun playOrderFollowsTrackNumbersOnlyWhenEveryFileHasItsOwn() {
        val parts = listOf(Part("u1", "a.mp3", 1, track = 2), Part("u2", "b.mp3", 1, track = 1))
        assertEquals(listOf("b.mp3", "a.mp3"), WebDavAudiobooks.playOrder(parts).map { it.fileName })
        val discs = listOf(Part("u1", "a.mp3", 1, track = 1, disc = 2), Part("u2", "b.mp3", 1, track = 1, disc = 1))
        assertEquals(listOf("b.mp3", "a.mp3"), WebDavAudiobooks.playOrder(discs).map { it.fileName })
        val clash = listOf(Part("u1", "b.mp3", 1, track = 1), Part("u2", "a.mp3", 1, track = 1))
        assertEquals(listOf("a.mp3", "b.mp3"), WebDavAudiobooks.playOrder(clash).map { it.fileName }, "same track twice: by name")
        val missing = listOf(Part("u1", "b.mp3", 1, track = 1), Part("u2", "a.mp3", 1))
        assertEquals(listOf("a.mp3", "b.mp3"), WebDavAudiobooks.playOrder(missing).map { it.fileName })
    }

    @Test
    fun severalFilesPlayEndToEndOneChapterEach() {
        val info = WebDavAudiobooks.info(
            listOf(
                Part("http://x/01.mp3", "01 Departure.mp3", 60_000, title = "Book"),
                Part("http://x/02.mp3", "02 Arrival.mp3", 45_000, title = "Book"),
            ),
        )
        assertEquals(105_000L, info.durationMs)
        assertEquals(
            listOf(AudioTrack("http://x/01.mp3", 0, 60_000, "mp3"), AudioTrack("http://x/02.mp3", 60_000, 45_000, "mp3")),
            info.tracks,
        )
        assertEquals(listOf(Chapter("01 Departure", 0), Chapter("02 Arrival", 60_000)), info.chapters, "the same title on each: file names")
    }

    @Test
    fun distinctTitleTagsNameTheChaptersAndAFilesOwnChaptersMoveWithIt() {
        val info = WebDavAudiobooks.info(
            listOf(
                Part("u1", "1.mp3", 10_000, title = "Prologue"),
                Part("u2", "2.m4a", 20_000, title = "Part One", chapters = listOf(Chapter("", 0), Chapter("Later", 15_000))),
            ),
        )
        assertEquals(listOf(Chapter("Prologue", 0), Chapter("Chapter 2", 10_000), Chapter("Later", 25_000)), info.chapters)
    }

    @Test
    fun oneFilePlaysAloneWithItsOwnChapters() {
        val info = WebDavAudiobooks.info(listOf(Part("u", "Harbour.m4b", 65_000, chapters = listOf(Chapter("Opening", 0), Chapter("", 30_000)))))
        assertEquals(65_000L, info.durationMs)
        assertTrue(info.tracks.isEmpty(), "a single file is the book's acquisition")
        assertEquals(listOf(Chapter("Opening", 0), Chapter("Chapter 2", 30_000)), info.chapters)
    }
}

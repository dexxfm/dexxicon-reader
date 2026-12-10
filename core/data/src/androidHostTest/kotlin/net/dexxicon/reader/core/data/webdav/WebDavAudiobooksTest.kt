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
        assertEquals(ContentFormat.AUDIOBOOK, WebDavFormats.formatOf("e.ogg"), "Android plays OGG")
        listOf("e.ogg", "f.OPUS", "g.oga").forEach {
            assertTrue(WebDavAudiobooks.isAudio(it, playsOgg = true), it)
            assertTrue(!WebDavAudiobooks.isAudio(it, playsOgg = false), "$it isn't listed on iPhone and iPad")
        }
        assertEquals("audio/ogg", WebDavAudiobooks.mediaType("f.opus"))
        assertNull(WebDavFormats.formatOf("h.wav"))
        assertEquals("audio/mpeg", WebDavFormats.mediaType(ContentFormat.AUDIOBOOK, "a.mp3"))
        assertEquals("audio/mp4", WebDavFormats.mediaType(ContentFormat.AUDIOBOOK, "b.m4b"))
    }

    @Test
    fun aFolderOfTwoOrMoreAudioFilesIsOneBookInNaturalOrder() {
        val entries = listOf(file("10.mp3"), file("2.mp3"), file("1.mp3"), file("cover.jpg"), file("notes.txt"), file("._1.mp3"), folder("Extras"))
        assertEquals(listOf("1.mp3", "2.mp3", "10.mp3"), WebDavAudiobooks.bookParts(entries, isLibraryTop = false).map { it.relativePath })
    }

    @Test
    fun aLibrarysOwnFolderOneFileAndM4bFilesAreNotGrouped() {
        val two = listOf(file("a.mp3"), file("b.mp3"))
        assertTrue(WebDavAudiobooks.bookParts(two, isLibraryTop = true).isEmpty(), "loose files in a library are books of their own")
        assertTrue(WebDavAudiobooks.bookParts(listOf(file("a.mp3")), isLibraryTop = false).isEmpty(), "one file is a book of its own")
        assertTrue(WebDavAudiobooks.bookParts(listOf(file("Book 1.m4b"), file("Book 2.m4b")), isLibraryTop = false).isEmpty(), "M4B files are whole books")
        assertEquals(
            listOf("01.mp3", "02.mp3"),
            WebDavAudiobooks.bookParts(listOf(file("01.mp3"), file("02.mp3"), file("Bonus.m4b")), isLibraryTop = false).map { it.relativePath },
            "an M4B beside a book's files stays a book of its own",
        )
    }

    @Test
    fun discFolderNames() {
        mapOf("CD1" to 1, "cd 02" to 2, "CD-3" to 3, "Disc 4" to 4, "disc_5" to 5, "Disk 6" to 6, "DISK07" to 7, "Disc 8 - The Return" to 8, "CD 9 (Bonus)" to 9, "Disc.10" to 10)
            .forEach { (name, n) -> assertEquals(n, WebDavAudiobooks.discNumber(name), name) }
        listOf("Discography", "CDs", "Parts", "Part Time", "Disc One Extras", "Disc 1 Extras", "Extras", "Book 2", "CD1x", "Partone", "Ptolemy", "Disc Zero", "Part Twentyone")
            .forEach { assertNull(WebDavAudiobooks.discNumber(it), it) }
    }

    @Test
    fun wordNumberedDiscsAndPartFolders() {
        mapOf(
            "Disc One" to 1, "CD Two" to 2, "Disk Three" to 3, "disc-four" to 4, "CD_Twelve" to 12, "Disc Seventeen" to 17, "Disc Twenty" to 20,
            "Part 1" to 1, "Part One" to 1, "Pt 2" to 2, "Pt. 3" to 3, "pt.4" to 4, "Part 01 - The Return" to 1, "PART FIVE (Finale)" to 5,
            "Part 3 of 4" to 3, "Disc One of Two" to 1, "Part Second" to 2, "Disc Seventeenth" to 17, "Part 2nd" to 2, "Disc One - Extras" to 1,
        ).forEach { (name, n) -> assertEquals(n, WebDavAudiobooks.discNumber(name), name) }
    }

    @Test
    fun partAndWordDiscFoldersJoinInNumberOrder() {
        val discs = listOf(
            "Part Three" to listOf(file("a.mp3")),
            "Part 1" to listOf(file("a.mp3")),
            "Part Two - Dusk" to listOf(file("a.mp3")),
            "Part Time" to listOf(file("x.mp3")),
        )
        assertEquals(
            listOf("Part 1/a.mp3", "Part Two - Dusk/a.mp3", "Part Three/a.mp3"),
            WebDavAudiobooks.bookParts(emptyList(), isLibraryTop = false, discs = discs).map { it.relativePath },
        )
    }

    @Test
    fun discFoldersAreJoinedInDiscOrderAfterTheFoldersOwnFiles() {
        val discs = listOf(
            "CD10" to listOf(file("1.mp3")),
            "CD2" to listOf(file("2.mp3"), file("1.mp3"), file("Bonus.m4b")),
            "CD1" to listOf(file("1.mp3"), file("cover.jpg")),
            "Extras" to listOf(file("x.mp3")),
        )
        val parts = WebDavAudiobooks.bookParts(listOf(file("intro.mp3")), isLibraryTop = false, discs = discs)
        assertEquals(listOf("intro.mp3", "CD1/1.mp3", "CD2/1.mp3", "CD2/2.mp3", "CD10/1.mp3"), parts.map { it.relativePath })
        assertEquals(listOf(null, 1, 2, 2, 10), parts.map { it.disc })
        val single = WebDavAudiobooks.bookParts(emptyList(), isLibraryTop = false, discs = listOf("CD1" to listOf(file("1.mp3")), "CD2" to listOf(file("1.mp3"))))
        assertEquals(2, single.size, "one file on each of two discs is one book")
        assertEquals(listOf("CD1"), WebDavAudiobooks.discFolders(listOf(folder("CD1"), folder("Extras"), file("CD2"))).map { it.name })
    }

    @Test
    fun albumsAgreeIgnoringCaseSpacingDiscNumbersAndMissingTags() {
        assertTrue(WebDavAudiobooks.albumsAgree(listOf("Glass Coast (Disc 1)", "glass  coast [CD 2]", "Glass Coast - Disk 3 of 3", null)))
        assertTrue(WebDavAudiobooks.albumsAgree(listOf(null, null)), "not read yet: the folder rule stands")
        assertTrue(!WebDavAudiobooks.albumsAgree(listOf("Harbor Songs", "Night Trains")))
        assertTrue(!WebDavAudiobooks.albumsAgree(listOf("Harbor Songs", null, "Night Trains")))
        assertEquals("Glass Coast", WebDavAudiobooks.bookAlbum("Glass Coast, CD2"))
        assertEquals("CD Player Stories", WebDavAudiobooks.bookAlbum("CD Player Stories"))
        assertEquals("Glass Coast", WebDavAudiobooks.bookAlbum("Glass Coast (Disc Two)"))
        assertTrue(!WebDavAudiobooks.albumsAgree(listOf("Saga (Part 1)", "Saga (Part 2)")), "a part number may name a book of its own")
        assertNull(WebDavAudiobooks.bookAlbum("  "))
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
        // Disc folders: the same file names on each disc, tracks numbered per disc.
        val folders = listOf(Part("cd2/1", "1.mp3", 1, track = 1, folderDisc = 2), Part("cd1/2", "2.mp3", 1, track = 2, folderDisc = 1), Part("cd1/1", "1.mp3", 1, track = 1, folderDisc = 1))
        assertEquals(listOf("cd1/1", "cd1/2", "cd2/1"), WebDavAudiobooks.playOrder(folders).map { it.url })
        val untagged = folders.map { it.copy(track = null) }
        assertEquals(listOf("cd1/1", "cd1/2", "cd2/1"), WebDavAudiobooks.playOrder(untagged).map { it.url }, "by disc folder, then name")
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

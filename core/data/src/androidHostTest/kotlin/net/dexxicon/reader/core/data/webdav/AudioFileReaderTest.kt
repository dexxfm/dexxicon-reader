package net.dexxicon.reader.core.data.webdav

import kotlinx.coroutines.test.runTest
import net.dexxicon.reader.core.data.webdav.AudioFixtures.PNG
import net.dexxicon.reader.core.data.webdav.AudioFixtures.apic
import net.dexxicon.reader.core.data.webdav.AudioFixtures.box
import net.dexxicon.reader.core.data.webdav.AudioFixtures.chap
import net.dexxicon.reader.core.data.webdav.AudioFixtures.chpl
import net.dexxicon.reader.core.data.webdav.AudioFixtures.id3
import net.dexxicon.reader.core.data.webdav.AudioFixtures.id3Text
import net.dexxicon.reader.core.data.webdav.AudioFixtures.ilstCover
import net.dexxicon.reader.core.data.webdav.AudioFixtures.ilstText
import net.dexxicon.reader.core.data.webdav.AudioFixtures.ilstTrack
import net.dexxicon.reader.core.data.webdav.AudioFixtures.meta
import net.dexxicon.reader.core.data.webdav.AudioFixtures.mp3Audio
import net.dexxicon.reader.core.data.webdav.AudioFixtures.mvhd
import net.dexxicon.reader.core.data.webdav.AudioFixtures.qtSample
import net.dexxicon.reader.core.data.webdav.AudioFixtures.textTrak
import net.dexxicon.reader.core.data.webdav.AudioFixtures.txxx
import net.dexxicon.reader.core.model.Chapter
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** issue #642 — an audio file's length, tags, chapters and cover, read a few ranges at a time. */
class AudioFileReaderTest {

    private suspend fun read(bytes: ByteArray, name: String, withCover: Boolean = true) =
        AudioFileReader.read(AudioFixtures.Reader(bytes), bytes.size.toLong(), name, withCover)!!

    @Test
    fun mp3TagsChaptersCoverAndXingLength() = runTest {
        val tag = id3(
            id3Text("TIT2", "The Long Road"),
            id3Text("TALB", "The Long Road", encoding = 1),
            id3Text("TPE1", "Ada Fenwick", encoding = 0),
            id3Text("TCOM", "Milo Grant"),
            id3Text("TRCK", "3/12"),
            txxx("NARRATOR", "Iris Vale"),
            chap("c1", 0, 4000, "Departure"),
            chap("c2", 4000, 9000, "Arrival"),
            apic(PNG),
            padding = 32,
        )
        // 1000 frames of 1152 samples at 44.1 kHz.
        val details = read(tag + mp3Audio(2048, xingFrames = 1000), "01.mp3")
        assertEquals(26_122L, details.durationMs)
        assertEquals("The Long Road", details.title)
        assertEquals("The Long Road", details.album, "UTF-16 with a byte-order mark")
        assertEquals(listOf("Ada Fenwick"), details.authors)
        assertEquals(listOf("Iris Vale"), details.narrators, "a narrator tag wins over the composer")
        assertEquals(3, details.trackNumber)
        assertEquals(listOf(Chapter("Departure", 0), Chapter("Arrival", 4000)), details.chapters)
        assertContentEquals(PNG, details.cover)
        assertEquals("png", details.coverExtension)
    }

    @Test
    fun aConstantRateMp3IsTimedByItsBitrateAndTheComposerNarrates() = runTest {
        val tag = id3(id3Text("TALB", "Quiet Hours"), id3Text("TCOM", "Milo Grant"))
        // 160,000 bytes at 128 kbps: ten seconds.
        val details = read(tag + mp3Audio(160_000), "a.mp3")
        assertEquals(10_000L, details.durationMs)
        assertEquals(listOf("Milo Grant"), details.narrators)
    }

    @Test
    fun withoutCoverABigTagIsNotReadWhole() = runTest {
        val big = ByteArray(300_000) { 7 }
        val bytes = id3(id3Text("TIT2", "Part 2"), apic(big)) + mp3Audio(4096, xingFrames = 10)
        val reader = AudioFixtures.Reader(bytes)
        val details = AudioFileReader.read(reader, bytes.size.toLong(), "02.mp3", withCover = false)!!
        assertEquals("Part 2", details.title)
        assertNull(details.cover)
        assertEquals(261L, details.durationMs)
        assertTrue(reader.bytesRead < 80_000, "read ${reader.bytesRead} bytes")
    }

    @Test
    fun m4bTagsNeroChaptersAndLengthWithMoovAfterABigMdat() = runTest {
        val ftyp = box("ftyp", "M4B ".toByteArray() + ByteArray(4))
        val mdat = box("mdat", ByteArray(500_000))
        val moov = box(
            "moov",
            mvhd(1000, 65_000),
            box(
                "udta",
                chpl(0L to "Opening", 30_000L to "Closing"),
                meta(ilstText("©nam", "Harbour Lights"), ilstText("©ART", "Ada Fenwick"), ilstText("©wrt", "Iris Vale"), ilstCover(PNG), ilstTrack(2)),
            ),
        )
        val bytes = ftyp + mdat + moov
        val reader = AudioFixtures.Reader(bytes)
        val details = AudioFileReader.read(reader, bytes.size.toLong(), "Harbour Lights.m4b", withCover = true)!!
        assertEquals(65_000L, details.durationMs)
        assertEquals("Harbour Lights", details.title)
        assertEquals(listOf("Ada Fenwick"), details.authors)
        assertEquals(listOf("Iris Vale"), details.narrators)
        assertEquals(2, details.trackNumber)
        assertEquals(listOf(Chapter("Opening", 0), Chapter("Closing", 30_000)), details.chapters)
        assertContentEquals(PNG, details.cover)
        assertTrue(reader.bytesRead < 100_000, "the audio itself isn't read: ${reader.bytesRead} bytes")
    }

    @Test
    fun m4bQuickTimeChapterTrack() = runTest {
        val ftyp = box("ftyp", "M4A ".toByteArray() + ByteArray(4))
        val samples = qtSample("Intro") + qtSample("Main part")
        // The samples sit in mdat, right after its header, which comes after ftyp.
        val mdat = box("mdat", samples)
        val offset = ftyp.size + 8
        val trak = textTrak(timescale = 600, durations = listOf(6_000, 12_000), sizes = listOf(7, 11), sampleOffset = offset)
        val bytes = ftyp + mdat + box("moov", mvhd(600, 18_000), trak)
        val details = read(bytes, "book.m4a")
        assertEquals(30_000L, details.durationMs)
        assertEquals(listOf(Chapter("Intro", 0), Chapter("Main part", 10_000)), details.chapters)
    }

    @Test
    fun flacStreamInfoCommentsChaptersAndPicture() = runTest {
        val bytes = AudioFixtures.flac(
            sampleRate = 44_100,
            samples = 441_000,
            comments = listOf(
                "TITLE=Night Ferry", "ALBUM=Night Ferry", "ARTIST=Ada Fenwick", "TRACKNUMBER=4",
                "CHAPTER001=00:00:00.000", "CHAPTER001NAME=Boarding", "CHAPTER002=00:00:05.500", "CHAPTER002NAME=Crossing",
            ),
            picture = PNG,
        )
        val details = read(bytes, "night.flac")
        assertEquals(10_000L, details.durationMs)
        assertEquals("Night Ferry", details.album)
        assertEquals(4, details.trackNumber)
        assertEquals(listOf(Chapter("Boarding", 0), Chapter("Crossing", 5_500)), details.chapters)
        assertContentEquals(PNG, details.cover)
    }

    @Test
    fun oggVorbisCommentsChaptersAndLengthFromTheLastPage() = runTest {
        val bytes = AudioFixtures.oggVorbis(
            sampleRate = 44_100,
            samples = 441_000,
            comments = listOf(
                "TITLE=Salt Roads", "ALBUM=Salt Roads", "ARTIST=Ada Fenwick", "DESCRIPTION=" + "x".repeat(300),
                "CHAPTER001=00:00:00.000", "CHAPTER001NAME=Inland", "CHAPTER002=00:00:04.000", "CHAPTER002NAME=Coast",
            ),
            audioBytes = 120_000,
        )
        val reader = AudioFixtures.Reader(bytes)
        val details = AudioFileReader.read(reader, bytes.size.toLong(), "salt.ogg", withCover = false)!!
        assertEquals(10_000L, details.durationMs)
        assertEquals("Salt Roads", details.album)
        assertEquals(listOf("Ada Fenwick"), details.authors)
        assertEquals(listOf(Chapter("Inland", 0), Chapter("Coast", 4_000)), details.chapters)
        assertTrue(reader.bytesRead < bytes.size, "the middle isn't read")
    }

    @Test
    fun opusLengthLeavesOutThePreSkip() = runTest {
        val details = read(AudioFixtures.opus(ms = 3_000, preSkip = 312, comments = listOf("TITLE=Tin Bell", "TRACKNUMBER=2/9")), "bell.opus")
        assertEquals(3_000L, details.durationMs)
        assertEquals("Tin Bell", details.title)
        assertEquals(2, details.trackNumber)
    }

    @Test
    fun unknownAndBrokenFilesReadAsNothingOrLengthOnly() = runTest {
        assertNull(AudioFileReader.read(AudioFixtures.Reader(ByteArray(10)), 10, "a.wav", withCover = true))
        val junk = ByteArray(2000) { 0x41 }
        val details = AudioFileReader.read(AudioFixtures.Reader(junk), junk.size.toLong(), "junk.mp3", withCover = true)!!
        assertNull(details.durationMs)
        assertNull(details.title)
        assertNull(AudioFileReader.read(AudioFixtures.Reader(junk), junk.size.toLong(), "junk.m4b", withCover = true))
    }

    @Test
    fun vorbisClockTimes() {
        assertEquals(3_723_450L, AudioFileReader.clockMs("01:02:03.45"))
        assertEquals(5_000L, AudioFileReader.clockMs("0:00:05"))
        assertNull(AudioFileReader.clockMs("soon"))
    }
}

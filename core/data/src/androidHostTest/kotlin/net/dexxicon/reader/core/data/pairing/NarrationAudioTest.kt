package net.dexxicon.reader.core.data.pairing

import com.google.common.truth.Truth.assertThat
import net.dexxicon.reader.core.datastore.KnownPair
import net.dexxicon.reader.core.datastore.PairingSettings
import net.dexxicon.reader.core.model.AudioTrack
import net.dexxicon.reader.core.model.BookDetail
import net.dexxicon.reader.core.model.BookSummary
import net.dexxicon.reader.core.model.Chapter
import net.dexxicon.reader.core.model.ContentFormat
import net.dexxicon.reader.core.model.NarrationClip
import net.dexxicon.reader.core.model.NarrationPlaylist
import net.dexxicon.reader.core.model.NarrationSection
import net.dexxicon.reader.core.model.ReadAlongInfo
import net.dexxicon.reader.core.model.ServerType
import org.junit.Test

/** issue #617 — Listen on a book with only a read-along, and Settings' Paired books. */
class NarrationAudioTest {

    private fun book(format: ContentFormat = ContentFormat.EPUB, readAlong: ReadAlongInfo? = narration()) = BookDetail(
        summary = BookSummary(id = "41", serverId = "s1", title = "Tidewater", format = format),
        readAlong = readAlong,
    )

    private fun narration(embedded: Boolean = false) = ReadAlongInfo(
        fileId = 401,
        durationSeconds = 35.0,
        href = "https://example.test/book.epub",
        sizeBytes = null,
        textOnlyHref = "https://example.test/book-text.epub",
        embedded = embedded,
    )

    private fun clip(audio: String, begin: Double, end: Double?, section: Int) =
        NarrationClip("text/ch$section.xhtml", "s$begin", audio, begin, end, section)

    @Test
    fun `a narration id names its book and nothing else`() {
        val id = NarrationAudio.idOf("41")
        assertThat(NarrationAudio.isNarration(id)).isTrue()
        assertThat(NarrationAudio.bookIdOf(id)).isEqualTo("41")
        assertThat(NarrationAudio.isNarration("41")).isFalse()
        assertThat(NarrationAudio.bookIdOf("41")).isNull()
        assertThat(NarrationAudio.isNarration("~narration")).isFalse()
    }

    @Test
    fun `an audiobook half names its book, and pairs only with that book on that server`() {
        val id = AudiobookHalf.idOf("b6")
        assertThat(AudiobookHalf.isHalf(id)).isTrue()
        assertThat(AudiobookHalf.bookIdOf(id)).isEqualTo("b6")
        assertThat(AudiobookHalf.isHalf("b6")).isFalse()
        assertThat(AudiobookHalf.isHalf("~audiobook")).isFalse()
        assertThat(AudiobookHalf.sameBook("st::b6", "st::$id")).isTrue()
        assertThat(AudiobookHalf.sameBook("st::$id", "st::b6")).isTrue()
        // Never itself, another server, or another book.
        assertThat(AudiobookHalf.sameBook("st::b6", "st::b6")).isFalse()
        assertThat(AudiobookHalf.sameBook("st::$id", "st::$id")).isFalse()
        assertThat(AudiobookHalf.sameBook("other::b6", "st::$id")).isFalse()
        assertThat(AudiobookHalf.sameBook("st::b7", "st::$id")).isFalse()
    }

    @Test
    fun `a narration and an audiobook half keep their place on the device, a book doesn't`() {
        assertThat(keepsPlaceOnDevice(NarrationAudio.idOf("41"), ServerType.STORYTELLER)).isTrue()
        assertThat(keepsPlaceOnDevice(AudiobookHalf.idOf("b6"), ServerType.STORYTELLER)).isTrue()
        assertThat(keepsPlaceOnDevice("b6", ServerType.STORYTELLER)).isFalse()
        assertThat(keepsPlaceOnDevice(AudiobookHalf.idOf("b6"), null)).isTrue()
    }

    @Test
    fun `a BookOrbit audiobook half syncs its place, as its book, and a narration still doesn't`() {
        // issue #755 — BookOrbit keeps a merged book's audiobook place apart from its text's.
        assertThat(keepsPlaceOnDevice(AudiobookHalf.idOf("42"), ServerType.BOOKORBIT)).isFalse()
        assertThat(keepsPlaceOnDevice(NarrationAudio.idOf("42"), ServerType.BOOKORBIT)).isTrue()
        assertThat(AudiobookHalf.serverBookId(AudiobookHalf.idOf("42"))).isEqualTo("42")
        assertThat(AudiobookHalf.serverBookId("42")).isEqualTo("42")
    }

    @Test
    fun `an Audiobookshelf audiobook half syncs its place too`() {
        // issue #873 — one record per item, with the listening and the reading place side by side.
        assertThat(keepsPlaceOnDevice(AudiobookHalf.idOf("li_1"), ServerType.AUDIOBOOKSHELF)).isFalse()
        assertThat(keepsPlaceOnDevice(NarrationAudio.idOf("li_1"), ServerType.AUDIOBOOKSHELF)).isTrue()
        assertThat(AudiobookHalf.syncsPlace(ServerType.AUDIOBOOKSHELF)).isTrue()
        assertThat(AudiobookHalf.syncsPlace(ServerType.STORYTELLER)).isFalse()
    }

    @Test
    fun `Listen comes with a read-along the server streams`() {
        assertThat(NarrationAudio.canListen(book())).isTrue()
    }

    @Test
    fun `Listen comes with narration inside the EPUB too`() {
        assertThat(NarrationAudio.canListen(book(readAlong = narration(embedded = true)))).isTrue()
    }

    @Test
    fun `no Listen with no read-along, or for an audiobook`() {
        assertThat(NarrationAudio.canListen(book(readAlong = null))).isFalse()
        assertThat(NarrationAudio.canListen(book(format = ContentFormat.AUDIOBOOK))).isFalse()
    }

    @Test
    fun `the narration plays as its audio files one after another, a chapter per named section`() {
        val playlist = NarrationPlaylist(
            clips = listOf(
                clip("audio/a.mp3", 0.0, 10.0, 0),
                clip("audio/a.mp3", 10.0, 20.0, 1),
                clip("audio/b.MP3", 0.0, 15.0, 2),
            ),
            sections = listOf(
                NarrationSection(0, "text/ch0.xhtml", "Chapter 1"),
                NarrationSection(1, "text/ch1.xhtml", "Chapter 2"),
                NarrationSection(2, "text/ch2.xhtml", "Chapter 3"),
            ),
        )
        val audio = narrationAudiobook(playlist, listOf("https://x/a", "https://x/b"))
        assertThat(audio.durationMs).isEqualTo(35_000L)
        assertThat(audio.chapters).containsExactly(
            Chapter("Chapter 1", 0L),
            Chapter("Chapter 2", 10_000L),
            Chapter("Chapter 3", 20_000L),
        ).inOrder()
        assertThat(audio.tracks).containsExactly(
            AudioTrack("https://x/a", 0L, 20_000L, "mp3"),
            AudioTrack("https://x/b", 20_000L, 15_000L, "mp3"),
        ).inOrder()
    }

    @Test
    fun `one audio file needs no tracks, and an unnamed section adds no chapter`() {
        val playlist = NarrationPlaylist(
            clips = listOf(
                clip("a.m4a", 0.0, 30.0, 0),
                clip("a.m4a", 30.0, 50.0, 1),
                clip("a.m4a", 50.0, null, 2),
                clip("a.m4a", 60.0, 70.0, 3),
            ),
            sections = listOf(
                NarrationSection(0, "c0", "Opening"),
                NarrationSection(1, "c1", null),
                NarrationSection(2, "c2", "Chapter 1"),
                NarrationSection(3, "c3", "Chapter 1"),
            ),
        )
        val audio = narrationAudiobook(playlist, listOf("https://x/a"))
        assertThat(audio.tracks).isEmpty()
        assertThat(audio.durationMs).isEqualTo(70_000L)
        assertThat(audio.chapters).containsExactly(Chapter("Opening", 0L), Chapter("Chapter 1", 50_000L)).inOrder()
    }

    @Test
    fun `the book's chapter finds the same chapter of the narration`() {
        val playlist = NarrationPlaylist(
            clips = listOf(
                clip("a.mp3", 0.0, 10.0, 0),
                clip("a.mp3", 10.0, 20.0, 1),
                clip("b.mp3", 0.0, 15.0, 2),
            ),
            sections = listOf(
                NarrationSection(0, "c0", "Chapter 1"),
                NarrationSection(1, "c1", "Chapter 2"),
                NarrationSection(2, "c2", "Chapter 3"),
            ),
        )
        val audio = narrationAudiobook(playlist, listOf("a", "b"))
        val place = audioPlaceFor(BookPlace("Chapter 3", 0.7), audio.chapters, audio.durationMs)
        assertThat(place?.positionMs).isEqualTo(20_000L)
    }

    @Test
    fun `an audiobook played to its end counts as not started, so the book's place is carried`() {
        assertThat(listenedPlaceMs(55_000L, 55_000L)).isNull()
        assertThat(listenedPlaceMs(52_000L, 55_000L)).isNull()
        assertThat(listenedPlaceMs(0L, 55_000L)).isNull()
        assertThat(listenedPlaceMs(null, 55_000L)).isNull()
        assertThat(listenedPlaceMs(30_000L, 55_000L)).isEqualTo(30_000L)
        assertThat(switchOutcome(36_000L, listenedPlaceMs(55_000L, 55_000L), null, net.dexxicon.reader.core.datastore.PairSwitch.ASK))
            .isEqualTo(SwitchOutcome.CARRY)
    }

    @Test
    fun `Paired books lists what's paired, not what was taken apart by hand`() {
        val settings = PairingSettings(
            byHand = mapOf(
                "s1::2" to PairingSettings.UNPAIRED,
                "s1::3" to "s2::30",
                "s1::4" to "s2::99",
            ),
            known = listOf(
                KnownPair("s1::1", "s2::10", "One", "One (Unabridged)"),
                KnownPair("s1::2", "s2::20", "Two", "Two"),
                KnownPair("s1::3", "s2::30", "Three", "Three"),
                KnownPair("s1::4", "s2::40", "Four", "Four"),
            ),
        )
        assertThat(settings.pairs.map { it.bookKey }).containsExactly("s1::1", "s1::3").inOrder()
        assertThat(settings.pairedByHand).isEqualTo(1)
    }
}

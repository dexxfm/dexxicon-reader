package net.dexxicon.reader.core.model

import com.google.common.truth.Truth.assertThat
import org.junit.Test

/** issue #495 — finding the sentence being read from where the audio is. */
class NarrationPlaylistTest {

    private fun clip(text: String, id: String?, audio: String, begin: Double, end: Double?, section: Int) =
        NarrationClip(text, id, audio, begin, end, section)

    // ch1 is read by a1.mp3, with a stretch (4–6 s) the narration skips; ch2 by a2.mp3.
    private val playlist = NarrationPlaylist(
        clips = listOf(
            clip("OEBPS/ch1.xhtml", "s1", "OEBPS/audio/a1.mp3", 0.0, 2.0, 0),
            clip("OEBPS/ch1.xhtml", "s2", "OEBPS/audio/a1.mp3", 2.0, 4.0, 0),
            clip("OEBPS/ch1.xhtml", "s3", "OEBPS/audio/a1.mp3", 6.0, 8.0, 0),
            clip("OEBPS/ch2.xhtml", "s4", "OEBPS/audio/a2.mp3", 0.0, 3.0, 1),
        ),
        sections = listOf(NarrationSection(0, "OEBPS/ch1.xhtml", "Letter 1"), NarrationSection(1, "OEBPS/ch2.xhtml", null)),
    )

    @Test
    fun `audio files are listed in the order narration reaches them`() {
        assertThat(playlist.audioHrefs).containsExactly("OEBPS/audio/a1.mp3", "OEBPS/audio/a2.mp3").inOrder()
    }

    @Test
    fun `the clip being read is found by file and time`() {
        assertThat(playlist.clipAt(0, 0.0)).isEqualTo(0)
        assertThat(playlist.clipAt(0, 1.99)).isEqualTo(0)
        assertThat(playlist.clipAt(0, 2.0)).isEqualTo(1)
        assertThat(playlist.clipAt(0, 7.0)).isEqualTo(2)
        assertThat(playlist.clipAt(1, 1.0)).isEqualTo(3)
    }

    @Test
    fun `a stretch the narration skips has no clip`() {
        assertThat(playlist.clipAt(0, 5.0)).isNull()
        assertThat(playlist.clipAt(0, 9.0)).isNull()
        assertThat(playlist.clipAt(7, 1.0)).isNull()
    }

    @Test
    fun `a clip runs on into the next only when it starts where this one stops in the same file`() {
        assertThat(playlist.followsOn(0)).isTrue()
        assertThat(playlist.followsOn(1)).isFalse()
        assertThat(playlist.followsOn(2)).isFalse()
        assertThat(playlist.followsOn(3)).isTrue()
    }

    @Test
    fun `a clip with no end runs to the next one in its file`() {
        val open = NarrationPlaylist(
            listOf(
                clip("a.xhtml", "x", "a.mp3", 0.0, null, 0),
                clip("a.xhtml", "y", "a.mp3", 1.5, null, 0),
            ),
        )
        assertThat(open.endOf(0)).isEqualTo(1.5)
        assertThat(open.endOf(1)).isNull()
        assertThat(open.clipAt(0, 100.0)).isEqualTo(1)
    }

    @Test
    fun `narration time counts only the clips, as BookOrbit does`() {
        assertThat(playlist.durationSeconds).isEqualTo(9.0)
        val position = playlist.positionOf(2, 7.0)
        assertThat(position.seconds).isEqualTo(5.0)
        assertThat(position.fraction).isWithin(1e-9).of(5.0 / 9.0)
        assertThat(playlist.clipAtNarrationTime(5.0)).isEqualTo(2)
        assertThat(playlist.clipAtNarrationTime(0.0)).isEqualTo(0)
    }

    @Test
    fun `the server's duration wins over the sum of the clips`() {
        val withDuration = NarrationPlaylist(playlist.clips, durationSeconds = 18.0)
        assertThat(withDuration.positionOf(3, 3.0).fraction).isWithin(1e-9).of(0.5)
    }

    @Test
    fun `sentences are found by document and element id`() {
        assertThat(playlist.clipFor("/OEBPS/ch1.xhtml#s3")).isEqualTo(0)
        assertThat(playlist.clipFor("OEBPS/ch1.xhtml", "s3")).isEqualTo(2)
        assertThat(playlist.clipFor("OEBPS/ch2.xhtml", "missing")).isNull()
        assertThat(playlist.fragmentsIn("OEBPS/ch1.xhtml")).containsExactly("s1", "s2", "s3").inOrder()
        assertThat(playlist.fragmentsIn("OEBPS/cover.xhtml")).isEmpty()
    }

    @Test
    fun `chapters are named by their section, falling back to the last named one`() {
        assertThat(playlist.sectionLabel(1)).isEqualTo("Letter 1")
        assertThat(playlist.sectionLabel(3)).isEqualTo("Letter 1")
        assertThat(playlist.lastClipOfSection(0)).isEqualTo(2)
        assertThat(playlist.lastClipOfSection(3)).isEqualTo(3)
    }

    @Test
    fun `hrefs compare without a leading slash, fragment, query or escapes`() {
        assertThat(NarrationPlaylist.normalizeHref("/OEBPS/Text/Chapter%201.xhtml#p2?x=1")).isEqualTo("OEBPS/Text/Chapter 1.xhtml")
        assertThat(NarrationPlaylist.normalizeHref("OEBPS/caf%C3%A9.xhtml")).isEqualTo("OEBPS/café.xhtml")
        assertThat(NarrationPlaylist.normalizeHref("100%.xhtml")).isEqualTo("100%.xhtml")
    }
}

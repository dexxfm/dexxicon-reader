package net.dexxicon.reader.core.model

import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import kotlin.random.Random
import org.junit.Test

/** issue #890 — narration marked word by word: a clip for each word of a novel. */
class WordByWordNarrationTest {

    /** The plain way to answer each question: through the whole list, every time. */
    private class PlainAnswers(private val clips: List<NarrationClip>) {
        private fun inFile(audioHref: String) =
            clips.indices.filter { clips[it].audioHref == audioHref }.sortedBy { clips[it].begin }

        fun endOf(i: Int): Double? {
            val inFile = inFile(clips[i].audioHref)
            return clips[i].end ?: inFile.getOrNull(inFile.indexOf(i) + 1)?.let { clips[it].begin }
        }

        fun clipAt(audioHref: String, seconds: Double): Int? {
            val found = inFile(audioHref).lastOrNull { clips[it].begin <= seconds + 0.001 } ?: return null
            val end = endOf(found)
            return if (end == null || seconds < end - 0.001) found else null
        }

        fun clipFor(href: String, fragment: String?): Int? {
            val path = NarrationPlaylist.normalizeHref(href)
            return clips.indices
                .filter { NarrationPlaylist.normalizeHref(clips[it].textHref) == path }
                .firstOrNull { fragment == null || clips[it].fragment == fragment }
        }

        fun fragmentsIn(href: String): List<String> {
            val path = NarrationPlaylist.normalizeHref(href)
            return clips.filter { NarrationPlaylist.normalizeHref(it.textHref) == path }.mapNotNull { it.fragment }
        }

        fun secondsBefore(i: Int): Double =
            (0 until i).sumOf { ((endOf(it) ?: clips[it].begin) - clips[it].begin).coerceAtLeast(0.0) }

        fun lastClipOfSection(i: Int): Int {
            var last = i
            while (clips.getOrNull(last + 1)?.sectionIndex == clips[i].sectionIndex) last++
            return last
        }
    }

    /** Clips as awkward as books have them: open ends, gaps, overlaps, files read out of order, a document in two parts. */
    private fun awkward(random: Random): List<NarrationClip> {
        val texts = listOf("OEBPS/ch1.xhtml", "OEBPS/Chapter%202.xhtml", "OEBPS/Chapter 2.xhtml", "/OEBPS/ch3.xhtml", "OEBPS/ch1.xhtml")
        val audio = listOf("a1.mp3", "a2.mp3", "a3.mp3")
        return texts.flatMapIndexed { section, text ->
            List(random.nextInt(1, 14)) { n ->
                val begin = random.nextInt(0, 40) / 2.0
                NarrationClip(
                    textHref = text,
                    fragment = if (random.nextInt(8) == 0) null else "s$section-w${n / 2}",
                    audioHref = audio.random(random),
                    begin = begin,
                    end = if (random.nextInt(3) == 0) null else begin + random.nextInt(-1, 5) / 2.0,
                    sectionIndex = section,
                )
            }
        }
    }

    @Test
    fun `every lookup answers as going through the whole list does`() {
        repeat(200) { seed ->
            val clips = awkward(Random(seed))
            val playlist = NarrationPlaylist(clips)
            val plain = PlainAnswers(clips)
            assertThat(playlist.audioHrefs).isEqualTo(clips.map { it.audioHref }.distinct())
            for (i in clips.indices) {
                assertWithMessage("seed $seed clip $i").that(playlist.endOf(i)).isEqualTo(plain.endOf(i))
                assertThat(playlist.positionOf(i, clips[i].begin).seconds)
                    .isWithin(1e-9).of(plain.secondsBefore(i).coerceAtMost(playlist.durationSeconds))
                assertThat(playlist.lastClipOfSection(i)).isEqualTo(plain.lastClipOfSection(i))
                for (href in listOf(clips[i].textHref, clips[i].textHref + "#x")) {
                    assertThat(playlist.clipFor(href)).isEqualTo(plain.clipFor(href, null))
                    assertThat(playlist.clipFor(href, clips[i].fragment)).isEqualTo(plain.clipFor(href, clips[i].fragment))
                    assertThat(playlist.fragmentsIn(href)).isEqualTo(plain.fragmentsIn(href))
                }
            }
            playlist.audioHrefs.forEachIndexed { a, href ->
                for (tenths in 0..260) {
                    assertWithMessage("seed $seed $href at $tenths")
                        .that(playlist.clipAt(a, tenths / 10.0)).isEqualTo(plain.clipAt(href, tenths / 10.0))
                }
            }
            assertThat(playlist.lastClipOfSection(-1)).isEqualTo(-1)
            assertThat(playlist.lastClipOfSection(clips.size)).isEqualTo(clips.size)
        }
    }

    // Going through the list for each clip, or for each tick while playing, takes many minutes here.
    @Test(timeout = 30_000)
    fun `a long novel of single words is set up and followed at once, even without ends`() {
        val perChapter = 25_000
        val clips = List(250_000) { i ->
            val chapter = i / perChapter
            NarrationClip("OEBPS/ch$chapter.xhtml", "ch$chapter-w${i % perChapter}", "OEBPS/audio/book.m4b", i * 0.3, null, chapter)
        }
        val playlist = NarrationPlaylist(clips)

        assertThat(playlist.durationSeconds).isWithin(1e-3).of(249_999 * 0.3)
        assertThat(playlist.fragmentsIn("OEBPS/ch9.xhtml")).hasSize(perChapter)
        assertThat(playlist.clipFor("OEBPS/ch9.xhtml", "ch9-w24999")).isEqualTo(249_999)
        // Every word of the book, played through.
        for (i in clips.indices) {
            assertThat(playlist.clipAt(0, i * 0.3 + 0.15)).isEqualTo(i)
            check(playlist.followsOn(i))
            check(playlist.lastClipOfSection(i) == (i / perChapter + 1) * perChapter - 1)
        }
    }
}

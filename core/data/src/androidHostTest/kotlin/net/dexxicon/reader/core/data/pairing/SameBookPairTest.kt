package net.dexxicon.reader.core.data.pairing

import com.google.common.truth.Truth.assertThat
import net.dexxicon.reader.core.datastore.PairingSettings
import net.dexxicon.reader.core.model.BookDetail
import net.dexxicon.reader.core.model.BookSummary
import net.dexxicon.reader.core.model.ContentFormat
import org.junit.Test

/** issue #617 — a Storyteller book's ebook and audiobook, paired on the one server. */
class SameBookPairTest {

    private val half = AudiobookHalf.idOf("b7")

    private fun title(server: String, id: String, format: ContentFormat, match: PairMatch?) =
        PairedTitle(server, "Server $server", id, "Fall", "Neal Stephenson", null, format, match)

    private val ownAudio = title("st", half, ContentFormat.AUDIOBOOK, PairMatch.SAME_BOOK)
    private val otherAudio = title("abs", "9", ContentFormat.AUDIOBOOK, PairMatch.ISBN)

    @Test
    fun `a book pairs with its own audiobook first, automatic pairing on or off`() {
        val found = listOf(ownAudio, otherAudio)
        for (auto in listOf(true, false)) {
            val lookup = choosePair("st::b7", wantsAudio = true, found, PairingSettings(autoPair = auto))
            assertThat(lookup.paired).isEqualTo(ownAudio)
            assertThat(lookup.byHand).isFalse()
        }
    }

    @Test
    fun `pairs made or undone by hand come before it`() {
        val found = listOf(ownAudio, otherAudio)
        val unpaired = PairingSettings(byHand = mapOf("st::b7" to PairingSettings.UNPAIRED))
        assertThat(choosePair("st::b7", wantsAudio = true, found, unpaired).paired).isNull()
        val other = PairingSettings(byHand = mapOf("st::b7" to "abs::9"))
        assertThat(choosePair("st::b7", wantsAudio = true, found, other).paired).isEqualTo(otherAudio)

        // From the audiobook's side, a book kept apart (or paired elsewhere) isn't claimed.
        val book = title("st", "b7", ContentFormat.EPUB, PairMatch.SAME_BOOK)
        assertThat(choosePair("st::$half", wantsAudio = false, listOf(book), unpaired).paired).isNull()
        assertThat(choosePair("st::$half", wantsAudio = false, listOf(book), PairingSettings(autoPair = false)).paired).isEqualTo(book)
    }

    @Test
    fun `an audiobook half always finds its book, once, and never itself`() {
        val audio = BookDetail(
            summary = BookSummary(id = half, serverId = "st", title = "Fall", authors = listOf("Neal Stephenson"), format = ContentFormat.AUDIOBOOK),
        )
        // The search missed the book, and returned the half itself.
        val missed = withSameBook(audio, "st::$half", listOf(title("st", half, ContentFormat.AUDIOBOOK, null)))
        assertThat(missed.map { it.key }).containsExactly("st::b7")
        assertThat(missed.single().match).isEqualTo(PairMatch.SAME_BOOK)
        assertThat(missed.single().format).isEqualTo(ContentFormat.EPUB)

        // Found by the search: no second copy.
        val book = title("st", "b7", ContentFormat.EPUB, PairMatch.SAME_BOOK)
        assertThat(withSameBook(audio, "st::$half", listOf(book))).containsExactly(book)

        // A book on its own gets nothing added.
        val plain = audio.copy(summary = audio.summary.copy(id = "b7", format = ContentFormat.EPUB))
        assertThat(withSameBook(plain, "st::b7", listOf(otherAudio))).containsExactly(otherAudio)
    }
}

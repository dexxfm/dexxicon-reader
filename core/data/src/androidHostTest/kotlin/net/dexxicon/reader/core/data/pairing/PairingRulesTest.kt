package net.dexxicon.reader.core.data.pairing

import com.google.common.truth.Truth.assertThat
import net.dexxicon.reader.core.datastore.PairMatchBy
import net.dexxicon.reader.core.datastore.PairSwitch
import net.dexxicon.reader.core.datastore.PairingSettings
import net.dexxicon.reader.core.model.AggregatedBook
import net.dexxicon.reader.core.model.BookCopy
import net.dexxicon.reader.core.model.Chapter
import net.dexxicon.reader.core.model.ContentFormat
import org.junit.Test

class PairingRulesTest {

    private val both = PairMatchBy.ISBN_THEN_TITLE

    @Test
    fun `the same ISBN pairs, even as ISBN-10 and ISBN-13`() {
        val book = PairIdentity("Frankenstein", "Mary Shelley", "0-486-28211-2")
        val audio = PairIdentity("Something else", null, "9780486282114")
        assertThat(pairMatch(book, audio, PairMatchBy.ISBN_ONLY)).isEqualTo(PairMatch.ISBN)
    }

    @Test
    fun `title and author pair, ignoring case, punctuation and an audiobook tail`() {
        val book = PairIdentity("Frankenstein", "Mary Shelley")
        val audio = PairIdentity("FRANKENSTEIN (Unabridged)", "Shelley, Mary")
        assertThat(pairMatch(book, audio, both)).isEqualTo(PairMatch.TITLE_AND_AUTHOR)
    }

    @Test
    fun `titles and authors in Chinese pair too, and different ones don't`() {
        val book = PairIdentity("三体", "刘慈欣")
        assertThat(pairMatch(book, PairIdentity("三体 (Unabridged)", "刘慈欣"), both)).isEqualTo(PairMatch.TITLE_AND_AUTHOR)
        assertThat(pairMatch(book, PairIdentity("活着", "余华"), both)).isNull()
    }

    @Test
    fun `a subtitle on one side still pairs`() {
        val book = PairIdentity("Frankenstein; or, The Modern Prometheus", "Mary Shelley")
        val audio = PairIdentity("Frankenstein", "Mary Shelley")
        assertThat(pairMatch(book, audio, both)).isEqualTo(PairMatch.TITLE_AND_AUTHOR)
    }

    @Test
    fun `two different subtitles under one title don't pair`() {
        val book = PairIdentity("Dune: Messiah", "Frank Herbert")
        val audio = PairIdentity("Dune: Children", "Frank Herbert")
        assertThat(pairMatch(book, audio, both)).isNull()
    }

    @Test
    fun `the title alone never pairs`() {
        val book = PairIdentity("Frankenstein", "Mary Shelley")
        assertThat(pairMatch(book, PairIdentity("Frankenstein", null), both)).isNull()
        assertThat(pairMatch(book, PairIdentity("Frankenstein", "Someone Else"), both)).isNull()
        assertThat(pairMatch(PairIdentity("Frankenstein", null), PairIdentity("Frankenstein", null), both)).isNull()
    }

    @Test
    fun `ISBN only ignores titles`() {
        val book = PairIdentity("Frankenstein", "Mary Shelley")
        assertThat(pairMatch(book, PairIdentity("Frankenstein", "Mary Shelley"), PairMatchBy.ISBN_ONLY)).isNull()
    }

    @Test
    fun `different ISBNs still pair by title and author`() {
        // An ebook and its audiobook have different ISBNs as a rule.
        val book = PairIdentity("Frankenstein", "Mary Shelley", "9780486282114")
        val audio = PairIdentity("Frankenstein", "Mary Shelley", "9781400100521")
        assertThat(pairMatch(book, audio, both)).isEqualTo(PairMatch.TITLE_AND_AUTHOR)
    }

    @Test
    fun `chapters match by title, then by number`() {
        val titles = listOf("Letter 1", "Chapter I", "Chapter II", "CHAPTER VII. The storm")
        assertThat(chapterIndexMatching(titles, "Chapter II")).isEqualTo(2)
        assertThat(chapterIndexMatching(titles, "Chapter 7")).isEqualTo(3)
        assertThat(chapterIndexMatching(titles, "Chapter Seven")).isEqualTo(3)
        assertThat(chapterIndexMatching(titles, "Letter One")).isEqualTo(0)
        assertThat(chapterIndexMatching(titles, "Chapter 9")).isNull()
        assertThat(chapterIndexMatching(titles, "")).isNull()
    }

    @Test
    fun `a bare number is a chapter`() {
        assertThat(chapterIndexMatching(listOf("Prologue", "Chapter 1", "Chapter 2"), "02")).isEqualTo(2)
    }

    @Test
    fun `two chapters with the same number match neither`() {
        assertThat(chapterIndexMatching(listOf("Part 1 Chapter 1", "Part 2 Chapter 1"), "Chapter 1")).isNull()
    }

    private val chapters = listOf(
        Chapter("Opening Credits", 0L),
        Chapter("Chapter 1", 60_000L),
        Chapter("Chapter 2", 600_000L),
        Chapter("Chapter 3", 1_200_000L),
    )
    private val duration = 1_800_000L

    @Test
    fun `the audiobook picks up at the book's chapter`() {
        val place = bookPlaceOf("""{"href":"c3.xhtml","title":"CHAPTER III","locations":{"totalProgression":0.2}}""", 0.2)
        assertThat(audioPlaceFor(place, chapters, duration)).isEqualTo(AudioPlace(1_200_000L, 3))
    }

    @Test
    fun `without a matching chapter, the same share of the whole, from that chapter's start`() {
        val place = BookPlace("Some heading", 0.5)
        assertThat(audioPlaceFor(place, chapters, duration)).isEqualTo(AudioPlace(600_000L, 2))
    }

    @Test
    fun `an audiobook without chapters starts at the same share`() {
        assertThat(audioPlaceFor(BookPlace(null, 0.25), emptyList(), duration)).isEqualTo(AudioPlace(450_000L, null))
    }

    @Test
    fun `nothing known about the book gives nothing`() {
        assertThat(audioPlaceFor(BookPlace("Some heading", null), chapters, duration)).isNull()
    }

    @Test
    fun `the book picks up at the audiobook's chapter`() {
        assertThat(bookPlaceFor(700_000L, chapters, duration)).isEqualTo(BookPlace("Chapter 2", 600_000.0 / duration))
    }

    @Test
    fun `the book's place comes from its locator, else its percent`() {
        assertThat(bookPlaceOf(null, 0.4)).isEqualTo(BookPlace(null, 0.4))
        assertThat(bookPlaceOf("not json", null)).isEqualTo(BookPlace(null, null))
    }

    @Test
    fun `a carried place further on is taken without asking`() {
        assertThat(switchOutcome(1_200_000L, 300_000L, 60_000L, PairSwitch.ASK)).isEqualTo(SwitchOutcome.CARRY)
    }

    @Test
    fun `an older carried place asks, unless the answer is kept`() {
        assertThat(switchOutcome(600_000L, 1_300_000L, 1_200_000L, PairSwitch.ASK)).isEqualTo(SwitchOutcome.ASK)
        assertThat(switchOutcome(600_000L, 1_300_000L, 1_200_000L, PairSwitch.CURRENT)).isEqualTo(SwitchOutcome.CARRY)
        assertThat(switchOutcome(600_000L, 1_300_000L, 1_200_000L, PairSwitch.FURTHER)).isEqualTo(SwitchOutcome.OWN)
    }

    @Test
    fun `the same chapter keeps the finer place`() {
        assertThat(switchOutcome(1_200_000L, 1_300_000L, 1_200_000L, PairSwitch.CURRENT)).isEqualTo(SwitchOutcome.OWN)
        assertThat(switchOutcome(450_000L, 460_000L, null, PairSwitch.ASK)).isEqualTo(SwitchOutcome.OWN)
    }

    @Test
    fun `a never-started other half takes the carried place without asking`() {
        assertThat(switchOutcome(3_000L, null, null, PairSwitch.ASK)).isEqualTo(SwitchOutcome.CARRY)
        assertThat(switchOutcome(3_000L, 0L, 0L, PairSwitch.FURTHER)).isEqualTo(SwitchOutcome.CARRY)
        assertThat(switchOutcome(0L, null, null, PairSwitch.ASK)).isEqualTo(SwitchOutcome.OWN)
    }

    @Test
    fun `an audiobook's place comes from its position, else its percent`() {
        assertThat(audioPositionMsOf("""{"position":1234}""", 0.5, 10_000L)).isEqualTo(1234L)
        assertThat(audioPositionMsOf(null, 0.5, 10_000L)).isEqualTo(5_000L)
        assertThat(audioPositionMsOf(null, null, 10_000L)).isNull()
    }

    @Test
    fun `ISBN fields with two numbers give both`() {
        assertThat(isbnsOf("9780486282114, 0486282112")).containsExactly("9780486282114")
        assertThat(isbnsOf("123")).isEmpty()
        assertThat(isbnsOf(null)).isEmpty()
    }

    private fun entry(title: String, author: String, format: ContentFormat, server: String, id: String) =
        AggregatedBook(title, listOf(author), format = format, copies = listOf(BookCopy(server, server, id)))

    @Test
    fun `Library pairs a book with its audiobook from another server`() {
        val book = entry("Frankenstein", "Mary Shelley", ContentFormat.EPUB, "a", "1")
        val audio = entry("Frankenstein (Unabridged)", "Mary Shelley", ContentFormat.AUDIOBOOK, "b", "9")
        val other = entry("Dracula", "Bram Stoker", ContentFormat.EPUB, "a", "2")
        val pairs = libraryPairs(listOf(book, audio, other), emptyMap(), autoPair = true)
        assertThat(pairs.books).containsExactly(book.key)
        assertThat(pairs.audiobooks).containsExactly(audio.key)
    }

    @Test
    fun `Library honours pairs made and undone by hand`() {
        val book = entry("Frankenstein", "Mary Shelley", ContentFormat.EPUB, "a", "1")
        val audio = entry("Frankenstein", "Mary Shelley", ContentFormat.AUDIOBOOK, "b", "9")
        val other = entry("Something", "Else", ContentFormat.AUDIOBOOK, "b", "8")
        assertThat(libraryPairs(listOf(book, audio), mapOf("a::1" to PairingSettings.UNPAIRED), autoPair = true).books).isEmpty()
        val byHand = libraryPairs(listOf(book, audio, other), mapOf("a::1" to "b::8"), autoPair = false)
        assertThat(byHand.audiobooks).containsExactly(other.key)
        assertThat(libraryPairs(listOf(book, audio), emptyMap(), autoPair = false).books).isEmpty()
    }

    @Test
    fun `Library pairs a server book with its own audiobook, even with automatic pairing off`() {
        // issue #617 — Storyteller: one book, its text and its audiobook listed side by side.
        val book = entry("Anathem", "Neal Stephenson", ContentFormat.EPUB, "st", "b6")
        val audio = entry("Anathem", "Neal Stephenson", ContentFormat.AUDIOBOOK, "st", AudiobookHalf.idOf("b6"))
        val elsewhere = entry("Anathem", "Neal Stephenson", ContentFormat.AUDIOBOOK, "abs", "9")
        val pairs = libraryPairs(listOf(book, elsewhere, audio), emptyMap(), autoPair = false)
        assertThat(pairs.books).containsExactly(book.key)
        assertThat(pairs.audiobooks).containsExactly(audio.key)
        // Kept apart by hand, it stays apart.
        assertThat(libraryPairs(listOf(book, audio), mapOf("st::b6" to PairingSettings.UNPAIRED), autoPair = true).books).isEmpty()
    }

    @Test
    fun `the same-book match is the best there is`() {
        assertThat(PairMatch.entries.first()).isEqualTo(PairMatch.SAME_BOOK)
    }
}

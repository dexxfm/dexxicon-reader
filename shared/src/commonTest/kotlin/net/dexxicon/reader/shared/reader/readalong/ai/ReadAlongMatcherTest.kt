package net.dexxicon.reader.shared.reader.readalong.ai

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** issue #870 — lining up what the listening model heard with the book's sentences. */
class ReadAlongMatcherTest {

    private val book = listOf(
        "Chapter 1",
        "The lighthouse keeper woke before the gulls, as she had every morning for thirty years.",
        "She climbed the hundred and twelve steps with a lamp in one hand and a kettle in the other.",
        "At the top, the glass was cold and wet with the sea's breath.",
        "\u201cAnother storm,\u201d she said to nobody, and wiped a window clear with her sleeve.",
        "Far out, a fishing boat was turning for home, its sail torn and its mast leaning.",
        "She watched it for a long time, counting the waves between each rise of its bow.",
        "Chapter 2",
        "In 1934 the harbour master had given her the brass telescope she still used.",
        "It was dented now, and the leather had worn away where her thumb rested on it.",
        "Through it she could read the names painted on the hulls, even in poor light.",
        "The boat was the Mary Ellen, which had left at dawn with four men aboard.",
    )

    /** The words of [sentences], said one after another from [from] seconds, a third of a second each. */
    private fun said(sentences: List<String>, from: Double = 0.0): List<HeardWord> {
        var t = from
        return sentences.flatMap { it.split(' ').filter(String::isNotBlank) }.map { word ->
            HeardWord(word, t, t + 0.3).also { t += 0.333 }
        }
    }

    @Test
    fun wordsAreComparedWithoutCaseOrPunctuation() {
        assertEquals(listOf("another", "storm", "she", "said"), ReadAlongWords.of("\u201cAnother storm,\u201d she said", "en"))
        assertEquals(listOf("the", "seas", "breath"), ReadAlongWords.of("the sea's breath.", "en"))
        assertEquals(listOf("well", "known"), ReadAlongWords.of("well-known", "en"))
        assertEquals(listOf("rock", "and", "roll"), ReadAlongWords.of("Rock & roll", "en"))
    }

    @Test
    fun numbersAreReadAsWords() {
        assertEquals(listOf("in", "nineteen", "thirty", "four"), ReadAlongWords.of("In 1934", "en"))
        assertEquals(listOf("nineteen", "hundred"), ReadAlongWords.of("1900", "en"))
        assertEquals(listOf("nineteen", "oh", "five"), ReadAlongWords.of("1905", "en"))
        assertEquals(listOf("two", "thousand", "three"), ReadAlongWords.of("2003", "en"))
        assertEquals(listOf("chapter", "two"), ReadAlongWords.of("Chapter 2", "en"))
        assertEquals(listOf("one", "hundred", "twelve"), ReadAlongWords.of("112", "en"))
        assertEquals(listOf("the", "twenty", "first"), ReadAlongWords.of("the 21st", "en"))
        assertEquals(listOf("one", "thousand", "two", "hundred"), ReadAlongWords.of("1,200", "en"))
        assertEquals(listOf("three", "point", "five"), ReadAlongWords.of("3.5", "en"))
        // Other languages keep their digits: their number words aren't known here.
        assertEquals(listOf("im", "1934"), ReadAlongWords.of("Im 1934", "de"))
    }

    @Test
    fun aCleanReadingMatchesEverySentence() {
        val matcher = ReadAlongMatcher(book, "en")
        val piece = matcher.match(said(book), track = 0)
        assertEquals(book.indices.toList(), piece.times.map { it.sentence })
        assertEquals(piece.spanned, piece.matched)
        val second = piece.times[1]
        // "Chapter 1" is two words; the next sentence starts on the third word heard.
        assertEquals(0.666, second.begin, 0.001)
        assertTrue(piece.times.zipWithNext().all { (a, b) -> a.end <= b.begin })
    }

    @Test
    fun theModelsNumbersAndMishearingsStillMatch() {
        val heard = said(
            listOf(
                "In nineteen thirty-four the harbor master had given her the brass telescope she still used.",
                "It was dented now and the leather had worn away where her thumb rested on it.",
                "Through it she could read the names painted on the hulls even in poor light.",
            ),
            from = 100.0,
        )
        val piece = ReadAlongMatcher(book, "en").match(heard, track = 2)
        assertEquals(listOf(8, 9, 10), piece.times.map { it.sentence })
        assertEquals(2, piece.times.first().track)
        assertEquals(100.0, piece.times.first().begin, 0.001)
    }

    @Test
    fun aPieceFromTheMiddleOfTheBookFindsItsPlace() {
        val piece = ReadAlongMatcher(book, "en").match(said(book.subList(4, 7), from = 600.0), track = 0)
        assertEquals(listOf(4, 5, 6), piece.times.map { it.sentence })
    }

    @Test
    fun aPieceStartingMidSentenceMatchesThatSentenceIfMostOfItIsHeard() {
        // The last 13 of sentence 5's 16 words, then sentence 6.
        val words = book[5].split(' ').drop(3).joinToString(" ")
        val piece = ReadAlongMatcher(book, "en").match(said(listOf(words, book[6])), track = 0)
        assertEquals(listOf(5, 6), piece.times.map { it.sentence })
    }

    @Test
    fun aSentenceMostlyNotHeardIsLeftOut() {
        val words = book[5].split(' ').takeLast(4).joinToString(" ")
        val piece = ReadAlongMatcher(book, "en").match(said(listOf(words, book[6], book[7], book[8])), track = 0)
        assertFalse(5 in piece.times.map { it.sentence })
        assertTrue(6 in piece.times.map { it.sentence })
    }

    @Test
    fun aDifferentTextMatchesNothing() {
        val other = said(
            listOf(
                "Call me Ishmael. Some years ago, never mind how long precisely, having little or no money in my purse,",
                "and nothing particular to interest me on shore, I thought I would sail about a little and see the watery part of the world.",
            ),
        )
        val piece = ReadAlongMatcher(book, "en").match(other, track = 0)
        assertTrue(piece.times.isEmpty())
    }

    @Test
    fun aLineTheModelRepeatsOverAndOverIsLeftOut() {
        val loop = List(6) { "She climbed the hundred and twelve steps" }
        val heard = said(listOf(book[1]) + loop + listOf(book[3], book[4]))
        val looped = ReadAlongMatcher.repeatedRuns(heard.flatMap { ReadAlongWords.of(it.text, "en") }.toTypedArray())
        assertTrue(looped.count { it } >= 30)
        val piece = ReadAlongMatcher(book, "en").match(heard, track = 0)
        assertEquals(listOf(1, 3, 4), piece.times.map { it.sentence })
    }

    @Test
    fun theListeningModelsLinesAreRead() {
        val words = HeardWord.parse("0\t480\tThe\n480\t900\tlighthouse,\nbad line\n900\t880\tkeeper\n", offsetSeconds = 30.0)
        assertEquals(listOf("The", "lighthouse,", "keeper"), words.map { it.text })
        assertEquals(30.48, words[1].start, 1e-9)
        assertEquals(30.9, words[2].end, 1e-9) // an end before its start is taken as the start
    }

    @Test
    fun similarWordsAllowALetterOrTwo() {
        assertTrue(ReadAlongMatcher.similar("harbour", "harbor"))
        assertTrue(ReadAlongMatcher.similar("telescope", "telescop"))
        assertFalse(ReadAlongMatcher.similar("cat", "cut"))
        assertFalse(ReadAlongMatcher.similar("window", "winter"))
    }

    @Test
    fun theLongestRisingRunIsFound() {
        assertEquals(listOf(0, 1, 3, 4), ReadAlongMatcher.increasing(listOf(10, 20, 5, 30, 40)))
        assertEquals(emptyList(), ReadAlongMatcher.increasing(emptyList()))
    }
}

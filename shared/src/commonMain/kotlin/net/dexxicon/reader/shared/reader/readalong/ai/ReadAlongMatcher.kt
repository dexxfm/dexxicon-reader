package net.dexxicon.reader.shared.reader.readalong.ai

import kotlin.math.max
import kotlin.math.min

/** issue #870 — one word the listening model heard, in seconds into its audio file. */
data class HeardWord(val text: String, val start: Double, val end: Double) {
    companion object {
        /** The listening model's lines, "start_ms\tend_ms\tword", from [offsetSeconds] into the file. */
        fun parse(lines: String, offsetSeconds: Double): List<HeardWord> = lines.lineSequence().mapNotNull { line ->
            val parts = line.split('\t', limit = 3)
            if (parts.size < 3) return@mapNotNull null
            val start = parts[0].toLongOrNull() ?: return@mapNotNull null
            val end = parts[1].toLongOrNull() ?: return@mapNotNull null
            val text = parts[2].trim()
            if (text.isEmpty()) null else HeardWord(text, offsetSeconds + start / 1000.0, offsetSeconds + max(start, end) / 1000.0)
        }.toList()
    }
}

/** issue #870 — when sentence [sentence] is read: audio file [track], [begin] to [end] seconds into it. */
data class SentenceTime(val sentence: Int, val track: Int, val begin: Double, val end: Double)

/** What one piece of audio matched: the sentences it times, and how well it went. */
data class PieceMatch(
    val times: List<SentenceTime>,
    /** Sentences from the first matched one to the last (what the piece covers of the book). */
    val spanned: Int,
    /** Of those, the ones matched. */
    val matched: Int,
)

/**
 * issue #870 — lines up what the listening model heard with the book's sentences, a piece of audio
 * at a time, as Storyteller first did on its server: the heard words and the book's are compared as
 * [ReadAlongWords] gives them. Runs of four words found exactly once in the book, in the same order
 * as heard, say where the piece is (so it doesn't matter which chapter the audio is in); between
 * them the words are lined up one by one, allowing for words misheard, missed or added. A sentence
 * is matched when at least half its words are; it's read from its first matched word to its last.
 *
 * Text the model repeats over and over (it can loop on a line) is left out, so that stretch has no
 * match. Pure, so it's tested once for both phones.
 */
class ReadAlongMatcher(
    sentences: List<String>,
    private val language: String?,
    /** issue #898 — brings two spellings of the same text together before they're compared (traditional and simplified Chinese). */
    private val fold: (String) -> String = { it },
) {
    val sentenceCount: Int = sentences.size

    private val words: Array<String>
    private val sentenceOf: IntArray

    /** The first word of each sentence, and the book's word count at the end. */
    private val firstWord: IntArray

    /** issue #898 — the script most of the book is in, when it's one without spaces: then a "word" is a character. */
    private val unspaced: UnspacedScript?

    /** How many words in a row make an anchor. */
    private val gram: Int

    /** Most heard words lined up one by one between anchors, or before and after them. */
    private val maxStretch: Int

    /** Book words allowed beyond what was heard, between anchors (headings, skipped lines). */
    private val maxExtra: Int

    /** [gram] words in a row, by hash, to where they are in the book; [REPEATED] when more than once. */
    private val grams = HashMap<Long, Int>()

    init {
        val all = ArrayList<String>()
        val owner = ArrayList<Int>()
        firstWord = IntArray(sentences.size + 1)
        sentences.forEachIndexed { s, text ->
            firstWord[s] = all.size
            for (w in ReadAlongWords.of(fold(text), language)) {
                all += w
                owner += s
            }
        }
        firstWord[sentences.size] = all.size
        words = all.toTypedArray()
        sentenceOf = owner.toIntArray()
        unspaced = UnspacedScript.entries.firstOrNull { script -> words.count { UnspacedScript.of(it[0]) == script } * 2 > words.size }
        gram = unspaced?.gram ?: GRAM
        maxStretch = if (unspaced == null) MAX_STRETCH else MAX_STRETCH * 2
        maxExtra = if (unspaced == null) MAX_EXTRA_WORDS else MAX_EXTRA_WORDS * 3
        for (p in 0..words.size - gram) {
            val h = hash(words, p, gram)
            grams[h] = if (grams.containsKey(h)) REPEATED else p
        }
    }

    /** How many words the book has, as compared. */
    val wordCount: Int get() = words.size

    /** Where sentence [sentence] starts, in words from the start of the book. */
    fun wordIndexOf(sentence: Int): Int = firstWord[sentence.coerceIn(0, sentenceCount)]

    /** The sentence word [word] is in. */
    fun sentenceAtWord(word: Int): Int {
        if (words.isEmpty()) return 0
        return sentenceOf[word.coerceIn(0, words.lastIndex)]
    }

    /** How many words sentence [sentence] has, as compared. */
    fun wordsIn(sentence: Int): Int = firstWord[sentence + 1] - firstWord[sentence]

    /** Matches the words heard in one piece of audio file [track]. */
    fun match(heard: List<HeardWord>, track: Int): PieceMatch {
        val tokens = ArrayList<String>()
        val starts = ArrayList<Double>()
        val ends = ArrayList<Double>()
        for (word in heard) {
            val parts = ReadAlongWords.of(fold(word.text), language)
            if (parts.isEmpty()) continue
            val step = (word.end - word.start) / parts.size
            parts.forEachIndexed { k, part ->
                tokens += part
                starts += word.start + step * k
                ends += word.start + step * (k + 1)
            }
        }
        if (tokens.size < gram || words.size < gram) return PieceMatch(emptyList(), 0, 0)
        val heardWords = tokens.toTypedArray()
        val looped = if (unspaced == null) repeatedRuns(heardWords) else repeatedRuns(heardWords, longest = 40, atLeast = 30)

        // Anchors: [gram] heard words in a row found once in the book.
        val anchorHeard = ArrayList<Int>()
        val anchorBook = ArrayList<Int>()
        for (i in 0..heardWords.size - gram) {
            if ((i until i + gram).any { looped[it] }) continue
            val p = grams[hash(heardWords, i, gram)] ?: continue
            if (p == REPEATED) continue
            if ((0 until gram).any { words[p + it] != heardWords[i + it] }) continue
            anchorHeard += i
            anchorBook += p
        }
        val chain = increasing(anchorBook)
        if (chain.isEmpty()) return PieceMatch(emptyList(), 0, 0)

        // Split where the book jumps far ahead between two anchors; keep runs with two anchors or more.
        val segments = ArrayList<List<Int>>()
        var current = ArrayList<Int>()
        for (k in chain) {
            val last = current.lastOrNull()
            if (last != null) {
                val heardGap = anchorHeard[k] - anchorHeard[last]
                val bookGap = anchorBook[k] - anchorBook[last]
                if (bookGap > 3 * heardGap + maxExtra) {
                    segments += current
                    current = ArrayList()
                }
            }
            current += k
        }
        segments += current

        val pairs = ArrayList<Pair<Int, Int>>() // heard index to book index, both rising
        fun add(h: Int, b: Int) {
            val last = pairs.lastOrNull()
            if (last == null || (h > last.first && b > last.second)) pairs += h to b
        }
        var heardFloor = 0
        var bookFloor = 0
        for (segment in segments.filter { it.size >= MIN_ANCHORS }) {
            val first = segment.first()
            // Before the first anchor: as far back as the heard words go, ending at the anchor.
            val h0 = anchorHeard[first]
            val b0 = anchorBook[first]
            val headFrom = max(heardFloor, h0 - maxStretch)
            val bookHeadFrom = max(bookFloor, b0 - (2 * (h0 - headFrom) + maxExtra))
            align(heardWords, looped, headFrom, h0, bookHeadFrom, b0, freeStart = true, freeEnd = false).forEach { (h, b) -> add(h, b) }
            for ((n, k) in segment.withIndex()) {
                val h = anchorHeard[k]
                val b = anchorBook[k]
                for (j in 0 until gram) add(h + j, b + j)
                val next = segment.getOrNull(n + 1) ?: break
                val hFrom = h + gram
                val bFrom = b + gram
                val hTo = anchorHeard[next]
                val bTo = anchorBook[next]
                if (hTo > hFrom && bTo > bFrom && hTo - hFrom <= maxStretch && bTo - bFrom <= maxStretch * 2) {
                    align(heardWords, looped, hFrom, hTo, bFrom, bTo, freeStart = false, freeEnd = false).forEach { (x, y) -> add(x, y) }
                }
            }
            // After the last anchor: as far on as the heard words go, starting from it.
            val last = segment.last()
            val hl = anchorHeard[last] + gram
            val bl = anchorBook[last] + gram
            val nextSegment = segments.getOrNull(segments.indexOf(segment) + 1)
            val tailTo = min(heardWords.size, min(hl + maxStretch, nextSegment?.let { anchorHeard[it.first()] } ?: heardWords.size))
            val bookTailTo = min(words.size, bl + 2 * (tailTo - hl) + maxExtra)
            if (tailTo > hl && bookTailTo > bl) {
                align(heardWords, looped, hl, tailTo, bl, bookTailTo, freeStart = false, freeEnd = true).forEach { (h, b) -> add(h, b) }
            }
            heardFloor = pairs.lastOrNull()?.first?.plus(1) ?: heardFloor
            bookFloor = pairs.lastOrNull()?.second?.plus(1) ?: bookFloor
        }
        if (pairs.isEmpty()) return PieceMatch(emptyList(), 0, 0)

        // Sentences: matched when half their words are, timed by their first and last matched word.
        val times = ArrayList<SentenceTime>()
        var spanFrom = Int.MAX_VALUE
        var spanTo = -1
        var i = 0
        while (i < pairs.size) {
            val s = sentenceOf[pairs[i].second]
            var j = i
            while (j < pairs.size && sentenceOf[pairs[j].second] == s) j++
            val count = j - i
            val length = firstWord[s + 1] - firstWord[s]
            if (count * 2 >= length) {
                times += SentenceTime(s, track, starts[pairs[i].first], ends[pairs[j - 1].first])
                spanFrom = min(spanFrom, s)
                spanTo = max(spanTo, s)
            }
            i = j
        }
        if (times.isEmpty()) return PieceMatch(emptyList(), 0, 0)
        val spanned = (spanFrom..spanTo).count { firstWord[it + 1] > firstWord[it] }
        return PieceMatch(times, spanned, times.size)
    }

    /**
     * Lines up heard words [hFrom, hTo) with the book's [bFrom, bTo): the pairs of similar words, in
     * order. [freeStart]/[freeEnd]: the line-up may begin (end) anywhere in either, not at the corner.
     */
    private fun align(
        heard: Array<String>,
        looped: BooleanArray,
        hFrom: Int,
        hTo: Int,
        bFrom: Int,
        bTo: Int,
        freeStart: Boolean,
        freeEnd: Boolean,
    ): List<Pair<Int, Int>> {
        val n = hTo - hFrom
        val m = bTo - bFrom
        if (n <= 0 || m <= 0) return emptyList()
        val width = m + 1
        val score = IntArray((n + 1) * width)
        val move = ByteArray((n + 1) * width)
        for (i in 1..n) {
            score[i * width] = if (freeStart) 0 else -i
            move[i * width] = UP
        }
        for (j in 1..m) {
            score[j] = if (freeStart) 0 else -j
            move[j] = LEFT
        }
        for (i in 1..n) {
            val h = hFrom + i - 1
            for (j in 1..m) {
                val same = !looped[h] && similar(heard[h], words[bFrom + j - 1])
                val diagonal = score[(i - 1) * width + j - 1] + if (same) MATCH else MISMATCH
                val up = score[(i - 1) * width + j] + GAP
                val left = score[i * width + j - 1] + GAP
                var best = diagonal
                var how = if (same) DIAGONAL_SAME else DIAGONAL
                if (up > best) {
                    best = up
                    how = UP
                }
                if (left > best) {
                    best = left
                    how = LEFT
                }
                if (freeStart && best < 0) {
                    best = 0
                    how = START
                }
                score[i * width + j] = best
                move[i * width + j] = how
            }
        }
        var i = n
        var j = m
        if (freeEnd) {
            var best = Int.MIN_VALUE
            for (x in 0..n) for (y in 0..m) {
                if (x != n && y != m) continue
                if (score[x * width + y] > best) {
                    best = score[x * width + y]
                    i = x
                    j = y
                }
            }
        }
        val out = ArrayList<Pair<Int, Int>>()
        while (i > 0 && j > 0) {
            when (move[i * width + j]) {
                DIAGONAL_SAME -> {
                    out += (hFrom + i - 1) to (bFrom + j - 1)
                    i--
                    j--
                }
                DIAGONAL -> {
                    i--
                    j--
                }
                UP -> i--
                LEFT -> j--
                else -> break
            }
        }
        out.reverse()
        return out
    }

    companion object {
        /** Words in a row that make an anchor, where words have spaces; [UnspacedScript.gram] elsewhere. */
        private const val GRAM = 4
        private const val REPEATED = -1

        /** Anchors a stretch of book needs before it's trusted. */
        private const val MIN_ANCHORS = 2

        /** Most heard words lined up one by one between anchors, or before and after them. */
        private const val MAX_STRETCH = 400

        /** Book words allowed beyond what was heard, between anchors (headings, skipped lines). */
        private const val MAX_EXTRA_WORDS = 40

        private const val MATCH = 2
        private const val MISMATCH = -1
        private const val GAP = -1

        private const val START: Byte = 0
        private const val DIAGONAL_SAME: Byte = 1
        private const val DIAGONAL: Byte = 2
        private const val UP: Byte = 3
        private const val LEFT: Byte = 4

        private fun hash(of: Array<String>, at: Int, length: Int): Long {
            var h = 1125899906842597L
            for (k in 0 until length) h = 31 * h + of[at + k].hashCode() + k * 7919L
            return h
        }

        /** The same word, or one a letter or two off (a mishearing of a long word). */
        internal fun similar(a: String, b: String): Boolean {
            if (a == b) return true
            val shortest = min(a.length, b.length)
            if (shortest < 4) return false
            val allowed = if (shortest >= 7) 2 else 1
            if (kotlin.math.abs(a.length - b.length) > allowed) return false
            return editDistance(a, b, allowed) <= allowed
        }

        /** Levenshtein distance, stopping once it's over [limit]. */
        private fun editDistance(a: String, b: String, limit: Int): Int {
            var previous = IntArray(b.length + 1) { it }
            var row = IntArray(b.length + 1)
            for (i in 1..a.length) {
                row[0] = i
                var smallest = row[0]
                for (j in 1..b.length) {
                    val cost = if (a[i - 1] == b[j - 1]) 0 else 1
                    row[j] = min(min(row[j - 1] + 1, previous[j] + 1), previous[j - 1] + cost)
                    smallest = min(smallest, row[j])
                }
                if (smallest > limit) return limit + 1
                val t = previous
                previous = row
                row = t
            }
            return previous[b.length]
        }

        /**
         * The words in a run the model repeated: a stretch of one to eight words said three times or
         * more in a row, twelve words or more in all ("no, no, no" isn't one). Where a "word" is a
         * character (issue #898), a stretch of up to [longest] and [atLeast] in all.
         */
        internal fun repeatedRuns(heard: Array<String>, longest: Int = 8, atLeast: Int = 12): BooleanArray {
            val out = BooleanArray(heard.size)
            var i = 0
            while (i < heard.size) {
                var marked = false
                for (k in 1..longest) {
                    var times = 1
                    while (i + (times + 1) * k <= heard.size && (0 until k).all { heard[i + it] == heard[i + times * k + it] }) times++
                    if (times >= 3 && times * k >= atLeast) {
                        for (x in i until i + times * k) out[x] = true
                        i += times * k
                        marked = true
                        break
                    }
                }
                if (!marked) i++
            }
            return out
        }

        /** Indices of [values] forming the longest strictly rising run (in order), by patience sorting. */
        internal fun increasing(values: List<Int>): List<Int> {
            if (values.isEmpty()) return emptyList()
            val tails = IntArray(values.size)
            val before = IntArray(values.size) { -1 }
            var length = 0
            for (k in values.indices) {
                var low = 0
                var high = length
                while (low < high) {
                    val mid = (low + high) ushr 1
                    if (values[tails[mid]] < values[k]) low = mid + 1 else high = mid
                }
                if (low > 0) before[k] = tails[low - 1]
                tails[low] = k
                if (low == length) length++
            }
            val out = ArrayList<Int>(length)
            var k = tails[length - 1]
            while (k >= 0) {
                out += k
                k = before[k]
            }
            out.reverse()
            return out
        }
    }
}

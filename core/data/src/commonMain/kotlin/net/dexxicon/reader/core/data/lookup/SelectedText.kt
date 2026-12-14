package net.dexxicon.reader.core.data.lookup

/**
 * issue #619 — what was selected in a book, made ready to look up: a word (or a short name such
 * as "New York") goes to the dictionary, anything longer is a passage to translate.
 */
object SelectedText {
    private const val MAX_WORDS = 3
    private const val MAX_WORD_LENGTH = 60

    /** For scripts written without spaces, where words can't be counted. */
    private const val MAX_UNSPACED = 8

    private val SPACES = Regex("\\s+")
    private const val CLAUSE_MARKS = ",;:.!?…()—–\"“”«»、。「」"
    private const val SENTENCE_ENDS = ".!?…。！？"

    /** The text on one line, without soft hyphens or the punctuation around it. */
    fun clean(text: String): String {
        val line = oneLine(text)
        return line.trim { !it.isLetterOrDigit() && !it.isCombiningMark() }.ifEmpty { line }
    }

    /** A passage as it's shown and translated: its own punctuation, on one line. */
    fun oneLine(text: String): String =
        text.filter { it != '­' && it != '​' && it != '﻿' }.replace(SPACES, " ").trim()

    /** True for a word or a short name, false for a passage (or no letters at all). */
    fun isWord(text: String): Boolean {
        val word = clean(text)
        if (word.none { it.isLetter() } || word.length > MAX_WORD_LENGTH) return false
        if (word.any { it in CLAUSE_MARKS } && !word.isAbbreviation()) return false
        if (word.any { it.isUnspaced() }) return word.length <= MAX_UNSPACED
        return word.split(' ').size <= MAX_WORDS
    }

    /** True for exactly one word: what opens the sheet by itself when that setting is on. */
    fun isSingleWord(text: String): Boolean = isWord(text) && ' ' !in clean(text)

    /**
     * The sentence [selected] is in, from the text around it, with "…" where the text stops
     * before the sentence does.
     */
    fun sentence(before: String?, selected: String, after: String?, maxEachSide: Int = 160): String {
        val lead = before.orEmpty().replace(SPACES, " ")
        val tail = after.orEmpty().replace(SPACES, " ")
        val start = lead.indexOfLast { it in SENTENCE_ENDS }
        var head = if (start >= 0) lead.substring(start + 1).trimStart(' ', '"', '”', '’', '»') else lead.trimStart()
        var cutBefore = start < 0 && head.isNotEmpty()
        if (head.length > maxEachSide) {
            head = head.takeLast(maxEachSide)
            cutBefore = true
        }
        val end = tail.indexOfFirst { it in SENTENCE_ENDS }
        var foot = if (end >= 0) tail.substring(0, end + 1) else tail.trimEnd()
        var cutAfter = end < 0 && foot.isNotEmpty()
        if (foot.length > maxEachSide) {
            foot = foot.take(maxEachSide)
            cutAfter = true
        }
        // Where the text was cut it may have been in the middle of a word.
        if (cutBefore && ' ' in head.trimEnd()) head = head.substringAfter(' ')
        if (cutAfter && ' ' in foot.trimStart()) foot = foot.substringBeforeLast(' ')
        return buildString {
            if (cutBefore) append("… ")
            append(head).append(selected.replace(SPACES, " ")).append(foot.trimEnd())
            if (cutAfter) append(" …")
        }
    }

    /** "U.S", "e.g": full stops between single letters. */
    private fun String.isAbbreviation(): Boolean =
        none { it == ' ' || (it in CLAUSE_MARKS && it != '.') } && split('.').all { it.length <= 2 }

    private fun Char.isCombiningMark(): Boolean =
        category == CharCategory.NON_SPACING_MARK || category == CharCategory.COMBINING_SPACING_MARK

    /** Chinese, Japanese, Thai, Lao, Khmer, Burmese. */
    private fun Char.isUnspaced(): Boolean =
        this in '぀'..'ヿ' || this in '㐀'..'鿿' || this in '฀'..'໿' ||
            this in 'ក'..'៿' || this in 'က'..'႟'
}

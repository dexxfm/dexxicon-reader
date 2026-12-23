package net.dexxicon.reader.shared.reader.readalong.ai

/**
 * issue #898 — scripts written without spaces between words. Read Along (AI) compares their text a
 * character at a time: a whole phrase would otherwise count as one word, and one misheard character
 * would lose it.
 */
internal enum class UnspacedScript(
    /** Characters in a row that say where the audio is in the book: about as telling as four English words. */
    val gram: Int,
) {
    /** Chinese, and Japanese with its kana. */
    HAN_KANA(6),

    /** Thai, Lao, Khmer and Burmese: letters, so a word takes several. */
    SOUTH_EAST_ASIAN(8),
    ;

    companion object {
        /** The script [c] is in, or null when its words have spaces between them. */
        fun of(c: Char): UnspacedScript? = when (c) {
            in '\u4E00'..'\u9FFF', in '\u3400'..'\u4DBF', in '\u3041'..'\u30FF', in '\uF900'..'\uFAFF', '\u3005', '\u3007' -> HAN_KANA
            in '\u0E00'..'\u0EFF', in '\u1780'..'\u17FF', in '\u1000'..'\u109F' -> SOUTH_EAST_ASIAN
            else -> null
        }
    }
}

/**
 * Chinese numerals for the digits the listening model writes where a book has them in characters:
 * "1934年" is "一九三四年", digit by digit, and "20" is "二十". Japanese reads a year as a number.
 */
internal object HanNumbers {
    private const val DIGITS = "〇一二三四五六七八九"
    private val UNITS = listOf(1000 to '千', 100 to '百', 10 to '十')

    fun spoken(digits: String, year: Boolean, japanese: Boolean): String {
        val value = digits.toIntOrNull()
        if (value == null || value > 9999 || digits.startsWith("0") || (year && !japanese && digits.length == 4)) {
            return digits.map { DIGITS[it - '0'] }.joinToString("")
        }
        if (value == 0) return "〇"
        val out = StringBuilder()
        var rest = value
        var skipped = false
        for ((unit, name) in UNITS) {
            val n = rest / unit
            rest %= unit
            if (n == 0) {
                skipped = out.isNotEmpty()
                continue
            }
            if (skipped && !japanese) out.append('〇')
            skipped = false
            // Ten is 十, not 一十; Japanese leaves the one out of a hundred and a thousand too.
            if (n > 1 || (!japanese && (unit > 10 || out.isNotEmpty()))) out.append(DIGITS[n])
            out.append(name)
        }
        if (rest > 0) {
            if (skipped && !japanese) out.append('〇')
            out.append(DIGITS[rest])
        }
        return out.toString()
    }
}

/**
 * [text] in simplified characters: the listening model often writes simplified Chinese for a book
 * in traditional, and the other way round. The phone's own conversion; [text] as it is without one.
 */
internal expect fun simplifiedChinese(text: String): String

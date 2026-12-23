package net.dexxicon.reader.shared.reader.readalong.ai

/**
 * issue #870 — words as Read Along (AI) compares them, the book's and what the listening model
 * heard: lower case, no punctuation (apostrophes dropped, so "don't" is "dont"), hyphens and dashes
 * between words, and, in English, numbers as words ("1934" as a year, "nineteen thirty four";
 * "Chapter 2" as "chapter two"), since the model writes digits where the book spells them out.
 *
 * issue #898 — Chinese, Japanese, Thai and other text without spaces is compared a character at a
 * time ([UnspacedScript]), without the marks written on it (the model can hand over a letter and its
 * mark apart), and digits in Chinese or Japanese as its numerals. Vowel marks in Arabic and Hebrew
 * are left out too: a book may have them, the model doesn't write them.
 */
object ReadAlongWords {
    /** [text]'s words, compared as above; [language] is the book's ("en-US"), null when unknown. */
    fun of(text: String, language: String?): List<String> {
        val english = language == null || language.lowercase().startsWith("en")
        val base = language?.lowercase()?.substringBefore('-')?.substringBefore('_')
        val numerals = base == "zh" || base == "yue" || base == "ja"
        val out = ArrayList<String>()
        val raw = StringBuilder()
        var i = 0
        while (i < text.length) {
            val c = text[i]
            val unspaced = UnspacedScript.of(c)
            when {
                numerals && digit(c) != null -> {
                    flush(raw, english, out)
                    val from = i
                    while (i + 1 < text.length && digit(text[i + 1]) != null) i++
                    val digits = text.substring(from, i + 1).map { digit(it)!! }.joinToString("")
                    val year = text.getOrNull(i + 1) == '\u5E74'
                    HanNumbers.spoken(digits, year, japanese = base == "ja").forEach { out += it.toString() }
                }
                isMark(c) -> if (raw.isNotEmpty() && c !in '\u0590'..'\u08FF') raw.append(c)
                c.category == CharCategory.FORMAT -> Unit // a soft hyphen, a joiner
                unspaced != null && c.isLetterOrDigit() -> {
                    flush(raw, english, out)
                    // Two ways to write a zero.
                    out += if (c == '\u96F6') "\u3007" else c.toString()
                }
                c == '\'' || c == '\u2019' || c == '\u2018' || c == '\u02BC' -> Unit
                // 1,000 and 3.5 keep their digits together.
                (c == ',' || c == '.') && raw.isNotEmpty() && raw.last().isDigit() && i + 1 < text.length && text[i + 1].isDigit() ->
                    raw.append(if (c == '.') '.' else ',')
                c == '&' -> {
                    flush(raw, english, out)
                    out += "and"
                }
                c == '%' -> {
                    flush(raw, english, out)
                    out += if (english) "percent" else "%"
                }
                c.isLetterOrDigit() -> raw.append(c.lowercaseChar())
                else -> flush(raw, english, out)
            }
            i++
        }
        flush(raw, english, out)
        return out
    }

    /** The digit [c] is, full-width too ("１"), or null. */
    private fun digit(c: Char): Char? = when (c) {
        in '0'..'9' -> c
        in '\uFF10'..'\uFF19' -> '0' + (c - '\uFF10')
        else -> null
    }

    private fun isMark(c: Char): Boolean = when (c.category) {
        CharCategory.NON_SPACING_MARK, CharCategory.COMBINING_SPACING_MARK, CharCategory.ENCLOSING_MARK -> true
        else -> false
    }

    private fun flush(raw: StringBuilder, english: Boolean, out: MutableList<String>) {
        if (raw.isEmpty()) return
        val word = raw.toString()
        raw.clear()
        if (english && word.first().isDigit()) out += Numbers.spoken(word) else out += word
    }

    /** English numbers in words, as a narrator reads them. */
    internal object Numbers {
        private val ONES = listOf(
            "zero", "one", "two", "three", "four", "five", "six", "seven", "eight", "nine", "ten", "eleven",
            "twelve", "thirteen", "fourteen", "fifteen", "sixteen", "seventeen", "eighteen", "nineteen",
        )
        private val TENS = listOf("", "", "twenty", "thirty", "forty", "fifty", "sixty", "seventy", "eighty", "ninety")
        private val ORDINALS = mapOf(
            "one" to "first", "two" to "second", "three" to "third", "five" to "fifth", "eight" to "eighth",
            "nine" to "ninth", "twelve" to "twelfth",
        )

        /** "1934" → nineteen thirty four; "2nd" → second; "1,000" → one thousand; "3.5" → three point five. */
        fun spoken(token: String): List<String> {
            val suffix = token.dropWhile { it.isDigit() || it == ',' || it == '.' }
            val number = token.dropLast(suffix.length).replace(",", "")
            if (number.isEmpty()) return listOf(token)
            if (suffix in ORDINAL_SUFFIXES) {
                val value = number.toLongOrNull() ?: return listOf(token)
                return ordinal(cardinal(value))
            }
            if (suffix.isNotEmpty()) {
                // "1980s", "10am": the number, then the rest as its own word.
                return spoken(number) + suffix
            }
            if ('.' in number) {
                val whole = number.substringBefore('.')
                val fraction = number.substringAfter('.')
                val head = whole.toLongOrNull()?.let(::cardinal) ?: emptyList()
                return head + "point" + fraction.map { ONES[it - '0'] }
            }
            val value = number.toLongOrNull() ?: return listOf(token)
            // "1,200" is a number, not a year.
            if (number.length == 4 && number[0] != '0' && ',' !in token) year(value.toInt())?.let { return it }
            return cardinal(value)
        }

        private val ORDINAL_SUFFIXES = setOf("st", "nd", "rd", "th")

        /** A year as it's read: 1934 nineteen thirty four, 1900 nineteen hundred, 1905 nineteen oh five. 2000–2009 as cardinals. */
        private fun year(value: Int): List<String>? {
            if (value < 1100 || value > 2099) return null
            if (value in 2000..2009) return null
            val high = value / 100
            val low = value % 100
            return when {
                low == 0 -> cardinal(high.toLong()) + "hundred"
                low < 10 -> cardinal(high.toLong()) + "oh" + ONES[low]
                else -> cardinal(high.toLong()) + cardinal(low.toLong())
            }
        }

        fun cardinal(value: Long): List<String> {
            if (value < 0) return listOf("minus") + cardinal(-value)
            if (value < 20) return listOf(ONES[value.toInt()])
            if (value < 100) {
                val tens = TENS[(value / 10).toInt()]
                val ones = (value % 10).toInt()
                return if (ones == 0) listOf(tens) else listOf(tens, ONES[ones])
            }
            if (value < 1000) {
                val rest = value % 100
                return listOf(ONES[(value / 100).toInt()], "hundred") + (if (rest == 0L) emptyList() else cardinal(rest))
            }
            for ((size, name) in SCALES) {
                if (value >= size) {
                    val rest = value % size
                    return cardinal(value / size) + name + (if (rest == 0L) emptyList() else cardinal(rest))
                }
            }
            return listOf(value.toString())
        }

        private val SCALES = listOf(1_000_000_000L to "billion", 1_000_000L to "million", 1_000L to "thousand")

        private fun ordinal(words: List<String>): List<String> {
            val last = words.last()
            val made = ORDINALS[last] ?: if (last.endsWith("y")) last.dropLast(1) + "ieth" else last + "th"
            return words.dropLast(1) + made
        }
    }
}

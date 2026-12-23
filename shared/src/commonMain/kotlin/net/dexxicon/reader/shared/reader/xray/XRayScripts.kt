package net.dexxicon.reader.shared.reader.xray

/**
 * issue #897 — what X-Ray needs to know of a book's script and language: whether it has capital
 * letters (Chinese, Japanese, Korean, Thai, Arabic, Hebrew and Hindi don't), whether its words have
 * spaces between them, and whether it's German, which writes every noun with a capital.
 */
internal object XRayScripts {
    /** Whether [text] is written with capital letters; null when there's too little of it to tell. */
    fun hasCapitals(text: String): Boolean? {
        var cased = 0
        var letters = 0
        for (c in text) {
            if (!c.isLetter()) continue
            letters++
            if (isCased(c)) cased++
        }
        return if (letters < ENOUGH_LETTERS) null else cased * 2 >= letters
    }

    fun isCased(c: Char): Boolean = c.isUpperCase() || c.isLowerCase()

    /**
     * Whether [start] to [end] of [text] stands on its own there: no letter or digit right before or
     * after it. Chinese, Japanese and Thai have no spaces, so beside their letters there's nothing to
     * tell by, and it counts.
     */
    fun wholeWord(text: String, start: Int, end: Int): Boolean =
        (start == 0 || apart(text[start - 1], text[start])) && (end >= text.length || apart(text[end], text[end - 1]))

    private fun apart(outside: Char, inside: Char): Boolean = !outside.isLetterOrDigit() || isUnspaced(outside) || isUnspaced(inside)

    /** A letter of a script written without spaces between words. */
    fun isUnspaced(c: Char): Boolean =
        c in '\u4E00'..'\u9FFF' || c in '\u3400'..'\u4DBF' || c in '\u3041'..'\u30FF' || c in '\uF900'..'\uFAFF' || c == '\u3005' ||
            c in '\u0E00'..'\u0EFF' || c in '\u1000'..'\u109F' || c in '\u1780'..'\u17FF'

    /** Whether [words] are German: its commonest little words, and enough of them. */
    fun isGerman(words: List<XRayWord>): Boolean {
        val hits = words.filter { it.text.lowercase() in GERMAN }
        return hits.size * 10 >= words.size && hits.distinctBy { it.text.lowercase() }.size >= 5
    }

    private const val ENOUGH_LETTERS = 200

    private val GERMAN = setOf(
        "und", "der", "die", "das", "nicht", "ist", "sie", "er", "ich", "ein", "eine", "war", "mit", "auf", "es", "sich", "den", "dem",
        "von", "zu", "auch", "noch", "wie", "als", "aber",
    )

    /** What comes before a German noun and hardly ever before a name: "der Tisch", "seine Hand", "im Haus". */
    val GERMAN_DETERMINERS: Set<String> = buildSet {
        addAll(listOf("der", "die", "das", "den", "dem", "des", "im", "am", "zum", "zur", "vom", "beim", "ins", "ans", "viel", "viele", "alle", "zwei", "drei", "mehr"))
        for (stem in listOf("ein", "kein", "mein", "dein", "sein", "ihr", "unser", "euer", "eur", "dies", "jed", "jen", "welch", "manch")) {
            for (ending in listOf("", "e", "en", "em", "er", "es")) add(stem + ending)
        }
    }
}

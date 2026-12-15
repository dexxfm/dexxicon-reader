package net.dexxicon.reader.core.data.lookup

/** The four kinds of word WordNet has files for. */
enum class WordNetPart(val file: String, val label: String) {
    NOUN("noun", "noun"),
    VERB("verb", "verb"),
    ADJECTIVE("adj", "adjective"),
    ADVERB("adv", "adverb"),
}

/**
 * issue #619 — the dictionary forms an English word in a book could come from: "wretches" →
 * "wretch", "planned" → "plan". These are WordNet's own ending rules; the irregular ones ("ran" →
 * "run") are in its exception lists. Only a form the dictionary has is ever shown, so a rule that
 * makes a word that doesn't exist does no harm.
 */
object EnglishForms {
    private val NOUN_ENDINGS = listOf(
        "ches" to "ch", "shes" to "sh", "ses" to "s", "xes" to "x", "zes" to "z", "ies" to "y", "ves" to "f", "ves" to "fe",
        "men" to "man", "s" to "",
    )
    private val VERB_ENDINGS = listOf(
        "ies" to "y", "ied" to "y", "es" to "e", "es" to "", "ed" to "e", "ed" to "", "ing" to "e", "ing" to "", "s" to "",
    )
    private val ADJECTIVE_ENDINGS = listOf("ier" to "y", "iest" to "y", "er" to "", "est" to "", "er" to "e", "est" to "e")

    /**
     * WordNet has no pronouns, articles or "or", but it has things spelled like them: "his" would be
     * found as the plural of "hi", "he" as helium and "who" as the World Health Organization.
     */
    private val LEFT_OUT = setOf("a", "an", "he", "his", "i", "it", "its", "or", "thou", "who")

    /** Whether [word] is one WordNet only has something else for. In capitals it's that something: "WHO". */
    fun isLeftOut(word: String): Boolean = key(word) in LEFT_OUT && (word.length == 1 || word != word.uppercase())

    /** As WordNet's files have it: lower case, "_" for spaces, a plain apostrophe and hyphen. */
    fun key(word: String): String =
        word.lowercase().replace('’', '\'').replace('‘', '\'').replace('‐', '-').replace('‑', '-').replace(' ', '_')

    /** The ways [key] may be written in the dictionary before any ending comes off: "ice-cream" → "ice_cream". */
    fun spellings(key: String): List<String> = buildList {
        add(key)
        // Not "it's", which would be found as "IT".
        if (key.endsWith("'s") && key.length > 4) add(key.dropLast(2))
        if (key.endsWith("s'")) add(key.dropLast(1))
        if ('-' in key) {
            add(key.replace('-', '_'))
            add(key.replace("-", ""))
        }
        if ('_' in key) add(key.replace('_', '-'))
        // The last full stop of "U.S." goes with the punctuation around a selection.
        if ('.' in key) add("$key.")
    }.filter { it.isNotEmpty() }.distinct()

    /**
     * What [word] comes from as [part]: its [irregular] forms, then itself with its ending taken
     * off. A phrase changes in one word: a noun's last, a verb's first.
     */
    fun baseForms(word: String, part: WordNetPart, irregular: Map<String, List<String>> = emptyMap()): List<String> {
        if ('_' in word) {
            return when (part) {
                WordNetPart.NOUN -> baseForms(word.substringAfterLast('_'), part, irregular).map { word.substringBeforeLast('_') + "_" + it }
                WordNetPart.VERB -> baseForms(word.substringBefore('_'), part, irregular).map { it + "_" + word.substringAfter('_') }
                else -> emptyList()
            }
        }
        val endings = when (part) {
            WordNetPart.NOUN -> NOUN_ENDINGS.filterNot { word.endsWith("ss") }
            WordNetPart.VERB -> VERB_ENDINGS.filterNot { word.endsWith("ss") }
            WordNetPart.ADJECTIVE -> ADJECTIVE_ENDINGS
            WordNetPart.ADVERB -> emptyList()
        }
        return irregular[word].orEmpty() + endings
            .filter { (ending, _) -> word.length > ending.length + 1 && word.endsWith(ending) }
            .flatMap { (ending, replacement) ->
                val stem = word.dropLast(ending.length)
                // "planned", "bigger": the consonant doubles before the ending.
                val doubled = replacement.isEmpty() && ending in DOUBLING && stem.length > 2 &&
                    stem.last() == stem[stem.length - 2] && stem.last() !in "aeiou"
                listOfNotNull(stem + replacement, stem.dropLast(1).takeIf { doubled })
            }
    }

    private val DOUBLING = setOf("ed", "ing", "er", "est")
}

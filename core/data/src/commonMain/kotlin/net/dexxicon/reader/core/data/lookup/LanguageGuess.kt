package net.dexxicon.reader.core.data.lookup

/**
 * issue #768 — which books a dictionary of your own is for. StarDict files don't say, so it's
 * guessed: from a language named in the dictionary's name or file name ("French–English",
 * "dict-fra-eng.zip"), and failing that from the letters its words use. The reader can change it.
 */
object LanguageGuess {
    /** The languages a dictionary of your own can be for, most of them reader.dict's too. */
    val LANGUAGES: List<String> = (
        ReaderDict.SIZES.keys + listOf("ar", "he", "hi", "vi", "id", "ga", "cy", "hr", "sr", "sk", "sl", "et", "lv", "fa", "ur", "bn", "ms")
        ).distinct()

    fun guess(name: String, fileName: String, words: List<String>): String =
        named(name) ?: named(fileName) ?: coded(name) ?: coded(fileName, short = true) ?: fromLetters(words) ?: "en"

    /** The first language named in full: "French–English" is for French books. */
    internal fun named(text: String): String? = tokens(text).firstNotNullOfOrNull { NAMES[it] }

    /** "fra", or with [short], "fr" too (a name's "de" is too often a word). */
    internal fun coded(text: String, short: Boolean = false): String? = tokens(text).firstNotNullOfOrNull { token ->
        // A three-letter code is one the app knows ("fra" is "fr"), not any three letters.
        val code = LanguageChoice.base(token)?.takeIf { it in LANGUAGES }
        when (token.length) {
            3 -> code?.takeIf { it != token }
            2 -> code?.takeIf { short }
            else -> null
        }
    }

    private fun tokens(text: String): List<String> = text.lowercase().split(Regex("[^\\p{L}]+")).filter { it.isNotEmpty() }

    /** By the letters only some languages use; null when nothing stands out. */
    internal fun fromLetters(words: List<String>): String? {
        val text = words.joinToString(" ")
        if (text.isEmpty()) return null
        val scores = SIGNS.mapValues { (_, letters) -> text.count { it in letters } }
        val best = scores.maxByOrNull { it.value } ?: return null
        return best.key.takeIf { best.value >= maxOf(3, words.size / 50) }
    }

    private fun range(from: Char, to: Char): String = (from..to).joinToString("")

    private val SIGNS: Map<String, String> = mapOf(
        "ru" to range('а', 'я') + "ё" + "ы",
        "uk" to "їієґ",
        "bg" to "ъщ",
        "el" to range('α', 'ω') + "άέήίόύώ",
        "ja" to range('ぁ', 'ゖ') + range('ァ', 'ヺ'),
        "zh" to range('一', '鿿'),
        "ko" to range('가', '힣'),
        "th" to range('ก', '๛'),
        "ar" to range('ء', 'ي'),
        "he" to range('א', 'ת'),
        "fr" to "éèêëçœàâîôûù",
        "de" to "äöüß",
        "es" to "ñ¿¡áíóú",
        "pt" to "ãõç",
        "sv" to "åäö",
        "da" to "æøå",
        "pl" to "ąćęłńśźż",
        "cs" to "čřěůš",
        "tr" to "ğışç",
        "ro" to "ășțâî",
        "hu" to "őű",
    )

    private val NAMES: Map<String, String> = mapOf(
        "english" to "en", "french" to "fr", "français" to "fr", "francais" to "fr", "german" to "de", "deutsch" to "de",
        "spanish" to "es", "español" to "es", "espanol" to "es", "italian" to "it", "italiano" to "it",
        "portuguese" to "pt", "português" to "pt", "dutch" to "nl", "nederlands" to "nl", "russian" to "ru", "русский" to "ru",
        "japanese" to "ja", "日本語" to "ja", "chinese" to "zh", "中文" to "zh", "korean" to "ko", "한국어" to "ko",
        "polish" to "pl", "polski" to "pl", "swedish" to "sv", "svenska" to "sv", "danish" to "da", "dansk" to "da",
        "norwegian" to "no", "norsk" to "no", "finnish" to "fi", "suomi" to "fi", "czech" to "cs", "čeština" to "cs",
        "greek" to "el", "ελληνικά" to "el", "turkish" to "tr", "türkçe" to "tr", "arabic" to "ar", "hebrew" to "he",
        "hungarian" to "hu", "magyar" to "hu", "romanian" to "ro", "română" to "ro", "ukrainian" to "uk", "українська" to "uk",
        "catalan" to "ca", "català" to "ca", "latin" to "la", "latina" to "la", "esperanto" to "eo", "basque" to "eu",
        "euskara" to "eu", "bulgarian" to "bg", "български" to "bg", "lithuanian" to "lt", "lietuvių" to "lt",
        "thai" to "th", "malagasy" to "mg", "vietnamese" to "vi", "indonesian" to "id", "hindi" to "hi", "irish" to "ga",
        "welsh" to "cy", "croatian" to "hr", "serbian" to "sr", "slovak" to "sk", "slovenian" to "sl", "estonian" to "et",
        "latvian" to "lv", "persian" to "fa", "farsi" to "fa", "urdu" to "ur", "bengali" to "bn", "malay" to "ms",
    )
}

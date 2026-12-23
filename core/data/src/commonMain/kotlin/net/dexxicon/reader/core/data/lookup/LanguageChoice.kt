package net.dexxicon.reader.core.data.lookup

/** Where the Dictionary tab looks first. */
enum class DictionaryChoice {
    ON_DEVICE,
    WIKTIONARY,

    /** Ask to download the book language's dictionary, or to use Wiktionary. */
    OFFER_DOWNLOAD,

    /** No dictionary for the book's language here or to download, and Wiktionary is off. */
    NONE,
}

/** What a translation starts from and goes into; null is for the reader to choose. */
data class LanguagePair(val from: String?, val to: String?)

/** issue #619 — which languages to look a word up in and translate it into. Base codes ("fr") throughout. */
object LanguageChoice {
    /** "en-GB", "en_GB" and "eng" are all "en"; null for none or "und". */
    fun base(tag: String?): String? {
        val code = tag?.trim()?.substringBefore('-')?.substringBefore('_')?.lowercase() ?: return null
        return (THREE_LETTER[code] ?: code).takeIf { it.length in 2..3 && it !in NO_LANGUAGE && it.all { c -> c in 'a'..'z' } }
    }

    /** "en" for "eng": the two-letter code of a common language's three-letter one, or [code] itself in lower case. */
    fun shortCode(code: String): String = code.lowercase().let { THREE_LETTER[it] ?: it }

    /** issue #768 — the dictionaries a book's words are looked up in: its own language's, English when it doesn't say. */
    fun lookUpLanguage(bookLanguage: String?): String = bookLanguage ?: "en"

    /**
     * A book uses the dictionaries on the phone for its language. Until there's one, the reader
     * is asked once whether to download it ([downloadable]: reader.dict has it), and
     * [wiktionaryInstead] remembers when Wiktionary was chosen instead.
     */
    fun dictionary(installed: Boolean, online: Boolean, wiktionaryInstead: Boolean, downloadable: Boolean): DictionaryChoice = when {
        installed -> DictionaryChoice.ON_DEVICE
        online && wiktionaryInstead -> DictionaryChoice.WIKTIONARY
        downloadable -> DictionaryChoice.OFFER_DOWNLOAD
        online -> DictionaryChoice.WIKTIONARY
        else -> DictionaryChoice.NONE
    }

    /** Wikipedia in the reader's language first, then the book's, then English. */
    fun wikipedias(translateInto: String, bookLanguage: String?): List<String> =
        listOfNotNull(translateInto, bookLanguage, "en").distinct()

    /**
     * From the book's language into the reader's. A book already in the reader's language goes
     * into [lastOther], the last other language chosen.
     */
    fun translation(bookLanguage: String?, translateInto: String, lastOther: String?): LanguagePair =
        LanguagePair(bookLanguage, if (bookLanguage == translateInto) lastOther?.takeIf { it != bookLanguage } else translateInto)

    private val NO_LANGUAGE = setOf("und", "mul", "zxx", "mis")

    /** EPUBs made from library records often have the three-letter code. */
    private val THREE_LETTER = mapOf(
        "eng" to "en", "fra" to "fr", "fre" to "fr", "deu" to "de", "ger" to "de", "spa" to "es", "ita" to "it",
        "por" to "pt", "nld" to "nl", "dut" to "nl", "rus" to "ru", "jpn" to "ja", "zho" to "zh", "chi" to "zh",
        "kor" to "ko", "pol" to "pl", "swe" to "sv", "dan" to "da", "nor" to "no", "nob" to "no", "nb" to "no", "fin" to "fi",
        "ces" to "cs", "cze" to "cs", "ell" to "el", "gre" to "el", "tur" to "tr", "ara" to "ar", "heb" to "he", "iw" to "he",
        "hun" to "hu", "ron" to "ro", "rum" to "ro", "ukr" to "uk", "cat" to "ca", "lat" to "la",
    )
}

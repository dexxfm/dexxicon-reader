package net.dexxicon.reader.shared.reader.readaloud

/**
 * issue #611 — one of the phone's voices, as its text-to-speech engine lists it.
 */
data class ReadAloudVoice(
    /** The engine's id for it (Android's voice name, iOS's voice identifier). */
    val id: String,
    /** "en-GB" — the language and region it speaks. */
    val language: String,
    /** "English (UK)", in the phone's own language. */
    val languageName: String,
    /** iOS names its voices ("Daniel"); Android's have none, so they're numbered. */
    val name: String? = null,
    /** "Female", when the engine says. */
    val gender: String? = null,
    /** "Enhanced", "Higher quality" — when it's better than the plain voice. */
    val quality: String? = null,
    /** 0 (lowest) to 4 (highest), for the order they're listed in. */
    val rank: Int = 2,
    /** Streams from the engine's servers: needs a connection and uses data. */
    val needsInternet: Boolean = false,
    /**
     * issue #757 — false for a voice the engine lists but hasn't downloaded. Asking for one plays
     * the phone's default voice instead, with no error, until its download is done.
     */
    val installed: Boolean = true,
    /** The voice the phone's own settings use for this language. */
    val phoneDefault: Boolean = false,
) {
    /** It would be heard if it was asked for now. */
    val usable: Boolean get() = installed || needsInternet
}

/** A voice as the picker lists it: "English (UK) · Voice 1", "Female · works offline". */
data class ReadAloudVoiceRow(
    val voice: ReadAloudVoice,
    val title: String,
    val subtitle: String,
)

/** One entry of the picker's menu: code "en-GB", name "English (United Kingdom)". */
data class ReadAloudLocale(val code: String, val name: String)

/** The picker's groups for the language being read. */
data class ReadAloudVoiceGroups(
    val onThisPhone: List<ReadAloudVoiceRow>,
    val needsInternet: List<ReadAloudVoiceRow>,
    /** issue #757 — on the phone once they're downloaded, which picking one starts. */
    val toDownload: List<ReadAloudVoiceRow> = emptyList(),
) {
    val all: List<ReadAloudVoiceRow> get() = onThisPhone + needsInternet + toDownload
}

object ReadAloudVoices {
    /**
     * "en-GB", "en_GB", "EN", "eng" → "en": voices are remembered per language, whatever the region.
     * Books often give the three-letter code, and no voice does (issue #757).
     */
    fun baseLanguage(language: String?): String? {
        val base = language?.trim()?.substringBefore('-')?.substringBefore('_')?.lowercase()?.takeIf { it.isNotEmpty() }
        return if (base == "und") null else LONG_CODES[base] ?: base
    }

    /** Every code a book may give for base language [base]: "en" → "en", "eng". */
    fun codesFor(base: String): List<String> = listOf(base) + LONG_CODES.filterValues { it == base }.keys

    private fun region(language: String?): String? =
        language?.split('-', '_')?.drop(1)?.firstOrNull { it.length == 2 }?.uppercase()

    /** The region to read [language] in: the book's own, else the phone's, else the usual one. */
    private fun regionFor(language: String?, phoneLanguage: String?): String? {
        val base = baseLanguage(language)
        return region(language)
            ?: region(phoneLanguage)?.takeIf { baseLanguage(phoneLanguage) == base }
            ?: base?.let { USUAL_REGIONS[it] ?: it.uppercase() }
    }

    /**
     * issue #758 — the best voice for [language] when none is picked. With [online], the engine's
     * online voices come first (they're recorded at twice the rate); otherwise only ones on the
     * phone count. Then the better quality, then the book's own region, then the voice the phone's
     * settings use. Null when the phone has none ready.
     */
    fun best(
        voices: List<ReadAloudVoice>,
        language: String?,
        phoneLanguage: String?,
        online: Boolean,
    ): ReadAloudVoice? = voices
        .filter { it.usable && (online || !it.needsInternet) }
        .bestFor(language, phoneLanguage)

    private fun List<ReadAloudVoice>.bestFor(language: String?, phoneLanguage: String?): ReadAloudVoice? {
        val base = baseLanguage(language) ?: baseLanguage(phoneLanguage)
        val region = regionFor(language ?: phoneLanguage, phoneLanguage)
        return filter { baseLanguage(it.language) == base }
            .minWithOrNull(
                compareBy<ReadAloudVoice>(
                    { !it.needsInternet },
                    { -it.rank },
                    { region(it.language) != region },
                    { !it.phoneDefault },
                    { it.language },
                    { it.id },
                ),
            )
    }

    /** The voice that reads [language] now: the one picked, when it can be heard, else the best. */
    fun speaking(
        voices: List<ReadAloudVoice>,
        picks: Map<String, String>,
        language: String?,
        phoneLanguage: String?,
        online: Boolean,
    ): ReadAloudVoice? =
        chosen(voices, picks, language)?.takeIf { it.usable } ?: best(voices, language, phoneLanguage, online)

    /** The voice to download for [language]: the one picked, or the best when the phone has none. */
    fun toDownload(
        voices: List<ReadAloudVoice>,
        picks: Map<String, String>,
        language: String?,
        phoneLanguage: String?,
        online: Boolean,
    ): ReadAloudVoice? {
        chosen(voices, picks, language)?.let { if (!it.usable) return it }
        if (speaking(voices, picks, language, phoneLanguage, online) != null) return null
        return voices.filter { !it.usable }.bestFor(language, phoneLanguage)
    }

    /** The voice for every language the phone can read, by base code: a book may quote others. */
    fun inUse(
        voices: List<ReadAloudVoice>,
        picks: Map<String, String>,
        bookLanguage: String?,
        phoneLanguage: String?,
        online: Boolean,
    ): Map<String, String> =
        voices.mapNotNull { baseLanguage(it.language) }.distinct().mapNotNull { base ->
            val language = bookLanguage?.takeIf { baseLanguage(it) == base } ?: base
            speaking(voices, picks, language, phoneLanguage, online)?.let { base to it.id }
        }.toMap()

    /**
     * Every voice for [language] (by its base, so a British voice can read an American book),
     * the ones on the phone first, better ones first; each titled "English (UK) · Voice 1" (or by
     * its own name) and described.
     */
    fun groups(voices: List<ReadAloudVoice>, language: String?): ReadAloudVoiceGroups {
        val base = baseLanguage(language)
        val forLanguage = voices
            .filter { base == null || baseLanguage(it.language) == base }
            // The phone's own choice is another of the voices here: not one more to download.
            .filter { it.usable || !it.phoneDefault }
            .sortedWith(compareBy<ReadAloudVoice>({ it.needsInternet }, { it.languageName }, { -it.rank }, { it.name.orEmpty() }, { it.id }))
        // Android's voices have no names: number them within their language and region.
        val numbers = HashMap<String, Int>()
        val rows = forLanguage.map { voice ->
            val title = "${voice.languageName} · " + (
                voice.name?.takeIf { it.isNotBlank() }
                    ?: "Voice ${(numbers[voice.languageName] ?: 0).plus(1).also { numbers[voice.languageName] = it }}"
                )
            ReadAloudVoiceRow(voice, title, subtitle(voice))
        }
        return ReadAloudVoiceGroups(
            onThisPhone = rows.filter { it.voice.installed && !it.voice.needsInternet },
            needsInternet = rows.filter { it.voice.needsInternet },
            toDownload = rows.filterNot { it.voice.usable },
        )
    }

    /** "Female · Enhanced · works offline", "Higher quality · uses data". */
    fun subtitle(voice: ReadAloudVoice): String =
        listOfNotNull(
            voice.gender?.takeIf { it.isNotBlank() },
            voice.quality?.takeIf { it.isNotBlank() },
        ).plus(
            when {
                voice.needsInternet -> "uses data"
                voice.installed -> "works offline"
                else -> "not downloaded"
            },
        )
            .joinToString(" · ")
            .replaceFirstChar { it.uppercase() }

    /** The voice picked for [language], when it's still on the phone. */
    fun chosen(voices: List<ReadAloudVoice>, picks: Map<String, String>, language: String?): ReadAloudVoice? {
        val id = baseLanguage(language)?.let(picks::get) ?: return null
        return voices.firstOrNull { it.id == id }
    }

    /** "en-GB", "en_gb" → "en-GB"; "en" → "en": a voice's language and country, the picker's menu entry. */
    fun localeOf(language: String?): String? {
        val base = baseLanguage(language) ?: return null
        return region(language)?.let { "$base-$it" } ?: base
    }

    /**
     * issue #757 — the picker's language-and-country menu: "English (United States)", one entry
     * per language and country the phone has voices for. [readingLanguage]'s entries come first.
     */
    fun locales(voices: List<ReadAloudVoice>, readingLanguage: String?): List<ReadAloudLocale> {
        val reading = baseLanguage(readingLanguage)
        return voices
            .filter { it.usable || !it.phoneDefault }
            .mapNotNull { voice -> localeOf(voice.language)?.let { ReadAloudLocale(it, voice.languageName) } }
            .distinctBy { it.code }
            .sortedWith(compareBy<ReadAloudLocale>({ baseLanguage(it.code) != reading }, { it.name }, { it.code }))
    }

    /** The best voice of one menu entry, [locale]: with [online], online voices first. */
    fun bestIn(voices: List<ReadAloudVoice>, locale: String, online: Boolean): ReadAloudVoice? = voices
        .filter { it.usable && (online || !it.needsInternet) && localeOf(it.language) == locale }
        .minWithOrNull(compareBy({ !it.needsInternet }, { -it.rank }, { !it.phoneDefault }, { it.id }))

    /** "English (UK) · Voice 1" → "Voice 1": inside its own menu entry the language goes without saying. */
    fun shortTitle(row: ReadAloudVoiceRow): String = row.title.removePrefix("${row.voice.languageName} · ")

    /** The languages the phone can read in, one per base language, by name. */
    fun languages(voices: List<ReadAloudVoice>): List<Pair<String, String>> =
        voices.mapNotNull { voice -> baseLanguage(voice.language)?.let { it to voice.languageName.substringBefore(" (") } }
            .distinctBy { it.first }
            .sortedBy { it.second }

    private val USUAL_REGIONS = mapOf(
        "en" to "US", "pt" to "BR", "zh" to "CN", "ja" to "JP", "ko" to "KR", "sv" to "SE", "da" to "DK",
        "cs" to "CZ", "el" to "GR", "uk" to "UA", "hi" to "IN", "nb" to "NO", "he" to "IL", "vi" to "VN",
    )

    /** Three-letter codes (and a few old ones) to the code the phone's voices use. */
    private val LONG_CODES = mapOf(
        "eng" to "en", "fra" to "fr", "fre" to "fr", "deu" to "de", "ger" to "de", "spa" to "es", "ita" to "it",
        "por" to "pt", "nld" to "nl", "dut" to "nl", "rus" to "ru", "jpn" to "ja", "zho" to "zh", "chi" to "zh",
        "cmn" to "zh", "kor" to "ko", "pol" to "pl", "swe" to "sv", "dan" to "da", "nor" to "nb", "nob" to "nb",
        "no" to "nb", "fin" to "fi", "tur" to "tr", "ara" to "ar", "heb" to "he", "iw" to "he", "hin" to "hi",
        "ces" to "cs", "cze" to "cs", "ell" to "el", "gre" to "el", "hun" to "hu", "ron" to "ro", "rum" to "ro",
        "ukr" to "uk", "vie" to "vi", "tha" to "th", "ind" to "id", "in" to "id", "cat" to "ca", "bul" to "bg",
        "hrv" to "hr", "slk" to "sk", "slo" to "sk", "slv" to "sl", "srp" to "sr", "lit" to "lt", "lav" to "lv",
        "est" to "et", "msa" to "ms", "may" to "ms", "ben" to "bn", "tam" to "ta", "tel" to "te", "urd" to "ur",
    )
}

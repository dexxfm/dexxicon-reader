package net.dexxicon.reader.shared.reader.readaloud

import net.dexxicon.reader.core.common.alphabeticalOrder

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

/**
 * issue #764 — what the engine is told: the [language] to read in, and the voice for it by base
 * code ("en" to its id). The voice's language is [language]'s, or there's no voice.
 */
data class ReadAloudSpeech(val language: String?, val voices: Map<String, String>)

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
     * issue #758 — the best voice for [language] when none is picked. issue #764 — first one of its
     * own country, the one the listener chose ("en-GB" gets a British voice even when an American one
     * sounds better). Then, with [online], the engine's online voices (they're recorded at twice the
     * rate); otherwise only ones on the phone count. Then the better quality, then the voice the
     * phone's settings use. Null when the phone has none ready.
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
                    { region(it.language) != region },
                    { !it.needsInternet },
                    { -it.rank },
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

    /**
     * The voice to download for [language]: the one picked, or the best when the phone has none.
     * issue #764 — or the best of [language]'s own country, when one of another country is all
     * there is to read it ("en-GB" chosen, only American voices downloaded).
     */
    fun toDownload(
        voices: List<ReadAloudVoice>,
        picks: Map<String, String>,
        language: String?,
        phoneLanguage: String?,
        online: Boolean,
    ): ReadAloudVoice? {
        chosen(voices, picks, language)?.let { return it.takeUnless { voice -> voice.usable } }
        val speaking = speaking(voices, picks, language, phoneLanguage, online)
            ?: return voices.filter { !it.usable }.bestFor(language, phoneLanguage)
        val locale = localeOf(language)?.takeIf { region(language) != null }
        if (locale == null || localeOf(speaking.language) == locale) return null
        return voices.filter { !it.usable && localeOf(it.language) == locale }.bestFor(language, phoneLanguage)
    }

    /**
     * issue #764 — what the engine is told to read [language] with: the voice that speaks it and
     * that voice's own language, so the two always agree (never an English voice with an Italian
     * language). The language alone only when the engine has no voice ready for it.
     */
    fun speech(
        voices: List<ReadAloudVoice>,
        picks: Map<String, String>,
        language: String?,
        phoneLanguage: String?,
        online: Boolean,
    ): ReadAloudSpeech {
        val voice = speaking(voices, picks, language, phoneLanguage, online)
        val base = baseLanguage(voice?.language)
        return if (voice == null || base == null) ReadAloudSpeech(language, emptyMap()) else ReadAloudSpeech(voice.language, mapOf(base to voice.id))
    }

    /**
     * issue #764 — the saved picks that belong to the phone's speech [engine] (an Android package,
     * "com.samsung.SMT"), by base code. Each is saved under "engine/base"; one saved before engines
     * were told apart ("base" alone) counts when [engine] lists its voice. Another engine's picks
     * are left alone, for when it's the phone's engine again. With no engine (iOS has one), the
     * ones saved under the base alone.
     */
    fun picksFor(saved: Map<String, String>, engine: String?, voices: List<ReadAloudVoice>): Map<String, String> {
        val old = saved.filterKeys { ENGINE_SEPARATOR !in it }
        if (engine == null) return old
        val listed = voices.mapTo(HashSet()) { it.id }
        val own = saved.mapNotNull { (key, id) -> baseOf(key, engine)?.let { it to id } }.toMap()
        return (old.filterValues { it in listed } + own).filterValues { it in listed }
    }

    /** issue #764 — where a pick for [base] is saved: under [engine] when there is one. */
    fun pickKey(engine: String?, base: String): String = if (engine == null) base else "$engine$ENGINE_SEPARATOR$base"

    /**
     * issue #764 — [saved] with the picks saved before engines were told apart moved under
     * [engine], when it lists their voices; the others are kept as they are.
     */
    fun adopt(saved: Map<String, String>, engine: String, voices: List<ReadAloudVoice>): Map<String, String> {
        val listed = voices.mapTo(HashSet()) { it.id }
        val moving = saved.filter { (key, id) -> ENGINE_SEPARATOR !in key && id in listed }
        if (moving.isEmpty()) return saved
        val moved = moving.mapKeys { pickKey(engine, it.key) }.filterKeys { it !in saved }
        return saved - moving.keys + moved
    }

    /**
     * issue #773 — the picks saved under [from] (a preferred engine closed to other apps, whose
     * voices were really [to]'s all along) moved under [to], when [to] lists their voices. A
     * pick already saved under [to] wins.
     */
    fun moveEngine(saved: Map<String, String>, from: String, to: String, voices: List<ReadAloudVoice>): Map<String, String> {
        if (from == to) return saved
        val listed = voices.mapTo(HashSet()) { it.id }
        val moving = saved.filter { (key, id) -> baseOf(key, from) != null && id in listed }
        if (moving.isEmpty()) return saved
        val moved = moving.mapKeys { pickKey(to, baseOf(it.key, from)!!) }.filterKeys { it !in saved }
        return saved - moving.keys + moved
    }

    /**
     * issue #773 — the line under "Voices from …" when the phone's preferred engine ([blocked],
     * named [blockedLabel]) is kept for its maker's own apps and [inUseLabel]'s voices are used.
     */
    fun engineNote(blocked: String, blockedLabel: String?, inUseLabel: String?): String {
        val samsung = blocked.startsWith("com.samsung.") || blockedLabel?.contains("Samsung", ignoreCase = true) == true
        val google = inUseLabel?.contains("Google", ignoreCase = true) == true
        val voices = when {
            google -> "Google's voices"
            inUseLabel != null -> "the voices from $inUseLabel"
            else -> "another engine's voices"
        }
        return if (samsung) {
            "This phone's Samsung voices are only for Samsung's own apps, so read aloud uses $voices."
        } else {
            "This phone's preferred voices${blockedLabel?.let { " ($it)" }.orEmpty()} are only for its maker's own apps, so read aloud uses $voices."
        }
    }

    private fun baseOf(key: String, engine: String): String? =
        key.takeIf { it.startsWith("$engine$ENGINE_SEPARATOR") }?.substringAfter(ENGINE_SEPARATOR)?.takeIf { it.isNotEmpty() }

    private const val ENGINE_SEPARATOR = '/'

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

    /** The voice picked for [language], when it's still on the phone (by base: any of its countries). */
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
     * per language and country the phone has voices for. [firstLanguage]'s entries come first
     * (issue #764: the phone's own language).
     */
    fun locales(voices: List<ReadAloudVoice>, firstLanguage: String?): List<ReadAloudLocale> {
        val reading = baseLanguage(firstLanguage)
        return voices
            .filter { it.usable || !it.phoneDefault }
            .mapNotNull { voice -> localeOf(voice.language)?.let { ReadAloudLocale(it, voice.languageName) } }
            .distinctBy { it.code }
            .sortedWith(compareBy<ReadAloudLocale> { baseLanguage(it.code) != reading }.thenBy(alphabeticalOrder()) { it.name }.thenBy { it.code })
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

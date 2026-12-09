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
)

/** A voice as the picker lists it: "English (UK) · Voice 1", "Female · works offline". */
data class ReadAloudVoiceRow(
    val voice: ReadAloudVoice,
    val title: String,
    val subtitle: String,
)

/** The picker's two groups for the language being read. */
data class ReadAloudVoiceGroups(
    val onThisPhone: List<ReadAloudVoiceRow>,
    val needsInternet: List<ReadAloudVoiceRow>,
)

object ReadAloudVoices {
    /** "en-GB", "en_GB", "EN" → "en": voices are remembered per language, whatever the region. */
    fun baseLanguage(language: String?): String? =
        language?.trim()?.substringBefore('-')?.substringBefore('_')?.lowercase()?.takeIf { it.isNotEmpty() }

    /**
     * Every voice for [language] (by its base, so a British voice can read an American book),
     * the ones on the phone first, better ones first; each titled "English (UK) · Voice 1" (or by
     * its own name) and described.
     */
    fun groups(voices: List<ReadAloudVoice>, language: String?): ReadAloudVoiceGroups {
        val base = baseLanguage(language)
        val forLanguage = voices
            .filter { base == null || baseLanguage(it.language) == base }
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
            onThisPhone = rows.filterNot { it.voice.needsInternet },
            needsInternet = rows.filter { it.voice.needsInternet },
        )
    }

    /** "Female · Enhanced · works offline", "Higher quality · uses data". */
    fun subtitle(voice: ReadAloudVoice): String =
        listOfNotNull(
            voice.gender?.takeIf { it.isNotBlank() },
            voice.quality?.takeIf { it.isNotBlank() },
        ).plus(if (voice.needsInternet) "uses data" else "works offline")
            .joinToString(" · ")
            .replaceFirstChar { it.uppercase() }

    /** The voice picked for [language], when it's still on the phone. */
    fun chosen(voices: List<ReadAloudVoice>, picks: Map<String, String>, language: String?): ReadAloudVoice? {
        val id = baseLanguage(language)?.let(picks::get) ?: return null
        return voices.firstOrNull { it.id == id }
    }

    /** The languages the phone can read in, one per base language, by name. */
    fun languages(voices: List<ReadAloudVoice>): List<Pair<String, String>> =
        voices.mapNotNull { voice -> baseLanguage(voice.language)?.let { it to voice.languageName.substringBefore(" (") } }
            .distinctBy { it.first }
            .sortedBy { it.second }
}

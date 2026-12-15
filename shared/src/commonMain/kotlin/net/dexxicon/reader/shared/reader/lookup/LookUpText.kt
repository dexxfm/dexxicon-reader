package net.dexxicon.reader.shared.reader.lookup

import net.dexxicon.reader.core.data.lookup.DictionarySource
import net.dexxicon.reader.core.data.lookup.LookUpFailure
import net.dexxicon.reader.core.data.lookup.WordDefinition
import net.dexxicon.reader.core.data.lookup.WordEntry

/** A heading, a line under it and what to do about it, when there's nothing to show. */
data class LookUpNotice(
    val title: String,
    val text: String,
    val button: String? = null,
    val action: LookUpAction? = null,
    /** A second way on, beside the first. */
    val otherButton: String? = null,
    val otherAction: LookUpAction? = null,
)

enum class LookUpAction { TRY_AGAIN, OPEN_WIKIPEDIA, LOOK_ON_WIKTIONARY, OPEN_DICTIONARY, DOWNLOAD_LANGUAGES }

/** issue #619 — the sheet's wording, where it depends on what happened. */
object LookUpText {
    /** Meanings listed for each part of speech before "Show all". */
    const val MEANINGS_SHOWN = 3

    /** About what one of ML Kit's languages takes (Google's own figure). */
    const val LANGUAGE_MB = 30

    const val OFFER = "It's about 10 MB and downloads once. After that, looking up a word works without internet, and the " +
        "words you look up stay on this device."
    const val OFFER_LATER = "You can change this in Settings, under Book Defaults."

    fun offerProblem(failure: LookUpFailure): String = when (failure) {
        LookUpFailure.NO_CONNECTION -> "The dictionary couldn't be downloaded. Check your internet connection and try again."
        LookUpFailure.UNAVAILABLE -> "The dictionary couldn't be downloaded. Try again later."
    }

    fun source(definition: WordDefinition): String = when (definition.source) {
        DictionarySource.ON_DEVICE -> "Open English WordNet, on this device"
        DictionarySource.WIKTIONARY -> "From Wiktionary. Needs internet."
    }

    /** "verb", or "German verb" when the word isn't from the book's language, with its base form: "verb · run". */
    fun partOfSpeech(word: String, entry: WordEntry, language: String?): String {
        val part = listOfNotNull(language, entry.partOfSpeech.takeIf { it.isNotBlank() }).joinToString(" ")
        return if (entry.headword.equals(word, ignoreCase = true)) part else "${entry.headword} · $part"
    }

    fun showAll(entry: WordEntry): String = "Show all ${entry.meanings.size} meanings"

    fun dictionary(pane: DictionaryPane, word: String, languageName: String?): LookUpNotice? = when (pane) {
        is DictionaryPane.NoEntry -> LookUpNotice(
            "No entry for “$word”",
            "Names of people and places are often on Wikipedia.",
            "Look on Wikipedia",
            LookUpAction.OPEN_WIKIPEDIA,
            "Look on Wiktionary".takeIf { pane.onWiktionary },
            LookUpAction.LOOK_ON_WIKTIONARY.takeIf { pane.onWiktionary },
        )
        DictionaryPane.EnglishOnly -> LookUpNotice(
            "The dictionary on this device is English only",
            "Words in ${languageName ?: "other languages"} are looked up on Wiktionary, which is turned off. You can turn it on in " +
                "Settings, under Book Defaults.",
        )
        DictionaryPane.OneWordOnly -> LookUpNotice("Select one word", "The dictionary explains single words, not longer text.")
        is DictionaryPane.Failed -> failed("Wiktionary", pane.failure)
        else -> null
    }

    fun wikipedia(pane: WikiPane, word: String): LookUpNotice? = when (pane) {
        WikiPane.NoArticle -> LookUpNotice("No article called “$word”", "Wikipedia may have it under another name.")
        WikiPane.SwitchedOff -> LookUpNotice("Wikipedia is turned off", "You can turn it on in Settings, under Book Defaults.")
        WikiPane.OneWordOnly -> LookUpNotice("Select one word or a name", "Longer text isn't sent to Wikipedia.")
        is WikiPane.Failed -> failed("Wikipedia", pane.failure)
        else -> null
    }

    /** [languageMb] is about what each language takes, where that's known. */
    fun translate(
        step: TranslateStep,
        isWord: Boolean,
        languageName: (String) -> String,
        languageMb: Int? = LANGUAGE_MB,
    ): LookUpNotice? = when (step) {
        is TranslateStep.ChooseLanguage -> LookUpNotice(
            "Choose a language",
            if (step.from) "The book doesn't say which language it's in. Choose it above." else "Choose the language to translate into, above.",
        )
        is TranslateStep.NeedsDownload -> {
            val names = names(step.languages, languageName)
            val size = languageMb?.let { " of about ${step.languages.size * it} MB" }.orEmpty()
            val text = when (step.failed) {
                null -> "Translating needs a download$size, once. It then works without internet."
                LookUpFailure.NO_CONNECTION -> "Translating needs a download$size. Connect to the internet to get it."
                LookUpFailure.UNAVAILABLE -> "Translating needs a download$size, and it didn't work this time. Try again later."
            }
            val verb = if (step.languages.size == 1) "isn't" else "aren't"
            LookUpNotice("$names $verb on this device yet", text, if (step.failed == null) "Download" else "Try again", LookUpAction.DOWNLOAD_LANGUAGES)
        }
        is TranslateStep.Unsupported -> LookUpNotice(
            "${languageName(step.language)} can't be translated here",
            if (isWord) "The dictionary may still explain it." else "The dictionary may still explain single words.",
            "Open the dictionary",
            LookUpAction.OPEN_DICTIONARY,
        )
        is TranslateStep.Failed -> LookUpNotice(
            "This couldn't be translated",
            if (step.failure == LookUpFailure.NO_CONNECTION) "Check your internet connection and try again." else "Try again in a moment.",
            "Try again",
            LookUpAction.TRY_AGAIN,
        )
        else -> null
    }

    fun downloading(languages: List<String>, languageName: (String) -> String): String =
        "Downloading ${names(languages, languageName)}…"

    fun translatedBy(name: String): String = "Translated by $name, on this device. The text isn't sent."

    private fun names(languages: List<String>, languageName: (String) -> String) = languages.joinToString(" and ") { languageName(it) }

    private fun failed(site: String, failure: LookUpFailure) = LookUpNotice(
        "Couldn't reach $site",
        if (failure == LookUpFailure.NO_CONNECTION) "Check your internet connection and try again." else "$site didn't answer. Try again in a moment.",
        "Try again",
        LookUpAction.TRY_AGAIN,
    )
}

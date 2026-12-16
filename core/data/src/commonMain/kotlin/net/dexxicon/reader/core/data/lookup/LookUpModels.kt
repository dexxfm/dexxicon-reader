package net.dexxicon.reader.core.data.lookup

/** issue #619 — one numbered meaning of a word, with any examples of its use. */
data class WordMeaning(val text: String, val examples: List<String> = emptyList())

/** One word as one part of speech: "delineate", verb, and its meanings. */
data class WordEntry(
    /** The dictionary's own form: "run" when "ran" was looked up. */
    val headword: String,
    val partOfSpeech: String,
    val meanings: List<WordMeaning>,
    val similar: List<String> = emptyList(),
)

enum class DictionarySource { ON_DEVICE, WIKTIONARY }

/** What the dictionary says about a word. */
data class WordDefinition(
    val entries: List<WordEntry>,
    val source: DictionarySource,
    /** The language the entries are for, when it isn't the book's ("German"). */
    val otherLanguage: String? = null,
)

/** A Wikipedia article's opening lines. */
data class WikiSummary(
    val title: String,
    val description: String?,
    val extract: String,
    val imageUrl: String?,
    val articleUrl: String,
    /** The title means several things, and Wikipedia lists them. */
    val severalMeanings: Boolean = false,
)

/** Why something looked up or translated didn't come back. */
enum class LookUpFailure {
    /** No answer: offline, or the site couldn't be reached. */
    NO_CONNECTION,

    /** It answered with something other than a result. */
    UNAVAILABLE,
}

/** A lookup's outcome: found, looked for and not there, or not answered. */
sealed interface LookUpResult<out T> {
    data class Found<T>(val value: T) : LookUpResult<T>
    data object Missing : LookUpResult<Nothing>
    data class Failed(val failure: LookUpFailure) : LookUpResult<Nothing>
}

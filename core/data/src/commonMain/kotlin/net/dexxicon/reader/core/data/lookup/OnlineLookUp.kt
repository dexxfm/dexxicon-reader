package net.dexxicon.reader.core.data.lookup

import io.ktor.client.HttpClient
import io.ktor.client.plugins.ResponseException
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.statement.bodyAsText
import io.ktor.http.encodeURLPathPart
import kotlinx.coroutines.CancellationException
import kotlinx.io.IOException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import net.dexxicon.reader.core.network.NO_AUTH_HEADER

internal fun lookUpFailure(e: Throwable): LookUpFailure =
    if (e is IOException) LookUpFailure.NO_CONNECTION else LookUpFailure.UNAVAILABLE

/**
 * issue #619 — Wiktionary and Wikipedia, asked for one word at a time. Only the word goes to
 * them: no sentence, no book, no account, and only the app's name as the client.
 */
class OnlineLookUp(
    private val client: HttpClient,
    private val wiktionary: String = "https://en.wiktionary.org",
    private val wikipedia: (language: String) -> String = { "https://$it.wikipedia.org" },
) {
    /** [word] explained in English: its entries in [language], or the nearest there are. */
    suspend fun define(word: String, language: String?): LookUpResult<WordDefinition> {
        for (title in titles(word)) {
            when (val page = fetch("$wiktionary/api/rest_v1/page/definition/${path(title)}")) {
                is LookUpResult.Found -> WiktionaryPage.definition(page.value, title, language)?.let {
                    return LookUpResult.Found(withBaseForm(it, page.value, language))
                }
                is LookUpResult.Failed -> return page
                LookUpResult.Missing -> Unit
            }
        }
        return LookUpResult.Missing
    }

    /** [found], and what the word it's a form of means, when it only says which word that is. */
    private suspend fun withBaseForm(found: WordDefinition, page: JsonObject, language: String?): WordDefinition {
        val base = WiktionaryPage.baseForm(page, found, language) ?: return found
        val answer = fetch("$wiktionary/api/rest_v1/page/definition/${path(base)}") as? LookUpResult.Found ?: return found
        val meant = WiktionaryPage.definition(answer.value, base, language)?.takeIf { it.otherLanguage == found.otherLanguage }
        return found.copy(entries = found.entries + meant?.entries.orEmpty())
    }

    /** The article called [word] on the first of [languages]' Wikipedias that has one. */
    suspend fun article(word: String, languages: List<String>): LookUpResult<WikiSummary> {
        for (language in languages) {
            when (val page = fetch("${wikipedia(language)}/api/rest_v1/page/summary/${path(word)}")) {
                is LookUpResult.Found -> WikipediaPage.summary(page.value)?.let { return LookUpResult.Found(it) }
                is LookUpResult.Failed -> return page
                LookUpResult.Missing -> Unit
            }
        }
        return LookUpResult.Missing
    }

    private suspend fun fetch(url: String): LookUpResult<JsonObject> = try {
        val text = client.get(url) {
            header(NO_AUTH_HEADER, "1")
            header("User-Agent", LOOKUP_USER_AGENT)
        }.bodyAsText()
        LookUpResult.Found(Json.parseToJsonElement(text).jsonObject)
    } catch (e: CancellationException) {
        throw e
    } catch (e: ResponseException) {
        if (e.response.status.value == 404) LookUpResult.Missing else LookUpResult.Failed(LookUpFailure.UNAVAILABLE)
    } catch (e: Exception) {
        LookUpResult.Failed(lookUpFailure(e))
    }

    companion object {
        /**
         * Wiktionary's titles are case-sensitive: "Krempe" is one and "krempe" isn't, while a
         * word at the start of a sentence needs its small letter back.
         */
        internal fun titles(word: String): List<String> = listOf(word, word.lowercase()).distinct()

        /** Where "More on Wiktionary" goes. */
        fun wiktionaryUrl(word: String): String = "https://en.wiktionary.org/wiki/${path(word)}"

        private fun path(word: String): String = word.replace(' ', '_').replace('’', '\'').encodeURLPathPart()
    }
}

/** Reads Wiktionary's definitions page: entries by language code, with the meanings as HTML. */
object WiktionaryPage {
    private val HIDDEN = Regex("<(style|script)\\b[^>]*>.*?</(style|script)>", RegexOption.IGNORE_CASE)
    private val NESTED_LIST = Regex("<(ol|ul|dl)\\b.*$", RegexOption.IGNORE_CASE)
    private val FORM_OF = Regex("form-of-definition-link\".*?<a [^>]*title=\"([^\"]+)\"")
    private val TAG = Regex("<[^>]+>")
    private val SPACES = Regex("\\s+")
    private val ENTITY = Regex("&(#x?[0-9a-fA-F]+|[a-zA-Z]+);")
    private val NAMED = mapOf("amp" to "&", "lt" to "<", "gt" to ">", "quot" to "\"", "apos" to "'", "nbsp" to " ", "ndash" to "–", "mdash" to "—")

    /** The entries for [language] (a base code, "de"), else English, else whichever come first; null for none. */
    fun definition(page: JsonObject, word: String, language: String?): WordDefinition? {
        val code = code(page, word, language) ?: return null
        val name = (page[code] as? JsonArray).orEmpty()
            .firstNotNullOfOrNull { (it as? JsonObject)?.string("language")?.takeIf { l -> l != SHARED } }
        return WordDefinition(
            entries = entries(page[code], word),
            source = DictionarySource.WIKTIONARY,
            otherLanguage = name.takeIf { code != (language ?: "en") },
        )
    }

    /**
     * The word [found] is a form of ("signala" is one of "signaler"), when that's all its
     * meanings say; null once any of them explains the word itself.
     */
    internal fun baseForm(page: JsonObject, found: WordDefinition, language: String?): String? {
        val word = found.entries.firstOrNull()?.headword ?: return null
        val meanings = (page[code(page, word, language)] as? JsonArray).orEmpty()
            .mapNotNull { it as? JsonObject }.filter { it.string("language") != SHARED }
            .flatMap { (it["definitions"] as? JsonArray).orEmpty() }
            .mapNotNull { (it as? JsonObject)?.string("definition") }.filter { plain(it).isNotEmpty() }
        val bases = meanings.map { FORM_OF.find(it)?.groupValues?.get(1)?.let(::decode) }
        return bases.firstOrNull()?.takeIf { it != word && null !in bases }
    }

    private fun code(page: JsonObject, word: String, language: String?): String? =
        (listOfNotNull(language, "en") + page.keys.sortedBy { it == "other" }).distinct()
            .firstOrNull { entries(page[it], word).isNotEmpty() }

    private fun entries(language: JsonElement?, word: String): List<WordEntry> {
        val all = (language as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }
        // Symbols and codes every language shares are filed under English; they're no help in a book.
        val own = all.filter { it.string("language") != SHARED }
        return own.mapNotNull { entry ->
            val meanings = (entry["definitions"] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }.mapNotNull { d ->
                val text = plain(d.string("definition").orEmpty())
                val examples = (d["examples"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.map(::plain)
                WordMeaning(text, examples.filter { it.isNotEmpty() }).takeIf { text.isNotEmpty() }
            }
            if (meanings.isEmpty()) null else WordEntry(word, entry.string("partOfSpeech").orEmpty().lowercase(), meanings)
        }
    }

    /** The words of a piece of HTML, without any list nested in it (Wiktionary's finer meanings). */
    internal fun plain(html: String): String {
        val text = html.replace('\n', ' ').replace(HIDDEN, "").replace(NESTED_LIST, "").replace(TAG, "")
        return decode(text).replace(SPACES, " ").replace(" ,", ",").replace("( ", "(").replace(" )", ")").trim().trimEnd(':')
    }

    private fun decode(text: String): String = ENTITY.replace(text) { m ->
        val name = m.groupValues[1]
        val code = when {
            name.startsWith("#x", ignoreCase = true) -> name.drop(2).toIntOrNull(16)
            name.startsWith("#") -> name.drop(1).toIntOrNull()
            else -> null
        }
        if (code != null && code in 1..0xFFFF) code.toChar().toString() else NAMED[name] ?: m.value
    }

    private const val SHARED = "Translingual"
}

/** Reads Wikipedia's page summary. */
object WikipediaPage {
    fun summary(page: JsonObject): WikiSummary? {
        val title = page.string("title") ?: return null
        val several = page.string("type") == "disambiguation"
        val extract = page.string("extract").orEmpty().trim()
        if (extract.isEmpty() && !several) return null
        val url = ((page["content_urls"] as? JsonObject)?.get("mobile") as? JsonObject)?.string("page") ?: return null
        return WikiSummary(
            title = title,
            description = page.string("description")?.trim()?.takeIf { it.isNotEmpty() && !several }?.replaceFirstChar { it.uppercase() },
            extract = extract,
            imageUrl = (page["thumbnail"] as? JsonObject)?.string("source")?.takeIf { it.startsWith("https://") },
            articleUrl = url,
            severalMeanings = several,
        )
    }
}

private fun JsonArray?.orEmpty(): List<JsonElement> = this ?: emptyList()

private fun JsonObject.string(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull

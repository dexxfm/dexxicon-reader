package net.dexxicon.reader.shared.catalog

import net.dexxicon.reader.core.data.lookup.LanguageChoice

private val LANGUAGE_TAG = Regex("[A-Za-z]{2,3}([-_][A-Za-z0-9]{2,8})*")

/**
 * issue #901 — a book's language as a name: "Chinese" for "zh" or "zho", "Portuguese (Brazil)" for
 * "pt-BR". Servers send whatever the file or its record says, so anything that isn't a language
 * code the phone knows ("English", "Klingon") stays as it is.
 */
internal fun bookLanguageName(language: String, nameOf: (tag: String) -> String? = ::languageTagName): String {
    val given = language.trim()
    if (!LANGUAGE_TAG.matches(given)) return given
    val written = given.substringBefore('-').substringBefore('_')
    val code = LanguageChoice.shortCode(written)
    val name = nameOf(code + given.drop(written.length).replace('_', '-')).orEmpty()
    // Asked about a code it doesn't know, the phone gives the code back: "qq", or "qq (Brazil)".
    val known = name.isNotBlank() && !name.substringBefore(" (").equals(code, ignoreCase = true)
    return if (known) name.replaceFirstChar { it.uppercase() } else given
}

/** What the phone calls a language tag ("pt-BR"), in the phone's own language. */
internal expect fun languageTagName(tag: String): String?

package net.dexxicon.reader.core.common

import net.dexxicon.reader.core.common.ebook.Markup

private val TAG_REGEX = Regex("<[^>]+>")
private val WHITESPACE_REGEX = Regex("[ \\t]*\\n[ \\t]*\\n\\s*")

/**
 * Best-effort conversion of a snippet of HTML (book descriptions from BookOrbit / some
 * BookLore metadata providers) into readable plain text. Not a real parser — just enough
 * to strip tags, turn `<br>`/`<p>` into line breaks and decode the entities.
 */
fun String.htmlToPlainText(): String {
    if (isBlank()) return ""
    return this
        .replace(Regex("(?i)<br\\s*/?>"), "\n")
        .replace(Regex("(?i)</p>"), "\n\n")
        .replace(Regex("(?i)</div>"), "\n")
        .replace(Regex("(?i)<li[^>]*>"), "• ")
        .replace(Regex("(?i)</li>"), "\n")
        .replace(TAG_REGEX, "")
        .decodeHtmlEntities()
        // Some servers store descriptions encoded twice ("&amp;rsquo;").
        .decodeHtmlEntities()
        .replace(WHITESPACE_REGEX, "\n\n")
        .trim()
}

/**
 * This text with HTML's character references (`&eacute;`, `&#233;`, `&mdash;`) as the characters
 * they stand for; one that isn't known stays as it is. `&nbsp;` comes out as a plain space.
 */
fun String.decodeHtmlEntities(): String = if ('&' in this) Markup.decodeEntities(replace("&nbsp;", " ")) else this

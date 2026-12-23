package net.dexxicon.reader.core.data.catalog

import net.dexxicon.reader.core.model.ContentFormat

/**
 * Lower-case, strip everything but letters/digits, collapse runs to single spaces. Letters of
 * every script count (issue #888): kept to a-z, a Chinese title was nothing at all, so every
 * such book looked like the same one and the Library showed only the first.
 */
internal fun normalizeKeyPart(value: String?): String = buildString {
    for (c in value.orEmpty().lowercase()) {
        if (c.isLetterOrDigit() || c.isSurrogate() || c.category in MARKS) append(c) else if (isNotEmpty() && last() != ' ') append(' ')
    }
}.trim()

/** Vowel signs and accents written as characters of their own: part of the word they're in. */
private val MARKS = setOf(CharCategory.NON_SPACING_MARK, CharCategory.COMBINING_SPACING_MARK, CharCategory.ENCLOSING_MARK)

/**
 * The identity two book copies must share to be merged into one Browse entry:
 * normalized title + normalized first author + content format.
 *
 * BookLore/Grimmory append `" - <author>"` to titles; that suffix is stripped so a book
 * titled "Gantz Vol. 7 - Hiroya Oku" on one server matches "Gantz Vol. 7" on another.
 */
internal fun aggregateKey(title: String, author: String?, format: ContentFormat): String {
    val normalizedAuthor = normalizeKeyPart(author)
    var normalizedTitle = normalizeKeyPart(title)
    if (normalizedAuthor.isNotEmpty() && normalizedTitle.endsWith(" $normalizedAuthor")) {
        normalizedTitle = normalizedTitle.removeSuffix(" $normalizedAuthor").trim()
    }
    // A title of symbols alone ("???") is still that title, not every such book's.
    if (normalizedTitle.isEmpty()) normalizedTitle = title.trim()
    return "$normalizedTitle|$normalizedAuthor|${format.name}"
}

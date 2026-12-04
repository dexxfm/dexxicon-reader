package net.dexxicon.reader.core.model

/**
 * issue #467: an EPUB's cover shown on its own in two-page mode.
 *
 * Readium already starts every chapter file on a fresh spread, so the cover is never paired
 * with the page after it — but in two-page mode Readium lays the cover file out in two columns
 * like any other, which leaves the cover squeezed into the left half with the right half blank.
 * This keeps the cover file to a single column, so it sits centred across the whole spread. In
 * single-page mode the rule changes nothing.
 *
 * Only for the first file of a reflowable book, and only when it looks like a cover: it shows
 * an image and has next to no text. Returns the file with the rule added, or null to leave it.
 */
fun epubCoverAlone(html: String): String? {
    if (COVER_ALONE_ID in html) return null
    if (!IMAGE.containsMatchIn(html)) return null
    if (visibleText(html).length > MAX_COVER_TEXT) return null
    val headEnd = HEAD_END.find(html) ?: return null
    return html.substring(0, headEnd.range.first) + COVER_ALONE_STYLE + html.substring(headEnd.range.first)
}

private const val COVER_ALONE_ID = "dexxicon-cover-alone"

/** Readium's two-page layout sets `column-count` on the root; this wins over it. */
private const val COVER_ALONE_STYLE =
    "<style id=\"$COVER_ALONE_ID\">:root{-webkit-column-count:1!important;column-count:1!important}</style>"

/** A cover page may carry a title or a short line of text, but not a page of prose. */
private const val MAX_COVER_TEXT = 160

private val HEAD_END = Regex("</(?:\\w+:)?head\\s*>", RegexOption.IGNORE_CASE)
private val IMAGE = Regex("<(?:\\w+:)?(?:img|image)\\b", RegexOption.IGNORE_CASE)
private val NOT_SHOWN = Regex(
    "<((?:\\w+:)?(?:head|script|style|title))\\b[\\s\\S]*?</\\1\\s*>",
    RegexOption.IGNORE_CASE,
)
private val TAG = Regex("<[^>]*>")
private val ENTITY = Regex("&#?\\w+;")
private val SPACE = Regex("\\s+")

private fun visibleText(html: String): String =
    html.replace(NOT_SHOWN, " ").replace(TAG, " ").replace(ENTITY, " ").replace(SPACE, " ").trim()

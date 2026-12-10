package net.dexxicon.reader.shared.reader.epub

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import net.dexxicon.reader.core.datastore.ReaderBarItem
import net.dexxicon.reader.core.datastore.ReaderDisplayPreferences
import net.dexxicon.reader.core.serverapi.annotation.epubVisibleTextRangeScript

fun ReaderDisplayPreferences.needsEpubChapterBar(): Boolean = barItems.any {
    when (it.item) {
        ReaderBarItem.CHAPTER_TITLE, ReaderBarItem.CHAPTER_NUMBER,
        ReaderBarItem.CHAPTER_PAGE, ReaderBarItem.CHAPTER_PROGRESS -> true
        else -> false
    }
}

/**
 * Readium's web timeline places the first contents entry for a resource at that resource's
 * first position; additional entries in the same resource have no known position.
 */
fun epubChapterPositionStarts(
    tocHrefs: List<String>,
    resourceHrefs: List<String>,
    resourceStarts: List<Int?>,
): List<Int?> {
    val firstPositions = resourceHrefs.mapIndexedNotNull { index, href ->
        resourceStarts.getOrNull(index)?.let { href.substringBefore('#') to it }
    }.toMap()
    val placed = mutableSetOf<String>()
    return tocHrefs.map { href ->
        val resource = href.substringBefore('#')
        if (placed.add(resource)) firstPositions[resource] else null
    }
}

/** The contents entry [epubChapterBarScript] found on a page of the resource [href]; null when unknown. */
data class EpubVisibleChapter(val href: String, val index: Int?)

/**
 * The last visible-chapter answer while the next page's answer is pending: kept within the same
 * resource, so a page turn doesn't blank the chapter values, and dropped once the reader is in
 * another resource, where it would be wrong.
 */
fun EpubVisibleChapter?.keptFor(currentHref: String?): EpubVisibleChapter? =
    this?.takeIf { currentHref != null && it.href.substringBefore('#') == currentHref.substringBefore('#') }

/**
 * Resolves contents entries in the current HTML resource against the first visible text.
 * Returns null when there are no fragment entries to resolve.
 */
fun epubChapterBarScript(tocHrefs: List<String>, currentHref: String): String? {
    val resource = currentHref.substringBefore('#')
    val entries = tocHrefs.mapIndexedNotNull { index, href ->
        if (href.substringBefore('#') == resource) index to href.substringAfter('#', "") else null
    }
    if (entries.none { it.second.isNotEmpty() }) return null
    val json = buildJsonArray {
        entries.forEach { (index, fragment) ->
            add(buildJsonArray {
                add(JsonPrimitive(index))
                add(JsonPrimitive(fragment))
            })
        }
    }
    val key = Json.encodeToString("reader-bar-position")
    val visible = epubVisibleTextRangeScript("reader-bar-position")
    return """
        (function() {
            const visible = $visible;
            const ranges = window.__dexxiconHighlightRanges;
            const range = ranges && ranges[$key];
            if (ranges) delete ranges[$key];
            if (visible === null || !range) return null;
            let result = null, uncertain = false;
            for (const [index, rawFragment] of $json) {
                if (!rawFragment) {
                    result = index;
                    uncertain = false;
                    continue;
                }
                let fragment;
                try { fragment = decodeURIComponent(rawFragment); } catch (_) { uncertain = true; continue; }
                const anchor = document.getElementById(fragment) || document.getElementsByName(fragment)[0];
                if (!anchor) {
                    uncertain = true;
                } else {
                    const rect = anchor.getClientRects()[0];
                    const anchorVisible = rect && rect.height > 0 &&
                        rect.right >= 0 && rect.left < innerWidth && rect.bottom > 0 && rect.top < innerHeight;
                    if (anchorVisible || anchor === range.startContainer ||
                        (anchor.compareDocumentPosition(range.startContainer) & Node.DOCUMENT_POSITION_FOLLOWING)) {
                        result = index;
                        uncertain = false;
                    } else {
                        return uncertain ? null : result;
                    }
                }
            }
            return uncertain ? null : result;
        })()
    """.trimIndent()
}

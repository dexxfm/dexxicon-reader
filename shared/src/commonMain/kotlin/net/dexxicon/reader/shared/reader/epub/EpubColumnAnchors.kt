package net.dexxicon.reader.shared.reader.epub

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * issue #809 — a place in a flowing-text chapter, as the words there and the words before them,
 * which is how Readium finds a place in the text again (a locator's text highlight and before)
 * after the text has flowed into a different number of pages.
 */
@Serializable
data class EpubTextAnchor(val highlight: String, val before: String = "")

private val anchorJson = Json { ignoreUnknownKeys = true }

/**
 * Reads what [epubColumnAnchorsScript] returned: a JSON array, possibly quoted as a JSON string
 * (Android's WebView quotes a string result). Empty when there's nothing usable.
 */
fun parseEpubColumnAnchors(raw: String?): List<EpubTextAnchor> {
    val text = raw?.trim().orEmpty()
    if (text.isEmpty() || text == "null") return emptyList()
    return runCatching {
        val json = if (text.startsWith("\"")) anchorJson.decodeFromString<String>(text) else text
        anchorJson.decodeFromString<List<EpubTextAnchor>>(json).filter { it.highlight.isNotBlank() }
    }.getOrDefault(emptyList())
}

/** Keeps a returned anchor short enough to stay on one line, so it can't straddle two pages. */
internal const val ANCHOR_HIGHLIGHT_CHARS = 24
internal const val ANCHOR_BEFORE_CHARS = 48

/**
 * The places where the first and the last page on screen start, as a JSON string of a list of
 * [EpubTextAnchor]: one entry when a single page shows, two in a two-page spread (the first in
 * reading order first; in a right-to-left book the second is the page on the left). Pages are
 * the chapter's CSS columns on screen; text before or after the screen doesn't count.
 */
fun epubColumnAnchorsScript(): String = """
    (function() {
        if (!document.body) return null;
        const root = getComputedStyle(document.documentElement);
        const columns = Math.max(1, parseInt(root.columnCount) || 1);
        const width = innerWidth / columns;
        const rtl = root.direction === "rtl" || getComputedStyle(document.body).direction === "rtl";
        const all = [];
        const walker = document.createTreeWalker(document.body, NodeFilter.SHOW_TEXT);
        let n;
        while ((n = walker.nextNode())) all.push(n);
        const nodes = all.filter(node => /\S/.test(node.nodeValue));
        const range = document.createRange();
        // The page a place in the text sits on: below 0 before the screen, columns or more after it.
        function column(node, offset) {
            range.setStart(node, offset);
            range.setEnd(node, node.length);
            const rect = Array.from(range.getClientRects()).find(r => r.width > 0 && r.height > 0);
            if (!rect) return null;
            const x = rtl ? innerWidth - rect.right : rect.left;
            return Math.floor((x + 1) / width);
        }
        function lastLetter(node) {
            let i = node.length - 1;
            while (i > 0 && /\s/.test(node.nodeValue[i])) i--;
            return i;
        }
        // The first place on page c or later, as [node, offset], or null.
        function firstOn(c) {
            let low = 0, high = nodes.length;
            while (low < high) {
                const mid = (low + high) >> 1;
                const col = column(nodes[mid], lastLetter(nodes[mid]));
                if (col === null || col < c) low = mid + 1; else high = mid;
            }
            for (let i = low; i < nodes.length; i++) {
                const node = nodes[i];
                let a = 0, b = lastLetter(node);
                const end = column(node, b);
                if (end === null || end < c) continue;
                while (a < b) {
                    const mid = (a + b) >> 1;
                    const col = column(node, mid);
                    if (col === null || col < c) a = mid + 1; else b = mid;
                }
                while (a < node.length && /\s/.test(node.nodeValue[a])) a++;
                if (column(node, a) >= columns) return null;
                return [node, a];
            }
            return null;
        }
        function anchor(place) {
            if (!place) return null;
            const i = all.indexOf(place[0]);
            let after = place[0].nodeValue.slice(place[1]), before = place[0].nodeValue.slice(0, place[1]);
            for (let j = i + 1; after.length < $ANCHOR_HIGHLIGHT_CHARS && j < all.length; j++) after += all[j].nodeValue;
            for (let j = i - 1; before.length < $ANCHOR_BEFORE_CHARS && j >= 0; j--) before = all[j].nodeValue + before;
            const highlight = after.slice(0, $ANCHOR_HIGHLIGHT_CHARS).replace(/\s+$/, "");
            return highlight ? { highlight: highlight, before: before.slice(-$ANCHOR_BEFORE_CHARS) } : null;
        }
        const first = anchor(firstOn(0));
        if (!first) return null;
        const last = columns > 1 ? anchor(firstOn(columns - 1)) : null;
        return JSON.stringify(last ? [first, last] : [first]);
    })()
""".trimIndent()

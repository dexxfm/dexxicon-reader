package net.dexxicon.reader.core.serverapi.annotation

import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import net.dexxicon.reader.core.common.ebook.ChapterRepair

/**
 * What [epubSelectionCfiScript] answers, given no chapter, when the page doesn't hold that
 * chapter's parsed source yet: send the script again with it.
 */
const val EPUB_SOURCE_NEEDED = "__dexxicon_source_needed__"

/**
 * Maps a Readium selection back to the original chapter only when their body text matches
 * exactly. The source DOM, not the potentially modified display DOM, determines CFI steps.
 *
 * issue #462 — the page keeps the chapter's parsed source once it has had it, since a position
 * is captured after every page turn: a null [chapterXml] uses that copy, or answers
 * [EPUB_SOURCE_NEEDED] (leaving the selection in place) when the page doesn't have it.
 *
 * issue #889 — a chapter that had to be repaired gives no CFI: its elements aren't the file's own.
 */
fun epubSelectionCfiScript(
    chapterXml: String?,
    spineStep: Int,
    expectedText: String,
    selectionKey: String? = null,
    point: Boolean = false,
): String {
    require(spineStep > 0 && spineStep % 2 == 0)
    // No source at all doesn't parse, which is how the script knows a broken chapter too.
    val chapter = Json.encodeToString<String?>(chapterXml?.let { if (ChapterRepair.isRepaired(it)) "" else it })
    val expected = Json.encodeToString(expectedText)
    val key = Json.encodeToString(selectionKey)
    return """
        (function(original, spineStep, expected, key, point) {
            const cached = window.__dexxiconSource;
            if (original === null && !(cached && cached.step === spineStep)) return ${Json.encodeToString(EPUB_SOURCE_NEEDED)};
            const selection = window.getSelection();
            const range = key === null
                ? (selection && selection.rangeCount === 1 && !selection.isCollapsed ? selection.getRangeAt(0) : null)
                : window.__dexxiconHighlightRanges?.[key];
            if (key !== null && window.__dexxiconHighlightRanges) delete window.__dexxiconHighlightRanges[key];
            if (!range) return null;
            const text = value => value.replace(/\s+/g, " ").trim();
            if (!text(expected) || text(range.toString()) !== text(expected)) return null;
            const isText = node => node.nodeType === 3 || node.nodeType === 4;

            const source = original === null
                ? cached.doc
                : new DOMParser().parseFromString(original, "application/xhtml+xml");
            if (source.getElementsByTagName("parsererror").length) return null;
            if (original !== null) window.__dexxiconSource = { step: spineStep, doc: source };
            const originalBodies = source.getElementsByTagNameNS("*", "body");
            if (originalBodies.length !== 1 || !document.body) return null;
            const body = originalBodies[0];
            if (!document.body.contains(range.startContainer) || !document.body.contains(range.endContainer)) return null;
            const sourceText = body.textContent;
            if (sourceText !== document.body.textContent) return null;

            function offsetAt(node, offset) {
                const prefix = document.createRange();
                prefix.selectNodeContents(document.body);
                prefix.setEnd(node, offset);
                return prefix.toString().length;
            }
            const startOffset = offsetAt(range.startContainer, range.startOffset);
            const endOffset = offsetAt(range.endContainer, range.endOffset);
            if (startOffset >= endOffset || sourceText.slice(startOffset, endOffset) !== range.toString()) return null;

            function boundary(offset, end) {
                const walker = source.createTreeWalker(body, NodeFilter.SHOW_TEXT | NodeFilter.SHOW_CDATA_SECTION);
                let position = 0, node;
                while ((node = walker.nextNode())) {
                    const next = position + node.nodeValue.length;
                    if (end ? position < offset && offset <= next : position <= offset && offset < next) {
                        return { node, offset: offset - position };
                    }
                    position = next;
                }
                return null;
            }
            const sourceStart = boundary(startOffset, false);
            const sourceEnd = boundary(endOffset, true);
            if (!sourceStart || !sourceEnd) return null;
            const sourceRange = source.createRange();
            sourceRange.setStart(sourceStart.node, sourceStart.offset);
            sourceRange.setEnd(sourceEnd.node, sourceEnd.offset);
            if (sourceRange.toString() !== range.toString()) return null;

            function parts(node, offset) {
                const result = [];
                while (node !== source.documentElement) {
                    const parent = node.parentNode;
                    if (!parent) return null;
                    let precedingElements = 0, precedingText = 0;
                    for (const sibling of parent.childNodes) {
                        if (sibling === node) break;
                        if (sibling.nodeType === 1) {
                            precedingElements++;
                            precedingText = 0;
                        } else if (isText(sibling)) precedingText += sibling.nodeValue.length;
                    }
                    if (isText(node)) result.unshift("/" + (precedingElements * 2 + 1) + ":" + (precedingText + offset));
                    else if (node.nodeType === 1) result.unshift("/" + ((precedingElements + 1) * 2));
                    else return null;
                    node = parent;
                }
                return result;
            }
            const start = parts(sourceStart.node, sourceStart.offset);
            const end = parts(sourceEnd.node, sourceEnd.offset);
            if (!start || !end) return null;
            if (point) {
                const cfi = "epubcfi(/6/" + spineStep + "!" + start.join("") + ")";
                return cfi.length <= 2000 ? cfi : null;
            }
            const common = [];
            while (start.length && end.length && start[0] === end[0] && !start[0].includes(":")) {
                common.push(start.shift());
                end.shift();
            }
            const cfi = "epubcfi(/6/" + spineStep + "!" + common.join("") + "," + start.join("") + "," + end.join("") + ")";
            return cfi.length <= 2000 ? cfi : null;
        })($chapter, $spineStep, $expected, $key, $point)
    """.trimIndent()
}

/**
 * Saves a range at the first visible non-whitespace character in reading order. Its text is
 * returned for [epubSelectionCfiScript] to verify against the original EPUB document.
 */
fun epubVisibleTextRangeScript(selectionKey: String): String {
    val key = Json.encodeToString(selectionKey)
    return """
        (function(key) {
            if (!document.body) return null;
            const walker = document.createTreeWalker(document.body, NodeFilter.SHOW_TEXT);
            const visible = range => Array.from(range.getClientRects()).some(rect =>
                rect.width > 0 && rect.height > 0 &&
                rect.right > 0 && rect.left < innerWidth &&
                rect.bottom > 0 && rect.top < innerHeight);
            let node;
            while ((node = walker.nextNode())) {
                if (!node.nodeValue || !/\S/.test(node.nodeValue)) continue;
                const style = getComputedStyle(node.parentElement);
                if (style.visibility !== "visible" || style.display === "none" || style.opacity === "0") continue;
                const range = document.createRange();
                range.selectNodeContents(node);
                if (!visible(range)) continue;
                let low = 0, high = node.length;
                while (low < high) {
                    const mid = Math.floor((low + high) / 2);
                    range.setStart(node, 0);
                    range.setEnd(node, mid + 1);
                    if (visible(range)) high = mid;
                    else low = mid + 1;
                }
                if (low > 0 && low < node.length &&
                    /[\uDC00-\uDFFF]/.test(node.nodeValue[low]) &&
                    /[\uD800-\uDBFF]/.test(node.nodeValue[low - 1])) low--;
                for (let offset = low; offset < node.length; offset++) {
                    if (/\s/.test(node.nodeValue[offset])) continue;
                    const length = node.nodeValue.codePointAt(offset) > 0xffff ? 2 : 1;
                    range.setStart(node, offset);
                    range.setEnd(node, Math.min(offset + length, node.length));
                    if (!visible(range)) break;
                    window.__dexxiconHighlightRanges ||= {};
                    window.__dexxiconHighlightRanges[key] = range.cloneRange();
                    return range.toString();
                }
            }
            return null;
        })($key)
    """.trimIndent()
}

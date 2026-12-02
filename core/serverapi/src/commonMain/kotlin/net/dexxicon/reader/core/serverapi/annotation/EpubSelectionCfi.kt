package net.dexxicon.reader.core.serverapi.annotation

import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * Maps a Readium selection back to the original chapter only when their body text matches
 * exactly. The source DOM, not the potentially modified display DOM, determines CFI steps.
 */
fun epubSelectionCfiScript(chapterXml: String, spineStep: Int, expectedText: String, selectionKey: String? = null): String {
    require(spineStep > 0 && spineStep % 2 == 0)
    val chapter = Json.encodeToString(chapterXml)
    val expected = Json.encodeToString(expectedText)
    val key = Json.encodeToString(selectionKey)
    return """
        (function(original, spineStep, expected, key) {
            const selection = window.getSelection();
            const range = key === null
                ? (selection && selection.rangeCount === 1 && !selection.isCollapsed ? selection.getRangeAt(0) : null)
                : window.__dexxiconHighlightRanges?.[key];
            if (key !== null && window.__dexxiconHighlightRanges) delete window.__dexxiconHighlightRanges[key];
            if (!range) return null;
            const text = value => value.replace(/\s+/g, " ").trim();
            if (!text(expected) || text(range.toString()) !== text(expected)) return null;
            const isText = node => node.nodeType === 3 || node.nodeType === 4;

            const source = new DOMParser().parseFromString(original, "application/xhtml+xml");
            if (source.getElementsByTagName("parsererror").length) return null;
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
            const common = [];
            while (start.length && end.length && start[0] === end[0] && !start[0].includes(":")) {
                common.push(start.shift());
                end.shift();
            }
            const cfi = "epubcfi(/6/" + spineStep + "!" + common.join("") + "," + start.join("") + "," + end.join("") + ")";
            return cfi.length <= 2000 ? cfi : null;
        })($chapter, $spineStep, $expected, $key)
    """.trimIndent()
}

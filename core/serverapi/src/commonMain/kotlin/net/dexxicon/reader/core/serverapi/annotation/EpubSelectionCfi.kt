package net.dexxicon.reader.core.serverapi.annotation

import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * Builds a script for a Readium HTML resource. It refuses to generate a CFI unless the
 * displayed body still has the same text and element structure as the original chapter.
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
            if (!isText(range.startContainer) || !isText(range.endContainer)) return null;

            const source = new DOMParser().parseFromString(original, "application/xhtml+xml");
            if (source.getElementsByTagName("parsererror").length) return null;
            const originalBodies = source.getElementsByTagNameNS("*", "body");
            if (originalBodies.length !== 1 || !document.body) return null;
            const body = originalBodies[0];
            const elements = node => Array.from(node.children, child => child.localName);
            if (elements(source.documentElement).join("|") !== elements(document.documentElement).join("|")) return null;
            if (!document.body.contains(range.startContainer) || !document.body.contains(range.endContainer)) return null;

            function groups(node) {
                const result = [];
                for (const child of node.childNodes) {
                    if (isText(child)) {
                        if (typeof result[result.length - 1] === "string") result[result.length - 1] += child.nodeValue;
                        else result.push(child.nodeValue);
                    } else if (child.nodeType === 1) result.push(child);
                }
                return result;
            }
            function sameTree(a, b) {
                if (a.localName !== b.localName) return false;
                const left = groups(a), right = groups(b);
                if (left.length !== right.length) return false;
                for (let i = 0; i < left.length; i++) {
                    if (typeof left[i] === "string") {
                        if (left[i] !== right[i]) return false;
                    } else if (typeof right[i] === "string" || !sameTree(left[i], right[i])) return false;
                }
                return true;
            }
            if (!sameTree(body, document.body)) return null;

            function parts(node, offset) {
                const result = [];
                while (node !== document.documentElement) {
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
            const start = parts(range.startContainer, range.startOffset);
            const end = parts(range.endContainer, range.endOffset);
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

package net.dexxicon.reader.shared.reader.readaloud

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject

/** issue #611 — what both platforms' readers run on the page, and do with places, for read aloud. */
object ReadAloudScripts {
    /**
     * A CSS selector for the block (paragraph) a selection starts in. Readium's text to speech
     * starts from an element, which a selection's locator doesn't carry, so "Read from here"
     * starts at the start of the selected paragraph.
     */
    const val SELECTION_BLOCK = """(function() {
    const s = window.getSelection();
    if (!s || s.rangeCount < 1) return null;
    let n = s.getRangeAt(0).startContainer;
    if (n.nodeType !== 1) n = n.parentElement;
    while (n && n.parentElement && n.parentElement.tagName.toLowerCase() !== 'body' &&
           getComputedStyle(n).display.indexOf('inline') === 0) n = n.parentElement;
    const parts = [];
    while (n && n.nodeType === 1 && n.tagName.toLowerCase() !== 'html') {
        if (n.id) { parts.unshift('#' + CSS.escape(n.id)); return parts.join(' > '); }
        let i = 1;
        for (let c = n.previousElementSibling; c; c = c.previousElementSibling) i++;
        parts.unshift(n.tagName.toLowerCase() + ':nth-child(' + i + ')');
        n = n.parentElement;
    }
    parts.unshift('html');
    return parts.join(' > ');
})()"""

    /**
     * A Readium locator's JSON with [cssSelector] added to its locations — the selection's
     * paragraph, for "Read from here". The JSON unchanged when it can't be read.
     */
    fun withCssSelector(locatorJson: String, cssSelector: String?): String =
        withLocation(locatorJson, "cssSelector", cssSelector?.takeIf { it.isNotBlank() }?.let(::JsonPrimitive))

    /**
     * A sentence's place through the whole book (0–1), which Readium's sentence locators leave
     * out, added to its JSON — what's saved while the car has a book read aloud with no page.
     */
    fun withTotalProgression(locatorJson: String, totalProgression: Double?): String =
        withLocation(locatorJson, "totalProgression", totalProgression?.coerceIn(0.0, 1.0)?.let(::JsonPrimitive))

    private fun withLocation(locatorJson: String, key: String, value: JsonPrimitive?): String {
        if (value == null) return locatorJson
        val locator = runCatching { Json.parseToJsonElement(locatorJson).jsonObject }.getOrNull() ?: return locatorJson
        val locations = (locator["locations"] as? JsonObject) ?: JsonObject(emptyMap())
        if (locations.containsKey(key)) return locatorJson
        val updated = buildJsonObject {
            locator.forEach { (k, v) -> if (k != "locations") put(k, v) }
            put("locations", JsonObject(locations + (key to value)))
        }
        return updated.toString()
    }
}

package net.dexxicon.reader.core.model

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** issue #266, #796 — the page a highlight is on, for its card and for Readwise. */
object HighlightPages {
    /** The server's own page number (KOReader), else the Readium position in the highlight's
     *  locator — close to a printed page in Readium's paginated EPUBs. Null when neither is known. */
    fun pageOf(highlight: Highlight): Int? = highlight.pageNumber ?: runCatching {
        Json.parseToJsonElement(highlight.locatorJson).jsonObject["locations"]?.jsonObject
            ?.get("position")?.jsonPrimitive?.int
    }.getOrNull()
}

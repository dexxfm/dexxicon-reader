package net.dexxicon.reader.core.data.sync

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonPrimitive
import net.dexxicon.reader.core.data.catalog.StorytellerAudiobook
import net.dexxicon.reader.core.model.ReadingStatus

/**
 * issue #354 — where a Storyteller book stands, from its [status] and stored [locator] (a Readium
 * locator, the same kind the app's reader saves) written at [timestampMillis].
 *
 * "To read" is the start of the book whatever position is left: Storyteller can't delete one, so
 * "Mark as unread" only sets the status, and any later position write moves it on to "Reading".
 * "Read" is the whole book. Otherwise the locator's whole-book progression, and the locator itself
 * so the reader opens at the exact spot.
 */
internal fun storytellerProgress(status: ReadingStatus?, locator: JsonObject?, timestampMillis: Long?): NativeProgress? =
    when (status) {
        ReadingStatus.UNREAD -> NativeProgress(0.0, updatedAtMillis = timestampMillis)
        ReadingStatus.READ -> NativeProgress(1.0, updatedAtMillis = timestampMillis)
        else -> {
            val clean = locator?.let(::storytellerLocator)
            val percent = clean?.totalProgressionOrNull()
            if (clean == null || percent == null) {
                null
            } else {
                NativeProgress(
                    percent = percent.coerceIn(0.0, 1.0),
                    updatedAtMillis = timestampMillis,
                    locator = clean.toString(),
                )
            }
        }
    }

/**
 * issue #529 — an audiobook's place from the book's stored position: the time into a track
 * Storyteller's apps saved, else (a place saved while reading the text) its share of the book.
 */
internal fun storytellerAudioProgress(
    status: ReadingStatus?,
    locator: JsonObject?,
    timestampMillis: Long?,
    audiobook: StorytellerAudiobook,
): NativeProgress? {
    val durationMs = (audiobook.durationSeconds * 1000).toLong()
    return when (status) {
        ReadingStatus.UNREAD -> NativeProgress(0.0, positionMs = 0L, updatedAtMillis = timestampMillis)
        ReadingStatus.READ -> NativeProgress(1.0, positionMs = durationMs.takeIf { it > 0 }, updatedAtMillis = timestampMillis)
        else -> {
            locator ?: return null
            val positionMs = audiobook.positionMsOf(locator)
                ?: locator.totalProgressionOrNull()?.takeIf { durationMs > 0 }?.let { (it.coerceIn(0.0, 1.0) * durationMs).toLong() }
                ?: return null
            NativeProgress(
                percent = if (durationMs > 0) (positionMs.toDouble() / durationMs).coerceIn(0.0, 1.0) else 0.0,
                positionMs = positionMs,
                updatedAtMillis = timestampMillis,
            )
        }
    }
}

/**
 * issue #354 — the app's saved locator [json] as Storyteller stores it, or null when there's
 * nothing worth sending: no locator, or the start of the book ([percent] 0, which "Mark as unread"
 * leaves beside the old locator; the status says unread instead). The whole-book progression is
 * [percent] when the locator has none.
 */
internal fun storytellerLocatorToSend(json: String?, percent: Double): JsonObject? {
    if (json.isNullOrBlank() || percent <= 0.0) return null
    val parsed = runCatching { Json.parseToJsonElement(json) as? JsonObject }.getOrNull() ?: return null
    val clean = storytellerLocator(parsed) ?: return null
    if (clean.totalProgressionOrNull() != null) return clean
    val locations = (clean["locations"] as? JsonObject).orEmpty() + ("totalProgression" to JsonPrimitive(percent.coerceIn(0.0, 1.0)))
    return JsonObject(clean + ("locations" to JsonObject(locations)))
}

/**
 * A Readium locator cut down to what Storyteller's `ReadiumLocator` holds, or null without an
 * `href`. Older Storyteller apps wrote hrefs with a leading slash; Readium's are relative.
 */
internal fun storytellerLocator(locator: JsonObject): JsonObject? {
    val href = locator["href"]?.let { it as? JsonPrimitive }?.contentOrNull?.trim()?.removePrefix("/")
        ?.takeIf { it.isNotEmpty() } ?: return null
    return buildMap {
        put("href", JsonPrimitive(href))
        put("type", locator["type"]?.let { it as? JsonPrimitive }?.takeIf { it.isString } ?: JsonPrimitive(XHTML))
        (locator["title"] as? JsonPrimitive)?.takeIf { it.isString }?.let { put("title", it) }
        (locator["locations"] as? JsonObject)?.let { locations ->
            val kept = locations.filter { (key, value) ->
                key in LOCATION_FIELDS && (value is JsonPrimitive || (key == "fragments" && value is JsonArray))
            }
            if (kept.isNotEmpty()) put("locations", JsonObject(kept))
        }
        (locator["text"] as? JsonObject)?.let { text ->
            val kept = text.filter { (key, value) -> key in TEXT_FIELDS && value is JsonPrimitive && value.isString }
            if (kept.isNotEmpty()) put("text", JsonObject(kept))
        }
    }.let(::JsonObject)
}

private fun JsonObject.totalProgressionOrNull(): Double? =
    (this["locations"] as? JsonObject)?.get("totalProgression")?.jsonPrimitive?.doubleOrNull

private fun JsonObject?.orEmpty(): Map<String, kotlinx.serialization.json.JsonElement> = this ?: emptyMap()

private const val XHTML = "application/xhtml+xml"
private val LOCATION_FIELDS = setOf("fragments", "progression", "position", "totalProgression", "cssSelector", "partialCfi")
private val TEXT_FIELDS = setOf("before", "highlight", "after")

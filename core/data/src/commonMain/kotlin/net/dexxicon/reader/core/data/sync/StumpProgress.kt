@file:OptIn(ExperimentalTime::class)

package net.dexxicon.reader.core.data.sync

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import kotlin.time.ExperimentalTime
import kotlin.time.Instant
import net.dexxicon.reader.core.data.pagePercent
import net.dexxicon.reader.core.model.ContentFormat
import net.dexxicon.reader.core.serverapi.browse.StumpMedia

/**
 * issue #353 — a `MediaProgressInput` for an EPUB from one of Stump's Readium positions: the
 * locator as Stump wrote it (its `ReadiumLocatorInput` needs a chapter title, which positions
 * don't carry, so it falls back to the position's title or nothing), and [percent] of the book.
 * Only the location fields Stump's input knows are kept.
 */
internal fun stumpEpubProgress(position: JsonObject, percent: Double): JsonObject = buildJsonObject {
    putJsonObject("epub") {
        putJsonObject("locator") {
            val title = position["title"]?.jsonPrimitive?.contentOrNull.orEmpty()
            put("chapterTitle", title)
            put("href", position["href"]?.jsonPrimitive?.contentOrNull.orEmpty())
            if (title.isNotEmpty()) put("title", title)
            put("type", position["type"]?.jsonPrimitive?.contentOrNull ?: "application/xhtml+xml")
            (position["locations"] as? JsonObject)?.let { locations ->
                put("locations", JsonObject(locations.filterKeys { it in STUMP_LOCATION_FIELDS }.filterValues { it is JsonPrimitive }))
            }
        }
        put("percentage", percent.coerceIn(0.0, 1.0))
    }
}

/**
 * issue #353 — where a Stump book stands: the open read-through's EPUB locator (its total
 * progression) or its page of the page count. With none open, a finished last read-through is
 * the whole book, and one given up says nothing.
 */
internal fun StumpMedia.toNativeProgress(format: ContentFormat): NativeProgress? {
    val progress = readProgress
    if (progress == null) {
        val last = readHistory.maxByOrNull { it.completedAt.orEmpty() } ?: return null
        return if (last.dnf) null else NativeProgress(1.0, updatedAtMillis = isoMillis(last.completedAt))
    }
    val updatedAt = isoMillis(progress.updatedAt)
    if (format == ContentFormat.EPUB) {
        val percent = progress.locator?.locations?.totalProgression ?: progress.percentageCompleted ?: return null
        return NativeProgress(percent.coerceIn(0.0, 1.0), updatedAtMillis = updatedAt)
    }
    val page = progress.page ?: return null
    val pageCount = pages.takeIf { it > 0 } ?: return null
    return NativeProgress(
        percent = pagePercent(page, pageCount),
        page = page.takeIf { it > 0 && (format == ContentFormat.PDF || format == ContentFormat.COMIC) },
        updatedAtMillis = updatedAt,
    )
}

/** issue #353 — what marking a Stump book read (or given up) takes; see [stumpFinishPlan]. */
internal enum class StumpFinish {
    /** Finish the open read-through, or record one if the book has none at all. */
    FINISH,

    /** Stump ignores a finish with nothing open once a book has history: open one first. */
    REOPEN_THEN_FINISH,

    /** The last read-through already ended that way. */
    ALREADY,
}

internal fun StumpMedia.stumpFinishPlan(dnf: Boolean): StumpFinish {
    if (readProgress != null) return StumpFinish.FINISH
    val last = readHistory.maxByOrNull { it.completedAt.orEmpty() } ?: return StumpFinish.FINISH
    return if (last.dnf == dnf) StumpFinish.ALREADY else StumpFinish.REOPEN_THEN_FINISH
}

private fun isoMillis(iso: String?): Long? =
    iso?.let { runCatching { Instant.parse(it).toEpochMilliseconds() }.getOrNull() }

private val STUMP_LOCATION_FIELDS = setOf("fragments", "progression", "position", "totalProgression", "cssSelector", "partialCfi")

/** issue #353 — a `MediaProgressInput` for a comic or PDF: its page, from 1. */
internal fun stumpPagedProgress(page: Int): JsonObject = buildJsonObject {
    putJsonObject("paged") { put("page", page.coerceAtLeast(1)) }
}

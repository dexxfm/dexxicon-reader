package net.dexxicon.reader.core.data

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.flow.update
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import net.dexxicon.reader.core.model.ContentFormat
import net.dexxicon.reader.core.model.ReadingStatus

/**
 * issue #656 — what a comic was before its reader marked it Read on reaching the last page: its
 * status (null when the server had none) and its place, the start of the last page. The page
 * between issues and the end-of-book page take this over, so their Undo puts both back.
 */
data class FinishedBefore(val status: ReadingStatus?, val place: Double)

/**
 * issue #656 — the comics the reader has just marked Read on their last page, by
 * "serverId::bookId". [start] records one at once (the mark itself runs on [scope]), so a page
 * that follows straight after still finds it; [take] hands it over once.
 */
class LastPageFinishes(private val scope: CoroutineScope) {
    private val marks = MutableStateFlow<Map<String, Deferred<FinishedBefore?>>>(emptyMap())

    fun start(key: String, mark: suspend () -> FinishedBefore?) {
        // One at a time; a finished one that no page took is replaced (read again, say).
        if (marks.value[key]?.isActive == true) return
        val job = scope.async { runCatching { mark() }.getOrNull() }
        marks.update { it + (key to job) }
    }

    /** The mark made for [key], once (null when there was none, or the comic was Read already). */
    suspend fun take(key: String): FinishedBefore? {
        var taken: Deferred<FinishedBefore?>? = null
        marks.getAndUpdate { current -> taken = current[key]; current - key }
        return taken?.await()
    }
}

/**
 * issue #656 — the last page is reached when it shows (alone or in a spread) after the reader
 * has moved off the page it opened at: opening a comic where it was left doesn't mark it Read.
 */
fun reachesLastPage(lastShown: Int, pageCount: Int, moved: Boolean): Boolean =
    moved && pageCount > 0 && lastShown >= pageCount

/**
 * issue #656 — the corrected place of a comic saved before the change as 100% at its last page
 * (iPhone saved page n of N as n/N): the start of its last page, (N-1)/N. N is the book's
 * [pageCount] when known, else the saved page. Null when there's nothing to correct: not a
 * comic, short of 100%, or no page to go by. The caller leaves comics marked Read alone.
 */
fun correctedComicEnd(format: ContentFormat?, percent: Double?, locator: String?, pageCount: Int?): Double? {
    if (format != ContentFormat.COMIC || percent == null || percent < 1.0) return null
    val pages = pageCount?.takeIf { it > 0 } ?: locator?.let(::savedPage)?.takeIf { it > 0 } ?: return null
    return pagePercent(pages, pages)
}

private fun savedPage(locatorJson: String): Int? = runCatching {
    Json.parseToJsonElement(locatorJson).jsonObject["locations"]?.jsonObject
        ?.get("position")?.jsonPrimitive?.content?.toDoubleOrNull()?.toInt()
}.getOrNull()

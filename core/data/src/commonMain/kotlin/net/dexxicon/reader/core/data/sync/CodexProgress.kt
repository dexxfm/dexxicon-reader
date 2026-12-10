package net.dexxicon.reader.core.data.sync

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import net.dexxicon.reader.core.data.pagePercent
import net.dexxicon.reader.core.model.ContentFormat
import net.dexxicon.reader.core.model.ReadingStatus
import net.dexxicon.reader.core.model.Server
import net.dexxicon.reader.core.serverapi.browse.CodexApi
import net.dexxicon.reader.core.serverapi.browse.CodexBrowseSettings
import net.dexxicon.reader.core.serverapi.browse.CodexReaderBook

/**
 * issue #511 — where a Codex comic stands, from its reader view: finished is the whole book; a
 * bookmark on a page past the first is that page (Codex counts from 0, the app from 1); the
 * first page, or no bookmark, says nothing.
 */
internal fun CodexReaderBook.toNativeProgress(format: ContentFormat): NativeProgress? {
    val mark = bookmark ?: return null
    if (mark.finished == true) return NativeProgress(1.0)
    val page = mark.page?.takeIf { it > 0 } ?: return null
    val pageCount = maxPage?.plus(1)?.takeIf { it > 0 } ?: return null
    val shown = (page + 1).coerceAtMost(pageCount)
    return NativeProgress(
        percent = pagePercent(shown, pageCount),
        page = shown.takeIf { format == ContentFormat.PDF || format == ContentFormat.COMIC },
    )
}

/**
 * issue #511 — the bookmark write for the app's [percent] and 1-based page [position]; null when
 * there's nothing to send. The end finishes the comic (keeping its page): the last of its
 * [pageCount] pages, as in Codex's own reader (a comic reader says page 6 of 6 is 5/6 of the way
 * through, never 100%); marked unread (the row keeps its last page beside the 0, see `pushKomga`)
 * clears the finish, which Codex also takes back to the first page; otherwise the page alone, as
 * Codex's own reader sends it — so reading a finished comic again doesn't unfinish it, there either.
 */
internal fun codexBookmark(percent: Double, position: String?, pageCount: Int? = null): JsonObject? {
    val page = position?.toIntOrNull()?.takeIf { it > 0 }
    val onLastPage = page != null && pageCount != null && pageCount > 0 && page >= pageCount
    return when {
        percent >= CODEX_COMPLETE || (onLastPage && percent > 0.0) -> buildJsonObject {
            page?.let { put("page", it - 1) }
            put("finished", true)
        }
        percent <= 0.0 && (page ?: 1) > 1 -> buildJsonObject { put("finished", false) }
        page != null -> buildJsonObject { put("page", page - 1) }
        else -> null
    }
}

/** issue #511 — Codex keeps read and unread only; "unread" also takes it back to the first page. */
internal fun codexStatusBookmark(status: ReadingStatus): JsonObject? = when (status) {
    ReadingStatus.READ -> buildJsonObject { put("finished", true) }
    ReadingStatus.UNREAD -> buildJsonObject { put("finished", false) }
    else -> null
}

/**
 * issue #511 — the remembered search and filters that would swallow a bookmark write, each with
 * the value that switches it off; empty when nothing narrows. `matchAll` only says how the
 * others combine, so it's left alone.
 */
internal fun CodexBrowseSettings.narrowing(): Pair<JsonObject, JsonObject> {
    val off = mutableMapOf<String, JsonElement>()
    val on = mutableMapOf<String, JsonElement>()
    filters.forEach { (key, value) ->
        if (key == "matchAll") return@forEach
        when {
            value is JsonArray && value.isNotEmpty() -> {
                off[key] = JsonArray(emptyList())
                on[key] = value
            }
            value is JsonPrimitive && value.isString && !value.contentOrNull.isNullOrEmpty() -> {
                off[key] = JsonPrimitive("")
                on[key] = value
            }
        }
    }
    val search = search.orEmpty()
    if (search.isBlank() && off.isEmpty()) return JsonObject(emptyMap()) to JsonObject(emptyMap())
    val clear = buildJsonObject {
        if (search.isNotBlank()) put("search", "")
        if (off.isNotEmpty()) put("filters", JsonObject(off))
    }
    val restore = buildJsonObject {
        if (search.isNotBlank()) put("search", search)
        if (on.isNotEmpty()) put("filters", JsonObject(on))
    }
    return clear to restore
}

/**
 * issue #511 — writes [body] to comic [bookId]'s bookmark. Codex quietly drops a write to a comic
 * the account's remembered search or filters (the web app's, or the app's last list) leave out,
 * so those are switched off for the write and put back straight after: Codex decides when the
 * write arrives, not when its worker applies it a few seconds later.
 */
internal suspend fun CodexApi.writeBookmark(server: Server, bookId: String, body: JsonObject) {
    val csrf = csrf(server.resolve(CodexApi.CSRF_PATH))
    val settingsUrl = server.resolve(CodexApi.SETTINGS_PATH)
    val (clear, restore) = browseSettings(settingsUrl).narrowing()
    if (clear.isNotEmpty()) patchBrowseSettings(settingsUrl, clear, csrf)
    try {
        patchBookmark(server.resolve("/api/v4/comics/$bookId/bookmark"), body, csrf)
    } finally {
        if (restore.isNotEmpty()) patchBrowseSettings(settingsUrl, restore, csrf)
    }
}

/** Same as Komga's: the last page or so counts as the end. */
private const val CODEX_COMPLETE = 0.995

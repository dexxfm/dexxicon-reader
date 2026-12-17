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
import net.dexxicon.reader.core.data.sites.SiteListener
import net.dexxicon.reader.core.model.BookDetail
import net.dexxicon.reader.core.model.ContentFormat
import net.dexxicon.reader.core.model.ReadingProgress
import net.dexxicon.reader.core.model.ReadingStatus
import net.dexxicon.reader.core.model.Server
import net.dexxicon.reader.core.model.ServerType

/**
 * issue #656 — what a comic was before its reader marked it Read on reaching the last page: its
 * status (null when the server had none) and its place, the start of the last page. The page
 * between issues and the end-of-book page take this over, so their Undo puts both back.
 * [detail] is the comic as it was looked up, for the reading sites when no page follows.
 */
data class FinishedBefore(val status: ReadingStatus?, val place: Double, val detail: BookDetail? = null)

/**
 * issue #656 — the comics the reader has just marked Read on their last page, by
 * "serverId::bookId". [start] records one at once (the mark itself runs on [scope]), so a page
 * that follows straight after still finds it; [take] hands it over once.
 */
class LastPageFinishes(private val scope: CoroutineScope) {
    private val marks = MutableStateFlow<Map<String, Deferred<FinishedBefore?>>>(emptyMap())

    /** Comics whose end pages are on their way: closing the reader leaves the mark to them. */
    private val handedOver = MutableStateFlow<Set<String>>(emptySet())

    fun start(key: String, mark: suspend () -> FinishedBefore?) {
        // One at a time; a finished one that no page took is replaced (read again, say).
        if (marks.value[key]?.isActive == true) return
        val job = scope.async { runCatching { mark() }.getOrNull() }
        handedOver.update { it - key }
        marks.update { it + (key to job) }
    }

    /** The mark made for [key], once (null when there was none, or the comic was Read already). */
    suspend fun take(key: String): FinishedBefore? {
        handedOver.update { it - key }
        var taken: Deferred<FinishedBefore?>? = null
        marks.getAndUpdate { current -> taken = current[key]; current - key }
        return taken?.await()
    }

    /** issue #656 — swiped past the last page: the page between issues or the end-of-book page takes the mark. */
    fun handOver(key: String) {
        handedOver.update { it + key }
    }

    /**
     * issue #656 — the reader closed. The mark for [key], once, when no end page is coming for it
     * (null otherwise, or when there was none): the caller then tells the reading sites itself.
     */
    suspend fun takeOnClose(key: String): FinishedBefore? {
        if (key in handedOver.value) return null
        return take(key)
    }
}

/**
 * issue #656 — the reader closed on a comic it marked Read at the last page, with no page between
 * issues or end-of-book page to follow: the reading sites hear it here instead, as they would on
 * leaving those pages (Read, the rating kept). Once; nothing when a page took the mark, or after.
 */
suspend fun LastPageFinishes.tellSitesOnClose(serverId: String, bookId: String, sites: List<SiteListener>) {
    val before = takeOnClose("$serverId::$bookId") ?: return
    val detail = before.detail ?: return
    // issue #792 — a magazine issue's Read stays on its own server.
    if (!tellsOthersOfFinish(detail)) return
    sites.forEach { it.onEnd(serverId, detail, null) }
}

/**
 * issue #792 — whether a book marked Read on its last page is also sent to Hardcover and the
 * reading sites (MyAnimeList, AniList, Metron). A magazine issue isn't: its Read stays on its own
 * server, as at its end page (#784). [openedAsIssue]: the reader opened it as one.
 */
fun tellsOthersOfFinish(detail: BookDetail?, openedAsIssue: Boolean = false): Boolean =
    !openedAsIssue && detail?.summary?.issue == null

/**
 * issue #792 — after a comic's last page: the page between issues when the series stream has
 * the end ([streamHandlesEnd]), except for a magazine issue, which always gets its own What's
 * next (the next issue, or up to date) on the end-of-book page.
 */
fun endsBetweenIssues(streamHandlesEnd: Boolean, isMagazineIssue: Boolean): Boolean =
    streamHandlesEnd && !isMagazineIssue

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

/**
 * issue #656 — whether the corrected place is also sent to a server of [type]. Servers that keep
 * a percent beside the status (BookOrbit, Grimmory, Audiobookshelf, a WebDAV progress file,
 * Storyteller) would hand their old 100% back on the next sync, so they're sent it. Servers that
 * keep only a page, where the last page itself means finished (Komga, Kavita, Codex, Stump), never
 * read back 100% for a comic that isn't Read, and sending them the last page would mark it Read.
 */
fun sendsCorrectedComicEnd(type: ServerType): Boolean = when (type) {
    ServerType.BOOKORBIT, ServerType.GRIMMORY, ServerType.AUDIOBOOKSHELF, ServerType.WEBDAV, ServerType.STORYTELLER -> true
    else -> false
}

/**
 * issue #656 — the one-time correction of old 100% comic places, given the rows to look at. A
 * comic its server says isn't Read goes back to the start of its last page through [correct]
 * (with `send` true where the server is told too, see [sendsCorrectedComicEnd]); Read comics,
 * other books and servers with no Read status are left alone. Returns true when every such comic
 * was settled: one whose server couldn't be asked is left for the next time.
 */
suspend fun correctComicEnds(
    rows: Collection<ReadingProgress>,
    serverOf: suspend (serverId: String) -> Server?,
    detailOf: suspend (serverId: String, bookId: String) -> BookDetail?,
    correct: suspend (row: ReadingProgress, place: Double, lastPage: Int, send: Boolean) -> Unit,
): Boolean {
    var settled = true
    rows.filter { correctedComicEnd(it.format, it.percent, it.locator, null) != null }.forEach { row ->
        val server = serverOf(row.serverId) ?: return@forEach
        // A server with no Read status can't say the comic isn't finished: left alone.
        if (ReadingStatus.READ !in server.type.readingStatuses) return@forEach
        val detail = detailOf(row.serverId, row.bookId)
        if (detail == null) {
            settled = false
            return@forEach
        }
        if (detail.readingStatus == ReadingStatus.READ) return@forEach
        val place = correctedComicEnd(row.format, row.percent, row.locator, detail.pageCount) ?: return@forEach
        val lastPage = detail.pageCount?.takeIf { it > 0 } ?: row.locator?.let(::savedPage) ?: return@forEach
        correct(row, place, lastPage, sendsCorrectedComicEnd(server.type))
    }
    return settled
}

private fun savedPage(locatorJson: String): Int? = runCatching {
    Json.parseToJsonElement(locatorJson).jsonObject["locations"]?.jsonObject
        ?.get("position")?.jsonPrimitive?.content?.toDoubleOrNull()?.toInt()
}.getOrNull()

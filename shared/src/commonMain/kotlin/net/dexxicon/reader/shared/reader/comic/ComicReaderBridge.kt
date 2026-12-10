package net.dexxicon.reader.shared.reader.comic

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.double
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import net.dexxicon.reader.core.data.OpeningPageHolds
import net.dexxicon.reader.core.data.ReadingProgressRepository
import net.dexxicon.reader.core.data.pagePercent
import net.dexxicon.reader.core.data.resumePage
import net.dexxicon.reader.core.data.series.PendingFirstPage
import net.dexxicon.reader.core.data.sync.sessions.ReadingSessions
import net.dexxicon.reader.core.data.sync.sessions.SessionBook
import net.dexxicon.reader.core.data.sync.sessions.SessionPoint
import net.dexxicon.reader.core.data.sync.sessions.pageFraction
import net.dexxicon.reader.core.model.ContentFormat
import net.dexxicon.reader.core.model.ReadingProgress

/**
 * Non-`suspend`, closure-based bridge to [ReadingProgressRepository] for the iOS comic
 * reader — same shape as [net.dexxicon.reader.shared.reader.pdf.PdfProgressBridge]. Comics
 * had no iOS position save/resume at all before Phase 4; this closes that gap the same way
 * Phase 2/3 did for EPUB/PDF.
 */
class ComicProgressBridge(
    private val progressRepository: ReadingProgressRepository,
    private val scope: CoroutineScope,
    /** issue #534 — told when a book opens and each time the page changes. */
    private val readingSessions: ReadingSessions? = null,
) {
    /** issue #415 — the page a reader opened at isn't saved until it changes. */
    private val holds = OpeningPageHolds()

    /** The page (1-based) a fresh pager should just open to, already resolved against
     *  whichever of the local/remote position is further along. Null means "start at 1". */
    fun initialPage(
        serverId: String,
        bookId: String,
        digestUrl: String?,
        onResolved: (Int?) -> Unit,
    ) {
        holds.opened(serverId, bookId)
        scope.launch {
            val progress = progressRepository.get(serverId, bookId)
            val localPercent = progress?.locator?.let(::progressionFromLocatorJson)
            // issue #636 — the series stream continued into this issue: page 1, wherever it was left.
            val fromStart = PendingFirstPage.take(serverId, bookId)
            val remote = if (fromStart) null else runCatching {
                progressRepository.nativeRemoteAhead(serverId, bookId, ContentFormat.COMIC, digestUrl, localPercent)
            }.getOrNull()
            // issue #521 — the saved page only while it agrees with the row's percent: marked
            // unread, the row is 0% beside its last page, and opens at the first.
            val resolved = PendingFirstPage.openingPage(fromStart, remote?.page ?: progress.resumePage())
            readingSessions?.bookOpened(
                SessionBook(serverId, bookId, ContentFormat.COMIC, digestUrl?.takeUnless { it.startsWith("file:") }),
                SessionPoint(if (fromStart) 0.0 else remote?.percent ?: progress?.percent, resolved?.toString()),
            )
            withContext(Dispatchers.Main) { onResolved(resolved) }
        }
    }

    /** Saves the current position — fire-and-forget, same debounced-caller contract as
     *  [net.dexxicon.reader.shared.reader.pdf.PdfProgressBridge.save]. issue #656 — page n of
     *  [pageCount] is saved at the start of that page, (n-1)/N, as on Android ([pagePercent]); the
     *  reading session counts it as read through, as Android's does ([pageFraction]). A
     *  [finished] comic (its last page reached) is saved as the end, at that page. */
    fun save(serverId: String, bookId: String, page: Int, pageCount: Int, finished: Boolean = false) {
        val percent = comicSavePercent(page, pageCount, finished)
        readingSessions?.pageTurned(serverId, bookId, SessionPoint(pageFraction(page, pageCount), page.toString()))
        if (!holds.shouldSave(serverId, bookId, page.toDouble())) return
        scope.launch {
            progressRepository.save(
                ReadingProgress(
                    serverId = serverId,
                    bookId = bookId,
                    percent = percent,
                    locator = comicLocatorJsonForPage(page, percent),
                ),
            )
        }
    }
}

/** issue #656 — the percent a comic page is saved at: the start of the page, or the end once finished. */
internal fun comicSavePercent(page: Int, pageCount: Int, finished: Boolean): Double =
    if (finished) 1.0 else pagePercent(page, pageCount)

/** A placeholder-href, page-only Readium `Locator` JSON for a comic page — same shape
 * [net.dexxicon.reader.core.data.ReadingProgressRepository]'s own (private) `locatorAtPage`
 * builds for non-PDF rows (`type: image/jpeg`), so a comic's saved progress round-trips
 * through the exact same cross-device sync path PDF/EPUB already use. */
internal fun comicLocatorJsonForPage(page: Int, percent: Double): String = buildJsonObject {
    put("href", "sync")
    put("type", "image/jpeg")
    putJsonObject("locations") {
        put("position", page)
        put("totalProgression", percent.coerceIn(0.0, 1.0))
    }
}.toString()

/** Same shape as [net.dexxicon.reader.shared.reader.pdf.progressionFromLocatorJson] — duplicated
 * per this package's own convention (see that function's doc comment) rather than shared. */
internal fun progressionFromLocatorJson(json: String): Double? = runCatching {
    Json.parseToJsonElement(json).jsonObject["locations"]?.jsonObject?.get("totalProgression")?.jsonPrimitive?.double
}.getOrNull()

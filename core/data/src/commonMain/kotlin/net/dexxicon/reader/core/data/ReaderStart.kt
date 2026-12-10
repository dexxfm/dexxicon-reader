package net.dexxicon.reader.core.data

import kotlin.math.abs
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import net.dexxicon.reader.core.model.ReadingProgress

/**
 * issues #274/#275 — where an EPUB reader should open, worked out without the publication itself:
 * the first usable of a Readium [locatorJson], the reading-order index a foreign EPUB CFI points
 * into ([spineIndex]), then a whole-book [progression] (0–1). Each platform's reader resolves it
 * against the opened publication (Android in `EpubReaderViewModel`, iOS in Swift's
 * `EpubReaderViewController`); nothing usable means the start of the book. [text] goes with
 * [spineIndex]: the highlighted text, which lets Readium find the exact spot in that chapter.
 */
data class ReaderStart(
    val locatorJson: String?,
    val spineIndex: Int?,
    val progression: Double?,
    val text: String? = null,
    val epubCfi: String? = null,
    /** issue #617 — the chapter of this title in the book's contents; tried before [progression]. */
    val chapterTitle: String? = null,
) {
    val isEmpty: Boolean
        get() = locatorJson == null && spineIndex == null && progression == null && epubCfi == null && chapterTitle == null

    companion object {
        val BookStart = ReaderStart(null, null, null)
    }
}

/** issue #274 — a tapped highlight's jump as a [ReaderStart]: a BookOrbit CFI opens its chapter. */
fun ReaderJumpTarget.toStart(): ReaderStart {
    val spine = cfi?.let(::cfiSpineIndex)
    return ReaderStart(
        locatorJson, spine, progression?.takeIf { it > 0.0 }, text?.takeIf { spine != null && it.isNotBlank() },
        chapterTitle = chapterTitle?.takeIf { it.isNotBlank() },
    )
}

/**
 * issue #275 — where to reopen a book from its progress row. The saved locator, while it still
 * agrees with the row's percent; otherwise the percent alone. They disagree when the percent
 * changed without the reader — seeded from the server's "continue" list (no locator at all),
 * adopted from the server by a sync, or reset by "Mark as unread" — and then the percent is the
 * newer truth. Before this the reader reopened at the stale locator (or the start of the book),
 * and its first save pushed that older position back over the server's.
 */
fun ReadingProgress?.resumeStart(): ReaderStart {
    if (this == null) return ReaderStart.BookStart
    val saved = locator
    val rowPercent = percent
    val savedAt = saved?.let(::totalProgressionOf)
    val agrees = saved != null &&
        (rowPercent == null || savedAt == null || abs(savedAt - rowPercent) <= RESUME_AGREEMENT)
    return if (agrees) {
        ReaderStart(saved, null, null)
    } else {
        ReaderStart(null, null, rowPercent?.takeIf { it > 0.0 || epubCfi != null }, epubCfi = epubCfi)
    }
}

/**
 * issue #521 — the 1-based page a comic or PDF should reopen at, by the same rule as
 * [resumeStart]: the saved locator's page while it agrees with the row's percent, otherwise the
 * percent's own page (needs [pageCount]). Null means the first page. "Mark as unread" leaves the
 * last page's locator beside a 0, and before this the page readers reopened at that page.
 */
fun ReadingProgress?.resumePage(pageCount: Int? = null): Int? {
    val start = resumeStart()
    val count = pageCount?.takeIf { it > 0 }
    val page = start.locatorJson?.let { json ->
        positionOf(json) ?: totalProgressionOf(json)?.let { pageAt(it, count) }
    } ?: start.progression?.let { pageAt(it, count) }
    return page?.let { if (count != null) it.coerceIn(1, count) else it.coerceAtLeast(1) }
}

/**
 * The page [progression] (0–1) falls on: a page reader puts page n of N at (n-1)/N. issue #656 —
 * a hair of slack, as (1/49)*49 comes out just under 1 and would land a page early.
 */
private fun pageAt(progression: Double, pageCount: Int?): Int? =
    pageCount?.let { (progression.coerceIn(0.0, 1.0) * it + PAGE_SLACK).toInt() + 1 }

private const val PAGE_SLACK = 1e-9

/**
 * issue #656 — the saved place of 1-based [page] of [pageCount], the other way from [pageAt]: the
 * start of that page, (n-1)/N, as Readium (Android's comic reader) and Codex's own reader count
 * it. So page 1 is 0 and the last page is short of 100%; only finishing the book saves 100%.
 * Every comic place, on either platform and from any server's page, goes through this.
 */
fun pagePercent(page: Int, pageCount: Int): Double =
    if (pageCount <= 0) 0.0 else ((page - 1).toDouble() / pageCount).coerceIn(0.0, 1.0)

/** Same threshold [ReadingProgressRepository]'s sync uses to call two percentages different. */
private const val RESUME_AGREEMENT = 0.005

private fun totalProgressionOf(locatorJson: String): Double? = runCatching {
    Json.parseToJsonElement(locatorJson).jsonObject["locations"]?.jsonObject
        ?.get("totalProgression")?.jsonPrimitive?.doubleOrNull
}.getOrNull()

private fun positionOf(locatorJson: String): Int? = runCatching {
    Json.parseToJsonElement(locatorJson).jsonObject["locations"]?.jsonObject
        ?.get("position")?.jsonPrimitive?.content?.toDoubleOrNull()?.toInt()
}.getOrNull()

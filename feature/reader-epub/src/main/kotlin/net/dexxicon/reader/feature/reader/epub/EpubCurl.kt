package net.dexxicon.reader.feature.reader.epub

import androidx.compose.ui.geometry.Rect
import kotlin.math.abs

/**
 * issue #805 — the rules for curl page turns in an EPUB, apart from Android's views so they can
 * be tested on their own. [EpubCurlTurns] does the turning.
 */

/** Whether an EPUB's page turns curl: Curl in use, paginated, and the text runs across the page. */
internal fun epubCurls(curlSetting: Boolean, scroll: Boolean, verticalText: Boolean): Boolean =
    curlSetting && !scroll && !verticalText

/** What a drag on the page is, so far. */
internal enum class CurlDrag {
    /** Not clear yet: keep watching, without taking anything from the page. */
    UNDECIDED,

    /** A clear sideways drag: the curl takes it, and Readium never sees it. */
    CLAIM,

    /** Not a page turn (scrolling, a long press selecting text, text already selected): leave it to the page. */
    LEAVE,
}

/** A drag sideways at least this many times more than up or down turns the page. */
internal const val CURL_SIDEWAYS_RATIO = 1.4f

/**
 * Whether a drag that has come ([totalX], [totalY]) since the finger went down, [heldMillis] ago,
 * turns the page. Only a clear sideways drag past [slop] does, and only before a long press
 * ([longPressMillis]) would have started selecting text, and never while text is selected:
 * those drags belong to the selection.
 */
internal fun curlDrag(
    totalX: Float,
    totalY: Float,
    slop: Float,
    heldMillis: Long,
    longPressMillis: Long,
    textSelected: Boolean,
): CurlDrag = when {
    textSelected -> CurlDrag.LEAVE
    abs(totalX) > slop && abs(totalX) > abs(totalY) * CURL_SIDEWAYS_RATIO ->
        if (heldMillis >= longPressMillis) CurlDrag.LEAVE else CurlDrag.CLAIM
    abs(totalY) > slop -> CurlDrag.LEAVE
    heldMillis >= longPressMillis -> CurlDrag.LEAVE
    else -> CurlDrag.UNDECIDED
}

/**
 * Whether a drag [dx] pixels across goes on through the book: leftwards for left-to-right books,
 * rightwards when the book reads right to left (its pages turn from the left edge).
 */
internal fun curlForward(dx: Float, rightToLeft: Boolean): Boolean = (dx < 0f) != rightToLeft

/**
 * Whether a page change made without a finger (read aloud, read along) went on through the book,
 * from the places before and after it (their progression through the whole book). Unknown
 * places count as forward: narration reads on.
 */
internal fun followedForward(before: Double?, after: Double?): Boolean =
    before == null || after == null || after >= before

/** Where a curl draws something from. */
internal enum class CurlSource {
    /** The still of the page as it was before the turn. */
    STILL,

    /** The reader itself, already moved to the page the turn goes to. */
    LIVE,
}

/** [source] drawn where it lies on screen, cut to [rect]. */
internal data class CurlPiece(val source: CurlSource, val rect: Rect)

/**
 * issue #805 — what an EPUB curl draws.
 *
 * - [page] is the paper that turns, its free edge on the right ([freeEdgeRight]) or, for a book
 *   read right to left, the left.
 * - [front] is printed on it, drawn where it lies (the renderer cuts it to [page]).
 * - [back] is printed on its back where it lands once turned over, or null when the front shows
 *   through instead.
 * - Under it, the reader (LIVE) is drawn over the whole box, then [under]'s pieces over that.
 * - [turnedInView]: the page lies in view once turned over (two pages side by side).
 */
internal data class EpubCurlSheet(
    val page: Rect,
    val freeEdgeRight: Boolean,
    val front: CurlSource,
    val back: CurlPiece?,
    val under: List<CurlPiece>,
    val turnedInView: Boolean,
)

/**
 * issue #805 — lays out an EPUB curl over [page], the place on screen where the book's page (or
 * two-page spread) is drawn. The reader has already moved: the still holds the page before the
 * turn, the reader the page it goes to.
 *
 * - One page: going forward the still curls away over the reader; going back the reader's page
 *   curls back in over the still.
 * - Two pages side by side ([spread]): only one page turns, over the spine in the middle, like a
 *   real book: the right page (the left in a book read right to left), with the next spread's
 *   other page printed on its back, and the page beside it stays until the turning page covers
 *   it. Going back the page before is laid back down over the spine the same way.
 */
internal fun epubCurlSheet(forward: Boolean, rightToLeft: Boolean, page: Rect, spread: Boolean): EpubCurlSheet {
    val freeEdgeRight = !rightToLeft
    if (!spread) {
        return EpubCurlSheet(
            page = page,
            freeEdgeRight = freeEdgeRight,
            front = if (forward) CurlSource.STILL else CurlSource.LIVE,
            back = null,
            under = if (forward) emptyList() else listOf(CurlPiece(CurlSource.STILL, page)),
            turnedInView = false,
        )
    }
    val spine = page.center.x
    val left = Rect(page.left, page.top, spine, page.bottom)
    val right = Rect(spine, page.top, page.right, page.bottom)
    val side = if (freeEdgeRight) right else left
    val other = if (freeEdgeRight) left else right
    return if (forward) {
        EpubCurlSheet(
            page = side,
            freeEdgeRight = freeEdgeRight,
            front = CurlSource.STILL,
            back = CurlPiece(CurlSource.LIVE, other),
            // The page beside the turning one stays until it's covered; the reader shows the rest.
            under = listOf(CurlPiece(CurlSource.STILL, other)),
            turnedInView = true,
        )
    } else {
        EpubCurlSheet(
            page = side,
            freeEdgeRight = freeEdgeRight,
            front = CurlSource.LIVE,
            back = CurlPiece(CurlSource.STILL, other),
            // The page being read stays beside the spine until the page before covers it.
            under = listOf(CurlPiece(CurlSource.STILL, side)),
            turnedInView = true,
        )
    }
}

/**
 * issue #805 — whether a still of the page, taken [ageMillis] ago, can stand for the page as it
 * is now: taken since the reader last changed ([changedSinceMillis] ago, or never), and recently.
 */
internal fun stillUsable(ageMillis: Long, changedSinceMillis: Long?, maxAgeMillis: Long = STILL_MAX_AGE_MILLIS): Boolean =
    ageMillis in 0..maxAgeMillis && (changedSinceMillis == null || ageMillis < changedSinceMillis)

/** A still older than this is taken again before a turn. */
internal const val STILL_MAX_AGE_MILLIS = 1_500L

/**
 * issue #805 — the paper that turns, in the window: Readium's page view ([view]) and, when the
 * page isn't zoomed for the controls, the reader's margins round it ([margins], as outsets), which
 * are the same paper. Its edges are then the screen's, as in the mockups, rather than a sheet
 * smaller than the paper with its edges and shadows showing in the margins. Kept in the window
 * ([windowWidth] x [windowHeight]).
 */
internal fun curlPaperRect(view: Rect, margins: Rect?, windowWidth: Float, windowHeight: Float): Rect {
    if (margins == null) return view
    return Rect(
        (view.left - margins.left).coerceAtLeast(0f),
        (view.top - margins.top).coerceAtLeast(0f),
        (view.right + margins.right).coerceAtMost(windowWidth),
        (view.bottom + margins.bottom).coerceAtMost(windowHeight),
    )
}

package net.dexxicon.reader.feature.reader.epub

import androidx.compose.ui.geometry.Rect
import net.dexxicon.reader.core.designsystem.component.PageDrag
import net.dexxicon.reader.core.designsystem.component.pageDrag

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

/**
 * Whether a drag that has come ([totalX], [totalY]) since the finger went down, [heldMillis] ago,
 * turns the page. A drag past [slop] in any direction that runs no steeper than 60° from level
 * does (issue #854: a slanting pull at a corner turns it too, [pageDrag]), and only before a long
 * press ([longPressMillis]) would have started selecting text, and never while text is selected:
 * those drags belong to the selection.
 */
internal fun curlDrag(
    totalX: Float,
    totalY: Float,
    slop: Float,
    heldMillis: Long,
    longPressMillis: Long,
    textSelected: Boolean,
): CurlDrag = if (textSelected) {
    CurlDrag.LEAVE
} else {
    when (pageDrag(totalX, totalY, slop)) {
        PageDrag.TURN -> if (heldMillis >= longPressMillis) CurlDrag.LEAVE else CurlDrag.CLAIM
        PageDrag.OTHER -> CurlDrag.LEAVE
        PageDrag.UNDECIDED -> if (heldMillis >= longPressMillis) CurlDrag.LEAVE else CurlDrag.UNDECIDED
    }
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
 * issue #805 — the paper that turns, in the window ([windowWidth] x [windowHeight]). The reader's
 * paper runs to the screen's edges round Readium's page view ([view]): its margins, and the
 * strips kept clear for the system bars, all painted the page's colour. So the whole window turns,
 * and the sheet's edges (and the shadows past them) are the screen's, as in the mockups. While
 * the page is drawn smaller for the controls ([zoomed]) the bars lie over that paper, and only the
 * page view turns.
 */
internal fun curlPaperRect(view: Rect, zoomed: Boolean, windowWidth: Float, windowHeight: Float): Rect =
    if (zoomed || windowWidth <= 0f || windowHeight <= 0f) view else Rect(0f, 0f, windowWidth, windowHeight)

/**
 * issue #861 — where a curl over [paper] (the paper that turns, [curlPaperRect]) may draw: null for
 * anywhere. While the page is drawn smaller for the controls ([zoomed]) the curl stays on the page's
 * own box: a corner pulled up or down lifts past the page's edge, and nothing over the reader
 * covers the status-bar strip above the toolbar, so it was drawn there. Comics and PDFs keep their
 * curl between the bars the same way. Full screen the curl draws anywhere, as before: its paper is
 * the whole window, and the screen's edges cut it.
 */
internal fun curlClip(paper: Rect, zoomed: Boolean): Rect? = if (zoomed) paper else null

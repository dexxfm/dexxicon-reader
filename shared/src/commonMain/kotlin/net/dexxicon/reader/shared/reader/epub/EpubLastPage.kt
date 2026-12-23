package net.dexxicon.reader.shared.reader.epub

/**
 * issues #904/#908 — whether the last page of the file on screen shows, asked of the page itself.
 * Readium's positions can't tell: each is about 1,024 characters, and a tablet's page or one of
 * small text holds several, so the last page's position can be well short of the book's last.
 *
 * Pages are whole screens wide, so anything under half a page left to go is rounding. A book that
 * scrolls ([scroll]) is at its end once there's nothing more below (or beside, in vertical text).
 */
fun epubLastPageScript(scroll: Boolean): String {
    val atEnd = if (scroll) "right < 8 && below < 8" else "right < window.innerWidth / 2"
    return "(function(){var d=document.scrollingElement||document.documentElement;" +
        "var right=d.scrollWidth-Math.abs(window.scrollX)-window.innerWidth;" +
        "var below=d.scrollHeight-Math.abs(window.scrollY)-window.innerHeight;" +
        "return $atEnd;})()"
}

/**
 * Whether the book's last page shows. [lastPageOfFile] is what [epubLastPageScript] said, or null
 * until it has (and in fixed-layout books, where a page is a file); until then it's judged by
 * [position], counted from 1 of [positionCount], or by [totalProgression] when there are none.
 */
fun epubAtEnd(
    inLastFile: Boolean,
    lastPageOfFile: Boolean?,
    position: Int?,
    positionCount: Int,
    totalProgression: Double?,
    fixedLayout: Boolean,
): Boolean = when {
    !fixedLayout && lastPageOfFile != null -> inLastFile && lastPageOfFile
    // A reflowed page can hold the last two positions.
    position != null && positionCount > 0 -> position >= positionCount - if (fixedLayout) 0 else 1
    else -> (totalProgression ?: 0.0) >= 0.995
}

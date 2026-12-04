package net.dexxicon.reader.shared.reader.comic

/**
 * One screenful of a comic (issue #464): one page, or two side by side. [pages] are 1-based
 * page numbers in reading order — the leading page first, whichever side of the screen it
 * sits on (left for left-to-right books, right for manga).
 */
data class ComicSpread(val pages: List<Int>) {
    val first: Int get() = pages.first()
    operator fun contains(page: Int): Boolean = page in pages
}

/** A page wider than this (width / height) is a double-page image already, so it shows on
 * its own even in Two-page layout. */
const val WIDE_PAGE_ASPECT = 1.05f

/**
 * How a book's pages group into screens. In Two-page layout pages pair up in order — 1+2,
 * 3+4, … — the way comics and manga are read (no lone cover). A page in [widePages] shows on
 * its own, and pairing carries on from the page after it. A last page without a partner
 * shows alone.
 *
 * [widePages] is only what's known so far (a page's shape is known once it's loaded), so the
 * list can change as the reader moves through the book; callers re-anchor on the page being
 * read rather than on a spread index.
 */
fun comicSpreads(pageCount: Int, twoPage: Boolean, widePages: Set<Int> = emptySet()): List<ComicSpread> {
    if (pageCount <= 0) return emptyList()
    if (!twoPage) return (1..pageCount).map { ComicSpread(listOf(it)) }
    val spreads = ArrayList<ComicSpread>(pageCount / 2 + 1)
    var page = 1
    while (page <= pageCount) {
        val next = page + 1
        if (page in widePages || next > pageCount || next in widePages) {
            spreads += ComicSpread(listOf(page))
            page += 1
        } else {
            spreads += ComicSpread(listOf(page, next))
            page += 2
        }
    }
    return spreads
}

/** The index in [spreads] of the spread showing [page], clamped into the book. */
fun List<ComicSpread>.indexOfPage(page: Int): Int {
    if (isEmpty()) return 0
    val index = indexOfFirst { page in it }
    if (index >= 0) return index
    return if (page < first().first) 0 else lastIndex
}

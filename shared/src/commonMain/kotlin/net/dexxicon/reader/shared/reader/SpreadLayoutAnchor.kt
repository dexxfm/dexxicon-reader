package net.dexxicon.reader.shared.reader

/**
 * issue #809 — what stays on screen when turning the device (or folding a Fold, or resizing the
 * window) changes how many pages show. [T] is a page: a page number, or for flowing text a place
 * in the text. A spread's pages are in reading order, so its last one is the furthest read (in a
 * right-to-left book, the one drawn on the left).
 *
 * - Two pages to one: the furthest page of the spread showing. But if a change of layout made
 *   that spread from a page showing alone, and no page has turned since, that page shows again,
 *   so turning the device back and forth never creeps forward.
 * - One page to two: the spread holding that page (its leading page is what's kept).
 * - A change that keeps two pages (a wide page found): the spread's leading page, as before.
 */
class SpreadLayoutAnchor<T : Any> {
    // The page that showed alone, kept while a change of layout shows it in a spread.
    private var single: T? = null

    /**
     * [pages] came on screen. [byLayout] when a change of layout put them there, rather than a
     * page turn or a jump.
     */
    fun arrived(pages: List<T>, byLayout: Boolean) {
        if (pages.size == 1) {
            single = pages.first()
        } else if (!byLayout) {
            single = null
        }
    }

    /** The page to keep showing when [pages] give way to a layout with [twoPage]. */
    fun toKeep(pages: List<T>, twoPage: Boolean): T = when {
        twoPage || pages.size == 1 -> pages.first()
        else -> single ?: pages.last()
    }
}

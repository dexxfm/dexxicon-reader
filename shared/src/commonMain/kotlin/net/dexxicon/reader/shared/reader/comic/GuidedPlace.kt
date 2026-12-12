package net.dexxicon.reader.shared.reader.comic

/**
 * issue #621 — where guided view is on a spread: showing it whole, or framing one of its panels.
 * A spread shows whole first, then its panels in reading order, and then the page turns; going
 * back does the same in reverse, so it lands on the previous spread's last panel ([last]).
 *
 * [panel] is the panel last framed (-1 before the first). It is kept while the spread shows
 * [whole] again — after a double-tap or a pinch — so stepping carries on from there.
 */
data class GuidedPlace(val panel: Int, val whole: Boolean) {
    /** The panel framed now, or -1 while the whole spread shows. */
    val framed: Int get() = if (whole) -1 else panel

    /** The same place with the whole spread showing. */
    fun zoomedOut(): GuidedPlace = copy(whole = true)

    /** The next step on a spread with [count] panels, or null when the page turns. */
    fun next(count: Int): GuidedPlace? = if (panel + 1 < count) at(panel + 1) else null

    /** The step before, or null when the page turns back. */
    fun previous(): GuidedPlace? = when {
        panel < 0 -> null
        whole -> at(panel)
        panel == 0 -> Start
        else -> at(panel - 1)
    }

    companion object {
        /** The whole spread, before its first panel. */
        val Start = GuidedPlace(panel = -1, whole = true)

        fun at(panel: Int) = GuidedPlace(panel, whole = false)

        /** Where going back arrives: the last of [count] panels, or the whole spread if it has none. */
        fun last(count: Int): GuidedPlace = if (count > 0) at(count - 1) else Start
    }
}

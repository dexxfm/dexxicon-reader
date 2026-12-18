package net.dexxicon.reader.feature.reader.epub

import kotlinx.coroutines.CancellationException
import net.dexxicon.reader.core.common.Logger
import net.dexxicon.reader.shared.reader.SpreadLayoutAnchor
import net.dexxicon.reader.shared.reader.epub.EpubTextAnchor
import net.dexxicon.reader.shared.reader.epub.epubColumnAnchorsScript
import net.dexxicon.reader.shared.reader.epub.parseEpubColumnAnchors
import org.readium.r2.navigator.epub.EpubNavigatorFragment
import org.readium.r2.shared.ExperimentalReadiumApi
import org.readium.r2.shared.publication.Locator
import org.readium.r2.shared.publication.Publication
import org.readium.r2.shared.publication.indexOfFirstWithHref
import org.readium.r2.shared.util.Url

/** issue #809 — how long a page is left to settle before what's on it is read. */
internal const val SPREAD_MEASURE_DELAY_MS = 350L

/**
 * issue #809 — the reading-order indexes Readium Kotlin shows together in a fixed-layout spread
 * holding [index]: the first page alone (the cover), then 1+2, 3+4, …, and an odd last page alone.
 */
internal fun fxlSpreadIndexes(index: Int, count: Int): List<Int> = when {
    index <= 0 || count <= 1 -> listOf(index.coerceAtLeast(0))
    index % 2 == 1 -> if (index + 1 < count) listOf(index, index + 1) else listOf(index)
    else -> listOf(index - 1, index)
}

/**
 * issue #809 — keeps the right page on screen when the layout goes between one and two pages
 * (turning the device, folding, resizing the window). Readium keeps its own position, which is
 * the first page of a spread, so two pages becoming one showed the earlier page. This measures
 * what's on screen after every turn, and picks the page to show with [SpreadLayoutAnchor].
 *
 * Flowing text: the words at the top of each page on screen ([epubColumnAnchorsScript]),
 * which Readium finds again after the chapter has reflowed. Fixed layout: the spread's pages.
 */
@OptIn(ExperimentalReadiumApi::class)
internal class EpubSpreadKeeper(private val publication: Publication, private val fixedLayout: Boolean) {
    private val words = SpreadLayoutAnchor<EpubTextAnchor>()
    private val pages = SpreadLayoutAnchor<Int>()
    private var spread: Boolean? = null
    private var shownWords: Pair<Url, List<EpubTextAnchor>>? = null
    private var shownPages: List<Int>? = null
    // Where a change of layout goes, until it has been there (a newer change can cut it short).
    private var pending: Locator? = null

    /** A change of layout is under way: what's on screen isn't measured meanwhile. */
    var changing = false

    /**
     * The layout is about to show two pages ([toSpread]) or one. Returns where to go once it has,
     * or null to stay where Readium is (no change in the number of pages, or nothing measured).
     */
    fun target(toSpread: Boolean, current: Locator): Locator? {
        val from = spread
        spread = toSpread
        if (from != null && from != toSpread) pending = keep(toSpread, current)
        return pending
    }

    private fun keep(toSpread: Boolean, current: Locator): Locator? {
        if (fixedLayout) {
            val shown = shownPages ?: return null
            val link = publication.readingOrder.getOrNull(pages.toKeep(shown, toSpread)) ?: return null
            return publication.locatorFromLink(link)
        }
        val (href, shown) = shownWords ?: return null
        // A different chapter since: Readium's own position is all there is.
        if (href != current.href) return null
        val keep = words.toKeep(shown, toSpread)
        return current.copy(
            locations = current.locations.copy(otherLocations = current.locations.otherLocations - "cssSelector"),
            text = Locator.Text(before = keep.before, highlight = keep.highlight),
        )
    }

    /**
     * Notes what's on screen: [byLayout] right after a change of layout, otherwise after a turn
     * (skipped while a change of layout is under way). The same page as before isn't a turn.
     */
    suspend fun measure(nav: EpubNavigatorFragment, byLayout: Boolean) {
        if (!byLayout && changing) return
        if (byLayout) pending = null
        val twoPages = spread ?: return
        val locator = nav.currentLocator.value
        if (fixedLayout) {
            val index = publication.readingOrder.indexOfFirstWithHref(locator.href) ?: return
            val shown = if (twoPages) fxlSpreadIndexes(index, publication.readingOrder.size) else listOf(index)
            val samePage = shown == shownPages
            shownPages = shown
            pages.arrived(shown, byLayout || samePage)
            return
        }
        val raw = try {
            nav.evaluateJavascript(epubColumnAnchorsScript())
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Logger.w("EpubReader", "Could not read the pages on screen: ${e.message}")
            null
        }
        val shown = parseEpubColumnAnchors(raw)
        if (shown.isEmpty()) return
        val samePage = shownWords?.let { (href, before) -> href == locator.href && before.first() == shown.first() } == true
        shownWords = locator.href to shown
        words.arrived(shown, byLayout || samePage)
    }
}

package net.dexxicon.reader.shared.reader

import androidx.compose.ui.graphics.Color
import net.dexxicon.reader.core.datastore.ReaderBarItem
import net.dexxicon.reader.core.datastore.ReaderBarLocation
import net.dexxicon.reader.core.datastore.ReaderBarSelection
import net.dexxicon.reader.core.datastore.ReaderDisplayPreferences
import net.dexxicon.reader.shared.reader.ReaderChrome.ShownBars
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** issue #686 — what a tap in the middle of the page shows and hides. */
class ReaderChromeTest {
    private val header = ReaderBarSelection(ReaderBarItem.BOOK_TITLE, ReaderBarLocation.TOP_CENTER)
    private val footer = ReaderBarSelection(ReaderBarItem.BOOK_PAGE, ReaderBarLocation.BOTTOM_RIGHT)

    @Test
    fun `the status bar hides with the controls and comes back with them`() {
        assertFalse(ReaderChrome.systemBarsHidden(controlsVisible = true))
        assertTrue(ReaderChrome.systemBarsHidden(controlsVisible = false))
    }

    @Test
    fun `the bars hide with the controls unless always shown`() {
        assertTrue(ReaderChrome.barsVisible(controlsVisible = true, alwaysShowBars = false))
        assertFalse(ReaderChrome.barsVisible(controlsVisible = false, alwaysShowBars = false))
        assertTrue(ReaderChrome.barsVisible(controlsVisible = true, alwaysShowBars = true))
        assertTrue(ReaderChrome.barsVisible(controlsVisible = false, alwaysShowBars = true))
    }

    @Test
    fun `always show is off until chosen`() {
        assertFalse(ReaderDisplayPreferences().alwaysShowBars)
    }

    @Test
    fun `a bar takes space only when shown and something is placed in it`() {
        assertEquals(ShownBars(header = true, footer = true), ReaderChrome.shownBars(listOf(header, footer), visible = true))
        assertEquals(ShownBars(header = false, footer = true), ReaderChrome.shownBars(listOf(footer), visible = true))
        assertEquals(ShownBars(header = true, footer = false), ReaderChrome.shownBars(listOf(header), visible = true))
        assertEquals(ShownBars(header = false, footer = false), ReaderChrome.shownBars(listOf(header, footer), visible = false))
        assertEquals(ShownBars(header = false, footer = false), ReaderChrome.shownBars(emptyList(), visible = true))
    }

    @Test
    fun barsMoveOnlyAsFarAsTheSystemBarsReachPastThem() {
        // issue #940 — hidden, shown, and a cutout taller than the status bar.
        assertEquals(0, clearOf(system = 0, safe = 0))
        assertEquals(80, clearOf(system = 80, safe = 0))
        assertEquals(10, clearOf(system = 60, safe = 50))
        assertEquals(0, clearOf(system = 40, safe = 50))
    }

    @Test
    fun barTextIsLighterThanTheBooksExceptOnEink() {
        assertEquals(Color.Black, readerBarColor(Color.Black, eink = true))
        assertEquals(0.7f, readerBarColor(Color.Black, eink = false).alpha, absoluteTolerance = 0.01f)
    }

    @Test
    fun aBookOnPeekShowsTheFooterAlwaysToSaySo() {
        // issue #822 — with the controls hidden, and with nothing placed in the footer.
        assertEquals(ShownBars(header = false, footer = true), ReaderChrome.shownBars(listOf(header, footer), visible = false, peekFooter = true))
        assertEquals(ShownBars(header = true, footer = true), ReaderChrome.shownBars(listOf(header), visible = true, peekFooter = true))
        // The EPUB layer over the page leaves the footer to the one under it.
        assertEquals(ShownBars(header = true, footer = false), ReaderChrome.shownBars(listOf(header, footer), visible = true, peekFooter = true, footer = false))
    }

    @Test
    fun theFooterSaysPeekingBeforeWhatItShows() {
        assertEquals("Peeking", peekingBarLabel(""))
        assertEquals("Peeking · Chapter 3 · page 112", peekingBarLabel("Chapter 3 · page 112"))
    }

    @Test
    fun `shown bars keep clear of the status bar themselves while hidden ones leave it to the page`() {
        assertTrue(ReaderChrome.barsPadSafeArea(ShownBars(header = true, footer = false)))
        assertTrue(ReaderChrome.barsPadSafeArea(ShownBars(header = false, footer = true)))
        assertFalse(ReaderChrome.barsPadSafeArea(ShownBars(header = false, footer = false)))
    }

    @Test
    fun `a middle tap and a second one go from everything shown to everything hidden and back`() {
        val prefs = ReaderDisplayPreferences(barItems = listOf(header, footer))
        var controls = true
        fun state() = Triple(
            controls,
            ReaderChrome.systemBarsHidden(controls),
            ReaderChrome.shownBars(prefs.barItems, ReaderChrome.barsVisible(controls, prefs.alwaysShowBars)),
        )
        assertEquals(Triple(true, false, ShownBars(header = true, footer = true)), state())
        controls = !controls
        assertEquals(Triple(false, true, ShownBars(header = false, footer = false)), state())
        controls = !controls
        assertEquals(Triple(true, false, ShownBars(header = true, footer = true)), state())
    }
}

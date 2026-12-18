package net.dexxicon.reader.shared.reader.pdf

import net.dexxicon.reader.core.datastore.ReaderDisplayPreferences
import net.dexxicon.reader.core.datastore.ReaderFitMode
import net.dexxicon.reader.core.datastore.ReaderScrollMode
import net.dexxicon.reader.core.datastore.ReaderTheme
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** issue #823 */
class PdfLayoutGateTest {
    private val paged = ReaderDisplayPreferences()
    private val scrolling = ReaderDisplayPreferences(scrollMode = ReaderScrollMode.SCROLL)

    @Test
    fun settingsWhileAPageShowsAreHandedOverAtOnce() {
        val gate = PdfLayoutGate()
        assertEquals(PdfLayout(fitWidth = false, scroll = false), gate.offer(paged, showing = true))
    }

    @Test
    fun settingsBeforeAPageShowsWaitForOne() {
        // The reader's settings arrive while Readium is still opening the PDF at its saved page.
        val gate = PdfLayoutGate()
        assertNull(gate.offer(paged, showing = false))
        assertTrue(gate.holding)
        assertEquals(PdfLayout(fitWidth = false, scroll = false), gate.showing())
        assertFalse(gate.holding)
        assertNull(gate.showing())
    }

    @Test
    fun onlyTheLatestOfSeveralWaitingSettingsIsHandedOver() {
        // The placeholder settings, then the saved ones, both before the first page shows.
        val gate = PdfLayoutGate()
        assertNull(gate.offer(paged, showing = false))
        assertNull(gate.offer(scrolling, showing = false))
        assertEquals(PdfLayout(fitWidth = false, scroll = true), gate.showing())
        assertNull(gate.showing())
    }

    @Test
    fun theSameLayoutIsNotHandedOverTwice() {
        // Settings that differ only in things a PDF's layout doesn't use (a theme, tap to turn).
        val gate = PdfLayoutGate()
        assertEquals(PdfLayout(fitWidth = false, scroll = false), gate.offer(paged, showing = true))
        assertNull(gate.offer(paged.copy(tapNavigation = !paged.tapNavigation, theme = ReaderTheme.entries.last()), showing = true))
        assertNull(gate.offer(paged, showing = false))
        assertFalse(gate.holding)
    }

    @Test
    fun goingBackToTheLayoutGivenDropsOneWaiting() {
        val gate = PdfLayoutGate()
        gate.offer(paged, showing = true)
        assertNull(gate.offer(scrolling, showing = false))
        assertNull(gate.offer(paged, showing = false))
        assertNull(gate.showing())
    }

    @Test
    fun aNewLayoutWhileAPageShowsReplacesOneWaiting() {
        val gate = PdfLayoutGate()
        assertNull(gate.offer(scrolling, showing = false))
        val width = paged.copy(pdfFitMode = ReaderFitMode.PAGE_WIDTH)
        assertEquals(PdfLayout(fitWidth = true, scroll = false), gate.offer(width, showing = true))
        assertNull(gate.showing())
    }

    @Test
    fun onlyPageWidthFitsTheWidth() {
        ReaderFitMode.entries.forEach { mode ->
            val layout = PdfLayoutGate.layoutOf(paged.copy(pdfFitMode = mode))
            assertEquals(mode == ReaderFitMode.PAGE_WIDTH, layout.fitWidth, "$mode")
        }
    }
}

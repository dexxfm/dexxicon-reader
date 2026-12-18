package net.dexxicon.reader.shared.reader.pdf

import net.dexxicon.reader.core.datastore.ReaderDisplayPreferences
import net.dexxicon.reader.core.datastore.ReaderFitMode

/** issue #823 — what the reader's settings come to for a PDF's layout (iOS: Readium's PDFPreferences). */
data class PdfLayout(val fitWidth: Boolean, val scroll: Boolean)

/**
 * issue #823 — Readium's iOS PDF navigator lays the PDF out again for new settings at the page it
 * shows when they come. While it is still opening the book, or laying it out for earlier settings,
 * it shows none, and starts again from page 1: the reader's settings, which arrive as it opens,
 * sent a PDF opened at its saved page back to page 1. So a layout that comes while no page shows
 * waits, and is handed over once one does; and one the navigator already has isn't handed over
 * again (each one lays the PDF out afresh).
 */
class PdfLayoutGate {
    private var given: PdfLayout? = null
    private var held: PdfLayout? = null

    /** A layout is waiting for the navigator to show a page. */
    val holding: Boolean get() = held != null

    /**
     * The reader's settings are now [preferences]; [showing] when the navigator shows a page.
     * Returns the layout to hand over now, if any.
     */
    fun offer(preferences: ReaderDisplayPreferences, showing: Boolean): PdfLayout? {
        val layout = layoutOf(preferences)
        if (!showing) {
            held = layout.takeIf { it != given }
            return null
        }
        held = null
        return give(layout)
    }

    /** The navigator shows a page again. Returns a layout that waited for it, to hand over now. */
    fun showing(): PdfLayout? {
        val layout = held ?: return null
        held = null
        return give(layout)
    }

    private fun give(layout: PdfLayout): PdfLayout? {
        if (layout == given) return null
        given = layout
        return layout
    }

    companion object {
        fun layoutOf(preferences: ReaderDisplayPreferences) = PdfLayout(
            fitWidth = preferences.pdfFitMode == ReaderFitMode.PAGE_WIDTH,
            scroll = preferences.scroll,
        )
    }
}

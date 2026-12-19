package net.dexxicon.reader.shared.reader

import net.dexxicon.reader.core.datastore.ReaderBarLocation
import net.dexxicon.reader.core.datastore.ReaderBarSelection

/**
 * issue #686 — what a tap in the middle of the page shows and hides, in every reader. The
 * reader's controls and the status bar (and Android's navigation bar) go together; the header
 * and footer bars go with them unless "Always show header/footer" is on. A second tap brings
 * everything back. There is no separate fullscreen button any more.
 */
object ReaderChrome {
    /** Whether the system bars are hidden: whenever the controls are. */
    fun systemBarsHidden(controlsVisible: Boolean): Boolean = !controlsVisible

    /** Whether the header and footer bars are on screen. */
    fun barsVisible(controlsVisible: Boolean, alwaysShowBars: Boolean): Boolean = controlsVisible || alwaysShowBars

    /**
     * Which of the two bars take space: the header, the footer. Neither while the bars are hidden.
     *
     * issue #822 — while the book is on Peek, [peekFooter] shows the footer always, even with no
     * items in it and the controls hidden: it says "Peeking". [footer] off leaves the footer out
     * (the EPUB reader's bars over the page, while the footer under it says so).
     */
    fun shownBars(
        selections: List<ReaderBarSelection>,
        visible: Boolean,
        peekFooter: Boolean = false,
        footer: Boolean = true,
    ): ShownBars = ShownBars(
        header = visible && selections.any { it.location in HEADER_LOCATIONS },
        footer = footer && (peekFooter || (visible && selections.any { it.location in FOOTER_LOCATIONS })),
    )

    /**
     * Whether the bars keep the page clear of the status bar, notch and home indicator: when
     * either one shows. They then use up that space, so the toolbar inside doesn't add it a
     * second time (the gap under the header that a hidden status bar used to leave). With no
     * bars on screen, the reader's own layout keeps clear of them.
     */
    fun barsPadSafeArea(shown: ShownBars): Boolean = shown.header || shown.footer

    data class ShownBars(val header: Boolean, val footer: Boolean)

    internal val HEADER_LOCATIONS =
        listOf(ReaderBarLocation.TOP_LEFT, ReaderBarLocation.TOP_CENTER, ReaderBarLocation.TOP_RIGHT)
    internal val FOOTER_LOCATIONS =
        listOf(ReaderBarLocation.BOTTOM_LEFT, ReaderBarLocation.BOTTOM_CENTER, ReaderBarLocation.BOTTOM_RIGHT)
}

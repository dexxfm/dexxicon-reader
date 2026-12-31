package net.dexxicon.reader.shared.reader

import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.runtime.Composable

/**
 * issue #699 — screen insets that stay the same while a middle tap shows and hides the status
 * bar, so the book's page keeps its size (a page that changes height is split up again, and the
 * reader lands on other text).
 */
internal class SteadyInsets(
    /** What the page keeps clear of with everything hidden: notches and cutouts. */
    val hidden: WindowInsets,
    /**
     * What "Always show header/footer" keeps clear of, and so what the page gives up. On iOS the
     * status bar too, shown or not. On Android (issue #940) only cutouts: the bars rest at the
     * screen's edge and move over the page while the system bars show.
     */
    val shown: WindowInsets,
    /** Space an EPUB's page leaves empty under its text by itself, besides its margin, in px. */
    val underText: Int = 0,
)

@Composable
internal expect fun rememberSteadyInsets(): SteadyInsets

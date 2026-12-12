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
    /** What "Always show header/footer" keeps clear of: the system bars too, shown or not. */
    val shown: WindowInsets,
)

@Composable
internal expect fun rememberSteadyInsets(): SteadyInsets

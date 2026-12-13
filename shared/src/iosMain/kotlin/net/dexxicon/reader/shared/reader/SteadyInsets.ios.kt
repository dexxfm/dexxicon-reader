package net.dexxicon.reader.shared.reader

import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.union
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.dp

/**
 * iOS takes the status bar out of the safe area when it's hidden, except where a notch or the
 * Dynamic Island keeps it: those are at least [NOTCH_MIN] tall, a plain status bar (iPad, iPhone
 * SE) is shorter.
 */
@Composable
internal actual fun rememberSteadyInsets(): SteadyInsets {
    val density = LocalDensity.current
    val safe = WindowInsets.safeDrawing
    val top = safe.getTop(density)
    val window = LocalWindowInfo.current.containerSize
    // The reader opens with the status bar showing, so the tallest top seen includes it.
    val tallest = remember(window) { intArrayOf(0) }
    tallest[0] = maxOf(tallest[0], top)
    val notch = if (top >= with(density) { NOTCH_MIN.roundToPx() }) top else 0
    return SteadyInsets(
        hidden = safe.only(WindowInsetsSides.Horizontal).union(WindowInsets(top = notch)),
        shown = safe.union(WindowInsets(top = tallest[0])),
        // `navigatorContentInset` in EpubReaderViewController keeps the home indicator's space free.
        underText = safe.getBottom(density),
    )
}

private val NOTCH_MIN = 40.dp

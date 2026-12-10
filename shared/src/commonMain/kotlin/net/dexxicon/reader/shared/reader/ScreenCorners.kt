package net.dexxicon.reader.shared.reader

import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.sqrt

/** The radius of each rounded screen corner; zero for a square one. */
internal data class ScreenCorners(
    val topLeft: Dp = 0.dp,
    val topRight: Dp = 0.dp,
    val bottomLeft: Dp = 0.dp,
    val bottomRight: Dp = 0.dp,
) {
    companion object {
        val None = ScreenCorners()
    }
}

@Composable
internal expect fun rememberScreenCorners(): ScreenCorners

/**
 * How far in from the screen's side a corner of [radius] cuts at [edgeDistance] from the
 * screen's top or bottom edge: text starting that far in stays on the screen.
 */
internal fun cornerInset(radius: Dp, edgeDistance: Dp): Dp {
    if (radius <= 0.dp || edgeDistance >= radius) return 0.dp
    val rise = (radius - edgeDistance).value
    val r = radius.value
    return (r - sqrt(r * r - rise * rise)).dp
}

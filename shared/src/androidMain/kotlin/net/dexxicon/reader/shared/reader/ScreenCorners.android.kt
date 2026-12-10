package net.dexxicon.reader.shared.reader

import android.os.Build
import android.view.RoundedCorner
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp

@Composable
internal actual fun rememberScreenCorners(): ScreenCorners {
    val view = LocalView.current
    val density = LocalDensity.current
    // Turning the device swaps which corner is which.
    val configuration = LocalConfiguration.current
    return remember(view, density, configuration) {
        val insets = if (Build.VERSION.SDK_INT >= 31) view.rootWindowInsets else null
        if (insets == null) {
            ScreenCorners.None
        } else {
            fun radius(position: Int) = ((insets.getRoundedCorner(position)?.radius ?: 0) / density.density).dp
            ScreenCorners(
                topLeft = radius(RoundedCorner.POSITION_TOP_LEFT),
                topRight = radius(RoundedCorner.POSITION_TOP_RIGHT),
                bottomLeft = radius(RoundedCorner.POSITION_BOTTOM_LEFT),
                bottomRight = radius(RoundedCorner.POSITION_BOTTOM_RIGHT),
            )
        }
    }
}

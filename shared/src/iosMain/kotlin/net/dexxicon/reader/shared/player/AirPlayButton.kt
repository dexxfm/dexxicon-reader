package net.dexxicon.reader.shared.player

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.UIKitInteropInteractionMode
import androidx.compose.ui.viewinterop.UIKitInteropProperties
import androidx.compose.ui.viewinterop.UIKitView
import platform.AVKit.AVRoutePickerView
import platform.UIKit.UIColor

/**
 * issue #469 — the audio output picker on iOS: Apple's own AirPlay route picker, which lists
 * AirPlay speakers and TVs, Bluetooth and the built-in speaker, and hands playback over itself
 * (AVPlayer follows the route, so nothing else is needed). It was the player's native button
 * before the player moved to shared Compose (#184) and was lost then; it now rides in the
 * player's tools pill like Android's Cast and output buttons.
 *
 * The native view sits over the Compose content with a clear background, so the pill drawn
 * behind it shows through; its glyph takes [tint] (the tools' colour), and the accent while
 * playback is going out to another device.
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
internal fun AirPlayButton(
    modifier: Modifier = Modifier,
    size: Dp = 48.dp,
    tint: Color = LocalContentColor.current,
) {
    val active = MaterialTheme.colorScheme.primary
    UIKitView(
        factory = {
            AVRoutePickerView().apply {
                backgroundColor = UIColor.clearColor
                prioritizesVideoDevices = false
            }
        },
        modifier = modifier.size(size),
        update = { picker ->
            picker.tintColor = tint.toUIColor()
            picker.activeTintColor = active.toUIColor()
        },
        properties = UIKitInteropProperties(
            interactionMode = UIKitInteropInteractionMode.NonCooperative,
            isNativeAccessibilityEnabled = true,
            placedAsOverlay = true,
        ),
    )
}

/** [AirPlayButton] as one of the iPhone Duo's round side-column buttons (#343), the same fill and tint. */
@Composable
internal fun SideColumnAirPlayButton() {
    Box(
        Modifier
            .size(46.dp)
            .clip(CircleShape)
            .background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f)),
        contentAlignment = Alignment.Center,
    ) {
        AirPlayButton(size = 46.dp, tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

private fun Color.toUIColor(): UIColor =
    UIColor.colorWithRed(red.toDouble(), green.toDouble(), blue.toDouble(), alpha.toDouble())

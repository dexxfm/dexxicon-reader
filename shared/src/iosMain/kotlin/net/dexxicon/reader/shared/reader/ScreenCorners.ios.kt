package net.dexxicon.reader.shared.reader

import androidx.compose.runtime.Composable

// UIKit has no public API for the display's corner radius.
@Composable
internal actual fun rememberScreenCorners(): ScreenCorners = ScreenCorners.None

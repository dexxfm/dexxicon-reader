package net.dexxicon.reader.shared.reader

import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.runtime.Composable

@Composable
internal actual fun rememberSteadyInsets(): SteadyInsets = SteadyInsets(
    hidden = WindowInsets.displayCutout,
    shown = WindowInsets.displayCutout,
)

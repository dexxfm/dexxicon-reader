package net.dexxicon.reader.shared.reader

import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.systemBarsIgnoringVisibility
import androidx.compose.foundation.layout.union
import androidx.compose.runtime.Composable

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal actual fun rememberSteadyInsets(): SteadyInsets = SteadyInsets(
    hidden = WindowInsets.displayCutout,
    shown = WindowInsets.systemBarsIgnoringVisibility.union(WindowInsets.displayCutout),
)

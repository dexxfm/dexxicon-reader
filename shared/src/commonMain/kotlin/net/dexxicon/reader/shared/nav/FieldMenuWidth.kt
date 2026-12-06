package net.dexxicon.reader.shared.nav

import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp

/**
 * issue #576 — a dropdown field's menu as wide as the field it opens from: [field] goes on the
 * field, [menu] on its DropdownMenu.
 */
@Stable
class FieldMenuWidth internal constructor(private val density: Density) {
    private var width by mutableStateOf(0.dp)

    val field: Modifier = Modifier.onSizeChanged { width = with(density) { it.width.toDp() } }

    val menu: Modifier get() = if (width > 0.dp) Modifier.width(width) else Modifier
}

@Composable
fun rememberFieldMenuWidth(): FieldMenuWidth {
    val density = LocalDensity.current
    return remember(density) { FieldMenuWidth(density) }
}

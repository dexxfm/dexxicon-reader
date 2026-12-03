package net.dexxicon.reader.core.designsystem.component

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.contentColorFor
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.unit.dp

/** The track drawn behind the tools: the height of the Back pill and the option bars (#481). */
private val TrackHeight = 38.dp
private val TrackPadding = 4.dp

/**
 * issue #496 — the height of a top bar that holds the Back and tools pills: their 48dp tap rows
 * and no more, rather than Material's 64dp, so the pills sit close under the status bar.
 */
val PillTopBarHeight = 48.dp

/**
 * issue #488 — a top bar's tools in one pill, the same grey as the [BackPill] beside it, so the
 * bar reads as two pills rather than a filled Back and loose icons. The track is drawn 38dp tall
 * inside a 48dp row, so the [androidx.compose.material3.IconButton]s it holds keep their full
 * tap area. Their icons take the same colour as Back's label. Nothing is drawn while it holds
 * nothing.
 */
@Composable
fun ToolPill(modifier: Modifier = Modifier, content: @Composable RowScope.() -> Unit) {
    val track = MaterialTheme.colorScheme.surfaceVariant
    CompositionLocalProvider(LocalContentColor provides contentColorFor(track)) {
        Row(
            modifier
                .height(48.dp)
                .drawBehind {
                    if (size.width <= (TrackPadding * 2).toPx()) return@drawBehind
                    val height = TrackHeight.toPx()
                    drawRoundRect(
                        color = track,
                        topLeft = Offset(0f, (size.height - height) / 2),
                        size = Size(size.width, height),
                        cornerRadius = CornerRadius(height / 2),
                    )
                }
                .padding(horizontal = TrackPadding),
            verticalAlignment = Alignment.CenterVertically,
            content = content,
        )
    }
}

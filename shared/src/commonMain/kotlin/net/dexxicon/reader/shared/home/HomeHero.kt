package net.dexxicon.reader.shared.home

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.layout
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import net.dexxicon.reader.core.designsystem.theme.CoverShapeMedium
import net.dexxicon.reader.core.designsystem.theme.CoverTint
import net.dexxicon.reader.core.designsystem.theme.Pill
import net.dexxicon.reader.core.designsystem.theme.rememberCoverTint
import net.dexxicon.reader.core.model.ContentFormat

/** Below this width the artwork fills the panel; above it the cover stands beside the text. */
private val WIDE_HERO = 600.dp

/**
 * issue #395 — Home's opening panel: the book the user is in the middle of, large, with a way
 * straight back into it. On a phone its cover runs edge to edge and fades into the page; on a
 * wide screen the whole cover stands on a field of its own colour.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun HomeHero(
    entry: ContinueItem,
    /** The grid's side padding, which the phone panel reaches across. */
    gridPadding: Dp,
    onResume: () -> Unit,
    onDetails: () -> Unit,
    onLongClick: () -> Unit,
) {
    val percent = (entry.percent * 100).toInt()
    val verb = if (entry.format == ContentFormat.AUDIOBOOK) "listened" else "read"
    val tint = rememberCoverTint(entry.coverUrl)
    val field = tint?.field ?: CoverTint(0f, 0f).field
    val description = "${entry.title}, $percent% $verb"
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val wide = maxWidth >= WIDE_HERO
        val open = Modifier
            .combinedClickable(onClick = onResume, onLongClick = onLongClick)
            .semantics { contentDescription = description }
        if (wide) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .height(300.dp)
                    .clip(RoundedCornerShape(28.dp))
                    .background(field)
                    .then(open),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(
                    Modifier.weight(1f).fillMaxHeight().padding(28.dp),
                    verticalArrangement = Arrangement.Bottom,
                ) {
                    HeroText(entry, "$percent% $verb", Color.White, Color.White.copy(alpha = 0.85f))
                    HeroActions(
                        entry,
                        onResume,
                        onDetails,
                        main = ButtonDefaults.buttonColors(containerColor = Color.White, contentColor = field),
                        quiet = ButtonDefaults.buttonColors(
                            containerColor = Color.Black.copy(alpha = 0.35f),
                            contentColor = Color.White,
                        ),
                        track = Color.Black.copy(alpha = 0.4f),
                        bar = Color.White,
                    )
                }
                AsyncImage(
                    model = entry.coverUrl,
                    contentDescription = null,
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.fillMaxHeight().width(260.dp).padding(vertical = 24.dp)
                        .padding(end = 28.dp).clip(CoverShapeMedium),
                )
            }
        } else {
            val ground = MaterialTheme.colorScheme.background
            Box(Modifier.reachAcross(gridPadding).height(400.dp).background(field).then(open)) {
                AsyncImage(
                    model = entry.coverUrl,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    alignment = Alignment.TopCenter,
                    modifier = Modifier.fillMaxSize(),
                )
                // The words stand on the page's own colour, whatever the artwork behind them.
                Box(
                    Modifier.fillMaxSize().background(
                        Brush.verticalGradient(
                            0.30f to ground.copy(alpha = 0f),
                            0.54f to ground.copy(alpha = 0.92f),
                            0.64f to ground,
                        ),
                    ),
                )
                Column(Modifier.align(Alignment.BottomStart).fillMaxWidth().padding(horizontal = 20.dp)) {
                    val scheme = MaterialTheme.colorScheme
                    HeroText(entry, "$percent% $verb", scheme.onBackground, scheme.onSurfaceVariant)
                    HeroActions(
                        entry,
                        onResume,
                        onDetails,
                        main = ButtonDefaults.buttonColors(
                            containerColor = scheme.onBackground,
                            contentColor = scheme.background,
                        ),
                        quiet = ButtonDefaults.buttonColors(
                            containerColor = scheme.surfaceContainerHighest,
                            contentColor = scheme.onSurface,
                        ),
                        track = scheme.surfaceContainerHighest,
                        bar = scheme.primary,
                    )
                }
            }
        }
    }
}

/** Draws wider than the cell by [padding] on each side. */
private fun Modifier.reachAcross(padding: Dp): Modifier = layout { measurable, constraints ->
    val extra = padding.roundToPx()
    val width = constraints.maxWidth + extra * 2
    val placeable = measurable.measure(constraints.copy(minWidth = width, maxWidth = width))
    layout(constraints.maxWidth, placeable.height) { placeable.place(-extra, 0) }
}

@Composable
private fun HeroText(entry: ContinueItem, state: String, title: Color, detail: Color) {
    // The panel announces the book once, as a whole.
    Column(Modifier.clearAndSetSemantics {}) {
        Text(
            entry.title,
            style = MaterialTheme.typography.headlineLarge,
            color = title,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            listOfNotNull(entry.author?.takeIf { it.isNotBlank() }, state).joinToString(" · "),
            style = MaterialTheme.typography.bodyMedium,
            color = detail,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun HeroActions(
    entry: ContinueItem,
    onResume: () -> Unit,
    onDetails: () -> Unit,
    main: androidx.compose.material3.ButtonColors,
    quiet: androidx.compose.material3.ButtonColors,
    track: Color,
    bar: Color,
) {
    Column(Modifier.widthIn(max = 460.dp)) {
        Spacer(Modifier.height(10.dp))
        LinearProgressIndicator(
            progress = { entry.percent.coerceIn(0f, 1f) },
            color = bar,
            trackColor = track,
            drawStopIndicator = {},
            modifier = Modifier.fillMaxWidth().height(4.dp).clearAndSetSemantics {},
        )
        Spacer(Modifier.height(12.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Button(onResume, shape = Pill, colors = main, modifier = Modifier.weight(1f).heightIn(min = 52.dp)) {
                Icon(Icons.Filled.PlayArrow, contentDescription = null)
                Spacer(Modifier.width(8.dp))
                Text("Resume", style = MaterialTheme.typography.titleMedium)
            }
            Button(onDetails, shape = Pill, colors = quiet, modifier = Modifier.heightIn(min = 52.dp)) {
                Text("Details", style = MaterialTheme.typography.titleMedium)
            }
        }
    }
}

package net.dexxicon.reader.core.designsystem.component

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import net.dexxicon.reader.core.designsystem.theme.LocalDarkTheme
import net.dexxicon.reader.core.designsystem.theme.LocalEink
import net.dexxicon.reader.core.designsystem.theme.EinkOutlineWidth
import net.dexxicon.reader.core.designsystem.theme.Mint
import net.dexxicon.reader.core.designsystem.theme.Pill
import net.dexxicon.reader.core.designsystem.theme.Teal900

/** Each option's tap area: the platform minimum, taller than the pill drawn inside it. */
private val TapHeight = 48.dp

/** issue #481 — the pill drawn for an option, about 12% thinner than the 44dp first drawn. */
private val PillHeight = 38.dp

/** The track sits 1dp inside the tap area, so it shows 4dp of itself around each pill. */
private val TrackInset = 1.dp
private val HalfGap = 2.dp

/** Space either side of an option's label inside its pill; tighter when that lets them all fit. */
private val PillPadding = 14.dp
private val TightPillPadding = 10.dp

/**
 * issues #477 and #481 — one setting's choices as a single track, the chosen one filled with
 * the app's teal and ticked, so it stands out in both themes (a FilterChip's chosen colour was
 * the same as the card behind it: 1.0:1 in dark). The options share the width when they fit
 * (with tighter padding in their pills if that's what it takes: five EPUB margin presets on an
 * iPhone), and the track scrolls sideways when they don't (seven playback speeds on a phone).
 */
@Composable
fun <T> ChoiceRow(
    options: List<T>,
    selected: T?,
    label: (T) -> String,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier,
    enabled: (T) -> Boolean = { true },
) {
    val dark = LocalDarkTheme.current
    // issue #613 — E-ink: an outlined track, the chosen option filled black.
    val eink = LocalEink.current
    val track = MaterialTheme.colorScheme.surfaceVariant
    val chosen = when {
        eink -> Color.Black
        dark -> Mint
        else -> Teal900
    }
    val onChosen = if (dark && !eink) Teal900 else Color.White
    val text = MaterialTheme.colorScheme.onSurface
    // Clipped to the pill, so a track that scrolls still ends round at the edge it runs under.
    BoxWithConstraints(modifier.fillMaxWidth().clip(Pill)) {
        val available = constraints.maxWidth
        Layout(
            modifier = Modifier
                .horizontalScroll(rememberScrollState())
                .selectableGroup()
                .drawBehind {
                    val inset = TrackInset.toPx()
                    val height = size.height - inset * 2
                    drawRoundRect(
                        color = track,
                        topLeft = Offset(0f, inset),
                        size = Size(size.width, height),
                        cornerRadius = CornerRadius(height / 2),
                    )
                    if (eink) {
                        val stroke = EinkOutlineWidth.toPx()
                        drawRoundRect(
                            color = Color.Black,
                            topLeft = Offset(stroke / 2, inset + stroke / 2),
                            size = Size(size.width - stroke, height - stroke),
                            cornerRadius = CornerRadius((height - stroke) / 2),
                            style = Stroke(stroke),
                        )
                    }
                }
                .padding(horizontal = HalfGap),
            content = {
                options.forEach { option ->
                    val on = option == selected
                    val canPick = enabled(option)
                    // issue #828 — on a track that scrolls, the chosen option is brought into view
                    // rather than left cut off at the edge (three tabs with counts on a narrow phone).
                    val inView = remember { BringIntoViewRequester() }
                    LaunchedEffect(on) {
                        if (on) {
                            withFrameNanos { }
                            inView.bringIntoView()
                        }
                    }
                    Box(
                        Modifier
                            .bringIntoViewRequester(inView)
                            .height(TapHeight)
                            .selectable(
                                selected = on,
                                enabled = canPick,
                                role = Role.RadioButton,
                                onClick = { onSelect(option) },
                            )
                            .padding(horizontal = HalfGap, vertical = (TapHeight - PillHeight) / 2)
                            .alpha(if (canPick) 1f else 0.38f),
                    ) {
                        Row(
                            Modifier
                                .fillMaxSize()
                                .clip(Pill)
                                .background(if (on) chosen else Color.Transparent),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
                        ) {
                            if (on) {
                                Icon(Icons.Filled.Check, contentDescription = null, tint = onChosen, modifier = Modifier.size(16.dp))
                            }
                            Text(
                                label(option),
                                style = MaterialTheme.typography.labelLarge.copy(
                                    fontWeight = if (on) FontWeight.Bold else FontWeight.SemiBold,
                                ),
                                color = if (on) onChosen else text,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            },
        ) { measurables, _ ->
            // The track's own side padding comes off what the options can share.
            val height = TapHeight.roundToPx()
            // Each option's label (and tick); the pill padding is added on top by fittedChoiceWidths.
            val content = measurables.map { it.maxIntrinsicWidth(height) }
            val widths = fittedChoiceWidths(
                content,
                available - (HalfGap * 2).roundToPx(),
                padding = (PillPadding * 2).roundToPx(),
                tightPadding = (TightPillPadding * 2).roundToPx(),
            )
            val placeables = measurables.mapIndexed { i, m -> m.measure(Constraints.fixed(widths[i], height)) }
            layout(placeables.sumOf { it.width }, height) {
                var x = 0
                placeables.forEach { it.placeRelative(x, 0); x += it.width }
            }
        }
    }
}

/**
 * The options' widths: [content] plus [padding] each, shared out by [choiceWidths]; failing that,
 * plus the smaller [tightPadding]; failing that too, their natural widths with [padding], for the
 * track to scroll.
 */
fun fittedChoiceWidths(content: List<Int>, available: Int, padding: Int, tightPadding: Int): List<Int> {
    val natural = content.map { it + padding }
    return choiceWidths(natural, available)
        ?: choiceWidths(content.map { it + tightPadding }, available)
        ?: natural
}

/**
 * The options' widths in [available]: all equal when the widest would fit that way, otherwise
 * each its [natural] width plus an equal share of what's left over. Either way the last one takes
 * any rounding remainder so they fill it exactly. Null when they don't fit at all, and the track
 * scrolls at their natural widths instead.
 */
fun choiceWidths(natural: List<Int>, available: Int): List<Int>? {
    if (natural.isEmpty()) return emptyList()
    val count = natural.size
    val equal = available / count
    val base = if (natural.max() <= equal) List(count) { 0 } else natural
    val spare = available - base.sum()
    if (spare < 0) return null
    val share = spare / count
    return base.mapIndexed { i, w -> w + share + if (i == count - 1) spare - share * count else 0 }
}

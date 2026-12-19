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
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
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
 * issue #828 — a track that never scrolls: the space either side of a label, tried widest first,
 * and the least it ever keeps (when even that doesn't fit, the labels shrink instead).
 */
private val FixedPillPaddings = listOf(14.dp, 10.dp, 6.dp, 4.dp)
private val FixedMinPadding = 4.dp
private val FixedMinFontSize = 9.sp

/**
 * issue #830 — a fixed track's own space at each end: the chosen pill at either end sits as far
 * in from the track's rounded end as from its top and bottom (4dp). Its options have no gap
 * between them (only the chosen one shows a pill), and that room goes to the labels' padding.
 */
private val FixedEndInset = HalfGap * 2

/**
 * issues #477 and #481 — one setting's choices as a single track, the chosen one filled with
 * the app's teal and ticked, so it stands out in both themes (a FilterChip's chosen colour was
 * the same as the card behind it: 1.0:1 in dark). The options share the width when they fit
 * (with tighter padding in their pills if that's what it takes: five EPUB margin presets on an
 * iPhone), and the track scrolls sideways when they don't (seven playback speeds on a phone).
 *
 * With [scrolls] off (issue #828, the reader's Chapters / Bookmarks / Highlights tabs) the track
 * never scrolls: every option stays on screen, the chosen one shown by its fill alone (no tick),
 * the padding tightens as far as [FixedMinPadding], and past that (a large system font size) the
 * labels shrink to fit on one line rather than being cut short. The options keep their selected
 * state for screen readers either way.
 *
 * issue #822 — the Track / Peek switch: each option can have an [icon] before its label (in place
 * of the tick), [wrap] makes the track only as wide as its options (beside a button, not across the
 * screen), and [colors] change the track's and the chosen pill's colours (a tonal pill on a switch
 * floating over the page).
 */
@Composable
fun <T> ChoiceRow(
    options: List<T>,
    selected: T?,
    label: (T) -> String,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier,
    enabled: (T) -> Boolean = { true },
    scrolls: Boolean = true,
    icon: ((T) -> ImageVector?)? = null,
    wrap: Boolean = false,
    colors: ChoiceRowColors? = null,
) {
    val dark = LocalDarkTheme.current
    // issue #613 — E-ink: an outlined track, the chosen option filled black.
    val eink = LocalEink.current
    val track = colors?.track?.takeUnless { eink } ?: MaterialTheme.colorScheme.surfaceVariant
    val chosen = when {
        eink -> Color.Black
        colors != null -> colors.chosen
        dark -> Mint
        else -> Teal900
    }
    val onChosen = when {
        eink -> Color.White
        colors != null -> colors.onChosen
        dark -> Teal900
        else -> Color.White
    }
    val text = MaterialTheme.colorScheme.onSurface
    // Clipped to the pill, so a track that scrolls still ends round at the edge it runs under.
    BoxWithConstraints(modifier.then(if (wrap) Modifier else Modifier.fillMaxWidth()).clip(Pill)) {
        val available = constraints.maxWidth
        val endInset = if (scrolls) HalfGap else FixedEndInset
        val optionGap = if (scrolls) HalfGap else 0.dp
        val scroll = rememberScrollState()
        Layout(
            modifier = Modifier
                .then(if (scrolls) Modifier.horizontalScroll(scroll) else Modifier)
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
                .padding(horizontal = endInset),
            content = {
                options.forEach { option ->
                    val on = option == selected
                    val canPick = enabled(option)
                    Box(
                        Modifier
                            .height(TapHeight)
                            .selectable(
                                selected = on,
                                enabled = canPick,
                                role = Role.RadioButton,
                                onClick = { onSelect(option) },
                            )
                            .padding(horizontal = optionGap, vertical = (TapHeight - PillHeight) / 2)
                            .alpha(if (canPick) 1f else 0.38f),
                    ) {
                        Row(
                            Modifier
                                .fillMaxSize()
                                .clip(Pill)
                                .background(if (on) chosen else Color.Transparent)
                                .then(if (scrolls) Modifier else Modifier.padding(horizontal = FixedMinPadding)),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
                        ) {
                            val optionIcon = icon?.invoke(option)
                            if (optionIcon != null) {
                                Icon(optionIcon, contentDescription = null, tint = if (on) onChosen else text, modifier = Modifier.size(18.dp))
                            } else if (on && scrolls) {
                                Icon(Icons.Filled.Check, contentDescription = null, tint = onChosen, modifier = Modifier.size(16.dp))
                            }
                            val style = MaterialTheme.typography.labelLarge.copy(
                                fontWeight = if (on) FontWeight.Bold else FontWeight.SemiBold,
                            )
                            if (scrolls) {
                                Text(
                                    label(option),
                                    style = style,
                                    color = if (on) onChosen else text,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            } else {
                                Text(
                                    label(option),
                                    style = style,
                                    color = if (on) onChosen else text,
                                    maxLines = 1,
                                    softWrap = false,
                                    autoSize = TextAutoSize.StepBased(
                                        minFontSize = FixedMinFontSize,
                                        maxFontSize = style.fontSize,
                                        stepSize = 0.5.sp,
                                    ),
                                )
                            }
                        }
                    }
                }
            },
        ) { measurables, _ ->
            // The track's own side padding comes off what the options can share.
            val height = TapHeight.roundToPx()
            // Each option's label (and tick); the pill padding is added on top by fittedChoiceWidths.
            val content = measurables.map { it.maxIntrinsicWidth(height) }
            val room = available - (endInset * 2).roundToPx()
            val widths = if (wrap) {
                wrappedChoiceWidths(content, room, (PillPadding * 2).roundToPx(), (TightPillPadding * 2).roundToPx())
            } else if (scrolls) {
                fittedChoiceWidths(
                    content,
                    room,
                    padding = (PillPadding * 2).roundToPx(),
                    tightPadding = (TightPillPadding * 2).roundToPx(),
                )
            } else {
                // The content already holds FixedMinPadding a side; these add the rest.
                fixedChoiceWidths(content, room, FixedPillPaddings.map { ((it - FixedMinPadding) * 2).roundToPx() })
            }
            val placeables = measurables.mapIndexed { i, m -> m.measure(Constraints.fixed(widths[i], height)) }
            layout(placeables.sumOf { it.width }, height) {
                var x = 0
                placeables.forEach { it.placeRelative(x, 0); x += it.width }
            }
        }
    }
}

/** issue #822 — [ChoiceRow]'s own colours: its [track], and the [chosen] pill with its [onChosen] text. */
data class ChoiceRowColors(val track: Color, val chosen: Color, val onChosen: Color)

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
 * issue #859 — a [wrap] track's options: [content] plus [padding] each, or plus the smaller
 * [tightPadding] when that's what it takes to fit [available] (a narrow column, a large font).
 */
fun wrappedChoiceWidths(content: List<Int>, available: Int, padding: Int, tightPadding: Int): List<Int> {
    val natural = content.map { it + padding }
    return if (natural.sum() <= available) natural else content.map { it + tightPadding }
}

/**
 * issue #828 — the options' widths for a track that never scrolls: [content] plus the first of
 * [paddings] (widest first) that lets [choiceWidths] share out [available]; failing them all, each
 * a share of [available] in proportion to its [content], for the labels to shrink into.
 */
fun fixedChoiceWidths(content: List<Int>, available: Int, paddings: List<Int>): List<Int> {
    if (content.isEmpty()) return emptyList()
    paddings.forEach { padding -> choiceWidths(content.map { it + padding }, available)?.let { return it } }
    val total = content.sum().coerceAtLeast(1)
    val widths = content.map { (it.toLong() * available / total).toInt() }
    return widths.mapIndexed { i, w -> if (i == widths.size - 1) w + available - widths.sum() else w }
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

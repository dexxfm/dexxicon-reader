package net.dexxicon.reader.shared.catalog

import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import net.dexxicon.reader.core.designsystem.theme.Pill

/**
 * issue #751 — buttons side by side for as long as each has room for its words on one line; the
 * others go on the next line. Every line is filled: evenly, or where an even share is too little
 * for one of them, each with the same room around its words.
 */
@Composable
internal fun ButtonLines(spacing: Dp, modifier: Modifier = Modifier, buttons: @Composable () -> Unit) {
    Layout(buttons, modifier) { measurables, constraints ->
        val gap = spacing.roundToPx()
        val wanted = measurables.map { it.maxIntrinsicWidth(Constraints.Infinity) }
        val available = if (constraints.hasBoundedWidth) constraints.maxWidth else wanted.sum() + gap * (wanted.size - 1).coerceAtLeast(0)
        val widths = buttonLines(wanted, available, gap)
        val waiting = measurables.iterator()
        val lines = widths.map { line -> line.map { waiting.next().measure(Constraints.fixedWidth(it)) } }
        val heights = lines.map { line -> line.maxOf { it.height } }
        layout(available, heights.sum() + gap * (lines.size - 1).coerceAtLeast(0)) {
            var y = 0
            lines.forEachIndexed { i, line ->
                var x = 0
                line.forEach {
                    it.placeRelative(x, y + (heights[i] - it.height) / 2)
                    x += it.width + gap
                }
                y += heights[i] + gap
            }
        }
    }
}

/** The width of each button, line by line, for buttons that want [wanted] and are [gap] apart. */
internal fun buttonLines(wanted: List<Int>, available: Int, gap: Int): List<List<Int>> {
    val lines = mutableListOf<MutableList<Int>>()
    for (width in wanted) {
        val line = lines.lastOrNull()
        if (line != null && line.sum() + gap * line.size + width <= available) line += width else lines += mutableListOf(width)
    }
    return lines.map { line ->
        val room = available - gap * (line.size - 1)
        val even = List(line.size) { room / line.size + if (it < room % line.size) 1 else 0 }
        val spare = room - line.sum()
        when {
            line.size == 1 -> listOf(available)
            line.max() <= room / line.size -> even
            else -> line.mapIndexed { i, width -> width + spare / line.size + if (i < spare % line.size) 1 else 0 }
        }
    }
}

/**
 * issue #859 — a button with a switch beside it (Read and Track / Peek), in a tray of [trayColor]
 * with [trayPadding] inside it: side by side, the switch at its own width and the button taking the
 * rest, for as long as the button keeps its words on one line, in a pill-shaped tray; otherwise the
 * button gets the whole width and the switch goes centred under it, as it does under Read along and
 * Listen, in a tray of [stackedTray]. [gap] is between them side by side, [lineGap] one above the other.
 */
@Composable
internal fun ButtonBesideSwitch(
    gap: Dp,
    lineGap: Dp,
    trayColor: Color,
    trayPadding: Dp,
    stackedTray: Shape,
    modifier: Modifier = Modifier,
    button: @Composable () -> Unit,
    switch: @Composable () -> Unit,
) {
    // Set while measuring and read while drawing (the same frame), so the tray's shape follows
    // the layout without a second pass.
    var stacked by remember { mutableStateOf(false) }
    Layout(
        contents = listOf(button, switch),
        modifier = modifier
            .drawBehind {
                val shape = if (stacked) stackedTray else Pill
                drawOutline(shape.createOutline(size, layoutDirection, this), trayColor)
            }
            .padding(trayPadding),
    ) { (buttons, switches), constraints ->
        val buttonPart = buttons.single()
        val switchPart = switches.single()
        val space = gap.roundToPx()
        val wantedButton = buttonPart.maxIntrinsicWidth(Constraints.Infinity)
        // The switch (a ChoiceRow) can't be asked for its intrinsic width, so it's measured as it
        // is: at its own width, within the line.
        val s = switchPart.measure(Constraints(maxWidth = constraints.maxWidth))
        val available = if (constraints.hasBoundedWidth) constraints.maxWidth else wantedButton + space + s.width
        val split = buttonBesideSwitch(wantedButton, s.width, available, space)
        val b = buttonPart.measure(Constraints.fixedWidth(split.button))
        stacked = !split.beside
        if (split.beside) {
            val height = maxOf(b.height, s.height)
            layout(available, height) {
                b.placeRelative(0, (height - b.height) / 2)
                s.placeRelative(available - s.width, (height - s.height) / 2)
            }
        } else {
            val down = lineGap.roundToPx()
            layout(available, b.height + down + s.height) {
                b.placeRelative(0, 0)
                s.placeRelative((available - s.width) / 2, b.height + down)
            }
        }
    }
}

/** issue #859 — [button] and [switch] widths, and whether they share a line ([beside]) or not. */
internal data class ButtonSwitchSplit(val beside: Boolean, val button: Int, val switch: Int)

/**
 * issue #859 — the button wants [button] and the switch [switch]: beside each other when both fit
 * in [available] with [gap] between (the button takes what the switch leaves, never less than it
 * wants); otherwise the button gets the line and the switch the next, kept within [available].
 */
internal fun buttonBesideSwitch(button: Int, switch: Int, available: Int, gap: Int): ButtonSwitchSplit =
    if (button + gap + switch <= available) {
        ButtonSwitchSplit(beside = true, button = available - gap - switch, switch = switch)
    } else {
        ButtonSwitchSplit(beside = false, button = available, switch = minOf(switch, available))
    }

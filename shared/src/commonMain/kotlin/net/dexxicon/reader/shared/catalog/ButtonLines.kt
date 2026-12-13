package net.dexxicon.reader.shared.catalog

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp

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

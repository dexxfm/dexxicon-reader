package net.dexxicon.reader.shared.stats

import net.dexxicon.reader.core.model.stats.ReadingStats
import kotlin.math.roundToLong

private val MONTHS = listOf("Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec")

/** `Sep` for 9. */
fun monthName(month: Int): String = MONTHS.getOrElse(month - 1) { "" }

/** Books finished in each month of [year], January first, always twelve entries. */
fun monthBars(stats: ReadingStats, year: Int): List<Int> {
    val counts = IntArray(12)
    stats.finishedByMonth.filter { it.year == year && it.month in 1..12 }.forEach { counts[it.month - 1] += it.count }
    return counts.toList()
}

/**
 * A file size the way the servers' own stats pages show it: binary units with one decimal
 * (`64.0 GB` for 68,767,522,195 bytes), whole bytes below a kilobyte.
 */
fun formatBytes(bytes: Long): String {
    if (bytes < 1024) return "$bytes B"
    val units = listOf("KB", "MB", "GB", "TB", "PB")
    var value = bytes / 1024.0
    var unit = 0
    while (value >= 1024 && unit < units.lastIndex) {
        value /= 1024
        unit++
    }
    val tenths = (value * 10).roundToLong()
    return "${tenths / 10}.${tenths % 10} ${units[unit]}"
}

/** `43%` — progress rounded to a whole percent. */
fun formatPercent(percent: Double): String = "${percent.coerceIn(0.0, 100.0).roundToLong()}%"

/** `1,234` */
fun formatCount(count: Int): String {
    val digits = count.toString()
    if (count < 1000) return digits
    return digits.reversed().chunked(3).joinToString(",").reversed()
}

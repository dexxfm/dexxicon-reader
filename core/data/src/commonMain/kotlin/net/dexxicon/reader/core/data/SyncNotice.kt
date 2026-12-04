package net.dexxicon.reader.core.data

import kotlin.math.roundToLong
import net.dexxicon.reader.core.model.ReadingProgress

/**
 * issue #462 — what the EPUB reader says on opening at a position a sync brought in:
 * "Jumping from 12.3% to 45.6% due to position sync." Null when nothing was adopted, or when
 * the two would read the same (a move within a tenth of a percent isn't worth a message).
 */
fun syncNoticeText(progress: ReadingProgress?): String? {
    val from = progress?.syncFromPercent ?: return null
    val to = progress.percent ?: return null
    val fromLabel = percentLabel(from)
    val toLabel = percentLabel(to)
    if (fromLabel == toLabel) return null
    return "Jumping from $fromLabel to $toLabel due to position sync."
}

/** 0.4567 → "45.7%": one decimal, without a locale-dependent formatter (common code). */
internal fun percentLabel(fraction: Double): String {
    val tenths = (fraction.coerceIn(0.0, 1.0) * 1000).roundToLong()
    return "${tenths / 10}.${tenths % 10}%"
}

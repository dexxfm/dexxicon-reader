package net.dexxicon.reader.shared.stats

import kotlin.test.Test
import kotlin.test.assertEquals
import net.dexxicon.reader.core.model.stats.MonthCount
import net.dexxicon.reader.core.model.stats.ReadingStats

class StatsFormatTest {

    @Test
    fun sizesUseBinaryUnitsLikeTheServersOwnPages() {
        assertEquals("64.0 GB", formatBytes(68_767_522_195))
        assertEquals("512 B", formatBytes(512))
        assertEquals("1.0 KB", formatBytes(1024))
        assertEquals("1.5 MB", formatBytes(1_572_864))
        assertEquals("2.0 TB", formatBytes(2L * 1024 * 1024 * 1024 * 1024))
    }

    @Test
    fun monthBarsCoverTheWholeYearAndIgnoreOtherYears() {
        val stats = ReadingStats(
            started = 0, inProgress = 0, finished = 0, averageProgress = null,
            finishedByMonth = listOf(MonthCount(2026, 9, 14), MonthCount(2026, 1, 2), MonthCount(2025, 9, 7)),
        )
        val bars = monthBars(stats, 2026)
        assertEquals(12, bars.size)
        assertEquals(2, bars[0])
        assertEquals(14, bars[8])
        assertEquals(16, bars.sum())
    }

    @Test
    fun countsAndPercentsReadNaturally() {
        assertEquals("342", formatCount(342))
        assertEquals("1,234", formatCount(1234))
        assertEquals("1,000,000", formatCount(1_000_000))
        assertEquals("43%", formatPercent(42.92))
        assertEquals("100%", formatPercent(130.0))
        assertEquals("Sep", monthName(9))
    }
}

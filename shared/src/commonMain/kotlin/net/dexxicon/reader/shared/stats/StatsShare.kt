package net.dexxicon.reader.shared.stats

import kotlinx.datetime.DatePeriod
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.minus
import kotlinx.datetime.number
import net.dexxicon.reader.core.data.stats.ReadingSessionsRepository
import net.dexxicon.reader.shared.share.MonthFigures
import net.dexxicon.reader.shared.share.ShareSubject
import net.dexxicon.reader.shared.share.monthFigures

/** issue #567 — how many books' sessions a monthly share reads from each server. */
private const val MONTH_SHARE_BOOKS = 50

/**
 * issue #567 — Stats › Me's share: this month so far, and last month. The books and time come
 * from the servers' reading sessions, the finished count from their monthly count, the streak
 * from the Reading time card. Null when nothing was read in either month.
 */
suspend fun monthsShareSubject(state: StatsState, sessions: ReadingSessionsRepository): ShareSubject.Months? {
    val today = state.todayDate
    val zone = TimeZone.currentSystemDefault()
    val thisMonth = LocalDate(today.year, today.month.number, 1)
    val lastMonth = thisMonth.minus(DatePeriod(months = 1))
    val found = sessions.since(lastMonth, today, MONTH_SHARE_BOOKS).sessions
    val byMonth = (state.me as? Load.Ready)?.value?.stats?.finishedByMonth.orEmpty()
    fun finished(date: LocalDate) = byMonth.filter { it.year == date.year && it.month == date.month.number }.sumOf { it.count }
    val streak = (state.more as? Load.Ready)?.value?.more?.time?.value?.currentStreak
    val now = monthFigures(found, thisMonth.year, thisMonth.month.number, zone, finished(thisMonth), streak, soFar = true)
    val before = monthFigures(found, lastMonth.year, lastMonth.month.number, zone, finished(lastMonth), streak = null, soFar = false)
    if (!now.anything && !before.anything) return null
    return ShareSubject.Months(now, before.takeIf { it.anything })
}

private val MonthFigures.anything: Boolean get() = books > 0 || seconds > 0 || finished > 0

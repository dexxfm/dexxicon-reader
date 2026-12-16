package net.dexxicon.reader.core.data.backup

import kotlin.time.Instant
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.daysUntil
import kotlinx.datetime.number
import kotlinx.datetime.toLocalDateTime

/** issue #628 — dates and sizes the way the Backup screens say them. */
object BackupText {
    private val months = listOf("Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec")

    private fun local(at: Long, zone: TimeZone) = Instant.fromEpochMilliseconds(at).toLocalDateTime(zone)

    private fun daysAgo(at: Long, now: Long, zone: TimeZone): Int =
        local(at, zone).date.daysUntil(local(now, zone).date)

    private fun time(t: LocalDateTime) = t.hour.toString().padStart(2, '0') + ":" + t.minute.toString().padStart(2, '0')

    private fun date(t: LocalDateTime) = "${t.day} ${months[t.month.number - 1]}"

    /** "Today, 09:12", "Yesterday, 09:05", "6 Dec, 21:40": the restore list. */
    fun listTitle(at: Long, now: Long, zone: TimeZone = TimeZone.currentSystemDefault()): String {
        val t = local(at, zone)
        return when (daysAgo(at, now, zone)) {
            0 -> "Today, ${time(t)}"
            1 -> "Yesterday, ${time(t)}"
            else -> "${date(t)}, ${time(t)}"
        }
    }

    /** "today at 09:12", "yesterday at 09:05", "6 Dec at 21:40": the last backup line. */
    fun whenDone(at: Long, now: Long, zone: TimeZone = TimeZone.currentSystemDefault()): String {
        val t = local(at, zone)
        return when (daysAgo(at, now, zone)) {
            0 -> "today at ${time(t)}"
            1 -> "yesterday at ${time(t)}"
            else -> "${date(t)} at ${time(t)}"
        }
    }

    /** "today's backup", "yesterday's backup", "the backup of 6 Dec": after a restore. */
    fun day(at: Long, now: Long, zone: TimeZone = TimeZone.currentSystemDefault()): String =
        when (daysAgo(at, now, zone)) {
            0 -> "today's backup"
            1 -> "yesterday's backup"
            else -> "the backup of ${date(local(at, zone))}"
        }

    private val fullMonths = listOf(
        "January", "February", "March", "April", "May", "June",
        "July", "August", "September", "October", "November", "December",
    )

    /** issue #756 — "today", "yesterday", "on 2 December": "The last backup was on 2 December." */
    fun onDay(at: Long, now: Long, zone: TimeZone = TimeZone.currentSystemDefault()): String =
        when (daysAgo(at, now, zone)) {
            0 -> "today"
            1 -> "yesterday"
            else -> local(at, zone).let { "on ${it.day} ${fullMonths[it.month.number - 1]}" }
        }

    /** "184 KB" (a backup is never big enough to need more). */
    fun size(bytes: Long): String = when {
        bytes < 1024 -> "$bytes bytes"
        bytes < 1024L * 1024 -> "${(bytes + 512) / 1024} KB"
        else -> "${(bytes * 10 / (1024 * 1024)) / 10.0} MB"
    }

    /** "Restored 4 servers, 212 reading positions and 96 highlights." */
    fun restored(s: RestoreSummary): String =
        "Restored ${count(s.servers, "server")}, ${count(s.positions, "reading position")} and ${count(s.highlights, "highlight")}."

    private fun count(n: Int, what: String) = if (n == 1) "1 $what" else "$n ${what}s"
}

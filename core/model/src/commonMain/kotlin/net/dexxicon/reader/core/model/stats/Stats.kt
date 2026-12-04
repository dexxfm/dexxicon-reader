package net.dexxicon.reader.core.model.stats

/**
 * issue #455 — one server's library, as the Stats screen's "My Server" tab shows it: the
 * statistics BookOrbit's Statistics page and Grimmory's Library Stats page have in common.
 */
data class LibraryStats(
    val books: Int,
    val authors: Int,
    val series: Int,
    val publishers: Int,
    val languages: Int,
    /** Null where the server doesn't say how big its files are. */
    val storageBytes: Long?,
    /** Book count per file format, most first. Formats are lower-case extensions (`epub`). */
    val formats: List<NameCount>,
    /** Most books first. [authorCount] may be larger than this list. */
    val topAuthors: List<NameCount>,
    val genres: List<NameCount>,
    /** Oldest year first; books without a year are left out. */
    val publicationYears: List<YearCount>,
) {
    val formatGroups: List<FormatGroupCount> get() = groupFormats(formats)

    val peakYear: YearCount? get() = publicationYears.maxWithOrNull(compareBy<YearCount> { it.count }.thenBy { it.year })
    val oldestYear: Int? get() = publicationYears.minOfOrNull { it.year }
    val newestYear: Int? get() = publicationYears.maxOfOrNull { it.year }
}

/**
 * issue #455 — the signed-in user's own reading, as the "Me" tab shows it. Per server, then
 * added up across servers by [combine].
 */
data class ReadingStats(
    val started: Int,
    val inProgress: Int,
    val finished: Int,
    /** 0–100 across the books the user has started; null when there are none. */
    val averageProgress: Double?,
    /** Books finished each month, oldest first; months with none may be missing. */
    val finishedByMonth: List<MonthCount>,
) {
    fun finishedIn(year: Int): Int = finishedByMonth.filter { it.year == year }.sumOf { it.count }

    /** The month the most books were finished; the later one wins a tie. */
    val bestMonth: MonthCount?
        get() = finishedByMonth.filter { it.count > 0 }
            .maxWithOrNull(compareBy<MonthCount> { it.count }.thenBy { it.year * 12 + it.month })

    companion object {
        val EMPTY = ReadingStats(0, 0, 0, null, emptyList())

        /**
         * Several servers' reading as one. The average is weighted by how many books each server
         * has started, so a server with two started books doesn't count as much as one with fifty.
         */
        fun combine(all: List<ReadingStats>): ReadingStats {
            if (all.isEmpty()) return EMPTY
            val weighted = all.filter { it.averageProgress != null && it.started > 0 }
            val weight = weighted.sumOf { it.started }
            val average = if (weight == 0) {
                all.mapNotNull { it.averageProgress }.takeIf { it.isNotEmpty() }?.average()
            } else {
                weighted.sumOf { it.averageProgress!! * it.started } / weight
            }
            val months = all.flatMap { it.finishedByMonth }
                .groupBy { it.year to it.month }
                .map { (key, counts) -> MonthCount(key.first, key.second, counts.sumOf { it.count }) }
                .sortedWith(compareBy({ it.year }, { it.month }))
            return ReadingStats(
                started = all.sumOf { it.started },
                inProgress = all.sumOf { it.inProgress },
                finished = all.sumOf { it.finished },
                averageProgress = average,
                finishedByMonth = months,
            )
        }
    }
}

data class NameCount(val name: String, val count: Int)

data class YearCount(val year: Int, val count: Int)

/** [month] is 1–12. */
data class MonthCount(val year: Int, val month: Int, val count: Int)

enum class FormatGroup(val label: String) {
    EBOOKS("Ebooks"),
    COMICS("Comics"),
    AUDIOBOOKS("Audiobooks"),
    OTHER("Other"),
}

data class FormatGroupCount(val group: FormatGroup, val count: Int, val formats: List<NameCount>)

private val COMIC_FORMATS = setOf("cbz", "cbr", "cb7", "cbt", "cbx")
private val AUDIO_FORMATS = setOf("m4b", "m4a", "mp3", "aac", "ogg", "opus", "flac", "wav", "audiobook")
private val EBOOK_FORMATS = setOf("epub", "pdf", "mobi", "azw", "azw3", "fb2", "txt", "djvu", "kepub", "rtf", "doc", "docx")

fun formatGroupOf(format: String): FormatGroup = when (format.lowercase()) {
    in EBOOK_FORMATS -> FormatGroup.EBOOKS
    in COMIC_FORMATS -> FormatGroup.COMICS
    in AUDIO_FORMATS -> FormatGroup.AUDIOBOOKS
    else -> FormatGroup.OTHER
}

/** Formats into ebooks, comics and audiobooks, largest group first; empty groups left out. */
fun groupFormats(formats: List<NameCount>): List<FormatGroupCount> =
    formats.groupBy { formatGroupOf(it.name) }
        .map { (group, list) ->
            FormatGroupCount(group, list.sumOf { it.count }, list.sortedByDescending { it.count })
        }
        .sortedWith(compareByDescending<FormatGroupCount> { it.count }.thenBy { it.group.ordinal })

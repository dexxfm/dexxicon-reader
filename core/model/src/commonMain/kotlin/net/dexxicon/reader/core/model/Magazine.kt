package net.dexxicon.reader.core.model

/** issue #784 — how much of an issue's date is known: a day, a month or only a year. */
enum class IssueDatePrecision {
    DAY,
    MONTH,
    YEAR,
    ;

    companion object {
        fun of(text: String?): IssueDatePrecision? = entries.firstOrNull { it.name.equals(text?.trim(), ignoreCase = true) }
    }
}

/** issue #784 — a calendar day as BookOrbit sends it (`YYYY-MM-DD`). */
data class IssueDay(val year: Int, val month: Int, val day: Int) : Comparable<IssueDay> {
    override fun compareTo(other: IssueDay): Int =
        compareValuesBy(this, other, IssueDay::year, IssueDay::month, IssueDay::day)

    companion object {
        /** Null for anything that isn't a real `YYYY-MM-DD` (a timestamp's date part is fine). */
        fun parse(text: String?): IssueDay? {
            val parts = text?.trim()?.take(10)?.split('-') ?: return null
            if (parts.size != 3) return null
            val year = parts[0].toIntOrNull() ?: return null
            val month = parts[1].toIntOrNull() ?: return null
            val day = parts[2].toIntOrNull() ?: return null
            if (month !in 1..12 || day !in 1..31) return null
            return IssueDay(year, month, day)
        }
    }
}

/**
 * issue #784 — what an issue of a magazine is (BookOrbit 3.13.0 `BookIssue`): its date, number,
 * the name on its cover, and the magazine it belongs to. Only set on a book that is an issue.
 */
data class MagazineIssue(
    /** The magazine (a BookOrbit series of kind `periodical`) on the book's server. */
    val magazineId: String? = null,
    val magazineName: String? = null,
    /** The first day covered; null for an undated issue, which lists under "No date". */
    val date: IssueDay? = null,
    val precision: IssueDatePrecision? = null,
    /** The last day covered (day precision) or the first day of the last month (a double issue). */
    val endDate: IssueDay? = null,
    val number: String? = null,
    /** The second number of a double issue: 8 for "7–8". */
    val numberEnd: String? = null,
    val volume: String? = null,
    /** The name on the cover when it's not just the date, such as "Spring special". */
    val label: String? = null,
    val special: Boolean = false,
) {
    val year: Int? get() = date?.year

    /**
     * How many calendar months the issue covers: 1 for "March 2025", 2 for "July–August", 3 for a
     * quarterly's "June–August". Null when that can't be told: no date, or a date given to the
     * year or the day (a weekly crossing into the next month isn't two months' worth).
     */
    val monthSpan: Int?
        get() {
            val start = date ?: return null
            if ((precision ?: IssueDatePrecision.MONTH) != IssueDatePrecision.MONTH) return null
            val end = endDate?.takeIf { it > start } ?: return 1
            return (end.year - start.year) * 12 + (end.month - start.month) + 1
        }

    /**
     * issue #794 — two issues in one: two different numbers ("No. 7–8"), or, when the magazine's
     * [usualMonths] are known, more months than its usual issue covers (a monthly's
     * "July–August"). A quarterly's seasons and a bi-monthly's issues are ordinary issues.
     */
    fun isDouble(usualMonths: Int? = null): Boolean {
        val first = number?.trim()?.takeIf { it.isNotEmpty() }
        val second = numberEnd?.trim()?.takeIf { it.isNotEmpty() }
        // "27" and "27.0" are the same number (BookOrbit stores decimals).
        val same = second == first || (second?.toDoubleOrNull() != null && second.toDoubleOrNull() == first?.toDoubleOrNull())
        if (second != null && !same) return true
        val span = monthSpan ?: return false
        return usualMonths != null && span > usualMonths
    }
}

/** issue #784 — how issues are named on screen: "July–August 2024", "No. 27", "Double issue". */
object IssueText {
    val MONTHS = listOf(
        "January", "February", "March", "April", "May", "June",
        "July", "August", "September", "October", "November", "December",
    )

    private fun month(day: IssueDay) = MONTHS[day.month - 1]

    /** A label that already names a year ("Best of 2024") isn't given another. */
    private val YEAR_IN = Regex("""\b(1[89]|2\d)\d\d\b""")

    /**
     * The date as words: "March 2025", "July–August 2024", "March 12, 2025", "2024". Without
     * [withYear] (inside a year's own page) the year is left out where there's anything else
     * to say; a yearly issue then has no date words at all.
     */
    fun dateText(issue: MagazineIssue, withYear: Boolean = true): String? {
        val start = issue.date ?: return null
        val end = issue.endDate?.takeIf { it > start }
        return when (issue.precision ?: IssueDatePrecision.MONTH) {
            IssueDatePrecision.YEAR -> if (withYear) start.year.toString() else null
            IssueDatePrecision.MONTH -> when {
                end == null || (end.year == start.year && end.month == start.month) ->
                    if (withYear) "${month(start)} ${start.year}" else month(start)
                end.year == start.year -> "${month(start)}–${month(end)}" + if (withYear) " ${start.year}" else ""
                withYear -> "${month(start)} ${start.year} – ${month(end)} ${end.year}"
                else -> "${month(start)}–${month(end)}"
            }
            IssueDatePrecision.DAY -> {
                val year = if (withYear) ", ${start.year}" else ""
                when {
                    end == null -> "${month(start)} ${start.day}$year"
                    end.year == start.year && end.month == start.month -> "${month(start)} ${start.day}–${end.day}$year"
                    end.year == start.year -> "${month(start)} ${start.day} – ${month(end)} ${end.day}$year"
                    withYear -> "${month(start)} ${start.day}, ${start.year} – ${month(end)} ${end.day}, ${end.year}"
                    else -> "${month(start)} ${start.day} – ${month(end)} ${end.day}"
                }
            }
        }
    }

    /** "No. 27", "No. 7–8", "Vol. 3, No. 12"; null without a number. */
    fun number(issue: MagazineIssue): String? {
        val n = plain(issue.number) ?: return null
        val end = plain(issue.numberEnd)?.takeIf { it != n }
        val no = if (end != null) "No. $n–$end" else "No. $n"
        return plain(issue.volume)?.let { "Vol. $it, $no" } ?: no
    }

    /**
     * What the issue is called: the name on its cover (with the year, when it doesn't say it),
     * else its date, else its number. Null when it has none of them.
     */
    fun name(issue: MagazineIssue, withYear: Boolean = true): String? {
        issue.label?.trim()?.takeIf { it.isNotEmpty() }?.let { label ->
            val year = issue.year?.toString()
            return if (withYear && year != null && !YEAR_IN.containsMatchIn(label)) "$label $year" else label
        }
        return dateText(issue, withYear) ?: number(issue)
    }

    /** [name], or [fallback] (the book's own title) for an issue with nothing to go by. */
    fun title(issue: MagazineIssue, fallback: String): String = name(issue) ?: fallback

    /** The name on a year's page, where the year goes without saying: "July–August", "Spring special". */
    fun shortTitle(issue: MagazineIssue, fallback: String): String =
        name(issue, withYear = false) ?: issue.year?.toString() ?: fallback

    /**
     * "Special issue" or "Double issue", under an issue's name; null for an ordinary one.
     * [usualMonths] (from [usualMonths]) lets a longer-than-usual date range count as double.
     */
    fun note(issue: MagazineIssue, usualMonths: Int? = null): String? = when {
        issue.special -> "Special issue"
        issue.isDouble(usualMonths) -> "Double issue"
        else -> null
    }

    /**
     * issue #794 — how many months a magazine's issue usually covers: the most common
     * [MagazineIssue.monthSpan] among [issues] (the shorter on a tie), so a monthly gives 1, a
     * bi-monthly 2 and a quarterly 3. Null with fewer than two issues to go by, where only two
     * numbers make a double issue.
     */
    fun usualMonths(issues: List<MagazineIssue>): Int? {
        val spans = issues.filterNot { it.special }.mapNotNull { it.monthSpan }
        if (spans.size < 2) return null
        return spans.groupingBy { it }.eachCount().entries
            .sortedWith(compareByDescending<Map.Entry<Int, Int>> { it.value }.thenBy { it.key })
            .first().key
    }

    /** Book details' line under the name: "July–August 2024 · No. 27". */
    fun detailLine(issue: MagazineIssue, fallback: String): String {
        val name = title(issue, fallback)
        val number = number(issue)?.takeIf { it != name }
        return listOfNotNull(name, number).joinToString(" · ")
    }

    /**
     * The months a run of issues covers, oldest to newest: "January to March 2025",
     * "December 2024 to February 2025". Null when either end has no date.
     */
    fun range(oldest: MagazineIssue, newest: MagazineIssue): String? {
        val first = oldest.date ?: return null
        val last = newest.date ?: return null
        val to = name(newest) ?: return null
        if (first == last && name(oldest) == to) return to
        val from = if (first.year == last.year) name(oldest, withYear = false) else name(oldest)
        return if (from == null || from == to) to else "$from to $to"
    }

    /** "1 issue", "34 issues". */
    fun count(n: Int): String = if (n == 1) "1 issue" else "$n issues"

    /** A stored decimal as it's read out: "27", "27.5" (never "27.0"). */
    private fun plain(value: String?): String? {
        val v = value?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        if ('.' !in v) return v
        return v.trimEnd('0').trimEnd('.').ifEmpty { "0" }
    }
}

/** issue #784 — one magazine in Library › Magazines. */
data class Magazine(
    val serverId: String,
    val serverName: String,
    val id: String,
    val name: String,
    val issueCount: Int,
    val readCount: Int = 0,
    /** The newest dated issue; null when none has a date. */
    val latest: MagazineIssue? = null,
    val firstYear: Int? = null,
    val lastYear: Int? = null,
    val coverUrl: String? = null,
) {
    val key: String get() = "$serverId::$id"
}

/** issue #784 — a row of a magazine's page: one year, or ([year] null) the issues without a date. */
data class MagazineYear(
    val year: Int?,
    val issueCount: Int,
    val readCount: Int = 0,
    /** The newest covers, at most [MAX_COVERS]; the row shows as many as fit. */
    val coverUrls: List<String> = emptyList(),
) {
    companion object {
        const val MAX_COVERS = 5
    }
}

/** issue #784 — one issue, enough to draw its cover, name it and say whether it was read. */
data class IssueEntry(
    val serverId: String,
    val bookId: String,
    val title: String,
    val issue: MagazineIssue,
    val read: Boolean = false,
    /** 0–1 while it's being read; null when never opened. */
    val progress: Float? = null,
    val coverUrl: String? = null,
    val pageCount: Int? = null,
    val format: ContentFormat = ContentFormat.UNKNOWN,
    val coverAspect: Float? = null,
) {
    val name: String get() = IssueText.title(issue, title)
}

/**
 * issue #784 — what the end of an issue offers (approved 2026-12-16): the issue after it by date,
 * the unread ones after that, or, after the newest one, "You're up to date" and the older issues
 * not read yet.
 */
data class IssueEndPlan(
    val next: IssueEntry?,
    /** Unread issues after [next], at most [IssueEnd.SHOWN]. */
    val afterThat: List<IssueEntry>,
    /** Every unread issue after [next], the ones in [afterThat] included. */
    val moreUnread: Int,
    /** The finished issue is the magazine's newest. */
    val upToDate: Boolean,
    /** The newest issue, named on the up-to-date card. */
    val newest: IssueEntry?,
    /** Unread issues older than the finished one, newest first, at most [IssueEnd.SHOWN]. */
    val olderUnread: List<IssueEntry>,
    /** issue #794 — the magazine's usual months per issue, for the rows' "Double issue". */
    val usualMonths: Int? = null,
)

object IssueEnd {
    const val SHOWN = 3

    /**
     * [all] in the magazine's own order (BookOrbit: by date, oldest first, undated last).
     * The finished issue counts as read. One not in the list (it couldn't be loaded) gives
     * nothing to offer.
     */
    fun plan(all: List<IssueEntry>, finishedBookId: String): IssueEndPlan {
        val finished = all.firstOrNull { it.bookId == FormatCopy.wholeId(finishedBookId) }
            ?: return IssueEndPlan(null, emptyList(), 0, upToDate = false, newest = null, olderUnread = emptyList())
        // After a dated issue only dated ones follow: an undated one (a supplement) isn't "next",
        // and finishing the newest dated issue is up to date. It stays under "All issues".
        val issues = if (finished.issue.date != null) all.filter { it.issue.date != null } else all
        val at = issues.indexOf(finished)
        val newest = issues.lastOrNull { it.issue.date != null } ?: issues.last()
        val next = issues.getOrNull(at + 1)
        val unreadAfter = if (next == null) emptyList() else issues.drop(at + 2).filterNot { it.read }
        val older = if (next == null) issues.take(at).filterNot { it.read }.asReversed().take(SHOWN) else emptyList()
        return IssueEndPlan(
            next = next,
            afterThat = unreadAfter.take(SHOWN),
            moreUnread = unreadAfter.size,
            upToDate = next == null,
            newest = newest,
            olderUnread = older,
            usualMonths = IssueText.usualMonths(all.map { it.issue }),
        )
    }
}

/** issue #784 — a place on a Home shelf: one book, or several new issues of one magazine stacked. */
sealed interface ShelfSlot<T> {
    data class One<T>(val item: T) : ShelfSlot<T>

    /** In shelf order, newest added first. */
    data class Stack<T>(val items: List<T>) : ShelfSlot<T>
}

object IssueStacks {
    /**
     * issue #784 — on a shelf of newly added books (newest first), issues of one magazine that
     * arrived together (two or more next to each other, [magazineOf] giving the magazine's key,
     * null for anything else) become one stacked card in their place. An issue added at another
     * time, with other books between, keeps its own card or starts its own stack.
     */
    fun <T> stack(items: List<T>, magazineOf: (T) -> String?): List<ShelfSlot<T>> {
        val slots = mutableListOf<ShelfSlot<T>>()
        var i = 0
        while (i < items.size) {
            val key = magazineOf(items[i])
            var end = i + 1
            if (key != null) while (end < items.size && magazineOf(items[end]) == key) end++
            slots += if (end - i >= 2) ShelfSlot.Stack(items.subList(i, end).toList()) else ShelfSlot.One(items[i])
            i = end
        }
        return slots
    }
}

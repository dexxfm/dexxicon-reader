package net.dexxicon.reader.core.model

import com.google.common.truth.Truth.assertThat
import org.junit.Test

/** issue #784 — how issues are named, what the end of an issue offers, and Home's stacks. */
class MagazineTest {

    private fun day(text: String) = IssueDay.parse(text)

    private fun monthly(date: String, end: String? = null, number: String? = null) = MagazineIssue(
        magazineId = "m1",
        magazineName = "Field & Lantern",
        date = day(date),
        precision = IssueDatePrecision.MONTH,
        endDate = end?.let(::day),
        number = number,
    )

    @Test
    fun `dates read as months, ranges and days`() {
        assertThat(IssueText.dateText(monthly("2025-03-01"))).isEqualTo("March 2025")
        assertThat(IssueText.dateText(monthly("2024-07-01", "2024-08-01"))).isEqualTo("July–August 2024")
        assertThat(IssueText.dateText(monthly("2024-07-01", "2024-08-01"), withYear = false)).isEqualTo("July–August")
        assertThat(IssueText.dateText(monthly("2024-12-01", "2025-01-01"))).isEqualTo("December 2024 – January 2025")
        val daily = MagazineIssue(date = day("2025-03-12"), precision = IssueDatePrecision.DAY)
        assertThat(IssueText.dateText(daily)).isEqualTo("March 12, 2025")
        val yearly = MagazineIssue(date = day("2024-01-01"), precision = IssueDatePrecision.YEAR)
        assertThat(IssueText.dateText(yearly)).isEqualTo("2024")
        assertThat(IssueText.dateText(yearly, withYear = false)).isNull()
        assertThat(IssueText.dateText(MagazineIssue())).isNull()
    }

    @Test
    fun `day parsing takes a timestamp's date and refuses nonsense`() {
        assertThat(IssueDay.parse("2025-03-12T00:00:00Z")).isEqualTo(IssueDay(2025, 3, 12))
        assertThat(IssueDay.parse("2025-13-01")).isNull()
        assertThat(IssueDay.parse("March")).isNull()
        assertThat(IssueDay.parse(null)).isNull()
    }

    @Test
    fun `numbers drop a stored decimal's zero and join double issues`() {
        assertThat(IssueText.number(MagazineIssue(number = "27.0"))).isEqualTo("No. 27")
        assertThat(IssueText.number(MagazineIssue(number = "27.5"))).isEqualTo("No. 27.5")
        assertThat(IssueText.number(MagazineIssue(number = "7", numberEnd = "8"))).isEqualTo("No. 7–8")
        assertThat(IssueText.number(MagazineIssue(number = "12", volume = "3"))).isEqualTo("Vol. 3, No. 12")
        assertThat(IssueText.number(MagazineIssue())).isNull()
    }

    @Test
    fun `the label on the cover wins, with the year added when it lacks one`() {
        val special = monthly("2025-04-01").copy(label = "Spring special", special = true)
        assertThat(IssueText.name(special)).isEqualTo("Spring special 2025")
        assertThat(IssueText.shortTitle(special, "file.pdf")).isEqualTo("Spring special")
        assertThat(IssueText.note(special)).isEqualTo("Special issue")
        assertThat(IssueText.name(monthly("2025-04-01").copy(label = "Best of 2024"))).isEqualTo("Best of 2024")
    }

    @Test
    fun `book details line, notes and fallbacks`() {
        val double = monthly("2024-07-01", "2024-08-01", number = "27")
        assertThat(IssueText.detailLine(double, "file.pdf")).isEqualTo("July–August 2024 · No. 27")
        // issue #794 — a two-month date is double only against a monthly's usual one month.
        assertThat(IssueText.note(double, usualMonths = 1)).isEqualTo("Double issue")
        assertThat(IssueText.note(double)).isNull()
        assertThat(IssueText.note(monthly("2024-09-01"), usualMonths = 1)).isNull()
        // Only a number: it's the name, and isn't said twice.
        assertThat(IssueText.detailLine(MagazineIssue(number = "4"), "file.pdf")).isEqualTo("No. 4")
        assertThat(IssueText.title(MagazineIssue(), "Issue file")).isEqualTo("Issue file")
        assertThat(IssueText.shortTitle(MagazineIssue(date = day("2024-01-01"), precision = IssueDatePrecision.YEAR), "x")).isEqualTo("2024")
    }

    @Test
    fun `month spans count calendar months`() {
        assertThat(monthly("2025-03-01").monthSpan).isEqualTo(1)
        assertThat(monthly("2024-07-01", "2024-08-01").monthSpan).isEqualTo(2)
        assertThat(monthly("2024-06-01", "2024-08-01").monthSpan).isEqualTo(3)
        assertThat(monthly("2024-12-01", "2025-02-01").monthSpan).isEqualTo(3)
        // A day-dated weekly, a year-dated annual and an undated issue have no span.
        assertThat(MagazineIssue(date = day("2025-03-30"), endDate = day("2025-04-05"), precision = IssueDatePrecision.DAY).monthSpan).isNull()
        assertThat(MagazineIssue(date = day("2024-01-01"), precision = IssueDatePrecision.YEAR).monthSpan).isNull()
        assertThat(MagazineIssue().monthSpan).isNull()
    }

    @Test
    fun `a quarterly's seasons and a bi-monthly's issues aren't double issues`() {
        // issue #794 — Summer (June–August) of a quarterly was labelled "Double issue".
        val quarterly = listOf(
            monthly("2024-03-01", "2024-05-01"), monthly("2024-06-01", "2024-08-01"),
            monthly("2024-09-01", "2024-11-01"), monthly("2024-12-01", "2025-02-01"),
        )
        val usual = IssueText.usualMonths(quarterly)
        assertThat(usual).isEqualTo(3)
        quarterly.forEach { assertThat(IssueText.note(it, usual)).isNull() }
        val bimonthly = listOf(monthly("2024-01-01", "2024-02-01"), monthly("2024-03-01", "2024-04-01"), monthly("2024-05-01", "2024-06-01"))
        assertThat(IssueText.usualMonths(bimonthly)).isEqualTo(2)
        bimonthly.forEach { assertThat(it.isDouble(2)).isFalse() }
        // Without the other issues a date alone says nothing.
        assertThat(monthly("2024-06-01", "2024-08-01").isDouble()).isFalse()
    }

    @Test
    fun `a monthly's two-month issue and two numbers are double issues`() {
        val monthlies = listOf(monthly("2024-05-01"), monthly("2024-06-01"), monthly("2024-07-01", "2024-08-01"), monthly("2024-09-01"))
        val usual = IssueText.usualMonths(monthlies)
        assertThat(usual).isEqualTo(1)
        assertThat(monthlies.map { it.isDouble(usual) }).containsExactly(false, false, true, false).inOrder()
        // Two numbers are double whatever the dates; the same number twice isn't.
        assertThat(MagazineIssue(number = "7", numberEnd = "8").isDouble()).isTrue()
        assertThat(MagazineIssue(number = "27", numberEnd = "27.0").isDouble()).isFalse()
        assertThat(MagazineIssue(number = "7", numberEnd = "7").isDouble()).isFalse()
    }

    @Test
    fun `the usual span needs two issues, skips specials and takes the shorter on a tie`() {
        assertThat(IssueText.usualMonths(listOf(monthly("2024-07-01", "2024-08-01")))).isNull()
        assertThat(IssueText.usualMonths(emptyList())).isNull()
        val withSpecial = listOf(
            monthly("2024-01-01"), monthly("2024-02-01"),
            monthly("2024-03-01", "2024-06-01").copy(special = true), monthly("2024-07-01", "2024-08-01"),
        )
        assertThat(IssueText.usualMonths(withSpecial)).isEqualTo(1)
        assertThat(IssueText.usualMonths(listOf(monthly("2024-01-01"), monthly("2024-02-01", "2024-03-01")))).isEqualTo(1)
    }

    @Test
    fun `ranges and counts`() {
        assertThat(IssueText.range(monthly("2025-01-01"), monthly("2025-03-01"))).isEqualTo("January to March 2025")
        assertThat(IssueText.range(monthly("2024-12-01"), monthly("2025-02-01"))).isEqualTo("December 2024 to February 2025")
        assertThat(IssueText.range(monthly("2025-03-01"), monthly("2025-03-01"))).isEqualTo("March 2025")
        assertThat(IssueText.range(MagazineIssue(), monthly("2025-03-01"))).isNull()
        assertThat(IssueText.count(1)).isEqualTo("1 issue")
        assertThat(IssueText.count(34)).isEqualTo("34 issues")
    }

    private fun entry(id: String, month: Int?, read: Boolean = false) = IssueEntry(
        serverId = "s",
        bookId = id,
        title = id,
        issue = if (month == null) MagazineIssue(magazineId = "m1") else monthly("2025-%02d-01".format(month)),
        read = read,
    )

    @Test
    fun `the next issue by date, then the unread ones after it`() {
        val issues = listOf(
            entry("jan", 1, read = true), entry("feb", 2), entry("mar", 3), entry("apr", 4, read = true),
            entry("may", 5), entry("jun", 6), entry("jul", 7), entry("aug", 8),
        )
        val plan = IssueEnd.plan(issues, "feb")
        assertThat(plan.upToDate).isFalse()
        assertThat(plan.next?.bookId).isEqualTo("mar")
        // April is read: skipped. Three shown, all four counted.
        assertThat(plan.afterThat.map { it.bookId }).containsExactly("may", "jun", "jul").inOrder()
        assertThat(plan.moreUnread).isEqualTo(4)
        assertThat(plan.olderUnread).isEmpty()
        // issue #794 — the plan carries the magazine's usual months for its rows.
        assertThat(plan.usualMonths).isEqualTo(1)
    }

    @Test
    fun `finishing the newest issue is up to date, with older unread ones newest first`() {
        val issues = listOf(entry("jan", 1), entry("feb", 2, read = true), entry("mar", 3), entry("apr", 4))
        val plan = IssueEnd.plan(issues, "apr")
        assertThat(plan.upToDate).isTrue()
        assertThat(plan.next).isNull()
        assertThat(plan.newest?.bookId).isEqualTo("apr")
        assertThat(plan.olderUnread.map { it.bookId }).containsExactly("mar", "jan").inOrder()
    }

    @Test
    fun `undated issues never come next after a dated one, and an unknown book offers nothing`() {
        val issues = listOf(entry("jan", 1), entry("feb", 2), entry("mar", 3), entry("undated", null), entry("undated2", null))
        val plan = IssueEnd.plan(issues, "mar")
        assertThat(plan.upToDate).isTrue()
        assertThat(plan.newest?.bookId).isEqualTo("mar")
        assertThat(plan.olderUnread.map { it.bookId }).containsExactly("feb", "jan").inOrder()
        assertThat(IssueEnd.plan(issues, "feb").afterThat).isEmpty()
        // An undated one is followed by the next in the server's order.
        assertThat(IssueEnd.plan(issues, "undated").next?.bookId).isEqualTo("undated2")
        val none = IssueEnd.plan(issues, "missing")
        assertThat(none.next).isNull()
        assertThat(none.upToDate).isFalse()
    }

    @Test
    fun `issues of one magazine added together stack, apart they don't`() {
        val shelf = listOf("a3" to "A", "a2" to "A", "book1" to null, "b2" to "B", "a1" to "A", "c2" to "C", "c1" to "C")
        val slots = IssueStacks.stack(shelf) { it.second }
        assertThat(slots).containsExactly(
            ShelfSlot.Stack(listOf("a3" to "A", "a2" to "A")),
            ShelfSlot.One("book1" to null),
            ShelfSlot.One("b2" to "B"),
            ShelfSlot.One("a1" to "A"),
            ShelfSlot.Stack(listOf("c2" to "C", "c1" to "C")),
        ).inOrder()
        // Two books in no magazine side by side never stack.
        assertThat(IssueStacks.stack(listOf("x" to null, "y" to null)) { it.second }).hasSize(2)
    }
}

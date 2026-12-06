package net.dexxicon.reader.core.data.social

import com.google.common.truth.Truth.assertThat
import net.dexxicon.reader.core.model.BookGroup
import net.dexxicon.reader.core.model.BookGroupKind
import net.dexxicon.reader.core.model.BookSummary
import net.dexxicon.reader.core.model.ContentFormat
import net.dexxicon.reader.core.serverapi.hardcover.HardcoverAuthor
import net.dexxicon.reader.core.serverapi.hardcover.HardcoverBook
import net.dexxicon.reader.core.serverapi.hardcover.HardcoverContribution
import net.dexxicon.reader.core.serverapi.hardcover.HardcoverImage
import net.dexxicon.reader.core.serverapi.hardcover.HardcoverTrendingPeriod
import org.junit.Test

/** issue #576 — Trending's list, lines and the library match. */
class TrendingRulesTest {

    private fun hc(id: Int, title: String?, author: String? = "Andy Weir") = HardcoverBook(
        id = id,
        slug = "book-$id",
        title = title,
        pages = 496,
        rating = 4.4567,
        ratingsCount = 9672,
        usersCount = 20523,
        releaseYear = 2021,
        image = HardcoverImage("https://x/$id.jpg"),
        contributions = listOfNotNull(author?.let { HardcoverContribution(HardcoverAuthor(it)) }),
    )

    private fun summary(title: String, vararg authors: String, format: ContentFormat = ContentFormat.EPUB, group: BookGroup? = null) =
        BookSummary(id = title.hashCode().toString(), serverId = "s1", title = title, authors = authors.toList(), format = format, opensGroup = group)

    @Test
    fun theSavedPeriodOrThisMonth() {
        assertThat(TrendingRules.period("WEEK")).isEqualTo(HardcoverTrendingPeriod.WEEK)
        assertThat(TrendingRules.period(null)).isEqualTo(HardcoverTrendingPeriod.MONTH)
        assertThat(TrendingRules.period("fortnight")).isEqualTo(HardcoverTrendingPeriod.MONTH)
        assertThat(HardcoverTrendingPeriod.entries.map(TrendingRules::periodLabel))
            .containsExactly("This week", "This month", "Last 3 months", "This year", "All time").inOrder()
        assertThat(TrendingRules.periodLine(HardcoverTrendingPeriod.WEEK)).isEqualTo("The books Hardcover readers added most this week.")
    }

    @Test
    fun aPageKeepsHardcoversOrderRanksFromTheOffsetAndSkipsBooksWithoutATitle() {
        val page = TrendingRules.page(
            ids = listOf(30, 10, 20, 40),
            books = listOf(hc(10, "Ten"), hc(20, null), hc(30, "Thirty")),
            offset = 20,
            limit = 4,
        )
        assertThat(page.books.map { it.id to it.rank }).containsExactly(30 to 21, 10 to 22).inOrder()
        assertThat(page.hasMore).isTrue()
        assertThat(TrendingRules.page(listOf(10), listOf(hc(10, "Ten")), 0, 20).hasMore).isFalse()
        val first = page.books.first()
        assertThat(first.author).isEqualTo("Andy Weir")
        assertThat(first.coverUrl).isEqualTo("https://x/30.jpg")
        assertThat(first.webUrl).isEqualTo("https://hardcover.app/books/book-30")
    }

    @Test
    fun linesForARowAndTheBook() {
        val book = TrendingRules.book(1, hc(1, "Project Hail Mary"))!!
        assertThat(TrendingRules.rowLine(book)).isEqualTo("4.5 · 20,523 readers")
        assertThat(TrendingRules.byLine(book)).isEqualTo("Andy Weir · 2021 · 496 pages")
        assertThat(TrendingRules.ratingLine(book)).isEqualTo("4.5 · 9,672 ratings · 20,523 readers")
        val bare = book.copy(rating = null, readers = 1, ratingsCount = null, year = null, pages = null, author = null)
        assertThat(TrendingRules.rowLine(bare)).isEqualTo("1 reader")
        assertThat(TrendingRules.byLine(bare)).isNull()
        assertThat(TrendingRules.libraryLine(SocialLibraryLink("s1", "BookOrbit", bookId = "9"))).isEqualTo("In your library · BookOrbit")
        assertThat(TrendingRules.grouped(1234567)).isEqualTo("1,234,567")
        assertThat(TrendingRules.grouped(999)).isEqualTo("999")
        assertThat(TrendingRules.stars(4.0)).isEqualTo("4.0")
    }

    @Test
    fun aServerBookIsTheTrendingBookWithTheSameTitleAndASharedSurname() {
        assertThat(TrendingRules.sameBook("Project Hail Mary", "Andy Weir", summary("Project Hail Mary: A Novel", "Weir, Andy"))).isTrue()
        assertThat(TrendingRules.sameBook("The Hunger Games", "Suzanne Collins", summary("Hunger Games", "Suzanne Collins"))).isTrue()
        // A server book without authors still counts on its title.
        assertThat(TrendingRules.sameBook("Project Hail Mary", "Andy Weir", summary("Project Hail Mary"))).isTrue()
        assertThat(TrendingRules.sameBook("Project Hail Mary", "Andy Weir", summary("Project Hail Mary", "Someone Else"))).isFalse()
        assertThat(TrendingRules.sameBook("Dungeon Crawler Carl", "Matt Dinniman", summary("Carl's Doomsday Scenario", "Matt Dinniman"))).isFalse()
        val series = BookGroup("s1", BookGroupKind.SERIES, "7", "Dungeon Crawler Carl")
        assertThat(TrendingRules.sameBook("Dungeon Crawler Carl", "Matt Dinniman", summary("Dungeon Crawler Carl", "Matt Dinniman", group = series))).isFalse()
    }

    @Test
    fun thePickIsAnEbookBeforeAnAudiobook() {
        val audio = summary("Project Hail Mary", "Andy Weir", format = ContentFormat.AUDIOBOOK)
        val epub = summary("Project Hail Mary", "Andy Weir").copy(id = "e")
        val other = summary("The Martian", "Andy Weir")
        assertThat(TrendingRules.pick("Project Hail Mary", "Andy Weir", listOf(audio, other, epub))).isEqualTo(epub)
        assertThat(TrendingRules.pick("Project Hail Mary", "Andy Weir", listOf(audio))).isEqualTo(audio)
        assertThat(TrendingRules.pick("Project Hail Mary", "Andy Weir", listOf(other))).isNull()
    }

    @Test
    fun friendsLineNamesTwoPeopleThenCountsTheRest() {
        fun entry(id: String, name: String, verb: SocialVerb) = SocialEntry(
            key = "hc:$id", person = SocialPerson(SocialKind.HARDCOVER, id, name), verb = verb, title = "T", author = null,
            coverUrl = null, rating = null, text = null, spoilers = false, at = null, bookKey = "hc:1", source = SocialSource.Hardcover,
        )
        assertThat(TrendingRules.friendsLine(emptyList())).isNull()
        assertThat(TrendingRules.friendsLine(listOf(entry("1", "Maya", SocialVerb.FINISHED), entry("2", "Theo", SocialVerb.READING))))
            .isEqualTo("Maya read it · Theo is reading it")
        val many = listOf(
            entry("1", "Maya", SocialVerb.REVIEWED),
            entry("1", "Maya", SocialVerb.FINISHED),
            entry("2", "Theo", SocialVerb.WANTS),
            entry("3", "Rosa", SocialVerb.READING),
            entry("4", "Ann", SocialVerb.READING),
        )
        assertThat(TrendingRules.friendsLine(many)).isEqualTo("Maya reviewed it · Theo wants to read it · +2 more")
    }
}

package net.dexxicon.reader.core.data.sites

import com.google.common.truth.Truth.assertThat
import net.dexxicon.reader.core.data.social.SocialLibraryLink
import net.dexxicon.reader.core.data.social.SocialRules
import net.dexxicon.reader.core.model.BookGroup
import net.dexxicon.reader.core.model.BookGroupKind
import net.dexxicon.reader.core.model.BookSummary
import net.dexxicon.reader.core.serverapi.mal.MalListStatus
import net.dexxicon.reader.core.serverapi.mal.MalManga
import net.dexxicon.reader.core.serverapi.mal.MalRankingType
import net.dexxicon.reader.core.serverapi.mal.MalStatus
import org.junit.Test

/** issues #595, #596 — Trending by service, and MyAnimeList's rows and book page. */
class MalTrendingRulesTest {

    private fun manga(
        id: Int = 2,
        title: String = "Berserk",
        english: String? = null,
        authors: List<String> = listOf("Kentarou Miura"),
        mean: Double? = 9.47,
        rank: Int? = 1,
        members: Int? = 1_000_000,
        mediaType: String? = "manga",
        publishing: String? = "currently_publishing",
    ) = MalManga(id, title, english, emptyList(), null, null, mean, rank, null, members, mediaType, publishing, 41, null, authors, "Guts.", null)

    private fun book(title: String, series: String? = null, authors: List<String> = listOf("Kentarou Miura"), group: Boolean = false) =
        BookSummary(
            id = title, serverId = "s", title = title, authors = authors, series = series,
            opensGroup = if (group) BookGroup("s", BookGroupKind.SERIES, "g", title) else null,
        )

    @Test
    fun `services list only the sites you're signed in to, in menu order`() {
        assertThat(MalTrendingRules.services(hardcover = true, myAnimeList = true))
            .containsExactly(TrendingService.HARDCOVER, TrendingService.MYANIMELIST).inOrder()
        assertThat(MalTrendingRules.services(hardcover = false, myAnimeList = true)).containsExactly(TrendingService.MYANIMELIST)
        assertThat(MalTrendingRules.services(hardcover = false, myAnimeList = false)).isEmpty()
    }

    @Test
    fun `the last service picked comes back while you're still signed in to it`() {
        val both = listOf(TrendingService.HARDCOVER, TrendingService.MYANIMELIST)
        assertThat(MalTrendingRules.service("MYANIMELIST", both)).isEqualTo(TrendingService.MYANIMELIST)
        assertThat(MalTrendingRules.service(null, both)).isEqualTo(TrendingService.HARDCOVER)
        assertThat(MalTrendingRules.service("MYANIMELIST", listOf(TrendingService.HARDCOVER))).isEqualTo(TrendingService.HARDCOVER)
        assertThat(MalTrendingRules.service("nonsense", both)).isEqualTo(TrendingService.HARDCOVER)
        assertThat(MalTrendingRules.service("HARDCOVER", emptyList())).isNull()
    }

    @Test
    fun `the ranking picked is remembered, Top manga otherwise`() {
        assertThat(MalTrendingRules.ranking("MANHWA")).isEqualTo(MalRankingType.MANHWA)
        assertThat(MalTrendingRules.ranking(null)).isEqualTo(MalRankingType.ALL)
        assertThat(MalTrendingRules.ranking("gone")).isEqualTo(MalRankingType.ALL)
    }

    @Test
    fun `every ranking says what its list is`() {
        assertThat(MalTrendingRules.rankingLine(MalRankingType.ALL)).isEqualTo("MyAnimeList’s highest scored manga, from every member.")
        MalRankingType.entries.forEach { assertThat(MalTrendingRules.rankingLine(it)).isNotEmpty() }
    }

    @Test
    fun `a row shows the mean score and members`() {
        val berserk = MalTrendingRules.book(1, manga())
        assertThat(MalTrendingRules.rowLine(berserk)).isEqualTo("9.47 · 1m members")
        assertThat(MalTrendingRules.rowLine(MalTrendingRules.book(2, manga(mean = 9.0, members = 380_123)))).isEqualTo("9 · 380k members")
        assertThat(MalTrendingRules.rowLine(MalTrendingRules.book(3, manga(mean = 8.5, members = 1)))).isEqualTo("8.5 · 1 member")
        // MAL sends 0 for a manga nobody has scored yet.
        assertThat(MalTrendingRules.book(4, manga(mean = 0.0)).mean).isNull()
        assertThat(MalTrendingRules.rowLine(MalTrendingRules.book(4, manga(mean = null, members = null)))).isNull()
    }

    @Test
    fun `the book page shows score, rank and members, and who made it`() {
        val frieren = MalTrendingRules.book(
            4,
            manga(id = 126287, title = "Sousou no Frieren", authors = listOf("Kanehito Yamada", "Tsukasa Abe"), mean = 9.03, rank = 4, members = 380_000),
        )
        assertThat(MalTrendingRules.statsLine(frieren)).isEqualTo("9.03 · #4 · 380k members")
        assertThat(MalTrendingRules.byLine(frieren)).isEqualTo("Kanehito Yamada, Tsukasa Abe · Manga · Publishing")
        assertThat(MalTrendingRules.byLine(MalTrendingRules.book(1, manga(authors = emptyList(), mediaType = "light_novel", publishing = "finished"))))
            .isEqualTo("Light novel · Finished")
        assertThat(frieren.webUrl).isEqualTo("https://myanimelist.net/manga/126287")
    }

    @Test
    fun `the page title names the ranking it came from`() {
        assertThat(MalTrendingRules.heading(MalRankingType.ALL, 4)).isEqualTo("Top manga on MyAnimeList · #4")
        assertThat(MalTrendingRules.heading(MalRankingType.POPULAR, 12)).isEqualTo("Most popular on MyAnimeList · #12")
        assertThat(MalTrendingRules.heading(null, 4)).isEqualTo("MyAnimeList")
        assertThat(MalTrendingRules.heading(MalRankingType.ALL, 0)).isEqualTo("MyAnimeList")
    }

    @Test
    fun `in your library names the server and how many volumes it has`() {
        val link = SocialLibraryLink("s", "Saltmarsh", bookId = "b1", seriesName = "Berserk")
        assertThat(MalTrendingRules.libraryLine(link, 41)).isEqualTo("In your library · Saltmarsh · 41 volumes")
        assertThat(MalTrendingRules.libraryLine(link, 1)).isEqualTo("In your library · Saltmarsh · 1 volume")
        assertThat(MalTrendingRules.libraryLine(link, null)).isEqualTo("In your library · Saltmarsh")
    }

    @Test
    fun `your list status reads like the details panel`() {
        assertThat(MalTrendingRules.yourStatus(null)).isNull()
        assertThat(MalTrendingRules.yourStatus(MalListStatus(MalStatus.PLAN_TO_READ, 0, 0, 0, false, emptyList(), null))).isEqualTo("Plan to read")
        assertThat(MalTrendingRules.yourStatus(MalListStatus(MalStatus.READING, 8, 6, 48, false, emptyList(), null))).isEqualTo("Reading, vol. 6, ch. 48")
    }

    @Test
    fun `a server book is picked when its series is the manga, by the same test sync uses`() {
        val berserk = MalTrendingRules.book(1, manga())
        val results = listOf(
            book("Berserk: The Prototype", authors = listOf("Someone Else")),
            book("Berserk Vol. 2", series = "Berserk"),
        )
        assertThat(MalTrendingRules.pick(berserk, results)?.title).isEqualTo("Berserk Vol. 2")
        // A different author with the same title isn't it.
        assertThat(MalTrendingRules.pick(berserk, listOf(book("Berserk", series = "Berserk", authors = listOf("Ann Other"))))).isNull()
        // A series card (Kavita) isn't a volume to open.
        assertThat(MalTrendingRules.pick(berserk, listOf(book("Berserk", series = "Berserk", group = true)))).isNull()
    }

    @Test
    fun `the English title is searched too, before the subtitle`() {
        val frieren = MalTrendingRules.book(1, manga(title = "Sousou no Frieren", english = "Frieren: Beyond Journey's End"))
        assertThat(MalTrendingRules.searchTitles(frieren)).containsExactly("Sousou no Frieren", "Frieren").inOrder()
        val same = MalTrendingRules.book(1, manga(title = "Monster", english = "Monster"))
        assertThat(MalTrendingRules.searchTitles(same)).containsExactly("Monster")
    }

    @Test
    fun `a friend's Hardcover entry gives its book id, other sources none`() {
        assertThat(SocialRules.hardcoverBookId("hc:428")).isEqualTo(428)
        assertThat(SocialRules.hardcoverBookId("kv:server:12")).isNull()
        assertThat(SocialRules.hardcoverBookId("hc:")).isNull()
        assertThat(SocialRules.hardcoverBookId(null)).isNull()
    }
}

package net.dexxicon.reader.core.data.sites

import com.google.common.truth.Truth.assertThat
import kotlinx.datetime.LocalDate
import net.dexxicon.reader.core.model.AggregatedBook
import net.dexxicon.reader.core.model.BookCopy
import net.dexxicon.reader.core.model.BookGroup
import net.dexxicon.reader.core.model.BookGroupKind
import net.dexxicon.reader.core.model.BookSummary
import net.dexxicon.reader.core.model.ContentFormat
import net.dexxicon.reader.core.model.ReadingStatus
import net.dexxicon.reader.core.model.ServerType
import net.dexxicon.reader.core.serverapi.comicvine.CvVolume
import net.dexxicon.reader.core.serverapi.mal.MalListStatus
import net.dexxicon.reader.core.serverapi.mal.MalManga
import net.dexxicon.reader.core.serverapi.mal.MalStatus
import net.dexxicon.reader.core.serverapi.metron.MtCollectionItem
import net.dexxicon.reader.core.serverapi.metron.MtIssueSummary
import net.dexxicon.reader.core.serverapi.metron.MtSeriesRef
import org.junit.Test

/** issues #585, #586, #587 — the pure rules behind MyAnimeList, Comic Vine and Metron. */
class SiteRulesTest {

    private fun book(title: String, series: String? = null, index: Double? = null, format: ContentFormat = ContentFormat.COMIC) =
        BookSummary(id = "b", serverId = "s", title = title, series = series, seriesIndex = index, format = format)

    private fun manga(id: Int, title: String, english: String? = null, synonyms: List<String> = emptyList(), authors: List<String> = emptyList(), members: Int = 0) =
        MalManga(id, title, english, synonyms, null, null, null, null, null, members, "manga", null, 12, null, authors, null, null)

    private fun status(s: MalStatus?, score: Int = 0, volumes: Int = 0, chapters: Int = 0) =
        MalListStatus(s, score, volumes, chapters, false, emptyList(), null)

    @Test
    fun `volumes, chapters and issue numbers are read off titles`() {
        assertThat(SiteRules.volumeOf("Moonlit Ferry Vol. 6", null)).isEqualTo(6)
        assertThat(SiteRules.volumeOf("Moonlit Ferry Volume 06", null)).isEqualTo(6)
        assertThat(SiteRules.volumeOf("Moonlit Ferry v03", null)).isEqualTo(3)
        assertThat(SiteRules.volumeOf("Moonlit Ferry", 4.0)).isEqualTo(4)
        // A chapter's series index isn't a volume.
        assertThat(SiteRules.volumeOf("Moonlit Ferry Ch. 48", 48.0)).isNull()
        assertThat(SiteRules.chapterOf("Moonlit Ferry Chapter 48")).isEqualTo(48)
        assertThat(SiteRules.chapterOf("Moonlit Ferry c048")).isEqualTo(48)
        assertThat(SiteRules.chapterOf("Moonlit Ferry Vol. 6")).isNull()
        assertThat(SiteRules.issueNumberOf("Harbor Knights #7", null)).isEqualTo("7")
        assertThat(SiteRules.issueNumberOf("Harbor Knights", 7.0)).isEqualTo("7")
        assertThat(SiteRules.issueNumberOf("Harbor Knights", 7.5)).isEqualTo("7.5")
    }

    @Test
    fun `the series is the server's, else the title without its number`() {
        assertThat(SiteRules.seriesName(book("Whatever", series = "Harbor Knights (2024)"))).isEqualTo("Harbor Knights")
        assertThat(SiteRules.seriesName(book("Harbor Knights #7"))).isEqualTo("Harbor Knights")
        assertThat(SiteRules.seriesName(book("Moonlit Ferry Vol. 6"))).isEqualTo("Moonlit Ferry")
        assertThat(SiteRules.seriesName(book("Moonlit Ferry, Ch. 48"))).isEqualTo("Moonlit Ferry")
        assertThat(SiteRules.yearOf("Harbor Knights (2024)")).isEqualTo(2024)
    }

    @Test
    fun `issue numbers compare without zeros or a point nought`() {
        assertThat(SiteRules.sameNumber("007", "7")).isTrue()
        assertThat(SiteRules.sameNumber("7.0", "7")).isTrue()
        assertThat(SiteRules.sameNumber("7.1", "7")).isFalse()
        assertThat(SiteRules.sameNumber("0", "000")).isTrue()
    }

    @Test
    fun `MyAnimeList only hears about comics and books on comic servers`() {
        assertThat(SiteRules.isMangaCandidate(ServerType.BOOKORBIT, book("A", format = ContentFormat.COMIC))).isTrue()
        assertThat(SiteRules.isMangaCandidate(ServerType.KAVITA, book("A", format = ContentFormat.EPUB))).isTrue()
        assertThat(SiteRules.isMangaCandidate(ServerType.BOOKORBIT, book("A", format = ContentFormat.EPUB))).isFalse()
        assertThat(SiteRules.isMangaCandidate(ServerType.KAVITA, book("A", format = ContentFormat.AUDIOBOOK))).isFalse()
        assertThat(SiteRules.isComicCandidate(book("A", format = ContentFormat.EPUB))).isFalse()
    }

    @Test
    fun `a manga matches by any of its titles and a shared author`() {
        val hits = listOf(
            manga(1, "Tsukiyo no Watashi", english = "Moonlit Ferry", authors = listOf("Haru Isogai"), members = 300),
            manga(2, "Moonlit Ferry", authors = listOf("Someone Else"), members = 900),
        )
        assertThat(SiteRules.bestManga("Moonlit Ferry", listOf("Haru Isogai"), hits)?.id).isEqualTo(1)
        // Without authors on the server, the one most readers have.
        assertThat(SiteRules.bestManga("Moonlit Ferry", emptyList(), hits)?.id).isEqualTo(2)
        assertThat(SiteRules.bestManga("Moonlit", emptyList(), hits)).isNull()
        assertThat(SiteRules.bestManga("The Kiln", emptyList(), listOf(manga(3, "Kiln", synonyms = listOf("The Kiln"))))?.id).isEqualTo(3)
    }

    @Test
    fun `a Comic Vine run needs its year when two share a name`() {
        val runs = listOf(
            CvVolume(1, "Harbor Knights", 2019, null, 40, null, null),
            CvVolume(2, "Harbor Knights", 2024, null, 12, null, null),
        )
        assertThat(SiteRules.bestVolume("Harbor Knights", 2024, runs)?.id).isEqualTo(2)
        assertThat(SiteRules.bestVolume("Harbor Knights", null, runs)?.id).isEqualTo(1)
        assertThat(SiteRules.bestVolume("Harbor Knights", 2001, runs)).isNull()
        assertThat(SiteRules.bestVolume("Harbor Knights", 2001, runs.take(1))?.id).isEqualTo(1)
    }

    @Test
    fun `a Metron issue is the same series and number`() {
        fun hit(id: Int, series: String, year: Int, number: String) =
            MtIssueSummary(id, MtSeriesRef(id * 10, series, year), number, null, null, null, null)
        val hits = listOf(hit(1, "Harbor Knights", 2019, "7"), hit(2, "Harbor Knights", 2024, "7"), hit(3, "Harbor Knights", 2024, "8"))
        assertThat(SiteRules.bestIssue("Harbor Knights", "007", 2024, hits)?.id).isEqualTo(2)
        assertThat(SiteRules.bestIssue("Harbor Knights", "8", null, hits)?.id).isEqualTo(3)
        assertThat(SiteRules.bestIssue("Gull", "8", null, hits)).isNull()
    }

    @Test
    fun `stars become scores out of ten and Metron's whole stars`() {
        assertThat(SiteRules.malScore(4.5)).isEqualTo(9)
        assertThat(SiteRules.malScore(1.0)).isEqualTo(2)
        assertThat(SiteRules.malScore(0.0)).isNull()
        assertThat(SiteRules.starsOf(9)).isEqualTo(5)
        assertThat(SiteRules.starsOf(8)).isEqualTo(4)
        assertThat(SiteRules.starsOf(0)).isNull()
        assertThat(SiteRules.metronRating(3.5)).isEqualTo(4)
        assertThat(SiteRules.metronRating(4.0)).isEqualTo(4)
    }

    @Test
    fun `finishing a volume reads the series until its last volume`() {
        val all = MalSwitches()
        val mid = MalPlan.target(ReadingStatus.READ, 4.5, volume = 6, chapter = null, totalVolumes = 12, switches = all)
        assertThat(mid).isEqualTo(MalPushed(MalStatus.READING, 9, 6, null))
        val last = MalPlan.target(ReadingStatus.READ, null, volume = 12, chapter = null, totalVolumes = 12, switches = all)
        assertThat(last.status).isEqualTo(MalStatus.COMPLETED)
        val reading = MalPlan.target(ReadingStatus.READING, null, volume = 6, chapter = null, totalVolumes = null, switches = all)
        assertThat(reading.volumes).isEqualTo(5)
        val off = MalPlan.target(ReadingStatus.READ, 4.0, 6, null, 12, MalSwitches(status = false, progress = false, ratings = true))
        assertThat(off).isEqualTo(MalPushed(score = 8))
    }

    @Test
    fun `a volume only moves its series forward`() {
        val target = MalPushed(MalStatus.READING, 9, volumes = 3, chapters = null)
        // Rereading volume 3 of a finished series changes nothing but the score.
        assertThat(MalPlan.update(target, status(MalStatus.COMPLETED, score = 8, volumes = 12)))
            .isEqualTo(net.dexxicon.reader.core.serverapi.mal.MalStatusUpdate(score = 9))
        assertThat(MalPlan.update(target, status(MalStatus.READING, score = 9, volumes = 5))).isNull()
        assertThat(MalPlan.update(target, null))
            .isEqualTo(net.dexxicon.reader.core.serverapi.mal.MalStatusUpdate(status = MalStatus.READING, score = 9, volumesRead = 3))
        // Plan to read never replaces a status already there.
        assertThat(MalPlan.update(MalPushed(MalStatus.PLAN_TO_READ), status(MalStatus.DROPPED))).isNull()
        // A score alone doesn't put a series on the list.
        assertThat(MalPlan.update(MalPushed(score = 8), null)).isNull()
        // Dropping or holding is your call, and goes through.
        assertThat(MalPlan.update(MalPushed(MalStatus.DROPPED), status(MalStatus.COMPLETED))?.status).isEqualTo(MalStatus.DROPPED)
    }

    @Test
    fun `Metron marks read once and changes stars on items it has`() {
        val read = MetronPlan.target(ReadingStatus.READ, 3.5, readOn = true, ratingsOn = true)
        assertThat(read).isEqualTo(MetronPushed(read = true, rating = 4))
        assertThat(MetronPlan.write(read, null)).isEqualTo(MetronWrite.Scrobble(4))
        assertThat(MetronPlan.write(read, MtCollectionItem(5, 1, read = true, dateRead = null, rating = 4))).isEqualTo(MetronWrite.None)
        assertThat(MetronPlan.write(read, MtCollectionItem(5, 1, read = true, dateRead = null, rating = 2))).isEqualTo(MetronWrite.Rate(5, 4))
        // Stars on an issue not finished wait for it to be.
        val reading = MetronPlan.target(ReadingStatus.READING, 5.0, readOn = true, ratingsOn = true)
        assertThat(MetronPlan.write(reading, null)).isEqualTo(MetronWrite.None)
    }

    @Test
    fun `the pull list weeks start on Monday and say when an issue is out`() {
        val wed = LocalDate(2026, 12, 9)
        assertThat(MetronPlan.weekSpan(wed, 1)).isEqualTo(LocalDate(2026, 12, 7) to LocalDate(2026, 12, 13))
        assertThat(MetronPlan.weekSpan(wed, 2).second).isEqualTo(LocalDate(2026, 12, 20))
        assertThat(MetronPlan.outLine("2026-12-10", LocalDate(2026, 12, 7))).isEqualTo("Out Thu 10 Dec")
        assertThat(MetronPlan.outLine("2026-12-07", LocalDate(2026, 12, 7))).isNull()
    }

    @Test
    fun `a collection's name makes a MAL tag`() {
        assertThat(MalInfo.tagFor("Sunday manga")).isEqualTo("sunday-manga")
        assertThat(MalInfo.tagFor("  Best of: 2025!  ")).isEqualTo("best-of-2025")
        assertThat(MalInfo.compact(312_400)).isEqualTo("312k")
        assertThat(MalInfo.compact(1_250_000)).isEqualTo("1.2m")
    }

    @Test
    fun aMergedCardBecomesThatServersCopyAndGroupCardsAreSkipped() {
        val card = AggregatedBook(
            title = "Harbor Knights v03", series = "Harbor Knights", seriesIndex = 3.0, format = ContentFormat.COMIC,
            copies = listOf(BookCopy("one", "One", "b1"), BookCopy("two", "Two", "b2")),
        )
        val summary = card.summaryOn("two")!!
        assertThat(summary.id).isEqualTo("b2")
        assertThat(summary.serverId).isEqualTo("two")
        assertThat(SiteRules.seriesName(summary)).isEqualTo("Harbor Knights")
        assertThat(card.summaryOn("three")).isNull()
        val group = card.copy(opensGroup = BookGroup("one", BookGroupKind.SERIES, "g", "Harbor Knights"))
        assertThat(group.summaryOn("one")).isNull()
    }

    @Test
    fun aSiteThatCantBeReachedIsSaidPlainly() {
        // issue #597 — no hosts or IP addresses in what the reader sees.
        val text = SiteErrors.describe(kotlinx.io.IOException("Failed to connect to api.jikan.moe/[2a01:4f9:c010:b863::1]:443"))
        assertThat(text).isEqualTo("Couldn't reach the site. Check your connection, or try again in a minute.")
    }

    @Test
    fun theEndPagesSayWhatEachSiteGets() {
        val vol6 = MalPlan.target(ReadingStatus.READ, 4.0, 6, 48, 12, MalSwitches())
        assertThat(MalPlan.endLine(vol6, 12)).isEqualTo("Reading · 6 of 12 volumes · 48 chapters · score 8")
        val last = MalPlan.target(ReadingStatus.READ, null, 12, null, 12, MalSwitches())
        assertThat(MalPlan.endLine(last, 12)).isEqualTo("Completed · 12 of 12 volumes")
        val unknown = MalPlan.target(ReadingStatus.READ, null, 1, null, null, MalSwitches())
        assertThat(MalPlan.endLine(unknown, null)).isEqualTo("Reading · 1 volume")
        val off = MalPlan.target(ReadingStatus.READ, null, 3, null, 12, MalSwitches(status = false, progress = false))
        assertThat(MalPlan.endLine(off, 12)).isEqualTo("Nothing new to send")

        val today = LocalDate(2026, 12, 7)
        assertThat(MetronPlan.endLine(MetronPlan.target(ReadingStatus.READ, 3.5, readOn = true, ratingsOn = true), today))
            .isEqualTo("Read on 7 Dec · 4 stars · added to your collection")
        assertThat(MetronPlan.endLine(MetronPlan.target(ReadingStatus.READ, 1.0, readOn = false, ratingsOn = true), today))
            .isEqualTo("1 star")
    }
}

package net.dexxicon.reader.core.data.social

import com.google.common.truth.Truth.assertThat
import kotlin.time.Instant
import kotlinx.datetime.TimeZone
import net.dexxicon.reader.core.network.ServerUnreachableException
import net.dexxicon.reader.core.serverapi.hardcover.HardcoverAuthor
import net.dexxicon.reader.core.serverapi.hardcover.HardcoverContribution
import net.dexxicon.reader.core.serverapi.hardcover.HardcoverFriendBook
import net.dexxicon.reader.core.serverapi.hardcover.HardcoverFriendBookRef
import net.dexxicon.reader.core.serverapi.hardcover.HardcoverFriendUserBook
import net.dexxicon.reader.core.serverapi.hardcover.HardcoverRead
import net.dexxicon.reader.core.serverapi.hardcover.HardcoverUser
import net.dexxicon.reader.core.serverapi.review.KavitaReaderReview
import net.dexxicon.reader.core.serverapi.review.KavitaSeriesRef
import net.dexxicon.reader.core.serverapi.review.KavitaSeriesReview
import net.dexxicon.reader.core.serverapi.review.KavitaWriter
import org.junit.Test

/** issue #569 — how Social reads Hardcover's and Kavita's answers, dates and errors. */
class SocialRulesTest {

    private val maya = HardcoverUser(7, "mayar", "Maya R.")
    private val book = HardcoverFriendBookRef(
        id = 188628,
        title = "Middlemarch",
        slug = "middlemarch",
        contributions = listOf(
            HardcoverContribution(HardcoverAuthor("Tyler Jacobson"), contribution = "Cover Artist"),
            HardcoverContribution(HardcoverAuthor("George Eliot"), contribution = "Author"),
        ),
    )

    private fun row(userBook: HardcoverFriendUserBook, user: HardcoverUser = maya) = HardcoverFriendBook(user, book, userBook)

    @Test
    fun aHardcoverReviewIsAReviewWithItsStarsAndSpoilerFlag() {
        val here = SocialLibraryLink("s1", "BookOrbit", bookId = "42")
        val entry = SocialRules.fromHardcover(
            row(
                HardcoverFriendUserBook(
                    id = 9, statusId = 3, rating = 4.5, reviewRaw = " Slow, then wonderful. ", hasReview = true,
                    reviewHasSpoilers = true, reviewedAt = "2026-12-03T10:00:00+00:00", updatedAt = "2026-12-04T10:00:00+00:00",
                ),
            ),
        ) { if (it == 188628) here else null }!!
        assertThat(entry.verb).isEqualTo(SocialVerb.REVIEWED)
        assertThat(entry.text).isEqualTo("Slow, then wonderful.")
        assertThat(entry.rating).isEqualTo(4.5)
        assertThat(entry.spoilers).isTrue()
        assertThat(entry.at).isEqualTo("2026-12-03T10:00:00+00:00")
        assertThat(entry.author).isEqualTo("George Eliot")
        assertThat(entry.library).isEqualTo(here)
        assertThat(entry.webUrl).isEqualTo("https://hardcover.app/books/middlemarch")
        assertThat(entry.person.name).isEqualTo("Maya R.")
        assertThat(entry.person.handle).isEqualTo("mayar")
        assertThat(entry.bookKey).isEqualTo("hc:188628")
    }

    @Test
    fun withoutAReviewTheStatusSaysWhatTheyDid() {
        val reading = SocialRules.fromHardcover(
            row(HardcoverFriendUserBook(id = 1, statusId = 2, reads = listOf(HardcoverRead(id = 3, startedAt = "2026-11-30", progress = 41.4)))),
        ) { null }!!
        assertThat(reading.verb).isEqualTo(SocialVerb.READING)
        assertThat(reading.progress).isEqualTo(41)
        assertThat(SocialRules.shortLine(reading)).isEqualTo("Reading, 41%")
        assertThat(reading.at).isEqualTo("2026-11-30")

        val finished = SocialRules.fromHardcover(
            row(HardcoverFriendUserBook(id = 2, statusId = 3, rating = 5.0, reads = listOf(HardcoverRead(id = 4, finishedAt = "2025-03-02")))),
        ) { null }!!
        assertThat(finished.verb).isEqualTo(SocialVerb.FINISHED)
        assertThat(finished.progress).isNull()
        assertThat(SocialRules.shortLine(finished)).isEqualTo("Read in 2025")

        val wants = SocialRules.fromHardcover(row(HardcoverFriendUserBook(id = 5, statusId = 1, updatedAt = "2026-12-01"))) { null }!!
        assertThat(wants.verb).isEqualTo(SocialVerb.WANTS)
        assertThat(wants.at).isEqualTo("2026-12-01")
    }

    @Test
    fun pausedStoppedAndIgnoredBooksAreLeftOut() {
        listOf(4, 5, 6, null).forEach { status ->
            assertThat(SocialRules.fromHardcover(row(HardcoverFriendUserBook(id = 1, statusId = status))) { null }).isNull()
        }
        // A blank review doesn't make it a review.
        val blank = SocialRules.fromHardcover(row(HardcoverFriendUserBook(id = 1, statusId = 3, reviewRaw = "  ", hasReview = true))) { null }!!
        assertThat(blank.verb).isEqualTo(SocialVerb.FINISHED)
    }

    private val kavita = SocialSource("k1", SocialKind.KAVITA, "Home Kavita")

    @Test
    fun aKavitaReviewIsTheSeriesWithPlainTextAndHalfStars() {
        val entry = SocialRules.fromKavita(
            kavita,
            readerId = 3,
            review = KavitaReaderReview(
                id = 11, body = "<p>Every page is a poster.</p><p>Read it&nbsp;big.</p>", seriesId = 12, username = "sam",
                rating = 4.5f, series = KavitaSeriesRef(12, "Saga", 2), createdUtc = "2026-12-02T08:30:00.1234567",
                writers = listOf(KavitaWriter("Brian K. Vaughan")),
            ),
            coverUrl = "https://kavita.test/api/Image/series-cover?seriesId=12",
        )!!
        assertThat(entry.verb).isEqualTo(SocialVerb.REVIEWED_SERIES)
        assertThat(entry.text).isEqualTo("Every page is a poster.\n\nRead it big.")
        assertThat(entry.rating).isEqualTo(4.5)
        assertThat(entry.title).isEqualTo("Saga")
        assertThat(entry.author).isEqualTo("Brian K. Vaughan")
        assertThat(entry.library).isEqualTo(SocialLibraryLink("k1", "Home Kavita", seriesId = "12", seriesName = "Saga"))
        assertThat(entry.person.serverId).isEqualTo("k1")
        assertThat(entry.source.label).isEqualTo("Kavita · Home Kavita")
        assertThat(entry.key).isEqualTo("kv:k1:3:12")
    }

    @Test
    fun kavitaChapterReviewsEmptyBodiesAndUnratedAreHandled() {
        assertThat(SocialRules.fromKavita(kavita, 3, KavitaReaderReview(body = "Hi", seriesId = 1, chapterId = 5), "c")).isNull()
        assertThat(SocialRules.fromKavita(kavita, 3, KavitaReaderReview(body = "<p> </p>", seriesId = 1), "c")).isNull()
        assertThat(SocialRules.fromKavita(kavita, 3, KavitaReaderReview(body = "Fine", seriesId = 1, rating = 0f), "c")!!.rating).isNull()
        assertThat(SocialRules.kavitaStars(3.7f)).isEqualTo(3.5)
    }

    @Test
    fun aSeriesPageReviewLeavesOutKavitaPlusReviews() {
        val mine = KavitaSeriesReview(body = "<b>Great</b>", bodyJustText = "Great", seriesId = 12, username = "sam", userId = 3, rating = 5f)
        assertThat(SocialRules.fromKavitaSeries(kavita, "12", "Saga", null, mine)!!.text).isEqualTo("Great")
        assertThat(SocialRules.fromKavitaSeries(kavita, "12", "Saga", null, mine.copy(isExternal = true))).isNull()
    }

    @Test
    fun theFeedIsNewestFirstAcrossSourcesWithUndatedLast() {
        fun e(key: String, at: String?) = SocialEntry(
            key, SocialPerson(SocialKind.HARDCOVER, key, key), SocialVerb.FINISHED, "T", null, null, null, null, false, at,
            bookKey = key, source = SocialSource.Hardcover,
        )
        val merged = SocialRules.merge(
            listOf(
                listOf(e("a", "2026-12-01T09:00:00+00:00"), e("b", null)),
                listOf(e("c", "2026-12-03T08:00:00.1234567"), e("a", "2026-12-01T09:00:00+00:00")),
            ),
        )
        assertThat(merged.map { it.key }).containsExactly("c", "a", "b").inOrder()
    }

    @Test
    fun summaryCountsReviewsAndReading() {
        fun e(verb: SocialVerb, text: String?) = SocialEntry(
            "$verb$text", SocialPerson(SocialKind.HARDCOVER, "1", "x"), verb, "T", null, null, null, text, false, null,
            bookKey = "b", source = SocialSource.Hardcover,
        )
        assertThat(SocialRules.summary(listOf(e(SocialVerb.REVIEWED, "a"), e(SocialVerb.REVIEWED, "b"), e(SocialVerb.READING, null))))
            .isEqualTo("2 reviews · 1 reading")
        assertThat(SocialRules.summary(listOf(e(SocialVerb.FINISHED, null)))).isEqualTo("1 finished")
    }

    @Test
    fun whenLabelsAreShortAndDatesReadable() {
        val zone = TimeZone.UTC
        val now = Instant.parse("2026-12-06T15:00:00Z")
        assertThat(SocialRules.whenLabel("2026-12-06T14:59:40Z", now, zone)).isEqualTo("Just now")
        assertThat(SocialRules.whenLabel("2026-12-06T14:20:00Z", now, zone)).isEqualTo("40 min")
        assertThat(SocialRules.whenLabel("2026-12-06T12:00:00+00:00", now, zone)).isEqualTo("3 h")
        assertThat(SocialRules.whenLabel("2026-12-05T20:00:00", now, zone)).isEqualTo("Yesterday")
        assertThat(SocialRules.whenLabel("2026-12-04", now, zone)).isEqualTo("2 d")
        assertThat(SocialRules.whenLabel("2026-11-03T10:00:00Z", now, zone)).isEqualTo("3 Nov")
        assertThat(SocialRules.whenLabel("2025-03-03T10:00:00Z", now, zone)).isEqualTo("3 Mar 2025")
        assertThat(SocialRules.whenLabel(null, now, zone)).isNull()
        assertThat(SocialRules.whenLabel("not a date", now, zone)).isNull()
        assertThat(SocialRules.dateLabel("2026-12-03T10:00:00.1234567", zone)).isEqualTo("3 Dec 2026")
    }

    @Test
    fun kavitaErrorsSayWhatIsWrongAndWhere() {
        assertThat(SocialErrors.kavita("Home Kavita", SocialTimeoutException()))
            .isEqualTo("Home Kavita took too long to answer. Check your connection, or try again in a moment.")
        assertThat(SocialErrors.kavita("Home Kavita", SocialHttpException(401))).contains("Sign in again in Settings › Servers")
        assertThat(SocialErrors.kavita("Home Kavita", SocialHttpException(503))).isEqualTo(
            "Home Kavita is having trouble right now (HTTP 503). Try again later.",
        )
        assertThat(SocialErrors.kavita("Home Kavita", SocialHttpException(404))).contains("newer Kavita")
        assertThat(SocialErrors.kavita("Home Kavita", ServerUnreachableException("kavita.test", "down"))).startsWith("Home Kavita isn't answering")
        assertThat(SocialErrors.kavita("Home Kavita", kotlinx.io.IOException("Unable to resolve host \"kavita.test\"")))
            .startsWith("You're offline")
        assertThat(SocialErrors.kavita("Home Kavita", kotlinx.io.IOException("unexpected end of stream on http://127.0.0.1:3013/...")))
            .isEqualTo("Home Kavita isn't answering. Check that it's running, or try again in a minute.")
        assertThat(SocialErrors.kavita("Home Kavita", IllegalStateException("That server is no longer in the app.")))
            .isEqualTo("That server is no longer in the app.")
    }
}

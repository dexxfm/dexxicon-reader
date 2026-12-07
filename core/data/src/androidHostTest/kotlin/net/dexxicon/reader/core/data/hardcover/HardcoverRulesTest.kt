package net.dexxicon.reader.core.data.hardcover

import com.google.common.truth.Truth.assertThat
import kotlinx.datetime.LocalDate
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import net.dexxicon.reader.core.model.ReadingStatus
import net.dexxicon.reader.core.serverapi.hardcover.HardcoverGoal
import net.dexxicon.reader.core.serverapi.hardcover.HardcoverRead
import net.dexxicon.reader.core.serverapi.hardcover.HardcoverSearchHit
import net.dexxicon.reader.core.serverapi.hardcover.HardcoverUserBook
import org.junit.Test

/** issue #568 — the pure rules of Hardcover sync. */
class HardcoverRulesTest {

    @Test
    fun `statuses map to Hardcover ids and Unread is not sent`() {
        assertThat(HardcoverRules.statusId(ReadingStatus.WANT_TO_READ)).isEqualTo(1)
        assertThat(HardcoverRules.statusId(ReadingStatus.READING)).isEqualTo(2)
        assertThat(HardcoverRules.statusId(ReadingStatus.REREADING)).isEqualTo(2)
        assertThat(HardcoverRules.statusId(ReadingStatus.READ)).isEqualTo(3)
        assertThat(HardcoverRules.statusId(ReadingStatus.ON_HOLD)).isEqualTo(4)
        assertThat(HardcoverRules.statusId(ReadingStatus.ABANDONED)).isEqualTo(5)
        assertThat(HardcoverRules.statusId(ReadingStatus.UNREAD)).isNull()
        assertThat(HardcoverRules.statusId(null)).isNull()
    }

    @Test
    fun `a half star on Hardcover agrees with the whole star either side`() {
        assertThat(HardcoverRules.ratingAgrees(4, 4.5)).isTrue()
        assertThat(HardcoverRules.ratingAgrees(5, 4.5)).isTrue()
        assertThat(HardcoverRules.ratingAgrees(4, 4.0)).isTrue()
        assertThat(HardcoverRules.ratingAgrees(3, 4.5)).isFalse()
        assertThat(HardcoverRules.ratingAgrees(4, null)).isFalse()
        assertThat(HardcoverRules.ratingAgrees(null, null)).isTrue()
        assertThat(HardcoverRules.ratingAgrees(null, 3.0)).isFalse()
    }

    @Test
    fun `isbns are cleaned and given in both forms`() {
        assertThat(HardcoverRules.isbns("978-0-583-19120-3")).containsExactly("9780583191203", "0583191207")
        assertThat(HardcoverRules.isbns("0583191207")).containsExactly("0583191207", "9780583191203")
        assertThat(HardcoverRules.isbns("urn:isbn:080442957X")).contains("080442957X")
        assertThat(HardcoverRules.isbns("080442957X")).contains("9780804429573")
        assertThat(HardcoverRules.isbns(null)).isEmpty()
        assertThat(HardcoverRules.isbns("no isbn here")).isEmpty()
    }

    @Test
    fun `titles compare without subtitles, articles or punctuation`() {
        assertThat(HardcoverRules.normalizeTitle("The Hobbit: or There and Back Again")).isEqualTo("hobbit")
        assertThat(HardcoverRules.normalizeTitle("Ivanhoe (Penguin Classics)")).isEqualTo("ivanhoe")
        assertThat(HardcoverRules.normalizeTitle("Pride & Prejudice")).isEqualTo("pride prejudice")
        assertThat(HardcoverRules.surnames(listOf("Sir Walter Scott", "Scott, Walter"))).containsExactly("scott")
    }

    private fun hit(id: Int, title: String, author: String, users: Int) =
        HardcoverSearchHit(id, title, listOf(author), null, null, 300, users, null)

    @Test
    fun `search takes the same title by the same author with the most readers`() {
        val hits = listOf(
            hit(1, "Ivanhoe", "Walter Scott", 12),
            hit(2, "Ivanhoe", "Sir Walter Scott", 493),
            hit(3, "Ivanhoe: A Romance", "Somebody Else", 900),
            hit(4, "Ivanhoe Retold", "Walter Scott", 1000),
        )
        assertThat(HardcoverRules.bestHit("Ivanhoe", listOf("Walter Scott"), hits)?.bookId).isEqualTo(2)
    }

    @Test
    fun `search finds nothing rather than a different book`() {
        val hits = listOf(hit(1, "The Waters of Aden Revisited", "R. Halloran", 5), hit(2, "The Waters of Aden", "Someone", 5))
        assertThat(HardcoverRules.bestHit("The Waters of Aden", listOf("R. Halloran"), hits)).isNull()
        assertThat(HardcoverRules.bestHit("", emptyList(), hits)).isNull()
    }

    @Test
    fun `percent becomes pages or seconds`() {
        assertThat(HardcoverRules.pagesAt(0.5, 300)).isEqualTo(150)
        assertThat(HardcoverRules.pagesAt(1.2, 300)).isEqualTo(300)
        assertThat(HardcoverRules.pagesAt(0.5, null)).isNull()
        assertThat(HardcoverRules.secondsAt(0.25, 3600)).isEqualTo(900)
    }

    @Test
    fun `a goal shows its pace and the days left`() {
        val goal = HardcoverGoal(id = 1, goal = 24, metric = "book", description = "2026 Reading Goal",
            startDate = "2026-01-01", endDate = "2026-12-31", progress = 18.0, state = "active")
        val view = HardcoverRules.goalView(goal, LocalDate(2026, 12, 6))!!
        assertThat(view.done).isEqualTo(18)
        assertThat(view.daysLeft).isEqualTo(25)
        assertThat(view.left).isEqualTo("25 days left")
        assertThat(view.ahead).isLessThan(0)
        assertThat(view.pace).endsWith("behind schedule")
        assertThat(view.condition).isEqualTo("Every format · 1 Jan to 31 Dec")
    }

    @Test
    fun `a reached goal says so, and goals outside their dates are left out`() {
        val goal = HardcoverGoal(id = 1, goal = 5, startDate = "2026-01-01", endDate = "2026-12-31", progress = 135.0)
        assertThat(HardcoverRules.goalView(goal, LocalDate(2026, 12, 6))!!.pace).isEqualTo("Goal reached")
        assertThat(HardcoverRules.goalView(goal.copy(startDate = "2027-01-01", endDate = "2028-01-01"), LocalDate(2026, 12, 6))).isNull()
    }

    // ---- HardcoverPlan ------------------------------------------------------------------------

    private val all = HardcoverSwitches()
    private val match = HardcoverMatch(bookId = 188628, editionId = 30668488, pages = 200)
    private val today = LocalDate(2026, 12, 6)

    @Test
    fun `a new book is added with its status and stars, and a first read`() {
        val target = HardcoverPlan.target(HardcoverDesired(ReadingStatus.READING, 4, null, 0.5), match, all)
        assertThat(target).isEqualTo(HardcoverPushed(statusId = 2, rating = 4, review = null, progress = 100))
        val writes = HardcoverPlan.plan(target, current = null, match, all, today)
        assertThat(writes.userBook["status_id"]).isEqualTo(JsonPrimitive(2))
        assertThat(writes.userBook["rating"]).isEqualTo(JsonPrimitive(4))
        assertThat(writes.userBook["edition_id"]).isEqualTo(JsonPrimitive(30668488))
        assertThat(writes.insertRead!!["progress_pages"]).isEqualTo(JsonPrimitive(100))
        assertThat(writes.insertRead!!["started_at"]).isEqualTo(JsonPrimitive("2026-12-06"))
    }

    @Test
    fun `progress updates the open read instead of adding one`() {
        val target = HardcoverPlan.target(HardcoverDesired(ReadingStatus.READING, null, null, 0.75), match, all)
        val current = HardcoverUserBook(id = 9, bookId = 188628, statusId = 2,
            reads = listOf(HardcoverRead(id = 77, startedAt = "2026-12-01", progressPages = 100)))
        val writes = HardcoverPlan.plan(target, current, match, all, today)
        assertThat(writes.userBook).isEmpty()
        assertThat(writes.insertRead).isNull()
        assertThat(writes.updateRead!!.first).isEqualTo(77)
        assertThat(writes.updateRead!!.second["progress_pages"]).isEqualTo(JsonPrimitive(150))
        assertThat(writes.updateRead!!.second["started_at"]).isEqualTo(JsonPrimitive("2026-12-01"))
    }

    @Test
    fun `finishing closes the open read`() {
        val target = HardcoverPlan.target(HardcoverDesired(ReadingStatus.READ, null, null, 1.0), match, all)
        val current = HardcoverUserBook(id = 9, bookId = 188628, statusId = 2,
            reads = listOf(HardcoverRead(id = 77, startedAt = "2026-12-01", progressPages = 150)))
        val writes = HardcoverPlan.plan(target, current, match, all, today)
        assertThat(writes.userBook["status_id"]).isEqualTo(JsonPrimitive(3))
        assertThat(writes.updateRead!!.second["finished_at"]).isEqualTo(JsonPrimitive("2026-12-06"))
        assertThat(writes.updateRead!!.second["progress_pages"]).isEqualTo(JsonPrimitive(200))
    }

    @Test
    fun `nothing is written when Hardcover already agrees, half stars included`() {
        val target = HardcoverPlan.target(HardcoverDesired(ReadingStatus.READ, 4, null, 1.0), match, all)
        val current = HardcoverUserBook(id = 9, bookId = 188628, statusId = 3, rating = 4.5,
            reads = listOf(HardcoverRead(id = 77, finishedAt = "2026-11-01")))
        assertThat(HardcoverPlan.plan(target, current, match, all, today).isEmpty).isTrue()
    }

    @Test
    fun `the server wins over different stars and a removed review`() {
        val target = HardcoverPlan.target(HardcoverDesired(ReadingStatus.READ, 2, null, null), match, all)
        val current = HardcoverUserBook(id = 9, bookId = 188628, statusId = 3, rating = 5.0, reviewRaw = "Loved it")
        val writes = HardcoverPlan.plan(target, current, match, all, today)
        assertThat(writes.userBook["rating"]).isEqualTo(JsonPrimitive(2))
        assertThat(writes.userBook["review_markdown"]).isEqualTo(JsonNull)
    }

    @Test
    fun `new stars carry the status, so Hardcover doesn't mark a book you're reading as Read`() {
        val target = HardcoverPlan.target(HardcoverDesired(ReadingStatus.READING, 3, null, null), match, all)
        val current = HardcoverUserBook(id = 9, bookId = 188628, statusId = 2, rating = 4.0)
        val writes = HardcoverPlan.plan(target, current, match, all, today)
        assertThat(writes.userBook["rating"]).isEqualTo(JsonPrimitive(3))
        assertThat(writes.userBook["status_id"]).isEqualTo(JsonPrimitive(2))
    }

    @Test
    fun `switched-off parts are left alone`() {
        val off = HardcoverSwitches(status = true, progress = false, ratings = false)
        val target = HardcoverPlan.target(HardcoverDesired(ReadingStatus.READING, 5, "Great", 0.5), match, off)
        assertThat(target).isEqualTo(HardcoverPushed(statusId = 2))
        val current = HardcoverUserBook(id = 9, bookId = 188628, statusId = 1, rating = 1.0, reviewRaw = "meh")
        val writes = HardcoverPlan.plan(target, current, match, off, today)
        assertThat(writes.userBook.keys).containsExactly("status_id")
        assertThat(writes.insertRead).isNull()
    }

    @Test
    fun `stars alone put a book on the Read shelf, but an unread book stays off`() {
        assertThat(HardcoverPlan.target(HardcoverDesired(null, 4, null, null), match, all).statusId).isEqualTo(3)
        assertThat(HardcoverPlan.target(HardcoverDesired(ReadingStatus.UNREAD, 4, null, null), match, all).statusId).isNull()
    }

    @Test
    fun `an unchanged book matches what was last sent`() {
        val target = HardcoverPushed(statusId = 2, rating = 4, progress = 100)
        assertThat(HardcoverPlan.sameAs(target, target, all)).isTrue()
        assertThat(HardcoverPlan.sameAs(target, target.copy(progress = 90), all)).isFalse()
        assertThat(HardcoverPlan.sameAs(target, target.copy(progress = 90), all.copy(progress = false))).isTrue()
    }

    @Test
    fun `audiobooks send seconds`() {
        val audio = match.copy(audio = true, audioSeconds = 36_000)
        val target = HardcoverPlan.target(HardcoverDesired(ReadingStatus.READING, null, null, 0.1), audio, all)
        val writes = HardcoverPlan.plan(target, null, audio, all, today)
        assertThat(writes.insertRead!!["progress_seconds"]).isEqualTo(JsonPrimitive(3600))
    }

    // ---- issue #583: servers that keep no stars or reviews, and spoilers -----------------------

    @Test
    fun `a server without stars or reviews leaves Hardcover's alone`() {
        val desired = HardcoverDesired(ReadingStatus.READ, null, null, 1.0, ownsRating = false, ownsReview = false)
        val target = HardcoverPlan.target(desired, match, all)
        val current = HardcoverUserBook(id = 9, bookId = 188628, statusId = 3, rating = 4.0, reviewRaw = "Posted from the end page",
            reads = listOf(HardcoverRead(id = 77, finishedAt = "2026-12-01")))
        assertThat(HardcoverPlan.plan(target, current, match, all, today).isEmpty).isTrue()
    }

    @Test
    fun `stars kept by the server still win when the server keeps no reviews`() {
        val desired = HardcoverDesired(ReadingStatus.READ, 2, null, 1.0, ownsRating = true, ownsReview = false)
        val target = HardcoverPlan.target(desired, match, all)
        val current = HardcoverUserBook(id = 9, bookId = 188628, statusId = 3, rating = 5.0, reviewRaw = "Loved it")
        val writes = HardcoverPlan.plan(target, current, match, all, today)
        assertThat(writes.userBook["rating"]).isEqualTo(JsonPrimitive(2))
        assertThat(writes.userBook.keys).doesNotContain("review_markdown")
    }

    @Test
    fun `a posted review sends its spoiler flag`() {
        val desired = HardcoverDesired(ReadingStatus.READ, 4, "The twist!", 1.0, ownsReview = true, spoilers = true)
        val writes = HardcoverPlan.plan(HardcoverPlan.target(desired, match, all), null, match, all, today)
        assertThat(writes.userBook["review_markdown"]).isEqualTo(JsonPrimitive("The twist!"))
        assertThat(writes.userBook["review_has_spoilers"]).isEqualTo(JsonPrimitive(true))
    }

    @Test
    fun `ticking spoilers on an unchanged review sends only the flag`() {
        val desired = HardcoverDesired(ReadingStatus.READ, null, "Same words", 1.0, ownsRating = false, spoilers = true)
        val current = HardcoverUserBook(id = 9, bookId = 188628, statusId = 3, reviewRaw = "Same words", reviewHasSpoilers = false)
        val writes = HardcoverPlan.plan(HardcoverPlan.target(desired, match, all), current, match, all, today)
        assertThat(writes.userBook.keys).containsExactly("review_has_spoilers")
    }

    @Test
    fun `an edited review keeps Hardcover's spoiler flag when none is given`() {
        val desired = HardcoverDesired(ReadingStatus.READ, null, "New words", 1.0, ownsRating = false)
        val current = HardcoverUserBook(id = 9, bookId = 188628, statusId = 3, reviewRaw = "Old words", reviewHasSpoilers = true)
        val writes = HardcoverPlan.plan(HardcoverPlan.target(desired, match, all), current, match, all, today)
        assertThat(writes.userBook["review_has_spoilers"]).isEqualTo(JsonPrimitive(true))
    }

    @Test
    fun `parts a server doesn't keep don't count as changed`() {
        val sent = HardcoverPushed(statusId = 3, rating = 4, review = "Posted", ratingSent = true, reviewSent = true)
        val now = HardcoverPushed(statusId = 3, ratingSent = false, reviewSent = false)
        assertThat(HardcoverPlan.sameAs(now, sent, all)).isTrue()
        assertThat(HardcoverPlan.sameAs(sent, now, all)).isFalse()
    }
}

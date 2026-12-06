package net.dexxicon.reader.shared.share

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** issue #567 — the share sheet's tabs, cards and post texts. */
class ShareTextTest {

    private val ivanhoe = ShareSubject.Book(
        title = "Ivanhoe",
        authors = listOf("Walter Scott"),
        coverUrl = "cover",
        percent = 64,
    )

    @Test
    fun aBookWithoutARatingHasNoRatingTab() {
        assertEquals(listOf(ShareTab.STATUS, ShareTab.BOOK), ivanhoe.tabs)
        assertEquals(listOf(ShareTab.STATUS, ShareTab.RATING, ShareTab.BOOK), ivanhoe.copy(rating = 4).tabs)
        assertEquals(listOf(ShareTab.STATUS, ShareTab.RATING, ShareTab.BOOK), ivanhoe.copy(review = "Good.").tabs)
        assertEquals(listOf("Reading Status", "Rating", "Book Details"), ivanhoe.copy(rating = 4).tabs.map { it.label })
    }

    @Test
    fun readingSaysHowFarWithTheSwitchOn() {
        val on = ivanhoe.draft(ShareTab.STATUS)
        assertEquals("I’m 64% of the way through Ivanhoe by Walter Scott.", on.text)
        assertEquals("Show how far I am (64%)", on.toggle)
        assertEquals("READING", on.card.eyebrow)
        assertEquals(0.64f, on.card.progress)
        assertEquals("64%", on.card.progressLabel)
        assertEquals(listOf<String?>("cover"), on.card.covers)

        val off = ivanhoe.draft(ShareTab.STATUS, toggleOn = false)
        assertEquals("I’m reading Ivanhoe by Walter Scott.", off.text)
        assertNull(off.card.progress)
    }

    @Test
    fun anAudiobookIsListenedTo() {
        val book = ivanhoe.copy(audiobook = true)
        assertEquals("I’m 64% of the way through the audiobook of Ivanhoe by Walter Scott.", book.draft(ShareTab.STATUS).text)
        assertEquals("I’m listening to Ivanhoe by Walter Scott.", book.draft(ShareTab.STATUS, false).text)
        assertEquals("LISTENING", book.draft(ShareTab.STATUS).card.eyebrow)
    }

    @Test
    fun aBookNotStartedIsUpNext() {
        val draft = ivanhoe.copy(percent = 0).draft(ShareTab.STATUS)
        assertEquals("Up next for me: Ivanhoe by Walter Scott.", draft.text)
        assertEquals("UP NEXT", draft.card.eyebrow)
        assertNull(draft.toggle)
        assertEquals("Up next for me: Ivanhoe.", ShareSubject.Book("Ivanhoe").draft(ShareTab.STATUS).text)
    }

    @Test
    fun sittingsWithoutAPositionAreStillReading() {
        val draft = ivanhoe.copy(percent = null, readingSeconds = 600).draft(ShareTab.STATUS)
        assertEquals("I’m reading Ivanhoe by Walter Scott.", draft.text)
        assertEquals("READING", draft.card.eyebrow)
        assertNull(draft.toggle)
    }

    @Test
    fun aFinishedBookSaysHowLongItTook() {
        val book = ivanhoe.copy(percent = 100, finished = true, readingDays = 9, readingSeconds = 6 * 3600L + 40 * 60)
        val on = book.draft(ShareTab.STATUS)
        assertEquals("Finished Ivanhoe by Walter Scott: 9 days, 6 h 40 m of reading.", on.text)
        assertEquals("Show my reading time", on.toggle)
        assertEquals("FINISHED", on.card.eyebrow)
        assertEquals("9 days · 6 h 40 m of reading", on.card.note)

        val off = book.draft(ShareTab.STATUS, toggleOn = false)
        assertEquals("Finished Ivanhoe by Walter Scott.", off.text)
        assertNull(off.card.note)
        // Without the server's sessions there's no time to show, and no switch.
        val bare = ivanhoe.copy(finished = true).draft(ShareTab.STATUS)
        assertEquals("Finished Ivanhoe by Walter Scott.", bare.text)
        assertNull(bare.toggle)
    }

    @Test
    fun theRatingTabQuotesTheReview() {
        val book = ivanhoe.copy(rating = 4, review = "Slow to start,\nbut the tournament at Ashby is worth it.")
        val on = book.draft(ShareTab.RATING)
        assertEquals(
            "I gave Ivanhoe by Walter Scott 4 out of 5 stars. “Slow to start, but the tournament at Ashby is worth it.”",
            on.text,
        )
        assertEquals("Add my review", on.toggle)
        assertEquals(4, on.card.stars)
        assertEquals("Slow to start, but the tournament at Ashby is worth it.", on.card.quote)

        val off = book.draft(ShareTab.RATING, toggleOn = false)
        assertEquals("I gave Ivanhoe by Walter Scott 4 out of 5 stars.", off.text)
        assertNull(off.card.quote)

        assertEquals("I gave Ivanhoe by Walter Scott 5 out of 5 stars.", ivanhoe.copy(rating = 5).draft(ShareTab.RATING).text)
        assertNull(ivanhoe.copy(rating = 5).draft(ShareTab.RATING).toggle)
    }

    @Test
    fun aReviewWithoutStarsIsTheWholeShare() {
        val draft = ivanhoe.copy(review = "A classic.").draft(ShareTab.RATING, toggleOn = false)
        assertEquals("My review of Ivanhoe by Walter Scott: “A classic.”", draft.text)
        assertEquals("MY REVIEW", draft.card.eyebrow)
        assertNull(draft.toggle)
    }

    @Test
    fun aLongReviewIsCutInThePost() {
        val long = List(60) { "word" }.joinToString(" ")
        val text = ivanhoe.copy(rating = 3, review = long).draft(ShareTab.RATING).text
        val quote = text.substringAfter("“").substringBefore("”")
        assertTrue(quote.length <= QUOTE_LIMIT)
        assertTrue(quote.endsWith("word…"))
    }

    @Test
    fun bookDetailsGiveTheYearGenreAndFirstSentence() {
        val book = ivanhoe.copy(
            year = "1819",
            genre = "Historical fiction",
            description = "<p>A disinherited knight, a tournament at Ashby, and a siege. Then much more.</p>",
        )
        val on = book.draft(ShareTab.BOOK)
        assertEquals("Ivanhoe by Walter Scott (1819): A disinherited knight, a tournament at Ashby, and a siege.", on.text)
        assertEquals("1819 · Historical fiction", on.card.facts)
        assertEquals("Add what it’s about", on.toggle)
        assertEquals("Ivanhoe by Walter Scott (1819).", book.draft(ShareTab.BOOK, false).text)
        assertEquals("Ivanhoe by Walter Scott.", ShareSubject.Book("Ivanhoe", listOf("Walter Scott")).draft(ShareTab.BOOK).text)
    }

    @Test
    fun seriesProgressNamesTheNextBook() {
        val series = ShareSubject.Series("Discworld", "Terry Pratchett", listOf("a", "b"), total = 26, read = 7, next = "Pyramids")
        assertEquals(listOf("My Progress", "Series Details"), series.tabs.map { it.label })
        val on = series.draft(ShareTab.SERIES_PROGRESS)
        assertEquals("Discworld: 7 of 26 read. Next up: Pyramids.", on.text)
        assertEquals("Show the next book (Pyramids)", on.toggle)
        assertTrue(on.card.collage)
        assertEquals("Discworld: 7 of 26 read.", series.draft(ShareTab.SERIES_PROGRESS, false).text)
        val done = series.copy(read = 26, next = null).draft(ShareTab.SERIES_PROGRESS)
        assertEquals("Discworld: all 26 read.", done.text)
        assertNull(done.toggle)
        assertEquals("Discworld by Terry Pratchett: 26 books.", series.draft(ShareTab.SERIES_DETAILS).text)
    }

    @Test
    fun aCollectionIsCoversOnly() {
        val collection = ShareSubject.Collection("Comfort reads", 12, listOf("a", "b", "c", "d", "e"))
        assertEquals(listOf(ShareTab.COLLECTION), collection.tabs)
        val draft = collection.draft(ShareTab.COLLECTION)
        assertEquals("My collection “Comfort reads”: 12 books.", draft.text)
        assertEquals(4, draft.card.covers.size)
        assertEquals("12 books", draft.card.sub)
        assertEquals("My collection “One”: 1 book.", ShareSubject.Collection("One", 1).draft(ShareTab.COLLECTION).text)
    }

    @Test
    fun thisMonthSaysTheStreakAndLastMonthDoesNot() {
        val december = MonthFigures(2026, 12, books = 6, seconds = 41 * 3600L, finished = 2, streak = 12, covers = listOf("a"), soFar = true)
        val november = MonthFigures(2026, 11, books = 1, seconds = 3600L, finished = 1, streak = 12)
        val months = ShareSubject.Months(december, november)
        assertEquals(listOf(ShareTab.THIS_MONTH, ShareTab.LAST_MONTH), months.tabs)

        val now = months.draft(ShareTab.THIS_MONTH)
        assertEquals("December so far: 6 books and 41 hours of reading, on a 12-day streak.", now.text)
        assertEquals("DECEMBER 2026", now.card.eyebrow)
        assertEquals("12-day streak · 2 finished", now.card.note)
        assertEquals("Show the covers", now.toggle)
        assertTrue(months.draft(ShareTab.THIS_MONTH, toggleOn = false).card.covers.isEmpty())

        assertEquals("November: 1 book and 1 hour of reading.", months.draft(ShareTab.LAST_MONTH).text)
        assertEquals("1 finished", months.draft(ShareTab.LAST_MONTH).card.note)
        assertEquals(listOf(ShareTab.THIS_MONTH), ShareSubject.Months(december).tabs)
    }

    @Test
    fun aOneDayStreakIsLeftOutAndAnEmptyMonthSaysSo() {
        val one = MonthFigures(2026, 12, books = 2, seconds = 30 * 60L, streak = 1, soFar = true)
        assertEquals("December so far: 2 books and 30 minutes of reading.", ShareSubject.Months(one).draft(ShareTab.THIS_MONTH).text)
        val none = MonthFigures(2026, 12, books = 0, seconds = 0, soFar = true)
        assertEquals("Nothing read yet in December.", ShareSubject.Months(none).draft(ShareTab.THIS_MONTH).text)
        val finishedOnly = MonthFigures(2026, 11, books = 0, seconds = 0, finished = 1)
        assertEquals("November: 1 book finished.", ShareSubject.Months(none, finishedOnly).draft(ShareTab.LAST_MONTH).text)
        assertEquals("1 book finished", ShareSubject.Months(none, finishedOnly).draft(ShareTab.LAST_MONTH).card.title)
        assertNull(ShareSubject.Months(none, finishedOnly).draft(ShareTab.LAST_MONTH).card.note)
    }

    @Test
    fun hashtagsAreTidied() {
        assertEquals("#mybooks #readingupdate", normalizeHashtags("mybooks, #readingupdate  #MyBooks"))
        assertEquals("", normalizeHashtags("  ,  "))
        assertEquals("#a #b", normalizeHashtags("##a b"))
    }

    @Test
    fun hashtagsGoAfterThePost() {
        assertEquals("Finished it. #mybooks", postText("Finished it.  ", "mybooks"))
        assertEquals("Finished it.", postText("Finished it.", ""))
        assertEquals("#mybooks", postText("", "#mybooks"))
        assertEquals("Hi #mybooks #readingupdate", postText("Hi", DEFAULT_TAGS))
    }

    @Test
    fun webLinksEncodeTheText() {
        assertEquals("I%E2%80%99m%2064%25%20%23mybooks%20a-b.c_d~e", encodeForUrl("I’m 64% #mybooks a-b.c_d~e"))
        assertEquals("https://x.com/intent/post?text=Hi%20there", xComposeUrl("Hi there"))
        assertEquals("https://bsky.app/intent/compose?text=Hi%26bye", blueskyComposeUrl("Hi&bye"))
    }

    @Test
    fun aboutLineSkipsShortAbbreviationsAndCuts() {
        assertEquals("Dr. Jekyll meets Mr. Hyde in London town.", aboutLine("Dr. Jekyll meets Mr. Hyde in London town. Later, more."))
        assertEquals("No full stop at all.", aboutLine("No full stop at all"))
        assertNull(aboutLine("  <br/> "))
        val long = aboutLine(List(80) { "word" }.joinToString(" "))!!
        assertTrue(long.length <= 150)
        assertTrue(long.endsWith("…"))
    }

    @Test
    fun clipCutsAtAWord() {
        assertEquals("short", clip("short", 10))
        assertEquals("one two…", clip("one two three four", 10))
        assertFalse(clip("one two three four", 10).length > 10)
    }

    @Test
    fun readingTimes() {
        assertEquals("45 min", spokenReadingTime(45 * 60L))
        assertEquals("2 h", spokenReadingTime(2 * 3600L))
        assertEquals("1 h 5 m", spokenReadingTime(65 * 60L))
        assertEquals("1 minute", spokenHours(60L))
        assertEquals("2 hours", spokenHours(100 * 60L))
    }

    @Test
    fun pictureNames() {
        assertEquals("ivanhoe-status", pictureName("Ivanhoe", ShareTab.STATUS))
        assertEquals("the-lord-of-the-rings-series-progress", pictureName("The Lord of the Rings!", ShareTab.SERIES_PROGRESS))
        assertEquals("share-collection", pictureName("???", ShareTab.COLLECTION))
    }

    private companion object {
        const val DEFAULT_TAGS = "#mybooks #readingupdate"
    }
}

package net.dexxicon.reader.core.data.readwise

import kotlin.test.assertEquals
import org.junit.Test

/** issue #796 — the mockups' lines, from the numbers. */
class ReadwiseTextsTest {

    @Test
    fun theSheetSaysWhatTheBookHas() {
        assertEquals("12 highlights and 4 notes from The Salt Road", ReadwiseTexts.sheetSubtitle(12, 4, "The Salt Road"))
        assertEquals("1 highlight from The Salt Road", ReadwiseTexts.sheetSubtitle(1, 0, "The Salt Road"))
        assertEquals(
            "Not connected. Add your token once; after that, one tap sends this book's highlights.",
            ReadwiseTexts.sheetRow(ReadwiseStatus()),
        )
    }

    @Test
    fun theConnectScreenCountsTheOtherBooks() {
        assertEquals("13 more books have highlights: 150 in all.", ReadwiseTexts.othersText(13, 150, fromBook = true))
        assertEquals("1 more book has highlights: 5 highlights.", ReadwiseTexts.othersText(1, 5, fromBook = true))
        assertEquals("14 books have highlights: 162 in all.", ReadwiseTexts.othersText(14, 162, fromBook = false))
        assertEquals("Send to Readwise", ReadwiseTexts.sendLabel(false, 14))
        assertEquals("Send 14 books to Readwise", ReadwiseTexts.sendLabel(true, 14))
        assertEquals("Send 1 book to Readwise", ReadwiseTexts.sendLabel(true, 1))
    }

    @Test
    fun settingsSayWhatWasSentAndWhatWentWrong() {
        val now = 1_772_532_000_000L
        val ok = ReadwiseStatus(connected = true, tokenHint = "3f9a", books = 14, highlights = 162, lastSentAt = now - 60_000)
        assertEquals(true, ReadwiseTexts.sentLine(ok, now).startsWith("14 books, 162 highlights sent. Last sent today at "))
        assertEquals("Ends in 3f9a · stays on this device", ReadwiseTexts.tokenText(ok, now))
        val rejected = ok.copy(rejectedAt = now - 60_000, waiting = 3)
        assertEquals("Token not accepted", ReadwiseTexts.tokenTitle(rejected))
        assertEquals(true, ReadwiseTexts.lastLine(rejected, now).startsWith("14 books sent before. The last send didn't work: today at "))
        assertEquals(
            "The token was changed or removed on readwise.io. Paste a new one. Nothing already sent is lost, and 3 books are waiting to go.",
            ReadwiseTexts.rejectedText(3),
        )
        val offline = ok.copy(failedAt = now - 60_000)
        assertEquals(true, ReadwiseTexts.lastLine(offline, now).endsWith("It tries again by itself."))
    }

    @Test
    fun theSnackbarNamesTheBookAndTheRest() {
        assertEquals(
            "The Salt Road: 12 highlights sent to Readwise. 13 more books are on their way.",
            ReadwiseSync.bookLine(ReadwiseBookSent("The Salt Road", 12, 12, 111), 13),
        )
        assertEquals("The Salt Road: Readwise already has all 12 highlights.", ReadwiseSync.bookLine(ReadwiseBookSent("The Salt Road", 0, 12, 111), 0))
    }
}

package net.dexxicon.reader.shared.catalog

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import net.dexxicon.reader.core.model.ReadAlongInfo
import net.dexxicon.reader.shared.reader.readalong.ReadAlongScripts

/** issue #495 — the book screen's read-along badge and download sizes, and the page scripts' answers. */
class ReadAlongBookPartsTest {

    private fun info(duration: Double? = 31_200.0, size: Long? = 300_000_000) = ReadAlongInfo(
        fileId = 34,
        durationSeconds = duration,
        href = "https://orbit.example/api/v1/books/files/34/serve",
        sizeBytes = size,
        textOnlyHref = "https://orbit.example/api/v1/books/files/34/audioless-epub/download",
    )

    @Test
    fun theBadgeSaysHowLongTheNarrationRuns() {
        assertEquals("Read-along · narrated, 8 h 40 m", readAlongBadgeLabel(info()))
        assertEquals("Read-along · narrated", readAlongBadgeLabel(info(duration = null)))
        assertEquals("Read-along · narrated", readAlongBadgeLabel(info(duration = 0.0)))
    }

    @Test
    fun theBookAloneIsTheEpubLessItsAudio() {
        assertEquals(2_000_000L, bookOnlyBytes(info(), audioBytes = 298_000_000))
        assertNull(bookOnlyBytes(info(), audioBytes = null))
        assertNull(bookOnlyBytes(info(size = null), audioBytes = 1))
        assertNull(bookOnlyBytes(info(size = 10), audioBytes = 20))
    }

    @Test
    fun aStorytellerBookOnlyIsItsPlainEbook() {
        // issue #529 — the narration is inside the read-along EPUB; "Book only" is another file.
        val embedded = info().copy(
            textOnlyHref = "https://st.example/api/v2/books/b/files?format=ebook",
            embedded = true,
            textOnlyBytes = 1_500_000,
        )
        assertEquals(1_500_000L, bookOnlyBytes(embedded, audioBytes = null))
        assertTrue(embedded.hasTextOnly)
        assertFalse(embedded.copy(textOnlyHref = embedded.href).hasTextOnly)
    }

    @Test
    fun scriptAnswersReadTheSameOnBothPlatforms() {
        // Android hands back the value's JSON; iOS the value itself.
        assertEquals("text3-s5", ReadAlongScripts.result("\"text3-s5\""))
        assertEquals("text3-s5", ReadAlongScripts.result("text3-s5"))
        assertNull(ReadAlongScripts.result("null"))
        assertNull(ReadAlongScripts.result(null))
        assertNull(ReadAlongScripts.result(" "))
        assertTrue(ReadAlongScripts.isTrue("true"))
        assertTrue(ReadAlongScripts.isTrue("1"))
        assertFalse(ReadAlongScripts.isTrue("false"))
        assertFalse(ReadAlongScripts.isTrue(null))
    }

    @Test
    fun scriptsCarryTheIdsAsJson() {
        val script = ReadAlongScripts.firstVisible(listOf("a\"b", "c"))
        assertTrue("[\"a\\\"b\",\"c\"]" in script)
        assertTrue("\"x'y\"" in ReadAlongScripts.isVisible("x'y"))
    }
}

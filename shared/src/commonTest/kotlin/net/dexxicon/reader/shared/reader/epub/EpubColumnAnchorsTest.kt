package net.dexxicon.reader.shared.reader.epub

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** issue #809 */
class EpubColumnAnchorsTest {

    @Test
    fun readsAPlainList() {
        assertEquals(
            listOf(EpubTextAnchor("Blue beside each", "garden master Mara. "), EpubTextAnchor("Second market", "quiet. ")),
            parseEpubColumnAnchors("""[{"highlight":"Blue beside each","before":"garden master Mara. "},{"highlight":"Second market","before":"quiet. "}]"""),
        )
    }

    @Test
    fun readsAListQuotedAsAString() {
        // Android's WebView hands a string result back as a JSON string.
        assertEquals(
            listOf(EpubTextAnchor("Top lamp", "and. ")),
            parseEpubColumnAnchors("\"[{\\\"highlight\\\":\\\"Top lamp\\\",\\\"before\\\":\\\"and. \\\"}]\""),
        )
    }

    @Test
    fun nothingUsableIsEmpty() {
        assertTrue(parseEpubColumnAnchors(null).isEmpty())
        assertTrue(parseEpubColumnAnchors("null").isEmpty())
        assertTrue(parseEpubColumnAnchors("").isEmpty())
        assertTrue(parseEpubColumnAnchors("not json").isEmpty())
        assertTrue(parseEpubColumnAnchors("""[{"highlight":"  "}]""").isEmpty())
    }

    @Test
    fun theStartOfABookHasNoWordsBefore() {
        assertEquals(listOf(EpubTextAnchor("Chapter One")), parseEpubColumnAnchors("""[{"highlight":"Chapter One"}]"""))
    }

    @Test
    fun theScriptKeepsItsAnchorsShort() {
        val script = epubColumnAnchorsScript()
        assertTrue("slice(0, $ANCHOR_HIGHLIGHT_CHARS)" in script)
        assertTrue("slice(-$ANCHOR_BEFORE_CHARS)" in script)
    }
}

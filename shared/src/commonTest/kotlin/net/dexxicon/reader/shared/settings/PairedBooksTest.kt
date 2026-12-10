package net.dexxicon.reader.shared.settings

import kotlin.test.Test
import kotlin.test.assertEquals

/** issue #617 — the Paired books row's count. */
class PairedBooksTest {
    @Test
    fun countLine() {
        assertEquals("None yet", pairsCountLine(0, 0))
        assertEquals("1 pair", pairsCountLine(1, 0))
        assertEquals("14 pairs · 2 you paired by hand", pairsCountLine(14, 2))
    }
}

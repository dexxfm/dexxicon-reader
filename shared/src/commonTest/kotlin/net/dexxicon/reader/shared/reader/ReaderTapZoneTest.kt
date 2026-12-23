package net.dexxicon.reader.shared.reader

import net.dexxicon.reader.core.datastore.ReaderTapZone
import kotlin.test.Test
import kotlin.test.assertEquals

/** issue #699 — a quarter at each side turns the page; the half in the middle doesn't. */
class ReaderTapZoneTest {
    @Test
    fun aQuarterAtEachSide() {
        assertEquals(ReaderTapZone.LEFT, ReaderTapZone.at(0f))
        assertEquals(ReaderTapZone.LEFT, ReaderTapZone.at(0.249f))
        assertEquals(ReaderTapZone.MIDDLE, ReaderTapZone.at(0.25f))
        assertEquals(ReaderTapZone.MIDDLE, ReaderTapZone.at(0.5f))
        assertEquals(ReaderTapZone.MIDDLE, ReaderTapZone.at(0.75f))
        assertEquals(ReaderTapZone.RIGHT, ReaderTapZone.at(0.751f))
        assertEquals(ReaderTapZone.RIGHT, ReaderTapZone.at(1f))
    }

    /** issue #894 — the next page is on the right, but on the left in an Arabic or Hebrew book. */
    @Test
    fun theNextPageIsOnTheSideTheBookReadsTo() {
        assertEquals(listOf(false, null, true), ReaderTapZone.entries.map { it.turnsForward(rightToLeft = false) })
        assertEquals(listOf(true, null, false), ReaderTapZone.entries.map { it.turnsForward(rightToLeft = true) })
    }
}

package net.dexxicon.reader.shared.home

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import net.dexxicon.reader.core.model.ContentFormat
import net.dexxicon.reader.core.model.IssueDatePrecision
import net.dexxicon.reader.core.model.IssueDay
import net.dexxicon.reader.core.model.IssueStacks
import net.dexxicon.reader.core.model.MagazineIssue
import net.dexxicon.reader.core.model.ShelfSlot

/** issue #784 — new issues of one magazine on a pinned Home shelf become one stacked card. */
class IssueStackTest {
    private fun item(id: String, server: String = "s1", magazine: String? = null, month: Int = 1) = OnDeckItem(
        serverId = server,
        bookId = id,
        title = id,
        author = null,
        coverUrl = null,
        format = ContentFormat.PDF,
        issue = magazine?.let {
            MagazineIssue(it, "Field & Lantern", IssueDay(2025, month, 1), IssueDatePrecision.MONTH)
        },
    )

    @Test
    fun onlyIssuesOfTheSameMagazineOnTheSameServerStack() {
        val shelf = listOf(
            item("mar", magazine = "7", month = 3),
            item("feb", magazine = "7", month = 2),
            item("jan", magazine = "7", month = 1),
            item("other-server", server = "s2", magazine = "7"),
            item("novel"),
        )
        val slots = IssueStacks.stack(shelf) { it.stackKey() }
        assertEquals(3, slots.size)
        val stack = slots.first() as ShelfSlot.Stack
        assertEquals(listOf("mar", "feb", "jan"), stack.items.map { it.bookId })
        assertEquals("stack:s1:mar", slots.first().key())
        assertEquals("s2:other-server", slots[1].key())
        assertEquals("January to March 2025", stackLine(stack.items))
    }

    @Test
    fun aBookThatIsNoIssueNeverStacks() {
        assertNull(item("novel").stackKey())
    }
}

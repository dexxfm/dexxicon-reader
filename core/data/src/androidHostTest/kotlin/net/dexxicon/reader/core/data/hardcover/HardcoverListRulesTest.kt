package net.dexxicon.reader.core.data.hardcover

import com.google.common.truth.Truth.assertThat
import net.dexxicon.reader.core.model.BookGroup
import net.dexxicon.reader.core.model.BookGroupKind
import net.dexxicon.reader.core.model.BookSummary
import org.junit.Test

/** issue #573 — Hardcover lists: what can be copied, Keep it in step, and the words. Sample books and lists. */
class HardcoverListRulesTest {

    private fun book(id: String) = BookSummary(id = id, serverId = "s", title = "Book $id")
    private val seriesBook = BookSummary(
        id = "9", serverId = "k", title = "Saga",
        opensGroup = BookGroup("k", BookGroupKind.SERIES, "91", "Saga"),
    )

    @Test
    fun `collections and smart shelves can be copied, collections of series can't`() {
        assertThat(HardcoverListRules.canCopy(BookGroupKind.COLLECTION, listOf(book("1")))).isTrue()
        assertThat(HardcoverListRules.canCopy(BookGroupKind.SMART, listOf(book("1")))).isTrue()
        assertThat(HardcoverListRules.canCopy(BookGroupKind.COLLECTION, listOf(seriesBook))).isFalse()
        assertThat(HardcoverListRules.canCopy(BookGroupKind.LIBRARY, listOf(book("1")))).isFalse()
        assertThat(HardcoverListRules.canCopy(BookGroupKind.SERIES, listOf(book("1")))).isFalse()
    }

    @Test
    fun `keep in step adds new books in order and takes off only the ones the copy put there`() {
        val had = listOf(HardcoverCopiedBook(10, 100), HardcoverCopiedBook(20, 200), HardcoverCopiedBook(30, 300))
        val (added, gone) = HardcoverListRules.step(had, listOf(30, 40, 10, 50, 40))
        assertThat(added).containsExactly(40, 50).inOrder()
        assertThat(gone).containsExactly(HardcoverCopiedBook(20, 200))
        // Nothing changed: nothing to send.
        assertThat(HardcoverListRules.step(had, listOf(10, 20, 30))).isEqualTo(emptyList<Int>() to emptyList<HardcoverCopiedBook>())
    }

    @Test
    fun `privacy uses Hardcover's ids`() {
        assertThat(HardcoverListRules.privacyLabel(1)).isEqualTo("Public")
        assertThat(HardcoverListRules.privacyLabel(2)).isEqualTo("Followers")
        assertThat(HardcoverListRules.privacyLabel(3)).isEqualTo("Private")
        assertThat(HardcoverListRules.privacyLabel(null)).isEqualTo("Public")
    }

    private val copy = HardcoverCopy(
        listId = 5, listName = "Sea stories", serverId = "s", groupId = "g", groupName = "Sea stories",
        serverName = "BookOrbit", privacy = HardcoverListRules.PRIVATE, keepInStep = true,
        books = List(18) { HardcoverCopiedBook(it, it) }, notFound = 2,
    )

    @Test
    fun `rows in Collections say where a list came from and who sees it`() {
        val made = HardcoverListSummary(1, "Gothic winter", null, 12, 7, HardcoverListRules.PRIVATE, ranked = false)
        assertThat(HardcoverListRules.rowLine(made)).isEqualTo("12 books · 7 on your servers · Private")
        assertThat(HardcoverListRules.rowLine(made.copy(privacy = HardcoverListRules.PUBLIC, count = 1))).isEqualTo("1 book · 7 on your servers")
        val copied = HardcoverListSummary(5, "Sea stories", null, 18, 18, HardcoverListRules.PRIVATE, ranked = true, copy = copy)
        assertThat(HardcoverListRules.rowLine(copied)).isEqualTo("18 books · copied from BookOrbit · Private")
        assertThat(HardcoverListRules.listLine(HardcoverListRules.FOLLOWERS)).isEqualTo("Hardcover list · yours · Followers")
    }

    @Test
    fun `a copy in Settings and on its collection`() {
        assertThat(HardcoverListRules.settingsLine(copy, "6 Dec")).isEqualTo("From BookOrbit · Private · kept in step · 2 not on Hardcover")
        val once = copy.copy(serverName = "Grimmory", privacy = HardcoverListRules.PUBLIC, keepInStep = false, notFound = 0)
        assertThat(HardcoverListRules.settingsLine(once, "6 Dec")).isEqualTo("From Grimmory · Public · copied once on 6 Dec")
        assertThat(HardcoverListRules.copiedLine(copy, "2m ago")).isEqualTo("Private · kept in step · updated 2m ago")
        assertThat(HardcoverListRules.notFoundLine(2)).isEqualTo("2 books aren't on Hardcover, so they aren't on the list")
        assertThat(HardcoverListRules.notFoundLine(1)).isEqualTo("1 book isn't on Hardcover, so it isn't on the list")
        assertThat(HardcoverListRules.notFoundLine(0)).isNull()
    }

    @Test
    fun `the copy sheet counts what was found`() {
        val preview = HardcoverCopyPreview(found = List(18) { it }, notFound = listOf("Ship's log", "The Cruise of the Cachalot"))
        assertThat(HardcoverListRules.previewLine(preview))
            .isEqualTo("18 of 20 books found on Hardcover. The other 2 are listed after copying, to find by hand.")
        assertThat(HardcoverListRules.previewLine(HardcoverCopyPreview(listOf(1, 2), emptyList()))).isEqualTo("2 of 2 books found on Hardcover.")
        assertThat(HardcoverListRules.previewLine(HardcoverCopyPreview(listOf(1), listOf("x"))))
            .isEqualTo("1 of 2 books found on Hardcover. The other one is listed after copying, to find by hand.")
    }
}

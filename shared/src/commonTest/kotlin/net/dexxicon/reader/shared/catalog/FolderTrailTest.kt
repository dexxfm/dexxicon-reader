package net.dexxicon.reader.shared.catalog

import net.dexxicon.reader.core.model.CatalogFolderLink
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** issue #543 — the path into a catalog's folders. */
class FolderTrailTest {

    private val authors = CatalogFolderLink("https://c.example/opds/author", "Authors")
    private val austen = CatalogFolderLink("https://c.example/opds/author/1", "Austen, Jane")

    @Test
    fun startsAtTheRoot() {
        val trail = FolderTrail()
        assertEquals(0, trail.depth)
        assertNull(trail.current.url)
        assertNull(trail.up(), "back at the root leaves the screen")
    }

    @Test
    fun openingGoesDownAndBackGoesUpOneStep() {
        val deep = FolderTrail().open(authors).open(austen)
        assertEquals(2, deep.depth)
        assertEquals(austen.url, deep.current.url)
        assertEquals(listOf(null, authors.url, austen.url), deep.crumbs.map { it.url })
        assertEquals(FolderTrail().open(authors), deep.up())
        assertEquals(FolderTrail(), deep.up()?.up())
    }

    @Test
    fun aBreadcrumbJumpsStraightToItsStep() {
        val deep = FolderTrail().open(authors).open(austen)
        assertEquals(FolderTrail(), deep.upTo(0))
        assertEquals(FolderTrail().open(authors), deep.upTo(1))
        assertEquals(deep, deep.upTo(2))
        assertEquals(deep, deep.upTo(7))
    }

    @Test
    fun theCountLineSaysWhatTheFolderHolds() {
        assertEquals("9 folders", folderCountText(folders = 9, books = 0, moreBooks = false))
        assertEquals("1 folder", folderCountText(folders = 1, books = 0, moreBooks = false))
        assertEquals("6 books", folderCountText(folders = 0, books = 6, moreBooks = false))
        assertEquals("1 book", folderCountText(folders = 0, books = 1, moreBooks = false))
        assertEquals("3 folders · 50+ books", folderCountText(folders = 3, books = 50, moreBooks = true))
        assertEquals("Empty folder", folderCountText(folders = 0, books = 0, moreBooks = false))
    }
}

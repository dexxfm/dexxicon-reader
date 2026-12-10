package net.dexxicon.reader.shared.reader.comic

import kotlin.test.Test
import kotlin.test.assertEquals
import net.dexxicon.reader.core.data.pagePercent
import net.dexxicon.reader.core.data.resumePage
import net.dexxicon.reader.core.model.ReadingProgress

/** issue #656 — the place the iPhone comic reader saves, read back the way both platforms open it. */
class ComicPagePlaceTest {
    private fun saved(page: Int, count: Int): ReadingProgress {
        val percent = pagePercent(page, count)
        return ReadingProgress("s", "b", percent = percent, locator = comicLocatorJsonForPage(page, percent))
    }

    @Test
    fun theSavedLocatorCarriesThePageAndTheStartOfIt() {
        val locator = comicLocatorJsonForPage(3, pagePercent(3, 3))
        assertEquals(2.0 / 3, progressionFromLocatorJson(locator))
    }

    @Test
    fun everyPageReopensWhereItWasSaved() {
        for (count in listOf(1, 3, 24, 49)) {
            for (page in 1..count) assertEquals(page, saved(page, count).resumePage(count))
        }
    }

    @Test
    fun theLastPageIsNotTheEndUntilItFinishes() {
        // The last page of three, turned to before it counts: 2/3, as on Android.
        assertEquals(2.0 / 3, saved(3, 3).percent)
        assertEquals(2.0 / 3, comicSavePercent(3, 3, finished = false))
    }

    @Test
    fun reachingTheLastPageSavesTheEndAtThatPage() {
        // Both platforms: the last page reached finishes the comic, and it reopens at that page.
        assertEquals(1.0, comicSavePercent(3, 3, finished = true))
        val finished = ReadingProgress("s", "b", percent = 1.0, locator = comicLocatorJsonForPage(3, 1.0))
        assertEquals(3, finished.resumePage(3))
        // In a two-page spread the leading page is kept, so the same spread shows again.
        val spread = ReadingProgress("s", "b", percent = 1.0, locator = comicLocatorJsonForPage(23, 1.0))
        assertEquals(23, spread.resumePage(24))
    }

    @Test
    fun undoAfterTheLastPagePutsItBackAtTheStartOfThatPage() {
        val place = pagePercent(3, 3)
        assertEquals(3, ReadingProgress("s", "b", percent = place).resumePage(3))
    }
}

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
    fun theLastPageIsNotTheEnd() {
        // The last page of three is 2/3, as on Android: finishing the comic is what saves 100%.
        assertEquals(2.0 / 3, saved(3, 3).percent)
    }
}

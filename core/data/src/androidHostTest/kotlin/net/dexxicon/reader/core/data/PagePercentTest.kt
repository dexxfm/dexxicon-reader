package net.dexxicon.reader.core.data

import com.google.common.truth.Truth.assertThat
import net.dexxicon.reader.core.model.ReadingProgress
import org.junit.Test

/** issue #656 — a comic's page is saved the same way on iPhone and Android: the start of the page. */
class PagePercentTest {

    private fun row(percent: Double?, locator: String? = null) =
        ReadingProgress(serverId = "s", bookId = "b", percent = percent, locator = locator)

    /** The page-only locator both platforms save beside the percent. */
    private fun pageLocator(page: Int, percent: Double) =
        """{"href":"sync","type":"image/jpeg","locations":{"position":$page,"totalProgression":$percent}}"""

    @Test
    fun `page n of N is saved at the start of that page`() {
        assertThat(pagePercent(1, 3)).isEqualTo(0.0)
        assertThat(pagePercent(2, 3)).isEqualTo(1.0 / 3)
        assertThat(pagePercent(3, 3)).isEqualTo(2.0 / 3)
        assertThat(pagePercent(13, 24)).isEqualTo(0.5)
    }

    @Test
    fun `the last page is short of the end, which only finishing the book saves`() {
        for (count in 1..400) assertThat(pagePercent(count, count)).isLessThan(1.0)
        assertThat(pagePercent(1, 1)).isEqualTo(0.0)
    }

    @Test
    fun `out of range pages and no page count stay within the book`() {
        assertThat(pagePercent(0, 3)).isEqualTo(0.0)
        assertThat(pagePercent(9, 3)).isEqualTo(1.0)
        assertThat(pagePercent(4, 0)).isEqualTo(0.0)
    }

    @Test
    fun `a percent alone reopens at the page it was saved from`() {
        // A row with no locator (seeded from a server's list, or adopted by a sync) opens by its percent.
        for (count in 1..120) {
            for (page in 1..count) {
                // Page 1 is 0%: no place at all, which opens at the first page.
                assertThat(row(pagePercent(page, count)).resumePage(count) ?: 1).isEqualTo(page)
            }
        }
    }

    @Test
    fun `a saved page reopens at that page`() {
        for (page in 1..24) {
            val percent = pagePercent(page, 24)
            assertThat(row(percent, pageLocator(page, percent)).resumePage(24)).isEqualTo(page)
        }
    }

    @Test
    fun `the old iPhone place still reopens at its own page`() {
        // Saved before this change: page n as n/N, beside its page. The page wins, so no migration.
        assertThat(row(2.0 / 3, pageLocator(2, 2.0 / 3)).resumePage(3)).isEqualTo(2)
        assertThat(row(1.0, pageLocator(3, 1.0)).resumePage(3)).isEqualTo(3)
    }

    @Test
    fun `a finished comic reopens at its last page`() {
        assertThat(row(1.0).resumePage(24)).isEqualTo(24)
    }
}

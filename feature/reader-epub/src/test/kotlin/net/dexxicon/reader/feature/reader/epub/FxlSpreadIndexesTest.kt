package net.dexxicon.reader.feature.reader.epub

import com.google.common.truth.Truth.assertThat
import net.dexxicon.reader.shared.reader.SpreadLayoutAnchor
import org.junit.Test

/** issue #809 — the pages Readium Kotlin shows together in a fixed-layout spread. */
class FxlSpreadIndexesTest {

    @Test
    fun `the cover stands alone`() {
        assertThat(fxlSpreadIndexes(0, 6)).containsExactly(0)
    }

    @Test
    fun `pages pair from the one after the cover`() {
        assertThat(fxlSpreadIndexes(1, 6)).containsExactly(1, 2).inOrder()
        assertThat(fxlSpreadIndexes(2, 6)).containsExactly(1, 2).inOrder()
        assertThat(fxlSpreadIndexes(3, 6)).containsExactly(3, 4).inOrder()
        assertThat(fxlSpreadIndexes(4, 6)).containsExactly(3, 4).inOrder()
    }

    @Test
    fun `a last page without a partner stands alone`() {
        // 6 pages: cover, 1+2, 3+4, 5.
        assertThat(fxlSpreadIndexes(5, 6)).containsExactly(5)
        // 5 pages: cover, 1+2, 3+4.
        assertThat(fxlSpreadIndexes(4, 5)).containsExactly(3, 4).inOrder()
    }

    @Test
    fun `a one-page book is just its page`() {
        assertThat(fxlSpreadIndexes(0, 1)).containsExactly(0)
    }

    @Test
    fun `turning the device goes to the later page and back to the same spread`() {
        val anchor = SpreadLayoutAnchor<Int>()
        // Two pages: Readium's position is the spread's first page (index 3), the spread is 3+4.
        anchor.arrived(fxlSpreadIndexes(3, 10), byLayout = false)
        val single = anchor.toKeep(fxlSpreadIndexes(3, 10), twoPage = false)
        assertThat(single).isEqualTo(4)
        anchor.arrived(listOf(single), byLayout = true)
        // Back to two pages: the spread holding 4, then one page again shows 4.
        val spread = fxlSpreadIndexes(anchor.toKeep(listOf(single), twoPage = true), 10)
        assertThat(spread).containsExactly(3, 4).inOrder()
        anchor.arrived(spread, byLayout = true)
        assertThat(anchor.toKeep(spread, twoPage = false)).isEqualTo(4)
    }

    @Test
    fun `the cover spread keeps the cover`() {
        val anchor = SpreadLayoutAnchor<Int>()
        anchor.arrived(fxlSpreadIndexes(0, 10), byLayout = false)
        assertThat(anchor.toKeep(fxlSpreadIndexes(0, 10), twoPage = false)).isEqualTo(0)
    }
}

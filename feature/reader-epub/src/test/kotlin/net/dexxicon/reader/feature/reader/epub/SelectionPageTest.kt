package net.dexxicon.reader.feature.reader.epub

import com.google.common.truth.Truth.assertThat
import org.junit.Test

/** issue #726 — the controls step aside for a text selection, but not under the finger making it. */
class SelectionPageTest {
    @Test
    fun `the page waits for the finger to lift`() {
        assertThat(selectionHasPage(already = false, textSelected = true, fingerDown = true)).isFalse()
        assertThat(selectionHasPage(already = false, textSelected = true, fingerDown = false)).isTrue()
    }

    @Test
    fun `touching the page again keeps it until nothing is selected`() {
        assertThat(selectionHasPage(already = true, textSelected = true, fingerDown = true)).isTrue()
        assertThat(selectionHasPage(already = true, textSelected = false, fingerDown = false)).isFalse()
    }

    @Test
    fun `a touch without a selection changes nothing`() {
        assertThat(selectionHasPage(already = false, textSelected = false, fingerDown = true)).isFalse()
        assertThat(selectionHasPage(already = false, textSelected = false, fingerDown = false)).isFalse()
    }
}

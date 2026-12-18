package net.dexxicon.reader.shared.cawpile

import com.google.common.truth.Truth.assertThat
import net.dexxicon.reader.core.data.CawpileRatings
import net.dexxicon.reader.core.model.CawpileKind
import net.dexxicon.reader.core.model.CawpileRating
import org.junit.Test

/** issue #802 — the stars a rating screen shows once the CAWPILE editor opened from it closes. */
class CawpileReturnTest {

    private val saved = CawpileRatings.Edit(CawpileRating(CawpileKind.FICTION, List(7) { 8 }), stars = 4)

    @Test
    fun `a save made there sets the stars`() {
        assertThat(cawpileStarsOnReturn(openedAt = 2, now = CawpileSaves(3, saved))).isEqualTo(4)
    }

    @Test
    fun `the same scores saved again still count`() {
        // The save count moves even when the edit is the same as the one before.
        assertThat(cawpileStarsOnReturn(openedAt = 3, now = CawpileSaves(4, saved))).isEqualTo(4)
    }

    @Test
    fun `closed without saving leaves the picked stars`() {
        assertThat(cawpileStarsOnReturn(openedAt = 3, now = CawpileSaves(3, saved))).isNull()
    }

    @Test
    fun `never opened, or not read yet, changes nothing`() {
        assertThat(cawpileStarsOnReturn(CAWPILE_NOT_OPENED, CawpileSaves(5, saved))).isNull()
        assertThat(cawpileStarsOnReturn(openedAt = 0, now = null)).isNull()
    }

    @Test
    fun `a removal keeps the stars it left, and no stars change nothing`() {
        assertThat(cawpileStarsOnReturn(openedAt = 0, now = CawpileSaves(1, CawpileRatings.Edit(null, stars = 3)))).isEqualTo(3)
        assertThat(cawpileStarsOnReturn(openedAt = 0, now = CawpileSaves(1, CawpileRatings.Edit(null, stars = null)))).isNull()
        assertThat(cawpileStarsOnReturn(openedAt = 0, now = CawpileSaves(1, null))).isNull()
    }

    @Test
    fun `the button reads the same everywhere`() {
        assertThat(CawpileTexts.BUTTON).isEqualTo("Rate with CAWPILE")
    }
}

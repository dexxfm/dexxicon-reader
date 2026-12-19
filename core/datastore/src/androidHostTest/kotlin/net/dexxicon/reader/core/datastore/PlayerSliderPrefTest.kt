package net.dexxicon.reader.core.datastore

import com.google.common.truth.Truth.assertThat
import net.dexxicon.reader.core.model.PlayerSlider
import org.junit.Test

/** issue #821 — Settings › Audiobooks › "Player slider", as stored. */
class PlayerSliderPrefTest {

    @Test
    fun `nothing saved is the whole book as before`() {
        assertThat(playerSliderOf(null)).isEqualTo(PlayerSlider.BOOK)
        assertThat(PlayerPreferences().playerSlider).isEqualTo(PlayerSlider.BOOK)
    }

    @Test
    fun `a saved choice reads back`() {
        PlayerSlider.entries.forEach { assertThat(playerSliderOf(it.name)).isEqualTo(it) }
    }

    @Test
    fun `an unknown saved value is the whole book`() {
        assertThat(playerSliderOf("SOMETHING_ELSE")).isEqualTo(PlayerSlider.BOOK)
    }

    @Test
    fun `swapping a saved choice stores the other one`() {
        assertThat(playerSliderOf(playerSliderOf(null).swapped().name)).isEqualTo(PlayerSlider.CHAPTER)
        assertThat(playerSliderOf(playerSliderOf("CHAPTER").swapped().name)).isEqualTo(PlayerSlider.BOOK)
    }
}

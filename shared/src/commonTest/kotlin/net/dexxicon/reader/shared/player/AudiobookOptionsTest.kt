package net.dexxicon.reader.shared.player

import kotlin.test.Test
import kotlin.test.assertEquals
import net.dexxicon.reader.core.datastore.PlayerPreferences
import net.dexxicon.reader.core.model.PlayerSlider

class AudiobookOptionsTest {
    @Test
    fun carriesTheChosenSettings() {
        val options = PlayerPreferences(
            defaultSpeed = 1.5f,
            skipForwardSeconds = 45,
            skipBackSeconds = 10,
            smartRewindSeconds = 20,
        ).toAudiobookOptions()

        assertEquals(AudiobookOptions(speed = 1.5f, skipForwardSeconds = 45, skipBackSeconds = 10, rewindOnResumeMs = 20_000L, chapterSlider = false), options)
    }

    @Test
    fun chapterSliderReachesTheLockScreen() {
        assertEquals(true, PlayerPreferences(playerSlider = PlayerSlider.CHAPTER).toAudiobookOptions().chapterSlider)
        assertEquals(false, PlayerPreferences().toAudiobookOptions().chapterSlider)
    }

    @Test
    fun rewindOffIsZero() {
        assertEquals(0L, PlayerPreferences(smartRewindSeconds = 0).toAudiobookOptions().rewindOnResumeMs)
    }
}

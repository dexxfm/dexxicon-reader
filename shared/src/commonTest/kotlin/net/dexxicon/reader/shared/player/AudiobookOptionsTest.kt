package net.dexxicon.reader.shared.player

import kotlin.test.Test
import kotlin.test.assertEquals
import net.dexxicon.reader.core.datastore.PlayerPreferences

class AudiobookOptionsTest {
    @Test
    fun carriesTheChosenSettings() {
        val options = PlayerPreferences(
            defaultSpeed = 1.5f,
            skipForwardSeconds = 45,
            skipBackSeconds = 10,
            smartRewindSeconds = 20,
        ).toAudiobookOptions()

        assertEquals(AudiobookOptions(speed = 1.5f, skipForwardSeconds = 45, skipBackSeconds = 10, rewindOnResumeMs = 20_000L), options)
    }

    @Test
    fun rewindOffIsZero() {
        assertEquals(0L, PlayerPreferences(smartRewindSeconds = 0).toAudiobookOptions().rewindOnResumeMs)
    }
}

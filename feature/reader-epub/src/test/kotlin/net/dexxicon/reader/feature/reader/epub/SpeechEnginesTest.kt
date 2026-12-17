package net.dexxicon.reader.feature.reader.epub

import com.google.common.truth.Truth.assertThat
import org.junit.Test

/** issue #773 — which engine read aloud really speaks with. */
class SpeechEnginesTest {
    private val samsung = SpeechEngine("com.samsung.SMT", "Samsung text-to-speech engine", usable = false)
    private val google = SpeechEngine("com.google.android.tts", "Speech Services by Google", usable = true)
    private val espeak = SpeechEngine("com.reecedunn.espeak", "eSpeak", usable = true)

    @Test
    fun aClosedPreferredEngineGivesWayToTheFirstOpenOne() {
        assertThat(SpeechEngines.inUse("com.samsung.SMT", listOf(samsung, google, espeak))).isEqualTo(
            EngineInUse("com.google.android.tts", "Speech Services by Google", "com.samsung.SMT", "Samsung text-to-speech engine"),
        )
    }

    @Test
    fun aPreferredEngineTheAppCantSeeCountsAsClosed() {
        assertThat(SpeechEngines.inUse("com.samsung.SMT", listOf(google, espeak))).isEqualTo(
            EngineInUse("com.google.android.tts", "Speech Services by Google", "com.samsung.SMT", null),
        )
    }

    @Test
    fun anOpenPreferredEngineIsTheOneInUse() {
        assertThat(SpeechEngines.inUse("com.reecedunn.espeak", listOf(google, espeak)))
            .isEqualTo(EngineInUse("com.reecedunn.espeak", "eSpeak"))
        assertThat(SpeechEngines.inUse("com.samsung.SMT", listOf(samsung.copy(usable = true), google)))
            .isEqualTo(EngineInUse("com.samsung.SMT", "Samsung text-to-speech engine"))
    }

    @Test
    fun withNothingOpenOrNoPreferenceNothingIsClaimed() {
        assertThat(SpeechEngines.inUse("com.samsung.SMT", listOf(samsung)))
            .isEqualTo(EngineInUse("com.samsung.SMT", "Samsung text-to-speech engine"))
        assertThat(SpeechEngines.inUse(null, listOf(google))).isEqualTo(EngineInUse(null, null))
    }
}

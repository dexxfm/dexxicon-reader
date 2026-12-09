package net.dexxicon.reader.shared.reader.readalong

import kotlinx.coroutines.flow.StateFlow
import net.dexxicon.reader.core.datastore.ReadAlongPreferences
import net.dexxicon.reader.core.datastore.ReadAlongSentence

/**
 * issue #611 — what the narration bar, its pill and its options sheet drive: read-along's
 * recorded narration ([ReadAlongController]) and read aloud's device voice
 * ([net.dexxicon.reader.shared.reader.readaloud.ReadAloudController]) share them.
 */
interface NarrationControls {
    val state: StateFlow<ReadAlongUiState>
    val preferences: StateFlow<ReadAlongPreferences>

    fun togglePlay()
    fun play()
    fun pause()

    /** Stops listening: the voice pauses where it is and the bar goes (the Listen button again). */
    fun stop()
    fun next()
    fun previous()

    /** Next speed in the list, wrapping round — the bar's speed button. */
    fun cycleSpeed(speeds: List<Float>)
    fun setSpeed(speed: Float)
    fun setSentence(sentence: ReadAlongSentence)
    fun setFollowVoice(follow: Boolean)
    fun setKeepScreenOn(on: Boolean)

    /** Sets the sleep timer; null turns it off. */
    fun setSleep(minutes: Int?)
    fun setSleepAtChapterEnd()
}

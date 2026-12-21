package net.dexxicon.reader.shared.reader.readalong.ai

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import net.dexxicon.reader.shared.reader.readaloud.Listen
import net.dexxicon.reader.shared.reader.readaloud.ListenAction
import net.dexxicon.reader.shared.reader.readalong.NarrationControls
import net.dexxicon.reader.shared.reader.readalong.ReadAlongUiState
import net.dexxicon.reader.core.datastore.ReadAlongPreferences
import net.dexxicon.reader.core.datastore.ReadAlongSentence
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** issue #870 — Read Along (AI)'s pieces that aren't the matcher: what's covered, what's kept, the menu, the bar's words. */
class AiReadAlongControllerTest {

    @Test
    fun coveredStretchesJoinWhereTheyMeet() {
        val c = AiCoverage()
        c.add(30.0, 60.0)
        c.add(0.0, 30.0)
        c.add(100.0, 400.0)
        assertEquals(listOf(0.0..60.0, 100.0..400.0), c.ranges())
        assertTrue(c.contains(0.0))
        assertTrue(c.contains(59.9))
        assertFalse(c.contains(60.0))
        assertEquals(60.0, c.endOf(10.0))
        assertEquals(70.0, c.endOf(70.0))
        assertEquals(100.0, c.nextStart(60.0))
        assertNull(c.nextStart(100.0))
        c.add(60.0, 100.0)
        assertEquals(listOf(0.0..400.0), c.ranges())
        assertTrue(c.coversAll(400.0))
        assertFalse(c.coversAll(500.0))
    }

    @Test
    fun savedTimingsComeBackTheSame() {
        val times = listOf(SentenceTime(3, 0, 1.25, 2.5), SentenceTime(1, 1, 10.0, 12.75))
        val saved = SavedTimings.of("whisper", "s::a", listOf(1000L, 2000L), 4, 99L, listOf(0.0..30.0, 60.0..90.0), times)
        assertEquals(listOf(times[1], times[0]), saved.sentenceTimes())
        assertEquals(listOf(0.0..30.0, 60.0..90.0), saved.coveredRanges())
    }

    @Test
    fun theSameTextHashesTheSame() {
        val a = listOf(BookSentence("One.", "{}", 0, 0.0), BookSentence("Two.", "{}", 0, 0.5))
        assertEquals(hashOf(a), hashOf(a.map { it.copy(locator = "x") }))
        assertTrue(hashOf(a) != hashOf(a.reversed()))
    }

    @Test
    fun readAlongAiPutsTheListenMenuOnABookWithoutNarration() {
        val aloud = Fake()
        val along = Fake()
        assertEquals(ListenAction.ASK, Listen.action(null, aloud, narrating = false, aiOffered = true))
        assertEquals(ListenAction.READ_ALOUD, Listen.action(null, aloud, narrating = false, aiOffered = false))
        assertEquals(ListenAction.STOP, Listen.action(null, aloud, narrating = true, aiOffered = true))
        // A fixed-layout book (no read aloud) isn't offered it.
        assertEquals(ListenAction.NONE, Listen.action(null, null, narrating = false, aiOffered = true))
        assertEquals(ListenAction.ASK, Listen.action(along, aloud, narrating = false, aiOffered = true))
    }

    @Test
    fun theBarSaysWhereShadingIs() {
        val state = ReadAlongUiState(active = true, chapterLeftSeconds = 360.0, bookLeftSeconds = 41_340.0)
        assertEquals("6 m left in this chapter · 11 h 29 m in the book", AiReadAlongText.detail(AiShade.SHADING, state))
        assertEquals("Playing without shading · 6 m left in this chapter", AiReadAlongText.detail(AiShade.NO_MATCH, state))
        assertEquals("Matching to the book… a few seconds", AiReadAlongText.detail(AiShade.MATCHING, state))
        assertEquals("Shading starts once the model is ready", AiReadAlongText.detail(AiShade.WAITING_FOR_MODEL, state))
        assertTrue(AiReadAlongText.busy(AiShade.CATCHING_UP))
        assertFalse(AiReadAlongText.busy(AiShade.SHADING))
        assertEquals("60 MB", AiReadAlongText.size(ReadAlongAi.WHISPER.bytes))
        assertEquals(AiReadAlongText.BEHIND_NOTE, AiReadAlongText.behindNote(2f))
        assertTrue(AiReadAlongText.behindNote(1.5f).startsWith("At 1.5×"))
    }

    private class Fake : NarrationControls {
        override val state: StateFlow<ReadAlongUiState> = MutableStateFlow(ReadAlongUiState())
        override val preferences: StateFlow<ReadAlongPreferences> = MutableStateFlow(ReadAlongPreferences())
        override fun togglePlay() = Unit
        override fun play() = Unit
        override fun pause() = Unit
        override fun stop() = Unit
        override fun next() = Unit
        override fun previous() = Unit
        override fun cycleSpeed(speeds: List<Float>) = Unit
        override fun setSpeed(speed: Float) = Unit
        override fun setSentence(sentence: ReadAlongSentence) = Unit
        override fun setFollowVoice(follow: Boolean) = Unit
        override fun setKeepScreenOn(on: Boolean) = Unit
        override fun setSleep(minutes: Int?) = Unit
        override fun setSleepAtChapterEnd() = Unit
    }
}

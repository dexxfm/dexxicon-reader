package net.dexxicon.reader.shared.reader.readalong

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import net.dexxicon.reader.core.datastore.ReadAlongPreferences
import net.dexxicon.reader.core.datastore.ReadAlongSentence
import net.dexxicon.reader.core.model.NarrationClip
import net.dexxicon.reader.core.model.NarrationPlaylist
import net.dexxicon.reader.core.model.NarrationPosition
import net.dexxicon.reader.core.model.NarrationSection

/** issue #495 — keeping the sentence, the page and the player in step. */
class ReadAlongControllerTest {

    private val playlist = NarrationPlaylist(
        clips = listOf(
            NarrationClip("ch1.xhtml", "s1", "a1.mp3", 0.0, 2.0, 0),
            NarrationClip("ch1.xhtml", "s2", "a1.mp3", 2.0, 4.0, 0),
            NarrationClip("ch1.xhtml", "s3", "a1.mp3", 6.0, 8.0, 0),
            NarrationClip("ch2.xhtml", "s4", "a2.mp3", 0.0, 3.0, 1),
        ),
        sections = listOf(NarrationSection(0, "ch1.xhtml", "Letter 1"), NarrationSection(1, "ch2.xhtml", "Letter 2")),
    )

    private val calls = mutableListOf<String>()
    private val shown = mutableListOf<Pair<String?, ReadAlongSentence>>()
    private val followed = mutableListOf<String?>()
    private val saved = mutableListOf<Pair<NarrationPosition, NarrationClip>>()
    private val preferences = MutableStateFlow(ReadAlongPreferences())
    private var clock = 0L

    private val audio = ReadAlongAudio(
        load = { urls, index, seconds -> calls += "load ${urls.size} $index $seconds" },
        play = { calls += "play" },
        pause = { calls += "pause" },
        seek = { index, seconds -> calls += "seek $index $seconds" },
        setSpeed = { calls += "speed $it" },
        release = { calls += "release" },
    )

    // Unconfined: everything the controller launches runs straight away, so no test dispatcher.
    private val controller = ReadAlongController(
        playlist = playlist,
        audioUrls = listOf("https://x/a1.mp3", "https://x/a2.mp3"),
        audio = audio,
        page = ReadAlongPage(
            showSentence = { clip, style -> shown += clip?.fragment to style },
            followSentence = { followed += it.fragment },
        ),
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined),
        preferences = preferences,
        updatePreferences = { transform -> preferences.value = transform(preferences.value) },
        save = { position, clip -> saved += position to clip },
        now = { clock },
    )

    @Test
    fun playingFromASentenceLoadsItsFileAtItsStartAndMarksIt() {
        controller.playFrom("ch1.xhtml", "s2")
        assertTrue("load 2 0 2.0" in calls)
        assertEquals("play", calls.last())
        assertEquals("s2" to ReadAlongSentence.SHADED, shown.last())
        assertEquals("s2", followed.last())
        assertTrue(controller.state.value.active)
        assertEquals("Letter 1", controller.state.value.chapter)
    }

    @Test
    fun theSentenceMovesWithTheAudio() {
        controller.playFrom(0)
        controller.onAudioProgress(0, 2.1, playing = true, buffering = false)
        assertEquals(1, controller.clipIndex)
        assertEquals("s2", shown.last().first)
    }

    @Test
    fun aStretchTheNarrationSkipsIsJumpedOver() {
        controller.playFrom(1)
        calls.clear()
        controller.onAudioProgress(0, 3.99, playing = true, buffering = false)
        assertEquals(listOf("seek 0 6.0", "play"), calls)
        assertEquals(2, controller.clipIndex)
    }

    @Test
    fun theNextFileIsLoadedWhenTheSentenceIsInIt() {
        controller.playFrom(2)
        calls.clear()
        controller.onAudioProgress(0, 8.0, playing = true, buffering = false)
        assertEquals("seek 1 0.0", calls.first())
        assertEquals(3, controller.clipIndex)
    }

    @Test
    fun sleepingAtTheChapterEndPausesAtTheNextChaptersStart() {
        controller.playFrom(2)
        controller.setSleepAtChapterEnd()
        controller.onAudioProgress(1, 0.2, playing = true, buffering = false)
        assertEquals(3, controller.clipIndex)
        assertTrue("pause" in calls)
        assertFalse(controller.state.value.playing)
        assertNull(controller.state.value.sleep)
    }

    @Test
    fun theSentenceCanBeUnderlinedOrHidden() {
        controller.playFrom(0)
        controller.setSentence(ReadAlongSentence.HIDDEN)
        assertEquals("s1" to ReadAlongSentence.HIDDEN, shown.last())
        assertEquals(ReadAlongSentence.HIDDEN, preferences.value.sentence)
    }

    @Test
    fun notFollowingTheVoiceLeavesThePageAlone() {
        controller.setFollowVoice(false)
        followed.clear()
        controller.playFrom(0)
        controller.onAudioProgress(0, 2.1, playing = true, buffering = false)
        assertTrue(followed.isEmpty())
    }

    @Test
    fun speedCyclesThroughTheListAndWrapsRound() {
        controller.cycleSpeed(listOf(0.75f, 1f, 1.25f))
        assertEquals(1.25f, controller.state.value.speed)
        assertEquals(1.25f, preferences.value.speed)
        controller.cycleSpeed(listOf(0.75f, 1f, 1.25f))
        assertEquals(0.75f, controller.state.value.speed)
        assertEquals("speed 0.75", calls.last())
    }

    @Test
    fun timesLeftAreInNarrationTimeAtTheChosenSpeed() {
        controller.playFrom(0)
        controller.onAudioProgress(0, 1.0, playing = true, buffering = false)
        // 9 s of narration, 1 s in: 5 s left of the chapter, 8 s of the book.
        assertEquals(5.0, controller.state.value.chapterLeftSeconds)
        assertEquals(8.0, controller.state.value.bookLeftSeconds)
        controller.setSpeed(2f)
        assertEquals(4.0, controller.state.value.bookLeftSeconds)
    }

    @Test
    fun pausingSavesWhereNarrationIs() {
        controller.playFrom(1)
        controller.onAudioProgress(0, 3.0, playing = true, buffering = false)
        saved.clear()
        controller.pause()
        val (position, clip) = saved.single()
        assertEquals("s2", clip.fragment)
        assertEquals(3.0, position.seconds)
    }

    @Test
    fun playingSavesEveryFifteenSeconds() {
        controller.playFrom(0)
        saved.clear()
        clock = 10_000
        controller.onAudioProgress(0, 0.5, playing = true, buffering = false)
        assertTrue(saved.isEmpty())
        clock = 15_000
        controller.onAudioProgress(0, 0.6, playing = true, buffering = false)
        assertEquals(1, saved.size)
    }

    @Test
    fun releasingStopsThePlayerAndClearsTheMark() {
        controller.playFrom(0)
        controller.release()
        assertTrue("release" in calls)
        assertNull(shown.last().first)
        calls.clear()
        controller.onAudioProgress(0, 2.5, playing = true, buffering = false)
        controller.playFrom(1)
        assertTrue(calls.isEmpty())
    }

    @Test
    fun durationsReadInHoursAndMinutes() {
        assertEquals("0 m", readAlongDuration(0.0))
        assertEquals("1 m", readAlongDuration(20.0))
        assertEquals("6 m", readAlongDuration(360.0))
        assertEquals("1 h 5 m", readAlongDuration(3_900.0))
    }

    @Test
    fun speedsReadWithoutTrailingZeros() {
        assertEquals("1", speedLabel(1f))
        assertEquals("1.5", speedLabel(1.5f))
        assertEquals("0.75", speedLabel(0.75f))
    }
}

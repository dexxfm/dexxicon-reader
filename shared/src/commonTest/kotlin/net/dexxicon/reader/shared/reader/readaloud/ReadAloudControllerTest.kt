package net.dexxicon.reader.shared.reader.readaloud

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import net.dexxicon.reader.core.datastore.ReadAloudPreferences
import net.dexxicon.reader.core.datastore.ReadAlongSentence
import net.dexxicon.reader.shared.reader.readalong.ReadAlongSleep

/** issue #611 — read aloud's shared half: the bar, the sentence, the voices and the times. */
class ReadAloudControllerTest {

    private val calls = mutableListOf<String>()
    private val shown = mutableListOf<Pair<String?, ReadAlongSentence>>()
    private val followed = mutableListOf<String>()
    private val preferences = MutableStateFlow(ReadAloudPreferences())
    private var finished = 0

    private val engine = ReadAloudEngine(
        start = { calls += "start $it" },
        play = { calls += "play" },
        pause = { calls += "pause" },
        next = { calls += "next" },
        previous = { calls += "previous" },
        setSpeed = { calls += "speed $it" },
        setVoices = { language, picks -> calls += "voices $language $picks" },
        release = { calls += "release" },
        phoneLanguage = "en-US",
        downloadVoice = { calls += "download $it" },
    )

    // Unconfined: everything the controller launches runs straight away.
    private val controller = ReadAloudController(
        book = ReadAloudBook(
            language = "en-US",
            chapters = listOf("ch1.xhtml" to "Chapter 1", "ch3.xhtml" to "Chapter 2"),
        ),
        engine = engine,
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined),
        preferences = preferences,
        updatePreferences = { transform -> preferences.value = transform(preferences.value) },
        onFinished = { finished++ },
        now = { 0L },
    ).also {
        it.attachPage(
            ReadAloudPage(
                showSentence = { json, style -> shown += json to style },
                followSentence = { json -> followed += json },
            ),
        )
        // ch1 is 4 positions, ch2 (the rest of chapter 1) 2, ch3 4.
        it.onPositions(List(4) { "ch1.xhtml" } + List(2) { "ch2.xhtml" } + List(4) { "ch3.xhtml" })
    }

    @Test
    fun startingFromThePageStartsTheEngineAndShowsTheBar() {
        controller.startHere()
        assertEquals("start null", calls.last())
        assertTrue(controller.state.value.active)
        assertTrue(controller.state.value.playing)
    }

    @Test
    fun readFromHereStartsAtTheSelection() {
        controller.startAt("{\"href\":\"ch2.xhtml\"}")
        assertEquals("start {\"href\":\"ch2.xhtml\"}", calls.last())
    }

    @Test
    fun eachSentenceIsMarkedAndFollowed() {
        controller.startHere()
        controller.onUtterance("s1", "ch1.xhtml", 0.5)
        assertEquals("s1" to ReadAlongSentence.SHADED, shown.last())
        assertEquals("s1", followed.last())
        assertEquals("Chapter 1", controller.state.value.chapter)
    }

    @Test
    fun aFileWithNoContentsEntryBelongsToTheChapterBeforeIt() {
        controller.startHere()
        controller.onUtterance("s1", "ch2.xhtml#p3", 0.0)
        assertEquals("Chapter 1", controller.state.value.chapter)
    }

    @Test
    fun notFollowedWhenFollowingIsOff() {
        controller.setFollowVoice(false)
        controller.startHere()
        controller.onUtterance("s1", "ch1.xhtml", 0.0)
        assertTrue(followed.isEmpty())
        assertFalse(preferences.value.options.followVoice)
    }

    @Test
    fun stoppingClearsTheSentenceAndHidesTheBar() {
        controller.startHere()
        controller.onUtterance("s1", "ch1.xhtml", 0.0)
        controller.stop()
        assertEquals("pause", calls.last())
        assertFalse(controller.state.value.active)
        assertNull(shown.last().first)
    }

    @Test
    fun theSentenceCanBeUnderlinedOrHidden() {
        controller.startHere()
        controller.onUtterance("s1", "ch1.xhtml", 0.0)
        controller.setSentence(ReadAlongSentence.UNDERLINED)
        assertEquals("s1" to ReadAlongSentence.UNDERLINED, shown.last())
        controller.setSentence(ReadAlongSentence.HIDDEN)
        assertNull(shown.last().first)
        assertEquals(ReadAlongSentence.HIDDEN, preferences.value.options.sentence)
    }

    @Test
    fun speedIsSentToTheEngineAndKept() {
        controller.cycleSpeed(listOf(1f, 1.25f, 1.5f))
        assertEquals("speed 1.25", calls.last())
        assertEquals(1.25f, preferences.value.options.speed)
        assertEquals(1.25f, controller.state.value.speed)
    }

    @Test
    fun theTimeLeftGoesByTheTextLeftAndTheSpeed() {
        controller.startHere()
        controller.onUtterance("s1", "ch1.xhtml", 0.5)
        // Halfway through ch1's 4 positions: 2 left in the file, 8 in the book.
        assertEquals(2 * ReadAloudEstimate.SECONDS_PER_POSITION, controller.state.value.chapterLeftSeconds)
        assertEquals(8 * ReadAloudEstimate.SECONDS_PER_POSITION, controller.state.value.bookLeftSeconds)
        assertEquals(0.2f, controller.state.value.progress)
        controller.setSpeed(2f)
        assertEquals(4 * ReadAloudEstimate.SECONDS_PER_POSITION, controller.state.value.bookLeftSeconds)
    }

    @Test
    fun endOfChapterSleepPausesWhenTheNextChapterStarts() {
        controller.startHere()
        controller.onUtterance("s1", "ch1.xhtml", 0.9)
        controller.setSleepAtChapterEnd()
        assertEquals(ReadAlongSleep.EndOfChapter, controller.state.value.sleep)
        // ch2 is still chapter 1.
        controller.onUtterance("s2", "ch2.xhtml", 0.0)
        assertTrue(controller.state.value.playing)
        controller.onUtterance("s3", "ch3.xhtml", 0.0)
        assertFalse(controller.state.value.playing)
        assertNull(controller.state.value.sleep)
    }

    @Test
    fun theEndOfTheBookGoesOnToTheEndOfBookPage() {
        controller.startHere()
        controller.onEnded()
        assertEquals(1, finished)
        assertEquals(1f, controller.state.value.progress)
    }

    @Test
    fun aPickedVoiceIsRememberedForItsLanguage() {
        controller.chooseVoice(ReadAloudVoice("en-gb-x-1", "en-GB", "English (UK)"))
        assertEquals(mapOf("en" to "en-gb-x-1"), preferences.value.voices)
        assertEquals("voices null {en=en-gb-x-1}", calls.last())
        controller.chooseBest(online = false)
        assertEquals(emptyMap(), preferences.value.voices)
        assertEquals(false, preferences.value.onlineVoices)
    }

    private val us = ReadAloudVoice("us", "en-US", "English (US)", rank = 3, phoneDefault = true)
    private val usOnline = ReadAloudVoice("us-net", "en-US", "English (US)", rank = 3, needsInternet = true)
    private val ukMissing = ReadAloudVoice("uk", "en-GB", "English (UK)", rank = 3, installed = false)
    private val frMissing = ReadAloudVoice("fr", "fr-FR", "French (France)", rank = 3, installed = false)

    @Test
    fun onlineVoicesAreAskedAboutOnceBeforeAnythingIsRead() {
        controller.startHere()
        controller.onVoices(listOf(us, usOnline))
        assertTrue(controller.asking.value)
        assertTrue(controller.held)
        assertFalse(controller.state.value.playing)
        // The engine getting ready doesn't start it.
        controller.onPlayback(playing = true, loading = false)
        assertFalse(controller.state.value.playing)

        controller.answerOnline(true)
        assertEquals(listOf("voices null {en=us-net}", "play"), calls.takeLast(2))
        assertEquals(true, preferences.value.onlineVoices)
        controller.stop()
        controller.startHere()
        assertFalse(controller.asking.value)
    }

    @Test
    fun notAnsweringReadsNothingAndAsksAgain() {
        controller.startHere()
        controller.onVoices(listOf(us, usOnline))
        controller.dismissOnline()
        assertFalse(controller.state.value.active)
        assertNull(preferences.value.onlineVoices)
        controller.startHere()
        assertTrue(controller.asking.value)
    }

    @Test
    fun aPickedVoiceOrAPhoneWithNoOnlineOnesIsNotAskedAbout() {
        controller.startHere()
        controller.onVoices(listOf(us))
        assertFalse(controller.asking.value)
        controller.stop()
        controller.chooseVoice(us)
        controller.onVoices(listOf(us, usOnline))
        controller.startHere()
        assertFalse(controller.asking.value)
    }

    @Test
    fun aVoiceThatIsNotDownloadedIsFetchedWhileAnotherReads() {
        controller.startHere()
        controller.onVoices(listOf(us, ukMissing))
        controller.chooseVoice(ukMissing)
        // Never asked for by name until it's there: the phone would read with its default, silently.
        assertEquals(listOf("voices null {en=us}", "download uk"), calls.takeLast(2))
        assertEquals("uk", controller.downloading.value)
        assertTrue(controller.state.value.playing)

        controller.onVoices(listOf(us, ukMissing.copy(installed = true)))
        assertEquals("voices null {en=uk}", calls.last())
        assertNull(controller.downloading.value)
    }

    @Test
    fun aFailedDownloadGoesBackToTheVoiceBefore() {
        controller.onVoices(listOf(us, ukMissing))
        controller.chooseVoice(us)
        controller.chooseVoice(ukMissing)
        controller.onVoiceFailed("uk", "No internet")
        assertEquals(mapOf("en" to "us"), preferences.value.voices)
        assertEquals("No internet", controller.voiceNote.value)
        assertEquals("us", controller.speakingVoice()?.id)
    }

    @Test
    fun aLanguageWithNoVoiceIsDownloadedBeforeItIsUsed() {
        controller.startHere()
        controller.onVoices(listOf(us, frMissing))
        controller.chooseLanguage("fr")
        assertEquals(listOf("voices null {en=us}", "download fr"), calls.takeLast(2))
        controller.onVoices(listOf(us, frMissing.copy(installed = true)))
        assertEquals("voices fr {en=us, fr=fr}", calls.last())
    }

    @Test
    fun aBookInALanguageThePhoneLacksWaitsForItsVoice() {
        controller.startHere()
        controller.onVoices(listOf(ukMissing))
        assertTrue(controller.held)
        assertTrue(controller.state.value.loading)
        controller.onVoices(listOf(ukMissing.copy(installed = true)))
        assertFalse(controller.held)
        assertEquals("play", calls.last())
    }

    @Test
    fun aBookWhoseVoiceCannotBeHadSaysSo() {
        controller.startHere()
        controller.onVoices(listOf(ukMissing))
        controller.onVoiceFailed("uk", "No internet")
        assertEquals("No internet", controller.state.value.error)
        assertFalse(controller.state.value.playing)
        // Trying again asks for it again.
        controller.play()
        assertEquals(2, calls.count { it == "download uk" })
    }

    @Test
    fun anotherVoiceCarriesOnAfterOneThatStopped() {
        controller.startHere()
        controller.onVoices(listOf(us, ukMissing.copy(installed = true)))
        controller.onError("This voice needs internet")
        controller.chooseVoice(ukMissing.copy(installed = true))
        assertEquals("play", calls.last())
        assertNull(controller.state.value.error)
    }

    @Test
    fun aVoiceOfAnotherLanguageMakesTheBookReadInIt() {
        val fr = frMissing.copy(installed = true)
        controller.onVoices(listOf(us, fr))
        controller.chooseVoice(fr)
        assertEquals("fr-FR", controller.readingLanguage)
        assertEquals("fr", controller.speakingVoice()?.id)
        // An English voice goes back to the book's own language.
        controller.chooseVoice(us)
        assertNull(controller.chosenLanguage.value)
        // The best of another language: automatic, in that language.
        controller.chooseBest(online = false, language = "fr-FR")
        assertEquals("fr-FR", controller.readingLanguage)
        assertNull(controller.picks.value["fr"])
    }

    @Test
    fun aLanguageChoiceLastsForThisListenOnly() {
        controller.chooseLanguage("fr")
        assertEquals("fr", controller.readingLanguage)
        assertTrue(preferences.value.voices.isEmpty())
        // Back to the book's own language.
        controller.chooseLanguage("en")
        assertNull(controller.chosenLanguage.value)
        assertEquals("en-US", controller.readingLanguage)
    }

    @Test
    fun releasingStopsTheEngineAndClearsThePage() {
        controller.startHere()
        controller.onUtterance("s1", "ch1.xhtml", 0.0)
        controller.release()
        assertEquals("release", calls.last())
        assertNull(shown.last().first)
        controller.startHere()
        assertEquals("release", calls.last())
    }
}

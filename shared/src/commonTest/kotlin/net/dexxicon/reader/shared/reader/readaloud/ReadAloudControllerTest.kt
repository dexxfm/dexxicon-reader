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
        // issue #764 — and its language and country become the one read in.
        assertEquals("en-GB", preferences.value.language)
        assertEquals("voices en-GB {en=en-gb-x-1}", calls.last())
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
        assertEquals(listOf("voices en-US {en=us-net}", "play"), calls.takeLast(2))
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
        // The language goes with the voice that reads meanwhile (issue #764).
        assertEquals(listOf("voices en-US {en=us}", "download uk"), calls.takeLast(2))
        assertEquals("uk", controller.downloading.value)
        assertTrue(controller.state.value.playing)

        controller.onVoices(listOf(us, ukMissing.copy(installed = true)))
        assertEquals("voices en-GB {en=uk}", calls.last())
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
        // issue #764 — it waits for its voice: never read in English meanwhile.
        assertEquals(listOf("voices fr {}", "download fr", "pause"), calls.takeLast(3))
        assertTrue(controller.held)
        controller.onVoices(listOf(us, frMissing.copy(installed = true)))
        assertEquals(listOf("voices fr-FR {fr=fr}", "play"), calls.takeLast(2))
        assertFalse(controller.held)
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
        // An English voice reads English: its own language and country (issue #764).
        controller.chooseVoice(us)
        assertEquals("en-US", controller.chosenLanguage.value)
        // The best of another language: automatic, in that language.
        controller.chooseBest(online = false, language = "fr-FR")
        assertEquals("fr-FR", controller.readingLanguage)
        assertNull(controller.picks.value["fr"])
    }

    @Test
    fun theChosenLanguageIsSavedForEveryBook() {
        controller.chooseLanguage("fr_fr")
        assertEquals("fr-FR", controller.readingLanguage)
        assertEquals("fr-FR", preferences.value.language)
        assertTrue(preferences.value.voices.isEmpty())
        // Another book, in another language, is read in it too.
        val other = controllerFor(bookLanguage = "it")
        assertEquals("fr-FR", other.readingLanguage)
        assertEquals("voices fr-FR {}", calls.last())
        // Back to the phone's language.
        controller.chooseLanguage(null)
        assertNull(preferences.value.language)
        assertEquals("en-US", controller.readingLanguage)
    }

    @Test
    fun withNoLanguageChosenThePhonesIsReadNotTheBooks() {
        val italian = controllerFor(bookLanguage = "it")
        assertEquals("en-US", italian.readingLanguage)
        italian.onVoices(listOf(us, itVoice))
        assertEquals("voices en-US {en=us}", calls.last())
        assertEquals("us", italian.speakingVoice()?.id)
    }

    @Test
    fun aBookThatSaysItalianIsReadInTheSavedEnglish() {
        preferences.value = ReadAloudPreferences(language = "en-US")
        val italian = controllerFor(bookLanguage = "it")
        italian.startHere()
        italian.onVoices(listOf(itVoice, us))
        assertEquals("voices en-US {en=us}", calls.last())
        assertEquals("us", italian.speakingVoice()?.id)
        assertEquals("en-US", italian.readingLanguage)
    }

    @Test
    fun aChosenLanguageStaysWhenNoVoiceIsReadyForIt() {
        controller.onVoices(listOf(us))
        controller.chooseLanguage("de-DE")
        // Not dropped for the book's: the language alone, and the engine's own voice for it.
        assertEquals("voices de-DE {}", calls.last())
        assertEquals("de-DE", controller.readingLanguage)
    }

    @Test
    fun aMenuEntryOfAnotherCountryGivesWayToItsBest() {
        val uk = ukMissing.copy(installed = true)
        controller.onVoices(listOf(us, uk))
        controller.chooseVoice(uk)
        controller.chooseLanguage("en-US")
        assertNull(controller.picks.value["en"])
        assertEquals("voices en-US {en=us}", calls.last())
    }

    @Test
    fun aClosedPreferredEngineIsExplainedAndItsPicksMove() {
        // issue #773 — the Fold: Samsung's engine is preferred but closed, so Google's reads.
        preferences.value = ReadAloudPreferences(voices = mapOf("com.samsung.SMT/en" to "en-gb-x-rjs-network"))
        val google = ReadAloudVoice("en-gb-x-rjs-network", "en-GB", "English (UK)", rank = 4, needsInternet = true)
        val googleUs = ReadAloudVoice("en-us-x-sfg-local", "en-US", "English (US)", rank = 3)
        val reader = controllerFor(bookLanguage = "en")
        reader.onVoices(listOf(google, googleUs), "com.google.android.tts", "Speech Services by Google", "com.samsung.SMT", null)
        assertEquals("Speech Services by Google", reader.engineLabel.value)
        assertEquals(
            "This phone's Samsung voices are only for Samsung's own apps, so read aloud uses Google's voices.",
            reader.engineNote.value,
        )
        assertEquals(mapOf("com.google.android.tts/en" to "en-gb-x-rjs-network"), preferences.value.voices)
        assertEquals("voices en-GB {en=en-gb-x-rjs-network}", calls.last())
        // An engine open to the app has no note.
        reader.onVoices(listOf(google, googleUs), "com.google.android.tts", "Speech Services by Google")
        assertNull(reader.engineNote.value)
    }

    @Test
    fun picksBelongToTheEngineTheyWereMadeOn() {
        // Saved before engines were told apart: a Google voice.
        preferences.value = ReadAloudPreferences(voices = mapOf("en" to "en-gb-x-rjs-network"))
        val google = ReadAloudVoice("en-gb-x-rjs-network", "en-GB", "English (UK)", rank = 4, needsInternet = true)
        val samsung = ReadAloudVoice("SMTl01", "en-US", "English (US)", rank = 3)
        val samsungUk = ReadAloudVoice("SMTl04", "en-GB", "English (UK)", rank = 3)
        val reader = controllerFor(bookLanguage = "en")

        // Samsung's engine: the Google voice isn't asked for; Samsung's best reads, and the pick is kept.
        reader.onVoices(listOf(samsung, samsungUk), "com.samsung.SMT", "Samsung text-to-speech engine")
        assertEquals("voices en-US {en=SMTl01}", calls.last())
        assertEquals(emptyMap(), reader.picks.value)
        assertEquals("Samsung text-to-speech engine", reader.engineLabel.value)
        assertEquals(mapOf("en" to "en-gb-x-rjs-network"), preferences.value.voices)

        reader.chooseVoice(samsungUk)
        assertEquals("voices en-GB {en=SMTl04}", calls.last())

        // Google's engine again: its own pick, taken over under its name.
        reader.onVoices(listOf(google, samsung.copy(id = "en-us-x-sfg-local")), "com.google.android.tts", "Speech Services by Google")
        assertEquals("voices en-GB {en=en-gb-x-rjs-network}", calls.last())
        assertEquals(
            mapOf("com.samsung.SMT/en" to "SMTl04", "com.google.android.tts/en" to "en-gb-x-rjs-network"),
            preferences.value.voices,
        )
        // And back to Samsung: its pick is restored.
        reader.onVoices(listOf(samsung, samsungUk), "com.samsung.SMT", "Samsung text-to-speech engine")
        assertEquals("voices en-GB {en=SMTl04}", calls.last())
    }

    private val itVoice = ReadAloudVoice("it", "it-IT", "Italian (Italy)", rank = 4)

    private fun controllerFor(bookLanguage: String?) = ReadAloudController(
        book = ReadAloudBook(language = bookLanguage),
        engine = engine,
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined),
        preferences = preferences,
        updatePreferences = { transform -> preferences.value = transform(preferences.value) },
        now = { 0L },
    )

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

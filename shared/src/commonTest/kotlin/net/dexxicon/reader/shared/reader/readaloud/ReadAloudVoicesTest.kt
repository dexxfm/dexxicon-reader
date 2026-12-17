package net.dexxicon.reader.shared.reader.readaloud

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import net.dexxicon.reader.core.datastore.decodeReadAloudVoices
import net.dexxicon.reader.core.datastore.encodeReadAloudVoices
import net.dexxicon.reader.shared.reader.readalong.NarrationControls

/** issue #611 — the voice picker's lists, the time left, the chapters and the Listen button. */
class ReadAloudVoicesTest {

    private val voices = listOf(
        ReadAloudVoice("en-us-x-net", "en-US", "English (US)", quality = "Higher quality", rank = 4, needsInternet = true),
        ReadAloudVoice("en-us-x-a", "en-US", "English (US)", rank = 3),
        ReadAloudVoice("en-us-x-b", "en-US", "English (US)", rank = 4),
        ReadAloudVoice("en-gb-x-a", "en-GB", "English (UK)", rank = 3),
        ReadAloudVoice("Daniel", "en-GB", "English (UK)", name = "Daniel", gender = "Male", quality = "Enhanced"),
        ReadAloudVoice("fr-fr-x-a", "fr-FR", "French (France)"),
    )

    @Test
    fun everyVoiceForTheLanguageIsListedWithTheOnesNeedingInternetApart() {
        val groups = ReadAloudVoices.groups(voices, "en-US")
        assertEquals(
            listOf("English (UK) · Voice 1", "English (UK) · Daniel", "English (US) · Voice 1", "English (US) · Voice 2"),
            groups.onThisPhone.map { it.title },
        )
        // Better voices first within a language.
        assertEquals("en-us-x-b", groups.onThisPhone[2].voice.id)
        // Numbered on from the ones on the phone, so no two share a name.
        assertEquals(listOf("English (US) · Voice 3"), groups.needsInternet.map { it.title })
        assertEquals("Higher quality · uses data", groups.needsInternet.single().subtitle)
    }

    @Test
    fun theMenuHasOneEntryPerLanguageAndCountryWithTheBooksFirst() {
        assertEquals("en-GB", ReadAloudVoices.localeOf("en_gb"))
        assertEquals("en", ReadAloudVoices.localeOf("eng"))
        assertEquals(
            listOf("fr-FR" to "French (France)", "en-GB" to "English (UK)", "en-US" to "English (US)"),
            ReadAloudVoices.locales(voices, "fra").map { it.code to it.name },
        )
        assertEquals(listOf("en-GB", "en-US", "fr-FR"), ReadAloudVoices.locales(voices, "en").map { it.code })
    }

    @Test
    fun theBestVoicesAreThoseOfTheEntryShown() {
        assertEquals("en-us-x-net", ReadAloudVoices.bestIn(voices, "en-US", online = true)?.id)
        assertEquals("en-us-x-b", ReadAloudVoices.bestIn(voices, "en-US", online = false)?.id)
        // No online voice in the UK entry: the best one on the phone.
        assertEquals("en-gb-x-a", ReadAloudVoices.bestIn(voices, "en-GB", online = true)?.id)
        assertNull(ReadAloudVoices.bestIn(voices, "de-DE", online = false))
        val row = ReadAloudVoices.groups(voices, "en").onThisPhone.first()
        assertEquals("Voice 1", ReadAloudVoices.shortTitle(row))
    }

    @Test
    fun aVoiceIsDescribed() {
        assertEquals("Male · Enhanced · works offline", ReadAloudVoices.subtitle(voices[4]))
        assertEquals("Works offline", ReadAloudVoices.subtitle(voices[5]))
    }

    @Test
    fun languagesAreMatchedWhateverTheRegion() {
        assertEquals("en", ReadAloudVoices.baseLanguage("EN_gb"))
        assertNull(ReadAloudVoices.baseLanguage(" "))
        assertEquals(voices[3], ReadAloudVoices.chosen(voices, mapOf("en" to "en-gb-x-a"), "en-US"))
        assertNull(ReadAloudVoices.chosen(voices, mapOf("en" to "gone"), "en-US"))
        assertEquals(listOf("en" to "English", "fr" to "French"), ReadAloudVoices.languages(voices))
    }

    @Test
    fun aBooksLongLanguageCodeFindsThePhonesVoices() {
        assertEquals("en", ReadAloudVoices.baseLanguage("eng"))
        assertEquals("de", ReadAloudVoices.baseLanguage("ger"))
        assertNull(ReadAloudVoices.baseLanguage("und"))
        assertEquals(listOf("en", "eng"), ReadAloudVoices.codesFor("en"))
        assertEquals(voices[3], ReadAloudVoices.chosen(voices, mapOf("en" to "en-gb-x-a"), "eng"))
    }

    @Test
    fun theBestVoiceIsOfTheChosenCountryThenTheBestQuality() {
        fun best(language: String?, phone: String? = null, online: Boolean = false, from: List<ReadAloudVoice> = voices) =
            ReadAloudVoices.best(from, language, phone, online)?.id
        // issue #764 — the country chosen wins over a better voice of another; online ones only when they're wanted.
        assertEquals("en-gb-x-a", best("en-GB"))
        assertEquals("en-gb-x-a", best("en-GB", online = true))
        assertEquals("en-us-x-b", best("en-US"))
        assertEquals("en-us-x-net", best("en-US", online = true))
        assertNull(best("de"))
        val same = voices.map { it.copy(rank = 3, needsInternet = false) }
        assertEquals("Daniel", best("en-GB", from = same))
        assertEquals("Daniel", best("eng", phone = "en-GB", from = same))
        assertEquals("en-us-x-a", best("en", phone = "fr-FR", from = same))
        // The phone's own choice, when it's as good as any.
        assertEquals("en-us-x-b", best("en-US", from = same.map { it.copy(phoneDefault = it.id == "en-us-x-b") }))
    }

    @Test
    fun aVoiceThatIsNotDownloadedIsListedApartAndNeverSpeaks() {
        val missing = ReadAloudVoice("de", "de-DE", "German (Germany)", rank = 4, installed = false)
        val groups = ReadAloudVoices.groups(voices + missing + missing.copy(id = "de-default", phoneDefault = true), "de")
        assertEquals(listOf("de"), groups.toDownload.map { it.voice.id })
        assertEquals("Not downloaded", groups.toDownload.single().subtitle)
        assertTrue(groups.onThisPhone.isEmpty())
        assertNull(ReadAloudVoices.speaking(voices + missing, mapOf("de" to "de"), "de", null, online = false))
        assertEquals(missing, ReadAloudVoices.toDownload(voices + missing, emptyMap(), "de", null, online = false))
        assertNull(ReadAloudVoices.toDownload(voices + missing, emptyMap(), "en", null, online = false))
    }

    @Test
    fun theLanguageSentIsAlwaysTheVoices() {
        fun speech(picks: Map<String, String>, language: String?, online: Boolean = false) =
            ReadAloudVoices.speech(voices, picks, language, "en-US", online)
        // A British voice picked for English: it's read as British English, never as American.
        assertEquals(ReadAloudSpeech("en-GB", mapOf("en" to "Daniel")), speech(mapOf("en" to "Daniel"), "en-US"))
        assertEquals(ReadAloudSpeech("en-US", mapOf("en" to "en-us-x-b")), speech(emptyMap(), "en-US"))
        assertEquals(ReadAloudSpeech("fr-FR", mapOf("fr" to "fr-fr-x-a")), speech(mapOf("en" to "Daniel"), "fr"))
        // Only the language being read: no other language's voice to be read with.
        assertEquals(setOf("fr"), speech(mapOf("en" to "Daniel"), "fra").voices.keys)
        // No voice for it at all: the language alone, still the one chosen.
        assertEquals(ReadAloudSpeech("de-DE", emptyMap()), speech(emptyMap(), "de-DE"))
        for (language in listOf("en", "en-GB", "en-US", "fr-FR", "it")) {
            for (online in listOf(true, false)) {
                val sent = speech(mapOf("en" to "en-gb-x-a"), language, online)
                val voice = voices.firstOrNull { it.id == sent.voices.values.singleOrNull() } ?: continue
                assertEquals(voice.language, sent.language, "$language, online $online")
            }
        }
    }

    // issue #764 — as Samsung's engine lists them: no online voices, every one on the phone.
    private val samsung = listOf(
        ReadAloudVoice("SMTl01", "en-US", "English (United States)", rank = 3),
        ReadAloudVoice("SMTl02", "en-US", "English (United States)", rank = 3),
        ReadAloudVoice("SMTl03", "es-US", "Spanish (United States)", rank = 3),
        ReadAloudVoice("SMTl04", "en-GB", "English (United Kingdom)", rank = 3),
    )

    // As Google's: online "-network" voices and "-local" ones, some not downloaded.
    private val google = listOf(
        ReadAloudVoice("en-us-x-iol-network", "en-US", "English (United States)", rank = 4, needsInternet = true),
        ReadAloudVoice("en-us-x-iol-local", "en-US", "English (United States)", rank = 4),
        ReadAloudVoice("en-us-x-sfg-local", "en-US", "English (United States)", rank = 3),
        ReadAloudVoice("en-gb-x-rjs-network", "en-GB", "English (United Kingdom)", rank = 4, needsInternet = true),
        ReadAloudVoice("en-gb-x-rjs-local", "en-GB", "English (United Kingdom)", rank = 4, installed = false),
        ReadAloudVoice("it-it-x-itb-network", "it-IT", "Italian (Italy)", rank = 4, needsInternet = true),
    )

    @Test
    fun aPickOfAnotherEnginesVoiceIsIgnoredAndItsBestReads() {
        // The owner's Fold: a Google voice saved before engines were told apart, Samsung's engine reading.
        val saved = mapOf("en" to "en-gb-x-rjs-network")
        val picks = ReadAloudVoices.picksFor(saved, SAMSUNG, samsung)
        assertEquals(emptyMap(), picks)
        assertEquals(ReadAloudSpeech("en-US", mapOf("en" to "SMTl01")), ReadAloudVoices.speech(samsung, picks, "en-US", "en-US", online = false))
        // Not taken over by Samsung, so it's still there for Google.
        assertEquals(saved, ReadAloudVoices.adopt(saved, SAMSUNG, samsung))
        // Back on Google's engine: it's taken over, and reads again.
        val adopted = ReadAloudVoices.adopt(saved, GOOGLE, google)
        assertEquals(mapOf("$GOOGLE/en" to "en-gb-x-rjs-network"), adopted)
        val googlePicks = ReadAloudVoices.picksFor(adopted, GOOGLE, google)
        assertEquals(mapOf("en" to "en-gb-x-rjs-network"), googlePicks)
        assertEquals(ReadAloudSpeech("en-GB", mapOf("en" to "en-gb-x-rjs-network")), ReadAloudVoices.speech(google, googlePicks, "en-US", "en-US", online = false))
        // An old pick counts with no taking over too, when the engine lists it.
        assertEquals(mapOf("en" to "en-gb-x-rjs-network"), ReadAloudVoices.picksFor(saved, GOOGLE, google))
    }

    @Test
    fun eachEngineKeepsItsOwnPicks() {
        val saved = mapOf(
            ReadAloudVoices.pickKey(SAMSUNG, "en") to "SMTl04",
            ReadAloudVoices.pickKey(GOOGLE, "en") to "en-us-x-sfg-local",
            "fr" to "Thomas",
        )
        assertEquals("$SAMSUNG/en", ReadAloudVoices.pickKey(SAMSUNG, "en"))
        assertEquals("en", ReadAloudVoices.pickKey(null, "en"))
        assertEquals(mapOf("en" to "SMTl04"), ReadAloudVoices.picksFor(saved, SAMSUNG, samsung))
        assertEquals(mapOf("en" to "en-us-x-sfg-local"), ReadAloudVoices.picksFor(saved, GOOGLE, google))
        // A pick whose voice the engine no longer lists is ignored, not lost.
        assertEquals(emptyMap(), ReadAloudVoices.picksFor(saved, SAMSUNG, samsung.take(3)))
        // iOS has one engine: its picks are saved under the language alone.
        assertEquals(mapOf("fr" to "Thomas"), ReadAloudVoices.picksFor(saved, null, emptyList()))
        // Already taken over: the engine's own pick stays.
        assertEquals(saved - "fr", ReadAloudVoices.adopt(saved - "fr" + ("en" to "en-us-x-iol-local"), GOOGLE, google))
    }

    @Test
    fun samsungAndGoogleListsGiveAConcreteVoice() {
        // Samsung: no online voices; Spanish (United States) isn't English.
        assertEquals("SMTl01", ReadAloudVoices.best(samsung, "en-US", "en-US", online = true)?.id)
        assertEquals("SMTl04", ReadAloudVoices.best(samsung, "en-GB", "en-US", online = false)?.id)
        assertEquals("SMTl03", ReadAloudVoices.best(samsung, "es-US", "en-US", online = false)?.id)
        assertEquals(listOf("en-GB", "en-US", "es-US"), ReadAloudVoices.locales(samsung, "en-US").map { it.code })
        // Google: online first when wanted; a voice still to download never reads.
        assertEquals("en-us-x-iol-network", ReadAloudVoices.best(google, "en-US", "en-US", online = true)?.id)
        assertEquals("en-us-x-iol-local", ReadAloudVoices.best(google, "en-US", "en-US", online = false)?.id)
        assertEquals("en-gb-x-rjs-network", ReadAloudVoices.best(google, "en-GB", "en-US", online = true)?.id)
        // No British voice on the phone: an American one reads, and is said to.
        assertEquals(
            ReadAloudSpeech("en-US", mapOf("en" to "en-us-x-iol-local")),
            ReadAloudVoices.speech(google, emptyMap(), "en-GB", "en-US", online = false),
        )
        // British English chosen, its voice not downloaded: an American one reads while it's fetched.
        assertEquals("en-gb-x-rjs-local", ReadAloudVoices.toDownload(google, emptyMap(), "en-GB", "en-US", online = false)?.id)
        assertNull(ReadAloudVoices.toDownload(google, emptyMap(), "en-US", "en-US", online = false))
        assertNull(ReadAloudVoices.toDownload(google, emptyMap(), "en", "en-US", online = false))
        // Online wanted: the British online voice reads, nothing to fetch.
        assertNull(ReadAloudVoices.toDownload(google, emptyMap(), "en-GB", "en-US", online = true))
        // Italian only online, and online isn't wanted: the language alone.
        assertEquals(ReadAloudSpeech("it-IT", emptyMap()), ReadAloudVoices.speech(google, emptyMap(), "it-IT", "en-US", online = false))
    }

    @Test
    fun voicePicksAreStoredAndReadBack() {
        val picks = mapOf("fr" to "fr-fr-x-a", "en" to "en-gb-x-a")
        val stored = encodeReadAloudVoices(picks + ("bad\tlang" to "x"))
        assertEquals("en\ten-gb-x-a\nfr\tfr-fr-x-a", stored)
        assertEquals(picks, decodeReadAloudVoices(stored))
        assertEquals(emptyMap(), decodeReadAloudVoices(null))
        assertEquals(emptyMap(), decodeReadAloudVoices("junk\n\tx\ny\t"))
    }

    @Test
    fun theEstimateGoesByPositions() {
        val positions = List(3) { "a.xhtml" } + List(1) { "b.xhtml" }
        val start = ReadAloudEstimate.of(positions, "a.xhtml", 0.0, 1f)
        assertEquals(3 * ReadAloudEstimate.SECONDS_PER_POSITION, start.chapterLeftSeconds)
        assertEquals(4 * ReadAloudEstimate.SECONDS_PER_POSITION, start.bookLeftSeconds)
        assertEquals(0f, start.progress)
        val last = ReadAloudEstimate.of(positions, "b.xhtml", 1.0, 1f)
        assertEquals(0.0, last.bookLeftSeconds)
        assertEquals(1f, last.progress)
        assertEquals(ReadAloudEstimate(0.0, 0.0, 0f), ReadAloudEstimate.of(positions, "missing.xhtml", 0.5, 1f))
    }

    @Test
    fun aChapterIsItsOwnEntryOrTheOneBeforeIt() {
        val chapters = listOf("text/a.xhtml" to "One", "text/c.xhtml#part" to "Two")
        val order = listOf("text/a.xhtml", "text/b.xhtml", "text/c.xhtml")
        assertEquals("One", ReadAloudChapters.titleFor(chapters, order, "text/a.xhtml"))
        assertEquals("One", ReadAloudChapters.titleFor(chapters, order, "/text/b.xhtml"))
        assertEquals("Two", ReadAloudChapters.titleFor(chapters, order, "text/c.xhtml"))
        assertNull(ReadAloudChapters.titleFor(listOf("text/b.xhtml" to "Late"), order, "text/a.xhtml"))
    }

    @Test
    fun picksSavedUnderAClosedEngineMoveToTheOneInUse() {
        // issue #773 — the owner's Fold: picks saved under Samsung's name were Google's voices.
        val saved = mapOf("$SAMSUNG/en" to "en-gb-x-rjs-network", "$SAMSUNG/fr" to "SMTf01", "it" to "Luca")
        assertEquals(
            mapOf("$GOOGLE/en" to "en-gb-x-rjs-network", "$SAMSUNG/fr" to "SMTf01", "it" to "Luca"),
            ReadAloudVoices.moveEngine(saved, SAMSUNG, GOOGLE, google),
        )
        // The engine's own pick wins over a moved one.
        val both = saved + ("$GOOGLE/en" to "en-us-x-sfg-local")
        assertEquals(both - "$SAMSUNG/en", ReadAloudVoices.moveEngine(both, SAMSUNG, GOOGLE, google))
        assertEquals(saved, ReadAloudVoices.moveEngine(saved, GOOGLE, GOOGLE, google))
    }

    @Test
    fun theNoteSaysWhySamsungsVoicesArentUsed() {
        assertEquals(
            "This phone's Samsung voices are only for Samsung's own apps, so read aloud uses Google's voices.",
            ReadAloudVoices.engineNote(SAMSUNG, "Samsung text-to-speech engine", "Speech Services by Google"),
        )
        assertEquals(
            "This phone's Samsung voices are only for Samsung's own apps, so read aloud uses Google's voices.",
            ReadAloudVoices.engineNote(SAMSUNG, null, "Speech Services by Google"),
        )
        assertEquals(
            "This phone's preferred voices (Acme Speech) are only for its maker's own apps, so read aloud uses the voices from eSpeak.",
            ReadAloudVoices.engineNote("com.acme.tts", "Acme Speech", "eSpeak"),
        )
    }

    @Test
    fun theListenButtonAsksOnlyWhenTheBookHasItsOwnNarration() {
        val along = controls()
        val aloud = controls()
        assertEquals(ListenAction.NONE, Listen.action(null, null, narrating = false))
        assertEquals(ListenAction.READ_ALOUD, Listen.action(null, aloud, narrating = false))
        assertEquals(ListenAction.READ_ALONG, Listen.action(along, null, narrating = false))
        assertEquals(ListenAction.ASK, Listen.action(along, aloud, narrating = false))
        assertEquals(ListenAction.STOP, Listen.action(along, aloud, narrating = true))
        assertEquals(ListenAction.STOP, Listen.action(null, aloud, narrating = true))
    }

    private companion object {
        const val SAMSUNG = "com.samsung.SMT"
        const val GOOGLE = "com.google.android.tts"
    }

    private fun controls(): NarrationControls = ReadAloudController(
        book = ReadAloudBook(language = null),
        engine = ReadAloudEngine({}, {}, {}, {}, {}, {}, { _, _ -> }, {}),
        scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Unconfined),
        preferences = kotlinx.coroutines.flow.emptyFlow(),
        updatePreferences = {},
        now = { 0L },
    )
}

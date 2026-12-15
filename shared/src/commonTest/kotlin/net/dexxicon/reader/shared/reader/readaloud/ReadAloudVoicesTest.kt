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
    fun theBestVoiceIsTheBestQualityThenTheBooksRegion() {
        fun best(language: String?, phone: String? = null, online: Boolean = false, from: List<ReadAloudVoice> = voices) =
            ReadAloudVoices.best(from, language, phone, online)?.id
        // Higher quality wins over the region; online ones only when they're wanted.
        assertEquals("en-us-x-b", best("en-GB"))
        assertEquals("en-us-x-net", best("en-GB", online = true))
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
    fun everyLanguageHasItsVoice() {
        assertEquals(
            mapOf("en" to "Daniel", "fr" to "fr-fr-x-a"),
            ReadAloudVoices.inUse(voices, mapOf("en" to "Daniel"), "en-US", "en-US", online = false),
        )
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

    private fun controls(): NarrationControls = ReadAloudController(
        book = ReadAloudBook(language = null),
        engine = ReadAloudEngine({}, {}, {}, {}, {}, {}, { _, _ -> }, {}),
        scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Unconfined),
        preferences = kotlinx.coroutines.flow.emptyFlow(),
        updatePreferences = {},
        now = { 0L },
    )
}

package net.dexxicon.reader.shared.reader.xray

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** issue #811 — the plain name finder X-Ray uses without AI. */
class XRayNameFinderTest {
    private val story = """
        Mara walked beside the lead mule. Later that day Mara counted the poles.
        "They change them every spring," said Tobin, who had crossed to Kesh four times.
        The salt was white. Old Hessa rode the last mule, and Tobin laughed.
        By noon they reached Kesh, and Captain Orrin called a halt.
    """.trimIndent()

    private fun found(text: String = story) = XRayNameFinder.find(text).associateBy { it.name }

    @Test
    fun namesThatComeUpMidSentenceAreFound() {
        val names = found()
        assertTrue("Mara" in names)
        assertTrue("Tobin" in names)
        assertTrue("Kesh" in names)
        assertTrue(names.getValue("Mara").midSentence >= 1)
    }

    @Test
    fun commonWordsAtTheStartOfASentenceAreNotNames() {
        val names = found()
        assertFalse("The" in names)
        assertFalse("Later" in names)
        assertFalse("By" in names)
        assertFalse("They" in names)
    }

    @Test
    fun aTitleStaysWithTheNameAndHintsAPerson() {
        val orrin = found()["Captain Orrin"]
        assertNotNull(orrin)
        assertTrue(orrin.personHints >= 1)
    }

    @Test
    fun oldIsDroppedFromTheNameButCountsAsAPerson() {
        val names = found()
        assertNull(names["Old Hessa"])
        val hessa = assertNotNull(names["Hessa"])
        assertTrue(hessa.personHints >= 1)
    }

    @Test
    fun aSpeechVerbBesideANameHintsAPerson() {
        assertTrue(found().getValue("Tobin").personHints >= 1)
    }

    @Test
    fun beingReachedOrCrossedToHintsAPlace() {
        val kesh = found().getValue("Kesh")
        assertTrue(kesh.placeHints >= 1)
        assertEquals(0, kesh.personHints)
    }

    @Test
    fun ofJoinsTheWordsOfAName() {
        assertNotNull(found("They came at last to the Gate of Salt, and the Gate of Salt was shut.")["Gate of Salt"])
    }

    @Test
    fun wordsInCapitalsAreNotNames() {
        assertTrue(found("He shouted STOP and then STOP again.").isEmpty())
    }

    @Test
    fun timesCountEachMention() {
        assertEquals(2, found().getValue("Mara").times)
    }
}

class XRayWordsTest {
    @Test
    fun aWordAfterAFullStopStartsASentence() {
        val text = "It rained. Mara ran."
        assertTrue(XRayWords.startsSentence(text, text.indexOf("Mara")))
    }

    @Test
    fun aWordAfterMrDoesNotStartASentence() {
        val text = "They met Mr. Venn at the gate."
        assertFalse(XRayWords.startsSentence(text, text.indexOf("Venn")))
    }

    @Test
    fun anOpeningQuoteIsSkipped() {
        val text = "She waited. “Mara, come here.”"
        assertTrue(XRayWords.startsSentence(text, text.indexOf("Mara")))
    }

    @Test
    fun theStartOfTheTextAndOfALineStartASentence() {
        assertTrue(XRayWords.startsSentence("Mara ran", 0))
        val text = "a heading\nMara ran"
        assertTrue(XRayWords.startsSentence(text, text.indexOf("Mara")))
    }

    @Test
    fun aWordMidSentenceDoesNotStartOne() {
        val text = "Later that day Mara counted."
        assertFalse(XRayWords.startsSentence(text, text.indexOf("Mara")))
    }

    @Test
    fun aHyphenStaysInTheWordAndAPossessiveIsCutOff() {
        val words = XRayWords.of("Jean-Luc's map").map { it.text }
        assertEquals(listOf("Jean-Luc", "s", "map"), words)
    }
}

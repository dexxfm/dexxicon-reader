package net.dexxicon.reader.shared.reader.readaloud

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.double
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** issue #611 — "Read from here"'s paragraph, and the place the car saves. */
class ReadAloudScriptsTest {

    private val locator = """{"href":"ch1.xhtml","type":"application/xhtml+xml","locations":{"progression":0.5},"text":{"highlight":"Hi"}}"""

    private fun locations(json: String) = Json.parseToJsonElement(json).jsonObject["locations"]!!.jsonObject

    @Test
    fun theSelectedParagraphIsAddedToTheSelection() {
        val json = ReadAloudScripts.withCssSelector(locator, "html > body:nth-child(2) > p:nth-child(3)")
        assertEquals("html > body:nth-child(2) > p:nth-child(3)", locations(json)["cssSelector"]!!.jsonPrimitive.content)
        assertEquals(0.5, locations(json)["progression"]!!.jsonPrimitive.double)
        assertTrue("\"highlight\":\"Hi\"" in json)
    }

    @Test
    fun noParagraphLeavesTheSelectionAsItIs() {
        assertEquals(locator, ReadAloudScripts.withCssSelector(locator, null))
        assertEquals(locator, ReadAloudScripts.withCssSelector(locator, " "))
        assertEquals("not json", ReadAloudScripts.withCssSelector("not json", "p"))
    }

    @Test
    fun theCarSavesThePlaceThroughTheBook() {
        val json = ReadAloudScripts.withTotalProgression(locator, 1.4)
        assertEquals(1.0, locations(json)["totalProgression"]!!.jsonPrimitive.double)
        // One already there is kept.
        assertEquals(json, ReadAloudScripts.withTotalProgression(json, 0.2))
        val bare = ReadAloudScripts.withTotalProgression("""{"href":"a.xhtml"}""", 0.25)
        assertEquals(0.25, locations(bare)["totalProgression"]!!.jsonPrimitive.double)
    }
}

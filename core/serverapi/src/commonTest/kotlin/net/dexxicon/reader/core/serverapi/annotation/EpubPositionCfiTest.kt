package net.dexxicon.reader.core.serverapi.annotation

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class EpubPositionCfiTest {
    private val chapter = """<html xmlns="http://www.w3.org/1999/xhtml"><head><title>Title</title></head><body><p>same</p><p id="second">same <em>at</em> end</p></body></html>"""

    @Test
    fun resolvesPointAndRangeInOriginalDocument() {
        val point = epubPositionAnchor("epubcfi(/6/4!/4/4[second]/2/1:1)", chapter)!!
        assertEquals("t end", point.text)
        assertEquals("samesame a", point.before)
        val range = epubPositionAnchor("epubcfi(/6/4!/4/4[second],/2/1:1,/3:2)", chapter)
        assertEquals(point, range)
    }

    @Test
    fun resolvesElementStart() {
        val result = epubPositionAnchor("epubcfi(/6/4!/4/4[second])", chapter)!!
        assertEquals("same at end", result.text)
        assertEquals("same", result.before)
    }

    @Test
    fun rejectsInvalidOrUnverifiableLocations() {
        assertNull(epubPositionAnchor("epubcfi(/6/3!/4/2)", chapter))
        assertNull(epubPositionAnchor("epubcfi(/6/4!/4/4[wrong])", chapter))
        assertNull(epubPositionAnchor("epubcfi(/6/4!/4/4/1:200)", chapter))
        assertNull(epubPositionAnchor("epubcfi(/6/4!/2/2/1:0)", chapter))
        assertNull(epubPositionAnchor("epubcfi(/6/4!/4/4/1:1[text])", chapter))
    }

    @Test
    fun rejectsOffsetsLargerThanAnInteger() {
        val cfi = "epubcfi(/6/4!/4/4/1:999999999999999999999)"
        assertNull(epubPositionAnchor(cfi, chapter))
        assertNull(epubCfiStartKey(cfi))
    }
}

package net.dexxicon.reader.shared.catalog

import java.util.Locale
import kotlin.test.Test
import kotlin.test.assertEquals

/** issue #901 */
class BookLanguageTest {
    private fun name(language: String) = bookLanguageName(language) { Locale.forLanguageTag(it).getDisplayName(Locale.ENGLISH) }

    @Test
    fun codesBecomeNames() {
        assertEquals("Chinese", name("zh"))
        assertEquals("English", name("en"))
        assertEquals("French", name("FR"))
    }

    @Test
    fun threeLetterCodesDoToo() {
        assertEquals("English", name("eng"))
        assertEquals("Chinese", name("zho"))
        assertEquals("German", name("ger"))
    }

    @Test
    fun aRegionIsNamedWithTheLanguage() {
        assertEquals("Portuguese (Brazil)", name("pt-BR"))
        assertEquals("Chinese (Taiwan)", name("zh_TW"))
        assertEquals("English (United Kingdom)", name("eng-GB"))
    }

    @Test
    fun anythingElseStaysAsItIs() {
        assertEquals("English", name("English"))
        assertEquals("中文", name("中文"))
        assertEquals("English, French", name("English, French"))
        assertEquals("qq", name("qq"))
        assertEquals("qq-BR", name("qq-BR"))
        assertEquals("", name(" "))
    }
}

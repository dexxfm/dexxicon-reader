package net.dexxicon.reader.core.common

import kotlin.test.Test
import kotlin.test.assertEquals

/** issue #893 — book descriptions from servers, as the book page shows them. */
class HtmlToPlainTextTest {
    @Test
    fun accentedLettersSentAsEntitiesAreLetters() {
        assertEquals("Émile, déjà vu à la française", "&Eacute;mile, d&eacute;j&agrave; vu &agrave; la fran&ccedil;aise".htmlToPlainText())
        assertEquals("Größe über „alles“", "Gr&ouml;&szlig;e &uuml;ber &bdquo;alles&ldquo;".htmlToPlainText())
        assertEquals("¿Mañana? ¡Sí!", "&iquest;Ma&ntilde;ana? &iexcl;S&iacute;!".htmlToPlainText())
    }

    @Test
    fun numberedEntitiesAreCharacters() {
        assertEquals("é 万历 😀 It's", "&#233; &#x4E07;&#x5386; &#128512; It&#39;s".htmlToPlainText())
    }

    @Test
    fun aDescriptionEncodedTwiceReadsNormally() {
        assertEquals("café ’ A & B", "caf&amp;eacute; &amp;rsquo; A &amp;amp; B".htmlToPlainText())
    }

    @Test
    fun whatIsNotAnEntityStays() {
        assertEquals("AT&T; Q&A &nope; 5 & 6", "AT&T; Q&A &nope; 5 & 6".htmlToPlainText())
        assertEquals("万历十五年", "万历十五年".htmlToPlainText())
    }

    @Test
    fun paragraphsAndTagsAsBefore() {
        assertEquals("One & two\n\n• three\nfour", "<p>One&nbsp;&amp; <b>two</b></p><li>three</li>four".htmlToPlainText())
    }
}

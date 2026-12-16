package net.dexxicon.reader.core.data.lookup

import com.google.common.truth.Truth.assertThat
import org.junit.Test

/** issue #619 — what counts as a word, which dictionary to look in, and which languages to use. */
class LookUpRulesTest {

    // --- The selection -----------------------------------------------------------------------

    @Test
    fun `a word or a short name is looked up, a passage is translated`() {
        listOf("delineate", "“delineate,”", "New York", "ice cream", "don’t", "trois-mâts", "U.S.", "Dante", "読書")
            .forEach { assertThat(SelectedText.isWord(it)).isTrue() }
        listOf("How can I describe my emotions", "Yes, sir", "the end. The", "1815", "…", "", "昨日は雨が降っていました")
            .forEach { assertThat(SelectedText.isWord(it)).isFalse() }
    }

    @Test
    fun `only one word opens the sheet by itself`() {
        assertThat(SelectedText.isSingleWord(" delineate ")).isTrue()
        assertThat(SelectedText.isSingleWord("New York")).isFalse()
    }

    @Test
    fun `punctuation, line breaks and soft hyphens around a word come off`() {
        assertThat(SelectedText.clean("“delin­eate,”\n")).isEqualTo("delineate")
        assertThat(SelectedText.clean("New\n  York;")).isEqualTo("New York")
        assertThat(SelectedText.clean("—")).isEqualTo("—")
        assertThat(SelectedText.oneLine("Le 24 février\n 1815. ")).isEqualTo("Le 24 février 1815.")
    }

    @Test
    fun `the sentence is cut at its own ends`() {
        val sentence = SelectedText.sentence(
            "It was late. How can I describe my emotions at this catastrophe, or how ",
            "delineate",
            " the wretch whom I had endeavoured to form? His limbs were in proportion.",
        )
        assertThat(sentence)
            .isEqualTo("How can I describe my emotions at this catastrophe, or how delineate the wretch whom I had endeavoured to form?")
    }

    @Test
    fun `a sentence that goes on past the text around the word says so`() {
        assertThat(SelectedText.sentence("ons at this catastrophe, or how ", "delineate", " the wretch whom with such infi"))
            .isEqualTo("… at this catastrophe, or how delineate the wretch whom with such …")
        assertThat(SelectedText.sentence(null, "delineate", null)).isEqualTo("delineate")
    }

    // --- Where to look ----------------------------------------------------------------------

    /** As the sheet asks: the book's language, whether its dictionary is here, and whether reader.dict has one. */
    private fun choice(language: String?, installed: Boolean = false, online: Boolean = true, instead: Boolean = false): DictionaryChoice {
        val lookUp = LanguageChoice.lookUpLanguage(language)
        return LanguageChoice.dictionary(installed, online, instead, ReaderDict.has(lookUp))
    }

    @Test
    fun `a book uses the dictionary on the phone for its language, English when it doesn't say`() {
        assertThat(choice("en", installed = true)).isEqualTo(DictionaryChoice.ON_DEVICE)
        assertThat(choice(null, installed = true, online = false)).isEqualTo(DictionaryChoice.ON_DEVICE)
        assertThat(choice("fr", installed = true, online = false)).isEqualTo(DictionaryChoice.ON_DEVICE)
        assertThat(LanguageChoice.lookUpLanguage(null)).isEqualTo("en")
    }

    @Test
    fun `until there's one, reader dict's is offered, in English or another language`() {
        assertThat(choice("en")).isEqualTo(DictionaryChoice.OFFER_DOWNLOAD)
        assertThat(choice("fr")).isEqualTo(DictionaryChoice.OFFER_DOWNLOAD)
        assertThat(choice("fr", online = false)).isEqualTo(DictionaryChoice.OFFER_DOWNLOAD)
    }

    @Test
    fun `choosing Wiktionary instead is remembered, while it may be asked`() {
        assertThat(choice("en", instead = true)).isEqualTo(DictionaryChoice.WIKTIONARY)
        assertThat(choice("fr", instead = true)).isEqualTo(DictionaryChoice.WIKTIONARY)
        assertThat(choice("en", instead = true, online = false)).isEqualTo(DictionaryChoice.OFFER_DOWNLOAD)
        assertThat(choice("en", instead = true, installed = true)).isEqualTo(DictionaryChoice.ON_DEVICE)
    }

    @Test
    fun `a language reader dict doesn't have goes to Wiktionary, or nowhere when it's off`() {
        assertThat(ReaderDict.has("ar")).isFalse()
        assertThat(choice("ar")).isEqualTo(DictionaryChoice.WIKTIONARY)
        assertThat(choice("ar", online = false)).isEqualTo(DictionaryChoice.NONE)
    }

    @Test
    fun `language tags come down to their base`() {
        assertThat(listOf("en-GB", "en_US", "ENG", "fre", "pt-BR", "zh-Hant-TW").map(LanguageChoice::base))
            .containsExactly("en", "en", "en", "fr", "pt", "zh").inOrder()
        listOf(null, "", "und", "x", "English").forEach { assertThat(LanguageChoice.base(it)).isNull() }
    }

    @Test
    fun `a book is translated into the reader's language`() {
        assertThat(LanguageChoice.translation("fr", "en", null)).isEqualTo(LanguagePair("fr", "en"))
        assertThat(LanguageChoice.translation(null, "en", "fr")).isEqualTo(LanguagePair(null, "en"))
    }

    @Test
    fun `a book in the reader's own language goes into the last other one`() {
        assertThat(LanguageChoice.translation("en", "en", "fr")).isEqualTo(LanguagePair("en", "fr"))
        assertThat(LanguageChoice.translation("en", "en", null)).isEqualTo(LanguagePair("en", null))
        assertThat(LanguageChoice.translation("en", "en", "en")).isEqualTo(LanguagePair("en", null))
    }

    @Test
    fun `Wikipedia starts in the reader's language`() {
        assertThat(LanguageChoice.wikipedias("de", "fr")).containsExactly("de", "fr", "en").inOrder()
        assertThat(LanguageChoice.wikipedias("en", "en")).containsExactly("en")
    }
}

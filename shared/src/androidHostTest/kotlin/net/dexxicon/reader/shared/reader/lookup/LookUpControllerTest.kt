package net.dexxicon.reader.shared.reader.lookup

import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import net.dexxicon.reader.core.data.lookup.DictionarySource
import net.dexxicon.reader.core.data.lookup.DictionaryState
import net.dexxicon.reader.core.data.lookup.LookUpFailure
import net.dexxicon.reader.core.data.lookup.LookUpResult
import net.dexxicon.reader.core.data.lookup.TranslateResult
import net.dexxicon.reader.core.data.lookup.Translator
import net.dexxicon.reader.core.data.lookup.TranslatorName
import net.dexxicon.reader.core.data.lookup.WikiSummary
import net.dexxicon.reader.core.data.lookup.WordDefinition
import net.dexxicon.reader.core.data.lookup.WordEntry
import net.dexxicon.reader.core.data.lookup.WordMeaning
import net.dexxicon.reader.core.datastore.LookUpSettings
import net.dexxicon.reader.core.model.SavedWord
import org.junit.Test

/** issue #619 — what the look-up sheet shows, with nothing real behind it. */
class LookUpControllerTest {
    private val ports = FakePorts()
    private val word = LookUpSelection("delineate", true, "or how delineate the wretch")
    private val passage = LookUpSelection("Le 24 février 1815, la vigie signala le trois-mâts", false, "")

    /** Everything runs at once, so a call's result is there when it returns. */
    private fun controller(language: String? = "en") =
        LookUpController(CoroutineScope(Dispatchers.Unconfined), ports, LookUpBook("s", "b", "Frankenstein", language))

    private fun LookUpController.dictionary() = state.value!!.dictionary
    private fun LookUpController.step() = state.value!!.translate.step

    @Test
    fun `a word opens on the dictionary and asks nothing else`() {
        ports.installed()
        val controller = controller()
        controller.open(word)
        val state = controller.state.value!!
        assertThat(state.tab).isEqualTo(LookUpTab.DICTIONARY)
        assertThat((state.dictionary as DictionaryPane.Entries).definition.source).isEqualTo(DictionarySource.ON_DEVICE)
        assertThat(ports.sent).isEmpty()
    }

    @Test
    fun `a passage opens on its translation and is never sent anywhere`() {
        ports.installed()
        val controller = controller("fr")
        controller.open(passage)
        assertThat(controller.state.value!!.tab).isEqualTo(LookUpTab.TRANSLATE)
        assertThat(controller.step()).isEqualTo(TranslateStep.Done("[fr>en]"))
        controller.show(LookUpTab.DICTIONARY)
        controller.show(LookUpTab.WIKIPEDIA)
        assertThat(controller.dictionary()).isEqualTo(DictionaryPane.OneWordOnly)
        assertThat(controller.state.value!!.wikipedia).isEqualTo(WikiPane.OneWordOnly)
        assertThat(ports.sent).isEmpty()
    }

    @Test
    fun `the first word offers the download, and the entry follows it`() {
        val controller = controller()
        controller.open(word)
        assertThat(controller.dictionary()).isEqualTo(DictionaryPane.Offer())
        controller.downloadDictionary()
        assertThat(controller.dictionary()).isInstanceOf(DictionaryPane.Entries::class.java)
    }

    @Test
    fun `a download that fails says so in the offer`() {
        ports.downloadFailure = LookUpFailure.NO_CONNECTION
        val controller = controller()
        controller.open(word)
        controller.downloadDictionary()
        assertThat(controller.dictionary()).isEqualTo(DictionaryPane.Offer(LookUpFailure.NO_CONNECTION))
    }

    @Test
    fun `Wiktionary instead of the download is remembered`() {
        val controller = controller()
        controller.open(word)
        controller.useWiktionaryInstead()
        assertThat(ports.sent).containsExactly("wiktionary delineate en")
        controller.close()
        controller.open(word)
        assertThat((controller.dictionary() as DictionaryPane.Entries).definition.source).isEqualTo(DictionarySource.WIKTIONARY)
    }

    @Test
    fun `a word the phone's dictionary doesn't have goes to Wiktionary only when asked`() {
        ports.installed()
        ports.entries = emptyList()
        val controller = controller()
        controller.open(word)
        assertThat(controller.dictionary()).isEqualTo(DictionaryPane.NoEntry(onWiktionary = true))
        assertThat(ports.sent).isEmpty()
        controller.lookOnWiktionary()
        assertThat(controller.dictionary()).isInstanceOf(DictionaryPane.Entries::class.java)
        assertThat(ports.sent).hasSize(1)
        ports.settings.value = LookUpSettings(online = false)
        ports.sent.clear()
        controller.tryAgain()
        assertThat(controller.dictionary()).isEqualTo(DictionaryPane.NoEntry(onWiktionary = false))
        assertThat(ports.sent).isEmpty()
    }

    @Test
    fun `nothing is sent with the online setting off`() {
        ports.settings.value = LookUpSettings(online = false)
        val controller = controller("fr")
        controller.open(word)
        controller.show(LookUpTab.WIKIPEDIA)
        assertThat(controller.dictionary()).isEqualTo(DictionaryPane.EnglishOnly)
        assertThat(controller.state.value!!.wikipedia).isEqualTo(WikiPane.SwitchedOff)
        assertThat(ports.sent).isEmpty()
    }

    @Test
    fun `a tab looks once, and again only when asked`() {
        ports.installed()
        val controller = controller()
        controller.open(word)
        controller.show(LookUpTab.WIKIPEDIA)
        controller.show(LookUpTab.DICTIONARY)
        controller.show(LookUpTab.WIKIPEDIA)
        assertThat(ports.sent).containsExactly("wikipedia delineate [en]")
        controller.tryAgain()
        assertThat(ports.sent).hasSize(2)
    }

    @Test
    fun `an English book asks for a language, and remembers the one picked`() {
        val controller = controller()
        controller.open(word)
        controller.show(LookUpTab.TRANSLATE)
        assertThat(controller.step()).isEqualTo(TranslateStep.ChooseLanguage(from = false))
        controller.translateInto("fr")
        assertThat(controller.step()).isEqualTo(TranslateStep.Done("[en>fr]"))
        assertThat(ports.settings.value.lastOther).isEqualTo("fr")
        val next = controller()
        next.open(word)
        next.show(LookUpTab.TRANSLATE)
        assertThat(next.step()).isEqualTo(TranslateStep.Done("[en>fr]"))
    }

    @Test
    fun `picking the other side's language swaps them`() {
        val controller = controller("fr")
        controller.open(passage)
        controller.translateInto("fr")
        val pane = controller.state.value!!.translate
        assertThat(pane.from to pane.to).isEqualTo("en" to "fr")
    }

    @Test
    fun `a language that isn't on the phone is downloaded when asked`() {
        ports.missing = listOf("fr")
        val controller = controller("fr")
        controller.open(passage)
        assertThat(controller.step()).isEqualTo(TranslateStep.NeedsDownload(listOf("fr")))
        ports.languageFailure = LookUpFailure.NO_CONNECTION
        controller.downloadLanguages()
        assertThat(controller.step()).isEqualTo(TranslateStep.NeedsDownload(listOf("fr"), LookUpFailure.NO_CONNECTION))
        ports.languageFailure = null
        controller.downloadLanguages()
        assertThat(controller.step()).isEqualTo(TranslateStep.Done("[fr>en]"))
    }

    @Test
    fun `Latin can't be translated`() {
        val controller = controller("la")
        controller.open(passage)
        assertThat(controller.step()).isEqualTo(TranslateStep.Unsupported("la"))
    }

    @Test
    fun `a translation is noted once`() {
        val notes = mutableListOf<String>()
        val controller = controller("fr")
        controller.open(passage, onNote = { notes += it })
        controller.noteTranslation()
        controller.noteTranslation()
        assertThat(notes).containsExactly("[fr>en]")
        assertThat(controller.state.value!!.translate.noted).isTrue()
    }

    @Test
    fun `the star keeps the word with its first meaning, and lets it go`() {
        ports.installed()
        val controller = controller()
        controller.open(word)
        controller.toggleSaved()
        val saved = ports.saved.value.single()
        assertThat(saved.meaning).isEqualTo("describe in vivid detail")
        assertThat(saved.sentence).isEqualTo("or how delineate the wretch")
        assertThat(controller.isSaved(ports.saved.value, controller.state.value!!)).isTrue()
        controller.toggleSaved()
        assertThat(ports.saved.value).isEmpty()
    }

    @Test
    fun `without a translator there's no Translate, and no menu item for a passage`() {
        ports.canTranslate = false
        val controller = controller()
        assertThat(controller.menuLabel("a passage of more than three words")).isNull()
        assertThat(controller.menuLabel("word")).isEqualTo("Look up")
        controller.open(word)
        assertThat(controller.state.value!!.tabs).containsExactly(LookUpTab.DICTIONARY, LookUpTab.WIKIPEDIA).inOrder()
    }

    @Test
    fun `the sheet opens itself for one word, with the setting on`() {
        val controller = controller()
        assertThat(controller.opensItself("word")).isFalse()
        ports.settings.value = LookUpSettings(openOnSelect = true)
        assertThat(controller.opensItself("word")).isTrue()
        assertThat(controller.opensItself("two words")).isFalse()
        assertThat(controller.opensItself(null)).isFalse()
    }

    @Test
    fun `closing runs once and stops the voice`() {
        var closed = 0
        val controller = controller()
        controller.open(word, onClosed = { closed++ })
        controller.close()
        controller.close()
        assertThat(closed).isEqualTo(1)
        assertThat(controller.state.value).isNull()
        assertThat(ports.silenced).isTrue()
    }

    @Test
    fun `the wording names the languages and the size`() {
        val name = ports.device::languageName
        val one = LookUpText.translate(TranslateStep.NeedsDownload(listOf("fr")), isWord = false, name)!!
        assertThat(one.title).isEqualTo("French isn't on this device yet")
        assertThat(one.text).contains("about 30 MB")
        assertThat(one.button).isEqualTo("Download")
        val two = LookUpText.translate(TranslateStep.NeedsDownload(listOf("fr", "de"), LookUpFailure.NO_CONNECTION), false, name)!!
        assertThat(two.title).isEqualTo("French and German aren't on this device yet")
        assertThat(two.text).isEqualTo("Translating needs a download of about 60 MB. Connect to the internet to get it.")
        assertThat(two.button).isEqualTo("Try again")
        assertThat(LookUpText.translate(TranslateStep.Done("x"), false, name)).isNull()
        val apple = LookUpText.translate(TranslateStep.NeedsDownload(listOf("fr")), false, name, languageMb = null)!!
        assertThat(apple.text).isEqualTo("Translating needs a download, once. It then works without internet.")
    }

    @Test
    fun `a base form is shown beside the part of speech`() {
        val entry = WordEntry("run", "verb", listOf(WordMeaning("move fast")))
        assertThat(LookUpText.partOfSpeech("ran", entry, null)).isEqualTo("run · verb")
        assertThat(LookUpText.partOfSpeech("Run", entry, null)).isEqualTo("verb")
        assertThat(LookUpText.partOfSpeech("run", entry, "German")).isEqualTo("German verb")
    }
}

private class FakePorts : LookUpPorts {
    override val settings = MutableStateFlow(LookUpSettings())
    override val dictionaryState = MutableStateFlow<DictionaryState>(DictionaryState.Absent)
    val saved = MutableStateFlow<List<SavedWord>>(emptyList())

    /** What went to the internet. */
    val sent = mutableListOf<String>()
    var entries = listOf(WordEntry("delineate", "verb", listOf(WordMeaning("describe in vivid detail"))))
    var downloadFailure: LookUpFailure? = null
    var missing = emptyList<String>()
    var languageFailure: LookUpFailure? = null
    var canTranslate = true
    var silenced = false

    fun installed() {
        dictionaryState.value = DictionaryState.Ready(1)
    }

    override val device = object : LookUpDevice {
        override fun language() = "en"
        override fun languageName(code: String) = mapOf("fr" to "French", "en" to "English", "de" to "German", "la" to "Latin").getValue(code)
        override fun speak(text: String, language: String?) = Unit
        override fun stopSpeaking() {
            silenced = true
        }
        override fun copy(text: String) = Unit
    }

    private val fakeTranslator = object : Translator {
        override val name = TranslatorName.GOOGLE
        override suspend fun languages() = listOf("en", "fr", "de")
        override suspend fun translate(text: String, from: String, to: String, download: Boolean): TranslateResult {
            if (missing.isNotEmpty()) {
                if (!download) return TranslateResult.NeedsDownload(missing)
                languageFailure?.let { return TranslateResult.Failed(it) }
                missing = emptyList()
            }
            return TranslateResult.Done("[$from>$to]")
        }
        override suspend fun downloaded() = emptyList<String>()
        override suspend fun download(language: String): LookUpFailure? = null
        override suspend fun remove(language: String) = Unit
    }
    override val translator: Translator? get() = fakeTranslator.takeIf { canTranslate }

    override suspend fun findDictionary() = dictionaryState.value
    override suspend fun onPhone(word: String) = entries
    override suspend fun downloadDictionary(): LookUpFailure? {
        if (downloadFailure != null) return downloadFailure
        dictionaryState.value = DictionaryState.Downloading(0.5f)
        installed()
        return null
    }
    override suspend fun removeDictionary() {
        dictionaryState.value = DictionaryState.Absent
    }
    override suspend fun onWiktionary(word: String, language: String?): LookUpResult<WordDefinition> {
        sent += "wiktionary $word $language"
        return LookUpResult.Found(
            WordDefinition(listOf(WordEntry(word, "noun", listOf(WordMeaning("from Wiktionary")))), DictionarySource.WIKTIONARY),
        )
    }
    override suspend fun onWikipedia(word: String, languages: List<String>): LookUpResult<WikiSummary> {
        sent += "wikipedia $word $languages"
        return LookUpResult.Missing
    }
    override suspend fun useWiktionaryInstead() = settings.update { it.copy(wiktionaryInstead = true, online = true) }
    override suspend fun setLastOther(language: String) = settings.update { it.copy(lastOther = language) }
    override suspend fun setOpenOnSelect(on: Boolean) = settings.update { it.copy(openOnSelect = on) }
    override suspend fun setOnline(on: Boolean) = settings.update { it.copy(online = on) }
    override suspend fun setTranslateInto(language: String?) = settings.update { it.copy(translateInto = language) }
    override fun savedWords(serverId: String, bookId: String): Flow<List<SavedWord>> = saved
    override suspend fun saveWord(word: SavedWord) = saved.update { it + word }
    override suspend fun removeWord(word: SavedWord) = saved.update { it - word }
}

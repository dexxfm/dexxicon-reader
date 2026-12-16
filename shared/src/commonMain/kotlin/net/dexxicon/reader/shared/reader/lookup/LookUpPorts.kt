package net.dexxicon.reader.shared.reader.lookup

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import net.dexxicon.reader.core.data.lookup.DictionaryState
import net.dexxicon.reader.core.data.lookup.EnglishDictionary
import net.dexxicon.reader.core.data.lookup.LookUpFailure
import net.dexxicon.reader.core.data.lookup.LookUpResult
import net.dexxicon.reader.core.data.lookup.OnlineLookUp
import net.dexxicon.reader.core.data.lookup.SavedWordRepository
import net.dexxicon.reader.core.data.lookup.Translator
import net.dexxicon.reader.core.data.lookup.WikiSummary
import net.dexxicon.reader.core.data.lookup.WordDefinition
import net.dexxicon.reader.core.data.lookup.WordEntry
import net.dexxicon.reader.core.datastore.LookUpSettings
import net.dexxicon.reader.core.datastore.LookUpStore
import net.dexxicon.reader.core.model.SavedWord

/** issue #619 — what the look-up sheet asks of the phone itself. */
interface LookUpDevice {
    /** The phone's language, as a base code ("en"). */
    fun language(): String

    /** "French" for "fr", in the phone's language. */
    fun languageName(code: String): String

    /** Says [text] in the phone's own voice for [language]. */
    fun speak(text: String, language: String?)

    fun stopSpeaking()

    fun copy(text: String)
}

/** Everything the look-up sheet and its settings use, so their rules can be tested without any of it. */
interface LookUpPorts {
    val device: LookUpDevice

    /** Null where the phone has no translation of its own (iOS before 18). */
    val translator: Translator?
    val settings: Flow<LookUpSettings>
    val dictionaryState: StateFlow<DictionaryState>

    suspend fun findDictionary(): DictionaryState
    suspend fun onPhone(word: String): List<WordEntry>

    /** Carries on if the sheet is closed. Null once it's ready. */
    suspend fun downloadDictionary(): LookUpFailure?
    suspend fun removeDictionary()
    suspend fun onWiktionary(word: String, language: String?): LookUpResult<WordDefinition>
    suspend fun onWikipedia(word: String, languages: List<String>): LookUpResult<WikiSummary>

    suspend fun useWiktionaryInstead()
    suspend fun setLastOther(language: String)
    suspend fun setOpenOnSelect(on: Boolean)
    suspend fun setOnline(on: Boolean)
    suspend fun setTranslateInto(language: String?)

    fun savedWords(serverId: String, bookId: String): Flow<List<SavedWord>>
    suspend fun saveWord(word: SavedWord)
    suspend fun removeWord(word: SavedWord)
}

/** The real [LookUpPorts]: one for the app. [scope] outlives any one book. */
class LookUpServices(
    private val scope: CoroutineScope,
    private val dictionary: EnglishDictionary,
    private val online: OnlineLookUp,
    private val store: LookUpStore,
    private val words: SavedWordRepository,
    override val translator: Translator?,
    override val device: LookUpDevice,
) : LookUpPorts {
    override val settings: Flow<LookUpSettings> = store.settings
    override val dictionaryState: StateFlow<DictionaryState> = dictionary.state

    override suspend fun findDictionary(): DictionaryState = dictionary.load()
    override suspend fun onPhone(word: String): List<WordEntry> = dictionary.lookUp(word)
    override suspend fun downloadDictionary(): LookUpFailure? = scope.async { dictionary.download() }.await()
    override suspend fun removeDictionary() = dictionary.remove()
    override suspend fun onWiktionary(word: String, language: String?) = online.define(word, language)
    override suspend fun onWikipedia(word: String, languages: List<String>) = online.article(word, languages)

    override suspend fun useWiktionaryInstead() = store.useWiktionaryInstead()
    override suspend fun setLastOther(language: String) = store.setLastOther(language)
    override suspend fun setOpenOnSelect(on: Boolean) = store.setOpenOnSelect(on)
    override suspend fun setOnline(on: Boolean) = store.setOnline(on)
    override suspend fun setTranslateInto(language: String?) = store.setTranslateInto(language)

    override fun savedWords(serverId: String, bookId: String) = words.observe(serverId, bookId)
    override suspend fun saveWord(word: SavedWord) = words.save(word)
    override suspend fun removeWord(word: SavedWord) = words.remove(word)
}

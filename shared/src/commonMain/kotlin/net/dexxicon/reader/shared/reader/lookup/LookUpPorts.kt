package net.dexxicon.reader.shared.reader.lookup

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import net.dexxicon.reader.core.data.lookup.Dictionaries
import net.dexxicon.reader.core.data.lookup.DictionaryImport
import net.dexxicon.reader.core.data.lookup.ImportResult
import net.dexxicon.reader.core.data.lookup.LookUpFailure
import net.dexxicon.reader.core.data.lookup.LookUpResult
import net.dexxicon.reader.core.data.lookup.OnlineLookUp
import net.dexxicon.reader.core.data.lookup.SavedWordRepository
import net.dexxicon.reader.core.data.lookup.Shelf
import net.dexxicon.reader.core.data.lookup.Translator
import net.dexxicon.reader.core.data.lookup.WikiSummary
import net.dexxicon.reader.core.data.lookup.WordDefinition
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

    /** issue #768 — the dictionaries on the phone, and those downloading. */
    val shelf: StateFlow<Shelf>

    suspend fun loadShelf(): Shelf

    /** What the phone's dictionaries for [language] say about [word], in the reader's order. */
    suspend fun onPhone(word: String, language: String): List<WordDefinition>

    /** reader.dict's dictionary for [language]. Carries on if the sheet is closed. Null once it's ready, or cancelled. */
    suspend fun downloadDictionary(language: String): LookUpFailure?

    /** The compact English dictionary, Open English WordNet. */
    suspend fun downloadCompact(): LookUpFailure?

    /** Stops the download [key] names ([Dictionaries.readerDictId], or [Dictionaries.WORDNET_ID]). */
    fun cancelDownload(key: String)
    suspend fun removeDictionary(id: String)
    suspend fun reorderDictionaries(language: String, order: List<String>)
    suspend fun checkForUpdates()

    /** [files] are copies of what the reader chose, where the app can read them. */
    suspend fun inspectDictionary(files: List<String>, displayName: String): ImportResult
    suspend fun addDictionary(import: DictionaryImport, language: String)
    suspend fun discardDictionary(import: DictionaryImport)

    suspend fun onWiktionary(word: String, language: String?): LookUpResult<WordDefinition>
    suspend fun onWikipedia(word: String, languages: List<String>): LookUpResult<WikiSummary>

    suspend fun useWiktionaryInstead(language: String)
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
    private val dictionaries: Dictionaries,
    private val online: OnlineLookUp,
    private val store: LookUpStore,
    private val words: SavedWordRepository,
    override val translator: Translator?,
    override val device: LookUpDevice,
) : LookUpPorts {
    override val settings: Flow<LookUpSettings> = store.settings
    override val shelf: StateFlow<Shelf> = dictionaries.shelf
    private val downloads = mutableMapOf<String, Deferred<LookUpFailure?>>()

    override suspend fun loadShelf(): Shelf = dictionaries.load()
    override suspend fun onPhone(word: String, language: String) = dictionaries.lookUp(word, language)
    override suspend fun downloadDictionary(language: String) = download(Dictionaries.readerDictId(language)) { dictionaries.download(language) }
    override suspend fun downloadCompact() = download(Dictionaries.WORDNET_ID) { dictionaries.downloadCompact() }

    /** In the app's scope, so leaving the screen that started it doesn't stop it; asked twice, it's one download. */
    private suspend fun download(key: String, block: suspend () -> LookUpFailure?): LookUpFailure? {
        val job = downloads[key]?.takeIf { it.isActive } ?: scope.async { block() }.also { downloads[key] = it }
        return try {
            job.await()
        } catch (e: CancellationException) {
            // The download was cancelled, not whoever was waiting for it.
            currentCoroutineContext().ensureActive()
            null
        } finally {
            if (!job.isActive && downloads[key] === job) downloads.remove(key)
        }
    }

    override fun cancelDownload(key: String) {
        downloads.remove(key)?.cancel()
    }

    override suspend fun removeDictionary(id: String) = dictionaries.remove(id)
    override suspend fun reorderDictionaries(language: String, order: List<String>) = dictionaries.reorder(language, order)
    override suspend fun checkForUpdates() = dictionaries.checkForUpdates()
    override suspend fun inspectDictionary(files: List<String>, displayName: String) =
        dictionaries.inspectFiles(files, displayName)
    override suspend fun addDictionary(import: DictionaryImport, language: String) = dictionaries.add(import, language)
    override suspend fun discardDictionary(import: DictionaryImport) = dictionaries.discard(import)
    override suspend fun onWiktionary(word: String, language: String?) = online.define(word, language)
    override suspend fun onWikipedia(word: String, languages: List<String>) = online.article(word, languages)

    override suspend fun useWiktionaryInstead(language: String) = store.useWiktionaryInstead(language)
    override suspend fun setLastOther(language: String) = store.setLastOther(language)
    override suspend fun setOpenOnSelect(on: Boolean) = store.setOpenOnSelect(on)
    override suspend fun setOnline(on: Boolean) = store.setOnline(on)
    override suspend fun setTranslateInto(language: String?) = store.setTranslateInto(language)

    override fun savedWords(serverId: String, bookId: String) = words.observe(serverId, bookId)
    override suspend fun saveWord(word: SavedWord) = words.save(word)
    override suspend fun removeWord(word: SavedWord) = words.remove(word)
}

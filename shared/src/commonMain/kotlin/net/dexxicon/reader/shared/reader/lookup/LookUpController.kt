package net.dexxicon.reader.shared.reader.lookup

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import net.dexxicon.reader.core.common.currentTimeMillis
import net.dexxicon.reader.core.data.lookup.DictionaryChoice
import net.dexxicon.reader.core.data.lookup.DictionarySource
import net.dexxicon.reader.core.data.lookup.DictionaryState
import net.dexxicon.reader.core.data.lookup.LanguageChoice
import net.dexxicon.reader.core.data.lookup.LookUpFailure
import net.dexxicon.reader.core.data.lookup.LookUpResult
import net.dexxicon.reader.core.data.lookup.SelectedText
import net.dexxicon.reader.core.data.lookup.TranslateResult
import net.dexxicon.reader.core.data.lookup.TranslatorName
import net.dexxicon.reader.core.data.lookup.WikiSummary
import net.dexxicon.reader.core.data.lookup.WordDefinition
import net.dexxicon.reader.core.datastore.LookUpSettings
import net.dexxicon.reader.core.model.SavedWord

/** The book a word is looked up in. [language] is a base code, or null when the book doesn't say. */
data class LookUpBook(val serverId: String, val bookId: String, val title: String, val language: String?)

enum class LookUpTab(val label: String) { DICTIONARY("Dictionary"), TRANSLATE("Translate"), WIKIPEDIA("Wikipedia") }

/** The selection being looked up: a word, with the sentence it's in, or a passage. */
data class LookUpSelection(val text: String, val isWord: Boolean, val sentence: String) {
    companion object {
        /** From the text selected in a book and what's around it; null when nothing readable is selected. */
        fun of(selected: String?, before: String? = null, after: String? = null): LookUpSelection? {
            val text = selected?.takeIf { it.isNotBlank() } ?: return null
            return if (SelectedText.isWord(text)) {
                LookUpSelection(SelectedText.clean(text), true, SelectedText.sentence(before, SelectedText.oneLine(text), after))
            } else {
                LookUpSelection(SelectedText.oneLine(text), false, "")
            }
        }
    }
}

sealed interface DictionaryPane {
    data object Loading : DictionaryPane

    /** The first time: download the English dictionary, or use Wiktionary. [failed] after a download that didn't work. */
    data class Offer(val failed: LookUpFailure? = null) : DictionaryPane
    data class Downloading(val fraction: Float) : DictionaryPane
    data class Entries(val definition: WordDefinition) : DictionaryPane

    /** [onWiktionary] when only this phone's dictionary was asked, and Wiktionary can be. */
    data class NoEntry(val onWiktionary: Boolean = false) : DictionaryPane

    /** The book isn't in English, and Wiktionary is switched off. */
    data object EnglishOnly : DictionaryPane

    /** A passage is selected, not a word. */
    data object OneWordOnly : DictionaryPane
    data class Failed(val failure: LookUpFailure) : DictionaryPane
}

sealed interface WikiPane {
    data object Loading : WikiPane
    data class Article(val summary: WikiSummary) : WikiPane
    data object NoArticle : WikiPane
    data object SwitchedOff : WikiPane
    data object OneWordOnly : WikiPane
    data class Failed(val failure: LookUpFailure) : WikiPane
}

sealed interface TranslateStep {
    /** A language isn't chosen yet: the one to translate [from], or the one to translate into. */
    data class ChooseLanguage(val from: Boolean) : TranslateStep
    data object Working : TranslateStep
    data class Downloading(val languages: List<String>) : TranslateStep
    data class Done(val text: String) : TranslateStep
    data class NeedsDownload(val languages: List<String>, val failed: LookUpFailure? = null) : TranslateStep
    data class Unsupported(val language: String) : TranslateStep
    data class Failed(val failure: LookUpFailure) : TranslateStep
}

data class TranslatePane(
    val from: String? = null,
    val to: String? = null,
    val languages: List<String> = emptyList(),
    val step: TranslateStep = TranslateStep.Working,
    /** The translation shown is in the book's notes. */
    val noted: Boolean = false,
)

data class LookUpState(
    val selection: LookUpSelection,
    val tab: LookUpTab,
    val tabs: List<LookUpTab>,
    val dictionary: DictionaryPane = DictionaryPane.Loading,
    val translate: TranslatePane = TranslatePane(),
    val wikipedia: WikiPane = WikiPane.Loading,
    /** False where the selection can't be turned into a highlight. */
    val canNote: Boolean = false,
)

/**
 * issue #619 — the look-up sheet's state for one open book, on both platforms: which tab shows,
 * what each has found, and the words saved. Each tab looks only once it's shown, so nothing goes
 * to Wikipedia while the dictionary is open.
 */
class LookUpController(
    private val scope: CoroutineScope,
    private val ports: LookUpPorts,
    private val book: LookUpBook,
) {
    private val _state = MutableStateFlow<LookUpState?>(null)

    /** Null while the sheet is closed. */
    val state: StateFlow<LookUpState?> = _state.asStateFlow()
    val savedWords: StateFlow<List<SavedWord>> =
        ports.savedWords(book.serverId, book.bookId).stateIn(scope, SharingStarted.WhileSubscribed(5_000), emptyList())
    val device: LookUpDevice get() = ports.device
    val bookLanguageName: String? get() = book.language?.let(ports.device::languageName)
    val translatorName: String get() = ports.translator?.name?.label.orEmpty()

    /** About what a language takes; null where the phone doesn't say (Apple's). */
    val languageMb: Int? get() = LookUpText.LANGUAGE_MB.takeIf { ports.translator?.name == TranslatorName.GOOGLE }

    private var openOnSelect = false
    private val jobs = mutableMapOf<LookUpTab, Job>()
    private var onNote: ((String) -> Unit)? = null
    private var onClosed: () -> Unit = {}

    /** Languages picked in the sheet, kept while the book is open. */
    private var pickedFrom: String? = null
    private var pickedTo: String? = null

    init {
        scope.launch { ports.settings.collect { openOnSelect = it.openOnSelect } }
        // A download started here (or in Settings) finishing while the sheet waits for it.
        scope.launch {
            ports.dictionaryState.collect { dictionary ->
                val pane = _state.value?.dictionary
                if (dictionary is DictionaryState.Downloading && (pane is DictionaryPane.Offer || pane is DictionaryPane.Downloading)) {
                    set { it.copy(dictionary = DictionaryPane.Downloading(dictionary.fraction)) }
                } else if (dictionary is DictionaryState.Ready && pane is DictionaryPane.Downloading) {
                    look(LookUpTab.DICTIONARY)
                }
            }
        }
    }

    /** "Look up" for a word, "Translate" for a passage; null when neither can be done here. */
    fun menuLabel(selected: String?): String? = when {
        selected.isNullOrBlank() -> null
        SelectedText.isWord(selected) -> "Look up"
        ports.translator != null -> "Translate"
        else -> null
    }

    /** Whether selecting [selected] opens the sheet without the menu. */
    fun opensItself(selected: String?): Boolean = openOnSelect && selected != null && SelectedText.isSingleWord(selected)

    /**
     * Opens the sheet on [selection]. [onNote] turns the selection into a highlight with the
     * translation as its note; [onClosed] runs once, when the sheet goes. [tab] overrides the usual one.
     */
    fun open(selection: LookUpSelection, onNote: ((String) -> Unit)? = null, onClosed: () -> Unit = {}, tab: LookUpTab? = null) {
        close()
        this.onNote = onNote
        this.onClosed = onClosed
        val tabs = LookUpTab.entries.filter { it != LookUpTab.TRANSLATE || ports.translator != null }
        val usual = if (selection.isWord || LookUpTab.TRANSLATE !in tabs) LookUpTab.DICTIONARY else LookUpTab.TRANSLATE
        val first = tab?.takeIf { it in tabs } ?: usual
        _state.value = LookUpState(selection, first, tabs, canNote = onNote != null)
        look(first)
    }

    fun close() {
        if (_state.value == null) return
        jobs.values.forEach { it.cancel() }
        jobs.clear()
        ports.device.stopSpeaking()
        _state.value = null
        onNote = null
        val closed = onClosed
        onClosed = {}
        closed()
    }

    fun show(tab: LookUpTab) {
        set { it.copy(tab = tab) }
        if (tab !in jobs) look(tab)
    }

    /** Looks again: after a failure, or once something it needs has changed. */
    fun tryAgain() {
        _state.value?.let { look(it.tab) }
    }

    private fun look(tab: LookUpTab) {
        val selection = _state.value?.selection ?: return
        jobs[tab]?.cancel()
        jobs[tab] = scope.launch {
            when (tab) {
                LookUpTab.DICTIONARY -> {
                    set { it.copy(dictionary = DictionaryPane.Loading) }
                    val pane = dictionary(selection)
                    set { it.copy(dictionary = pane) }
                }
                LookUpTab.WIKIPEDIA -> {
                    set { it.copy(wikipedia = WikiPane.Loading) }
                    val pane = wikipedia(selection)
                    set { it.copy(wikipedia = pane) }
                }
                LookUpTab.TRANSLATE -> translate(selection, download = false)
            }
        }
    }

    // --- Dictionary -------------------------------------------------------------------------

    private suspend fun dictionary(selection: LookUpSelection): DictionaryPane {
        if (!selection.isWord) return DictionaryPane.OneWordOnly
        val settings = ports.settings.first()
        val here = ports.findDictionary()
        val choice = LanguageChoice.dictionary(book.language, here is DictionaryState.Ready, settings.online, settings.wiktionaryInstead)
        return when (choice) {
            DictionaryChoice.ENGLISH_ONLY -> DictionaryPane.EnglishOnly
            DictionaryChoice.OFFER_DOWNLOAD ->
                if (here is DictionaryState.Downloading) DictionaryPane.Downloading(here.fraction) else DictionaryPane.Offer()
            DictionaryChoice.WIKTIONARY -> onWiktionary(selection)
            DictionaryChoice.ON_DEVICE -> {
                val entries = ports.onPhone(selection.text)
                if (entries.isNotEmpty()) {
                    DictionaryPane.Entries(WordDefinition(entries, DictionarySource.ON_DEVICE))
                } else {
                    // The words looked up in it stay on this phone, so it's the reader who sends this one.
                    DictionaryPane.NoEntry(onWiktionary = settings.online)
                }
            }
        }
    }

    private suspend fun onWiktionary(selection: LookUpSelection): DictionaryPane =
        when (val result = ports.onWiktionary(selection.text, book.language)) {
            is LookUpResult.Found -> DictionaryPane.Entries(result.value)
            LookUpResult.Missing -> DictionaryPane.NoEntry()
            is LookUpResult.Failed -> DictionaryPane.Failed(result.failure)
        }

    /** Asks Wiktionary for a word this phone's dictionary doesn't have. */
    fun lookOnWiktionary() {
        val selection = _state.value?.selection ?: return
        jobs[LookUpTab.DICTIONARY]?.cancel()
        jobs[LookUpTab.DICTIONARY] = scope.launch {
            set { it.copy(dictionary = DictionaryPane.Loading) }
            val pane = onWiktionary(selection)
            set { it.copy(dictionary = pane) }
        }
    }

    fun downloadDictionary() {
        set { it.copy(dictionary = DictionaryPane.Downloading(0f)) }
        scope.launch {
            val failure = ports.downloadDictionary() ?: return@launch
            if (_state.value?.dictionary is DictionaryPane.Downloading) set { it.copy(dictionary = DictionaryPane.Offer(failure)) }
        }
    }

    fun useWiktionaryInstead() {
        scope.launch {
            ports.useWiktionaryInstead()
            look(LookUpTab.DICTIONARY)
        }
    }

    // --- Wikipedia --------------------------------------------------------------------------

    private suspend fun wikipedia(selection: LookUpSelection): WikiPane {
        // A passage of the book is never sent.
        if (!selection.isWord) return WikiPane.OneWordOnly
        val settings = ports.settings.first()
        if (!settings.online) return WikiPane.SwitchedOff
        return when (val result = ports.onWikipedia(selection.text, LanguageChoice.wikipedias(into(settings), book.language))) {
            is LookUpResult.Found -> WikiPane.Article(result.value)
            LookUpResult.Missing -> WikiPane.NoArticle
            is LookUpResult.Failed -> WikiPane.Failed(result.failure)
        }
    }

    // --- Translate --------------------------------------------------------------------------

    private fun into(settings: LookUpSettings): String = settings.translateInto ?: ports.device.language()

    private suspend fun translate(selection: LookUpSelection, download: Boolean) {
        val translator = ports.translator ?: return
        val settings = ports.settings.first()
        val languages = translator.languages()
        val usual = LanguageChoice.translation(pickedFrom ?: book.language, into(settings), settings.lastOther)
        val from = usual.from
        val to = (pickedTo ?: usual.to)?.takeIf { it != from && it in languages }
        val step = when {
            from != null && from !in languages -> TranslateStep.Unsupported(from)
            from == null || to == null -> TranslateStep.ChooseLanguage(from = from == null)
            else -> null
        }
        val wait = (_state.value?.translate?.step as? TranslateStep.NeedsDownload)?.takeIf { download }
            ?.let { TranslateStep.Downloading(it.languages) } ?: TranslateStep.Working
        set { it.copy(translate = TranslatePane(from, to, languages.sortedBy { l -> device.languageName(l) }, step ?: wait)) }
        if (step != null || from == null || to == null) return
        val done = when (val result = translator.translate(selection.text, from, to, download)) {
            is TranslateResult.Done -> TranslateStep.Done(result.text)
            is TranslateResult.NeedsDownload -> TranslateStep.NeedsDownload(result.languages)
            is TranslateResult.Unsupported -> TranslateStep.Unsupported(result.language)
            is TranslateResult.Failed ->
                if (wait is TranslateStep.Downloading) TranslateStep.NeedsDownload(wait.languages, result.failure) else TranslateStep.Failed(result.failure)
        }
        set { it.copy(translate = it.translate.copy(step = done)) }
    }

    fun downloadLanguages() {
        val selection = _state.value?.selection ?: return
        jobs[LookUpTab.TRANSLATE]?.cancel()
        jobs[LookUpTab.TRANSLATE] = scope.launch { translate(selection, download = true) }
    }

    fun translateFrom(language: String) {
        // The same language on both sides is nothing to translate: the other one moves over.
        val pane = _state.value?.translate ?: return
        if (language == pane.to) pickedTo = pane.from
        pickedFrom = language
        look(LookUpTab.TRANSLATE)
    }

    fun translateInto(language: String) {
        val pane = _state.value?.translate ?: return
        if (language == pane.from) pickedFrom = pane.to
        pickedTo = language
        scope.launch {
            if (language != into(ports.settings.first())) ports.setLastOther(language)
        }
        look(LookUpTab.TRANSLATE)
    }

    fun copyTranslation() {
        (_state.value?.translate?.step as? TranslateStep.Done)?.let { device.copy(it.text) }
    }

    fun noteTranslation() {
        val text = (_state.value?.translate?.step as? TranslateStep.Done)?.text ?: return
        val note = onNote ?: return
        if (_state.value?.translate?.noted == true) return
        note(text)
        set { it.copy(translate = it.translate.copy(noted = true)) }
    }

    // --- The word itself --------------------------------------------------------------------

    fun hear() {
        _state.value?.let { device.speak(it.selection.text, book.language) }
    }

    /** Keeps the word with its first meaning and its sentence, or lets it go again. */
    fun toggleSaved() {
        val state = _state.value?.takeIf { it.selection.isWord } ?: return
        scope.launch {
            val saved = ports.savedWords(book.serverId, book.bookId).first().firstOrNull { it.word == state.selection.text && it.language == language }
            if (saved != null) ports.removeWord(saved) else ports.saveWord(wordToSave(state))
        }
    }

    fun isSaved(words: List<SavedWord>, state: LookUpState): Boolean =
        words.any { it.word == state.selection.text && it.language == language }

    private val language: String get() = book.language.orEmpty()

    private fun wordToSave(state: LookUpState): SavedWord = SavedWord(
        serverId = book.serverId,
        bookId = book.bookId,
        word = state.selection.text,
        language = language,
        meaning = meaningOf(state),
        sentence = state.selection.sentence,
        bookTitle = book.title,
        createdAt = currentTimeMillis(),
    )

    /** What's known about the word so far, the tab on screen first. */
    private fun meaningOf(state: LookUpState): String {
        val defined = (state.dictionary as? DictionaryPane.Entries)?.definition?.entries?.firstOrNull()?.meanings?.firstOrNull()?.text
        val translated = (state.translate.step as? TranslateStep.Done)?.text
        val described = (state.wikipedia as? WikiPane.Article)?.summary?.takeIf { !it.severalMeanings }?.let { it.description ?: it.extract }
        val known = when (state.tab) {
            LookUpTab.DICTIONARY -> listOf(defined, translated, described)
            LookUpTab.TRANSLATE -> listOf(translated, defined, described)
            LookUpTab.WIKIPEDIA -> listOf(described, defined, translated)
        }
        return known.firstNotNullOfOrNull { it }.orEmpty()
    }

    private fun set(change: (LookUpState) -> LookUpState) = _state.update { it?.let(change) }
}

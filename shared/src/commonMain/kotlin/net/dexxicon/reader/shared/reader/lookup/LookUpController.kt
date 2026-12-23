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
import net.dexxicon.reader.core.common.alphabetically
import net.dexxicon.reader.core.common.currentTimeMillis
import net.dexxicon.reader.core.data.lookup.Dictionaries
import net.dexxicon.reader.core.data.lookup.DictionaryChoice
import net.dexxicon.reader.core.data.lookup.DictionaryDownload
import net.dexxicon.reader.core.data.lookup.DictionaryRelease
import net.dexxicon.reader.core.data.lookup.LanguageChoice
import net.dexxicon.reader.core.data.lookup.LookUpFailure
import net.dexxicon.reader.core.data.lookup.LookUpResult
import net.dexxicon.reader.core.data.lookup.ReaderDict
import net.dexxicon.reader.core.data.lookup.SelectedText
import net.dexxicon.reader.core.data.lookup.Shelf
import net.dexxicon.reader.core.data.lookup.TranslateResult
import net.dexxicon.reader.core.data.lookup.TranslatorName
import net.dexxicon.reader.core.data.lookup.WikiSummary
import net.dexxicon.reader.core.data.lookup.WordDefinition
import net.dexxicon.reader.core.datastore.LookUpSettings
import net.dexxicon.reader.core.model.SavedWord
import net.dexxicon.reader.shared.reader.xray.XRayCard
import net.dexxicon.reader.shared.reader.xray.XRayController

/** The book a word is looked up in. [language] is a base code, or null when the book doesn't say. */
data class LookUpBook(val serverId: String, val bookId: String, val title: String, val language: String?)

/** issue #811 — [XRAY] comes first, and only for a name X-Ray knows in this book. */
enum class LookUpTab(val label: String) { XRAY("X-Ray"), DICTIONARY("Dictionary"), TRANSLATE("Translate"), WIKIPEDIA("Wikipedia") }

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

/** issue #768 — a dictionary the sheet can switch to: one on this device, or Wiktionary ([id] null). */
data class DictionaryOption(val id: String?, val name: String, val place: String)

sealed interface DictionaryPane {
    data object Loading : DictionaryPane

    /**
     * The first word looked up in [language] with no dictionary for it here: download
     * reader.dict's (or, for English, the compact one), or use Wiktionary. [failed] after a
     * download that didn't work.
     */
    data class Offer(val language: String, val failed: LookUpFailure? = null) : DictionaryPane
    data class Downloading(val language: String, val download: DictionaryDownload) : DictionaryPane

    /** [options] has every dictionary with the word, to switch between, when there's more than one; [credit] says where it's from. */
    data class Entries(val definition: WordDefinition, val credit: String, val options: List<DictionaryOption> = emptyList()) : DictionaryPane

    /** [onWiktionary] when only this device's dictionaries were asked, and Wiktionary can be. */
    data class NoEntry(val onWiktionary: Boolean = false) : DictionaryPane

    /** No dictionary for the book's language here or to download, and Wiktionary is switched off. */
    data object NoDictionary : DictionaryPane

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
    /** issue #811 — the name's X-Ray card, when X-Ray knows it. */
    val xray: XRayCard? = null,
    /** issue #811 — the card's list of mentions is open in place of the card. */
    val xrayMentions: Boolean = false,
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

    /** Whether Wiktionary and Wikipedia may be asked, as the settings last said. */
    var online: Boolean = true
        private set

    /** issue #768 — the dictionaries this book's words are looked up in. */
    private val language = LanguageChoice.lookUpLanguage(book.language)

    /** What this device's dictionaries said about the word on the sheet, to switch between. */
    private var found: List<WordDefinition> = emptyList()
    private val jobs = mutableMapOf<LookUpTab, Job>()
    private var onNote: ((String) -> Unit)? = null
    private var onClosed: () -> Unit = {}

    /** Languages picked in the sheet, kept while the book is open. */
    private var pickedFrom: String? = null
    private var pickedTo: String? = null

    init {
        scope.launch {
            ports.settings.collect {
                openOnSelect = it.openOnSelect
                online = it.online
            }
        }
        // A download started here (or in Settings) going on, and finishing, while the sheet waits for it.
        scope.launch {
            ports.shelf.collect { shelf ->
                val pane = _state.value?.dictionary
                val download = downloading(shelf)
                if (download != null && (pane is DictionaryPane.Offer || pane is DictionaryPane.Downloading)) {
                    set { it.copy(dictionary = DictionaryPane.Downloading(language, download)) }
                } else if (download == null && pane is DictionaryPane.Downloading && shelf.forLanguage(language).isNotEmpty()) {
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
        // issue #811 — a name X-Ray knows opens on its card.
        val card = if (selection.isWord) xray?.cardFor(selection.text) else null
        val tabs = LookUpTab.entries.filter {
            (it != LookUpTab.TRANSLATE || ports.translator != null) && (it != LookUpTab.XRAY || card != null)
        }
        val usual = when {
            card != null -> LookUpTab.XRAY
            selection.isWord || LookUpTab.TRANSLATE !in tabs -> LookUpTab.DICTIONARY
            else -> LookUpTab.TRANSLATE
        }
        val first = tab?.takeIf { it in tabs } ?: usual
        _state.value = LookUpState(selection, first, tabs, canNote = onNote != null, xray = card)
        look(first)
    }

    /** issue #811 — X-Ray for the open book; its names get a card. */
    var xray: XRayController? = null

    /** issue #811 — an underlined name was tapped: its card, with the sentence it was seen in. */
    fun openXRay(name: String, sentence: String) {
        open(LookUpSelection(name, isWord = true, sentence = sentence), tab = LookUpTab.XRAY)
    }

    /** issue #811 — the card again, after the reader's note changed. */
    fun refreshXRay() {
        val index = _state.value?.xray?.index ?: return
        val card = xray?.cardOf(index) ?: return
        set { it.copy(xray = card.copy(summary = it.xray?.summary, summaryProblem = it.xray?.summaryProblem)) }
    }

    /** issue #811 — the card's list of mentions, or the card again. */
    fun showMentions(shown: Boolean) {
        set { it.copy(xrayMentions = shown) }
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
                // issue #811 — the card is ready; a brain that writes summaries adds one, or (#852)
                // says why it couldn't. Try again comes back here.
                LookUpTab.XRAY -> {
                    val card = _state.value?.xray ?: return@launch
                    val x = xray ?: return@launch
                    if (!x.brain.summaries || card.summary != null) return@launch
                    x.summaryNow(card.index)?.let { now ->
                        set { it.copy(xray = it.xray?.with(now)) }
                        return@launch
                    }
                    set { it.copy(xray = it.xray?.copy(summaryPending = true, summaryProblem = null)) }
                    val summary = try {
                        x.summary(card.index)
                    } finally {
                        set { it.copy(xray = it.xray?.copy(summaryPending = false)) }
                    }
                    if (summary != null) set { it.copy(xray = it.xray?.with(summary)) }
                }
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
        found = emptyList()
        if (!selection.isWord) return DictionaryPane.OneWordOnly
        val settings = ports.settings.first()
        val shelf = ports.loadShelf()
        val choice = LanguageChoice.dictionary(
            installed = shelf.forLanguage(language).isNotEmpty(),
            online = settings.online,
            wiktionaryInstead = language in settings.wiktionaryFor,
            downloadable = ReaderDict.has(language),
        )
        return when (choice) {
            DictionaryChoice.NONE -> DictionaryPane.NoDictionary
            DictionaryChoice.OFFER_DOWNLOAD -> downloading(shelf)?.let { DictionaryPane.Downloading(language, it) } ?: DictionaryPane.Offer(language)
            DictionaryChoice.WIKTIONARY -> onWiktionary(selection)
            DictionaryChoice.ON_DEVICE -> {
                found = ports.onPhone(selection.text, language)
                val first = found.firstOrNull()
                // The words looked up in them stay on this device, so it's the reader who sends this one to Wiktionary.
                if (first == null) DictionaryPane.NoEntry(onWiktionary = settings.online) else entries(first, settings.online)
            }
        }
    }

    /** A download of a dictionary for this book's language, if one is going on. */
    private fun downloading(shelf: Shelf): DictionaryDownload? =
        shelf.downloads[Dictionaries.readerDictId(language)] ?: shelf.downloads[Dictionaries.WORDNET_ID]?.takeIf { language == "en" }

    private suspend fun entries(definition: WordDefinition, online: Boolean): DictionaryPane.Entries {
        val shelf = ports.shelf.value
        val options = found.mapNotNull { here ->
            val dictionary = shelf.dictionaries.firstOrNull { it.id == here.dictionaryId } ?: return@mapNotNull null
            DictionaryOption(dictionary.id, LookUpText.dictionaryName(dictionary), "${device.languageName(dictionary.language)} · on this device")
        } + listOfNotNull(DictionaryOption(null, "Wiktionary", "Online").takeIf { online && found.isNotEmpty() })
        val credit = shelf.dictionaries.firstOrNull { it.id == definition.dictionaryId }?.let(LookUpText::credit) ?: LookUpText.WIKTIONARY_CREDIT
        // A list only when two dictionaries here have the word: Wiktionary alone already has its own button.
        return DictionaryPane.Entries(definition, credit, options.takeIf { list -> list.count { it.id != null } > 1 }.orEmpty())
    }

    private suspend fun onWiktionary(selection: LookUpSelection): DictionaryPane =
        when (val result = ports.onWiktionary(selection.text, book.language)) {
            is LookUpResult.Found -> entries(result.value, online = true)
            LookUpResult.Missing -> DictionaryPane.NoEntry()
            is LookUpResult.Failed -> DictionaryPane.Failed(result.failure)
        }

    /** Asks Wiktionary for a word this device's dictionaries don't have, or the reader chose it in the sheet's list. */
    fun lookOnWiktionary() {
        val selection = _state.value?.selection ?: return
        jobs[LookUpTab.DICTIONARY]?.cancel()
        jobs[LookUpTab.DICTIONARY] = scope.launch {
            set { it.copy(dictionary = DictionaryPane.Loading) }
            val pane = onWiktionary(selection)
            set { it.copy(dictionary = pane) }
        }
    }

    /** issue #768 — shows what another dictionary says: one on this device, or Wiktionary for null. */
    fun showDictionary(id: String?) {
        if (id == null) return lookOnWiktionary()
        val definition = found.firstOrNull { it.dictionaryId == id } ?: return
        scope.launch {
            val pane = entries(definition, ports.settings.first().online)
            set { it.copy(dictionary = pane) }
        }
    }

    /** reader.dict's dictionary for the book's language, or with [compact], Open English WordNet. */
    fun downloadDictionary(compact: Boolean = false) {
        val key = if (compact) Dictionaries.WORDNET_ID else Dictionaries.readerDictId(language)
        val total = if (compact) DictionaryRelease.WORDNET_2026.bytes else ReaderDict.SIZES[language] ?: 0L
        set { it.copy(dictionary = DictionaryPane.Downloading(language, DictionaryDownload(key, 0, total))) }
        scope.launch {
            val failure = if (compact) ports.downloadCompact() else ports.downloadDictionary(language)
            if (_state.value?.dictionary !is DictionaryPane.Downloading) return@launch
            when {
                failure != null -> set { it.copy(dictionary = DictionaryPane.Offer(language, failure)) }
                ports.shelf.value.forLanguage(language).isNotEmpty() -> look(LookUpTab.DICTIONARY)
                // Cancelled.
                else -> set { it.copy(dictionary = DictionaryPane.Offer(language)) }
            }
        }
    }

    fun cancelDownload() {
        val pane = _state.value?.dictionary as? DictionaryPane.Downloading ?: return
        ports.cancelDownload(pane.download.key)
        set { it.copy(dictionary = DictionaryPane.Offer(language)) }
    }

    fun useWiktionaryInstead() {
        scope.launch {
            ports.useWiktionaryInstead(language)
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
        set { it.copy(translate = TranslatePane(from, to, languages.sortedWith(alphabetically { l -> device.languageName(l) }), step ?: wait)) }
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
            val saved = ports.savedWords(book.serverId, book.bookId).first().firstOrNull { it.word == state.selection.text && it.language == savedLanguage }
            if (saved != null) ports.removeWord(saved) else ports.saveWord(wordToSave(state))
        }
    }

    fun isSaved(words: List<SavedWord>, state: LookUpState): Boolean =
        words.any { it.word == state.selection.text && it.language == savedLanguage }

    /** The book's language as saved words keep it: empty when it doesn't say. */
    private val savedLanguage: String get() = book.language.orEmpty()

    private fun wordToSave(state: LookUpState): SavedWord = SavedWord(
        serverId = book.serverId,
        bookId = book.bookId,
        word = state.selection.text,
        language = savedLanguage,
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
        val fromBook = state.xray?.let { it.summary ?: it.fromBook?.text }
        val known = when (state.tab) {
            LookUpTab.XRAY -> listOf(fromBook, defined, translated, described)
            LookUpTab.DICTIONARY -> listOf(defined, translated, described)
            LookUpTab.TRANSLATE -> listOf(translated, defined, described)
            LookUpTab.WIKIPEDIA -> listOf(described, defined, translated)
        }
        return known.firstNotNullOfOrNull { it }.orEmpty()
    }

    private fun set(change: (LookUpState) -> LookUpState) = _state.update { it?.let(change) }
}

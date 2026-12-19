package net.dexxicon.reader.shared.reader.xray

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import net.dexxicon.reader.shared.reader.lookup.LookUpController

/** The reader's way to go somewhere in the book: a Readium locator, as JSON. */
class XRayPage(val goTo: (String) -> Unit)

/** "Back to Chapter 3, page 112", after a jump from X-Ray. */
data class XRayBack(val label: String, val locatorJson: String)

/**
 * issue #811 — X-Ray for one open book, on both platforms: on or off (off again when the book
 * closes), the reading and its progress, the underlines for the page on screen, the way back after a
 * jump, and the sheets (the first-time question, All names). The card itself is the Look up sheet's
 * X-Ray tab ([LookUpController.xray]).
 */
class XRayController(
    private val scope: CoroutineScope,
    private val engine: XRayEngine,
    private val store: XRayStore,
    val brain: XRayBrain,
    val bookTitle: String,
    /**
     * Part 3: the downloaded model, on a phone that reads with it; null with built-in AI or none.
     * X-Ray waits for it to be downloaded before it reads.
     */
    val download: XRayModelFiles? = null,
    /** The card's line when there's no summary: why this phone has none. */
    val noSummary: String = XRayText.NO_SUMMARY,
    /** Called once when the book closes: frees the downloaded model. */
    private val onClose: () -> Unit = {},
    /** Part 4: false in a PDF, whose pages can't show underlines (the menu's switch says "X-Ray on"). */
    val underlines: Boolean = true,
    /**
     * issue #844 — the phone's own download of its built-in AI, when it doesn't have it yet: it
     * starts when X-Ray is turned on, shows on the download pill, and X-Ray reads once it's done.
     */
    private val builtInDownload: XRayBuiltInDownload? = null,
) {
    private val _on = MutableStateFlow(false)

    /** X-Ray is reading and names are underlined, until the book closes or it's turned off. */
    val on: StateFlow<Boolean> = _on.asStateFlow()
    val progress: StateFlow<XRayProgress> = engine.progress

    private val _place = MutableStateFlow<XRayPlace?>(null)
    val place: StateFlow<XRayPlace?> = _place.asStateFlow()

    /** What's known, ready for the card, the lists and the underlines; null until it's loaded. */
    val index: StateFlow<XRayIndex?> = combine(engine.saved, engine.book) { saved, book ->
        if (saved != null && book != null && saved.book == book.signature) XRayIndex(saved, book) else null
    }.stateIn(scope, SharingStarted.Eagerly, null)

    /** [index], or one made now when what was found changed since (a note just added). */
    private fun freshIndex(): XRayIndex? {
        val saved = engine.saved.value
        val book = engine.book.value
        index.value?.takeIf { it.saved === saved }?.let { return it }
        return if (saved != null && book != null && saved.book == book.signature) XRayIndex(saved, book) else null
    }

    /** The underlines for the file on screen, while X-Ray is on. */
    val marks: StateFlow<List<XRayMark>> = combine(
        _on,
        index,
        _place.map { it?.href }.distinctUntilChanged(),
    ) { on, index, href ->
        if (!on || index == null || href == null) emptyList()
        else index.book.fileOf(href)?.let { index.marks(it) }.orEmpty()
    }.stateIn(scope, SharingStarted.Eagerly, emptyList())

    private val _back = MutableStateFlow<XRayBack?>(null)
    val back: StateFlow<XRayBack?> = _back.asStateFlow()

    private val _intro = MutableStateFlow(false)

    /** The first-time "Turn on X-Ray?" sheet is up. */
    val intro: StateFlow<Boolean> = _intro.asStateFlow()

    private val _downloadAsk = MutableStateFlow(false)

    /** The second sheet, on a phone that downloads the model: "Download the AI model?" (board 1b). */
    val downloadAsk: StateFlow<Boolean> = _downloadAsk.asStateFlow()

    /** The downloaded model's state (or the built-in AI's, #844), for the download pill (board 1c); null without one. */
    val model: StateFlow<XRayModelState>? = download?.state ?: builtInDownload?.state

    private val _allNames = MutableStateFlow(false)
    val allNamesShown: StateFlow<Boolean> = _allNames.asStateFlow()

    private val foreground = MutableStateFlow(true)
    private var reading: Job? = null
    private var page: XRayPage? = null

    /** The book's Look up sheet, where a name's card shows. */
    var lookUp: LookUpController? = null
        set(value) {
            field = value
            value?.xray = this
        }

    /** The reader's page, for what counts as before it. */
    val pageNow: Int get() = _place.value?.page ?: 0

    init {
        scope.launch { engine.load() }
    }

    fun atPlace(place: XRayPlace) {
        _place.value = place
    }

    /** Part 4: a PDF reader is at [page] (1-based); [locatorJson] brings it back there. */
    fun atPage(page: Int, locatorJson: String?) {
        atPlace(XRayPlace(XRayBook.pageHref(page), progression = 0.0, page = page, locatorJson = locatorJson))
    }

    fun attachPage(page: XRayPage?) {
        this.page = page
    }

    /** The app came on screen or went off it: on-device AI only runs on screen. */
    fun foreground(shown: Boolean) {
        foreground.value = shown
    }

    /**
     * The top bar button while X-Ray is off: the first-time question once, then on at once. A phone
     * that reads with the downloaded model asks about the download until it's started.
     */
    fun turnOnAsked() {
        scope.launch {
            when {
                !store.introSeen() -> _intro.value = true
                needsDownload() -> _downloadAsk.value = true
                else -> turnOn()
            }
        }
    }

    fun introAnswered(turnOn: Boolean) {
        _intro.value = false
        if (!turnOn) return
        scope.launch {
            store.setIntroSeen()
            if (needsDownload()) _downloadAsk.value = true else turnOn()
        }
    }

    /** "Download" (X-Ray turns on, and reads once the model is here) or "Not now" (X-Ray stays off). */
    fun downloadAnswered(download: Boolean) {
        _downloadAsk.value = false
        if (!download) return
        this.download?.start()
        turnOn()
    }

    /** The download pill's Try again. */
    fun retryDownload() {
        download?.start()
        builtInDownload?.start()
    }

    /** Whether the model has to be downloaded (or finished) before X-Ray can read; not while it's coming. */
    private suspend fun needsDownload(): Boolean {
        val files = download ?: return false
        return when (files.refresh()) {
            is XRayModelState.Ready, is XRayModelState.Downloading, is XRayModelState.Checking -> false
            else -> true
        }
    }

    fun turnOn() {
        if (_on.value) return
        _on.value = true
        reading?.cancel()
        // #844: a phone still to download its built-in AI starts (or follows) that download now.
        builtInDownload?.start()
        reading = scope.launch {
            // On a phone that reads with the downloaded model, the reading starts once it's here.
            download?.awaitReady()
            builtInDownload?.awaitReady()
            engine.run({ _place.value }, foreground)
        }
    }

    fun turnOff() {
        _on.value = false
        reading?.cancel()
        reading = null
    }

    /** The book closed: X-Ray stops (it's off next time), and what it found is kept. */
    fun close() {
        turnOff()
        lookUp?.xray = null
        page = null
        onClose()
    }

    /** An underline was tapped: its name's card. */
    fun tapped(markId: String) {
        val name = XRayIndex.nameOfMark(markId) ?: return
        openCard(name)
    }

    /** Opens [name]'s card in the Look up sheet. */
    fun openCard(name: Int) {
        val index = freshIndex() ?: return
        val n = index.name(name) ?: return
        val sentence = index.mentionsUpTo(name, pageNow).lastOrNull()?.sentence.orEmpty()
        _allNames.value = false
        lookUp?.openXRay(n.name, sentence)
    }

    fun openCard(name: String) {
        freshIndex()?.nameOf(name)?.let(::openCard)
    }

    /** The card for a selection, when it's a name X-Ray knows; null otherwise. */
    fun cardFor(text: String): XRayCard? {
        val index = freshIndex() ?: return null
        val name = index.nameOf(text) ?: return null
        return index.card(name, pageNow)
    }

    /** The card for [name] as it is now (after a note was added, say). */
    fun cardOf(name: Int): XRayCard? = freshIndex()?.card(name, pageNow)

    fun mentionGroups(name: Int): List<XRayMentionGroup> = freshIndex()?.mentionGroups(name, pageNow).orEmpty()

    /**
     * issue #852 — what the card can show for [name] at once: why there can't be a summary yet (the
     * AI isn't ready, no notes), or one written before. Null when the AI has to be asked ([summary]),
     * or this phone writes no summaries (the simpler card).
     */
    fun summaryNow(name: Int): XRaySummary? {
        if (!brain.summaries) return null
        XRaySummaryProblem.ofModel(model?.value)?.let { return XRaySummary.Failed(it) }
        return engine.summaryNow(name, pageNow)
    }

    /** The brain's summary of [name] from the pages read, or why there isn't one; null when this phone writes none. */
    suspend fun summary(name: Int): XRaySummary? = summaryNow(name) ?: engine.summary(name, pageNow)

    /** Goes to [locatorJson] in the book, with a way back to the page the reader was on. */
    fun goTo(locatorJson: String) {
        val here = _place.value
        if (_back.value == null && here?.locatorJson != null) {
            val book = index.value?.book
            val file = book?.fileOf(here.href)
            val back = if (book == null || file == null) {
                XRayText.backTo(null, here.page)
            } else {
                XRayText.backTo(book.chapterNumber(file), here.page, book.chapterTitle(file))
            }
            _back.value = XRayBack(back, here.locatorJson)
        }
        lookUp?.close()
        _allNames.value = false
        page?.goTo?.invoke(locatorJson)
    }

    fun goBack() {
        val back = _back.value ?: return
        _back.value = null
        page?.goTo?.invoke(back.locatorJson)
    }

    fun dismissBack() {
        _back.value = null
    }

    fun showAllNames() {
        lookUp?.close()
        _allNames.value = true
    }

    fun hideAllNames() {
        _allNames.value = false
    }

    /** Sets or, blank, clears the reader's note on [name]. */
    fun setNote(name: String, note: String?) {
        scope.launch {
            engine.setNote(name, note)
            lookUp?.refreshXRay()
        }
    }
}

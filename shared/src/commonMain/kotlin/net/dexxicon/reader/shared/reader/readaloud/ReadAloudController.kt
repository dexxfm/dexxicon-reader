package net.dexxicon.reader.shared.reader.readaloud

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import net.dexxicon.reader.core.datastore.ReadAloudPreferences
import net.dexxicon.reader.core.datastore.ReadAlongPreferences
import net.dexxicon.reader.core.datastore.ReadAlongSentence
import net.dexxicon.reader.core.model.NarrationPlaylist
import net.dexxicon.reader.shared.reader.readalong.NarrationControls
import net.dexxicon.reader.shared.reader.readalong.ReadAlongSleep
import net.dexxicon.reader.shared.reader.readalong.ReadAlongUiState

/**
 * issue #611 — the phone's text-to-speech engine, as read aloud drives it: Readium's
 * `TtsNavigator` on Android, `PublicationSpeechSynthesizer` on iOS. Both split the book into
 * sentences and say where they are through [ReadAloudController.onUtterance]. Closures rather than
 * an interface, the shape the Swift bridges use.
 */
class ReadAloudEngine(
    /** Starts reading at [locatorJson] (a Readium locator), or from the page on screen when null. */
    val start: (locatorJson: String?) -> Unit,
    val play: () -> Unit,
    val pause: () -> Unit,
    val next: () -> Unit,
    val previous: () -> Unit,
    val setSpeed: (Float) -> Unit,
    /**
     * The language to read in (null: the book's own) and the voice picked for each language, by
     * base code ("en") to the voice's id.
     */
    val setVoices: (language: String?, picks: Map<String, String>) -> Unit,
    val release: () -> Unit,
    /** Opens the phone's page for getting more voices; null where there's none to open (iOS). */
    val getMoreVoices: (() -> Unit)? = null,
)

/** issue #611 — the reader page, as read aloud drives it. Implemented by each platform's reader. */
class ReadAloudPage(
    /** Marks the sentence at [locatorJson] in [style], or clears the mark for null. */
    val showSentence: (locatorJson: String?, style: ReadAlongSentence) -> Unit,
    /** Turns to the page the sentence at [locatorJson] is on, when it isn't in view. */
    val followSentence: (locatorJson: String) -> Unit,
)

/** What read aloud knows of the book: its language and its contents. */
data class ReadAloudBook(
    /** "en-US", from the book's metadata; null when it doesn't say. */
    val language: String?,
    /** Each contents entry's file (with or without a fragment) and title, in contents order. */
    val chapters: List<Pair<String, String>> = emptyList(),
)

/**
 * issue #611 — read aloud's engine-independent half, shared by both platforms: the bar's state,
 * the time left (an estimate, from how much text is left), the sleep timer, the options and the
 * voice picks. The platform supplies the voice ([ReadAloudEngine]) and the page
 * ([ReadAloudPage]).
 */
class ReadAloudController(
    private val book: ReadAloudBook,
    private val engine: ReadAloudEngine,
    private val scope: CoroutineScope,
    preferences: Flow<ReadAloudPreferences>,
    private val updatePreferences: suspend ((ReadAloudPreferences) -> ReadAloudPreferences) -> Unit,
    /** The end of the book was read: the reader goes on to the end-of-book page, if it shows one. */
    private val onFinished: () -> Unit = {},
    private val now: () -> Long,
) : NarrationControls {
    private val _state = MutableStateFlow(ReadAlongUiState())
    override val state: StateFlow<ReadAlongUiState> = _state.asStateFlow()

    private val _preferences = MutableStateFlow(ReadAlongPreferences())
    override val preferences: StateFlow<ReadAlongPreferences> = _preferences.asStateFlow()

    private val _picks = MutableStateFlow<Map<String, String>>(emptyMap())
    /** The voice picked for each language (base code to voice id). */
    val picks: StateFlow<Map<String, String>> = _picks.asStateFlow()

    private val _voices = MutableStateFlow<List<ReadAloudVoice>>(emptyList())
    /** The phone's voices, once the engine has listed them. */
    val voices: StateFlow<List<ReadAloudVoice>> = _voices.asStateFlow()

    private val _language = MutableStateFlow<String?>(null)
    /** A language chosen in the voice picker for this listen; null reads in the book's. */
    val chosenLanguage: StateFlow<String?> = _language.asStateFlow()

    /** The language being read in: the one chosen, else the book's. */
    val readingLanguage: String? get() = _language.value ?: book.language

    val canGetMoreVoices: Boolean get() = engine.getMoreVoices != null

    private var started = false
    private var released = false
    private var loadedPreferences = false
    private var sentence: String? = null
    private var href: String? = null
    private var progression: Double = 0.0
    private var sleepJob: Job? = null

    /** Each Readium position's file, in reading order — the length of the text, for the time left. */
    private var positionHrefs: List<String> = emptyList()

    init {
        scope.launch {
            preferences.collect { prefs ->
                val old = _preferences.value
                _preferences.value = prefs.options
                if (prefs.options.speed != old.speed || !loadedPreferences) engine.setSpeed(prefs.options.speed)
                if (prefs.voices != _picks.value || !loadedPreferences) {
                    _picks.value = prefs.voices
                    engine.setVoices(_language.value, prefs.voices)
                }
                loadedPreferences = true
                _state.update { it.copy(speed = prefs.options.speed) }
                if (prefs.options.sentence != old.sentence) showSentence()
                refreshTimes()
            }
        }
    }

    /** Starts reading from the page on screen. */
    fun startHere() = start(null)

    /** Starts (or restarts) reading at [locatorJson] — "Read from here", or a saved place. */
    fun startAt(locatorJson: String) = start(locatorJson)

    private fun start(locatorJson: String?) {
        if (released) return
        started = true
        engine.start(locatorJson)
        _state.update { it.copy(active = true, playing = true, loading = true, error = null) }
    }

    override fun togglePlay() {
        if (_state.value.playing) pause() else play()
    }

    override fun play() {
        if (released) return
        if (!started) return startHere()
        engine.play()
        _state.update { it.copy(active = true, playing = true, error = null) }
    }

    override fun pause() {
        engine.pause()
        _state.update { it.copy(playing = false, loading = false) }
    }

    override fun stop() {
        if (!_state.value.active) return
        pause()
        _state.update { it.copy(active = false) }
        showSentence()
    }

    override fun next() {
        if (started) engine.next()
    }

    override fun previous() {
        if (started) engine.previous()
    }

    override fun cycleSpeed(speeds: List<Float>) {
        val now = _preferences.value.speed
        setSpeed(speeds.firstOrNull { it > now + 0.001f } ?: speeds.first())
    }

    override fun setSpeed(speed: Float) {
        _preferences.update { it.copy(speed = speed) }
        engine.setSpeed(speed)
        _state.update { it.copy(speed = speed) }
        refreshTimes()
        scope.launch { updatePreferences { it.copy(options = it.options.copy(speed = speed)) } }
    }

    override fun setSentence(sentence: ReadAlongSentence) {
        _preferences.update { it.copy(sentence = sentence) }
        showSentence()
        scope.launch { updatePreferences { it.copy(options = it.options.copy(sentence = sentence)) } }
    }

    override fun setFollowVoice(follow: Boolean) {
        _preferences.update { it.copy(followVoice = follow) }
        if (follow) this.sentence?.let { pagePort().followSentence(it) }
        scope.launch { updatePreferences { it.copy(options = it.options.copy(followVoice = follow)) } }
    }

    override fun setKeepScreenOn(on: Boolean) {
        _preferences.update { it.copy(keepScreenOn = on) }
        scope.launch { updatePreferences { it.copy(options = it.options.copy(keepScreenOn = on)) } }
    }

    override fun setSleep(minutes: Int?) {
        sleepJob?.cancel()
        sleepJob = null
        if (minutes == null) {
            _state.update { it.copy(sleep = null) }
            return
        }
        val endsAt = now() + minutes * 60_000L
        _state.update { it.copy(sleep = ReadAlongSleep.Minutes(minutes, endsAt)) }
        sleepJob = scope.launch {
            while (isActive && now() < endsAt) delay(1_000)
            if (isActive) {
                pause()
                _state.update { it.copy(sleep = null) }
            }
        }
    }

    override fun setSleepAtChapterEnd() {
        sleepJob?.cancel()
        sleepJob = null
        _state.update { it.copy(sleep = ReadAlongSleep.EndOfChapter) }
    }

    /** The voice picker's choice for the language being read. */
    fun chooseVoice(voice: ReadAloudVoice) {
        val base = ReadAloudVoices.baseLanguage(voice.language) ?: return
        val picks = _picks.value + (base to voice.id)
        _picks.value = picks
        engine.setVoices(_language.value, picks)
        scope.launch { updatePreferences { it.copy(voices = it.voices + (base to voice.id)) } }
    }

    /** The phone's default voice for [language] again. */
    fun clearVoice(language: String?) {
        val base = ReadAloudVoices.baseLanguage(language) ?: return
        val picks = _picks.value - base
        _picks.value = picks
        engine.setVoices(_language.value, picks)
        scope.launch { updatePreferences { it.copy(voices = it.voices - base) } }
    }

    /** Reads in [language] (a base code) for this listen; null goes back to the book's. */
    fun chooseLanguage(language: String?) {
        val chosen = language?.takeUnless { ReadAloudVoices.baseLanguage(it) == ReadAloudVoices.baseLanguage(book.language) }
        _language.value = chosen
        engine.setVoices(chosen, _picks.value)
    }

    fun getMoreVoices() {
        engine.getMoreVoices?.invoke()
    }

    // ---- from the platform ----

    /** The engine has listed the phone's voices. */
    fun onVoices(voices: List<ReadAloudVoice>) {
        _voices.value = voices
    }

    /** Each Readium position's file, once the reader has counted them. */
    fun onPositions(hrefs: List<String>) {
        positionHrefs = hrefs.map(NarrationPlaylist::normalizeHref)
        refreshTimes()
    }

    /**
     * The engine moved on to the sentence at [locatorJson], in file [href], [progression] (0–1)
     * of the way through it when the engine says.
     */
    fun onUtterance(locatorJson: String, href: String, progression: Double?) {
        if (released) return
        val file = NarrationPlaylist.normalizeHref(href)
        val previousFile = this.href
        if (previousFile != null && previousFile != file && _state.value.sleep == ReadAlongSleep.EndOfChapter &&
            chapterKey(previousFile) != chapterKey(file)
        ) {
            // The chapter it was set for is over: stop at the start of the next.
            _state.update { it.copy(sleep = null) }
            pause()
        }
        this.href = file
        this.progression = progression?.coerceIn(0.0, 1.0) ?: if (previousFile != file) 0.0 else this.progression
        sentence = locatorJson
        showSentence()
        if (_preferences.value.followVoice && _state.value.active) pagePort().followSentence(locatorJson)
        _state.update { it.copy(chapter = chapterTitle(file)) }
        refreshTimes()
    }

    /** Whether the engine is speaking, and whether it's still getting ready (a voice loading). */
    fun onPlayback(playing: Boolean, loading: Boolean) {
        if (released || !started) return
        _state.update { it.copy(playing = playing || loading, loading = loading) }
    }

    /** The engine read the last sentence of the book. */
    fun onEnded() {
        if (released) return
        _state.update { it.copy(playing = false, loading = false, progress = 1f, chapterLeftSeconds = 0.0) }
        onFinished()
    }

    fun onError(message: String) {
        _state.update { it.copy(playing = false, loading = false, error = message) }
    }

    /** Stops for good (the reader is closing). */
    fun release() {
        if (released) return
        released = true
        sleepJob?.cancel()
        engine.release()
        page?.showSentence?.invoke(null, _preferences.value.sentence)
    }

    // ---- the page ----

    private var page: ReadAloudPage? = null

    /** The reader's page, while it's there; the sentence is marked again on a new one (a rotation). */
    fun attachPage(page: ReadAloudPage?) {
        this.page = page
        showSentence()
    }

    private fun pagePort(): ReadAloudPage = page ?: NO_PAGE

    private fun showSentence() {
        val style = _preferences.value.sentence
        pagePort().showSentence(sentence?.takeIf { style != ReadAlongSentence.HIDDEN && _state.value.active }, style)
    }

    // ---- times ----

    /** The contents entry a file belongs to: its own, else the last one before it in reading order. */
    private fun chapterTitle(file: String): String? = ReadAloudChapters.titleFor(book.chapters, positionHrefs, file)

    private fun chapterKey(file: String): String = chapterTitle(file) ?: file

    private fun refreshTimes() {
        val file = href ?: return
        val estimate = ReadAloudEstimate.of(positionHrefs, file, progression, _preferences.value.speed)
        _state.update {
            it.copy(
                chapterLeftSeconds = estimate.chapterLeftSeconds,
                bookLeftSeconds = estimate.bookLeftSeconds,
                progress = estimate.progress,
            )
        }
    }

    private companion object {
        val NO_PAGE = ReadAloudPage(showSentence = { _, _ -> }, followSentence = {})
    }
}

/** issue #611 — which chapter a file of the book is in, for the bar and the sleep timer. */
object ReadAloudChapters {
    /**
     * The title of [file]'s own contents entry, else of the last entry before it in reading order
     * (a chapter split over several files); [positionHrefs] gives the reading order. Null when no
     * entry comes at or before it.
     */
    fun titleFor(chapters: List<Pair<String, String>>, positionHrefs: List<String>, file: String): String? {
        val target = NarrationPlaylist.normalizeHref(file)
        chapters.firstOrNull { (entry, _) -> NarrationPlaylist.normalizeHref(entry) == target }?.let { return it.second }
        val order = positionHrefs.map(NarrationPlaylist::normalizeHref).distinct()
        val at = order.indexOf(target).takeIf { it >= 0 } ?: return null
        return chapters
            .mapNotNull { (entry, title) -> order.indexOf(NarrationPlaylist.normalizeHref(entry)).takeIf { it in 0..at }?.let { it to title } }
            .maxByOrNull { it.first }
            ?.second
    }
}

/**
 * issue #611 — how long reading aloud has left. A device voice has no timings to add up, so this
 * goes by how much text is left: Readium cuts a book into positions of about 1024 bytes of its
 * files, and at the voice's normal speed one takes about [SECONDS_PER_POSITION] to read (spoken
 * English runs near 170 words a minute, and some of each file is markup, not words).
 */
data class ReadAloudEstimate(
    val chapterLeftSeconds: Double,
    val bookLeftSeconds: Double,
    /** 0.0–1.0 through the book. */
    val progress: Float,
) {
    companion object {
        const val SECONDS_PER_POSITION = 48.0

        /**
         * [positionHrefs] is each position's file (normalized), in reading order; the voice is in
         * [file], [progression] of the way through it, at [speed].
         */
        fun of(positionHrefs: List<String>, file: String, progression: Double, speed: Float): ReadAloudEstimate {
            val first = positionHrefs.indexOf(file)
            if (first < 0) return ReadAloudEstimate(0.0, 0.0, 0f)
            val inFile = positionHrefs.subList(first, positionHrefs.size).takeWhile { it == file }.size
            val here = first + inFile * progression.coerceIn(0.0, 1.0)
            val perPosition = SECONDS_PER_POSITION / speed.toDouble().coerceAtLeast(0.1)
            return ReadAloudEstimate(
                chapterLeftSeconds = ((first + inFile) - here).coerceAtLeast(0.0) * perPosition,
                bookLeftSeconds = (positionHrefs.size - here).coerceAtLeast(0.0) * perPosition,
                progress = (here / positionHrefs.size).toFloat().coerceIn(0f, 1f),
            )
        }
    }
}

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
     * The language to read in, whatever the book's own (issue #764: the listener's), and the voice
     * for it by base code ("en") to the voice's id; empty when the engine has none ready for it.
     */
    val setVoices: (language: String?, picks: Map<String, String>) -> Unit,
    val release: () -> Unit,
    /** Opens the phone's page for getting more voices; null where there's none to open (iOS). */
    val getMoreVoices: (() -> Unit)? = null,
    /** The phone's own language, "en-GB": what's read in until the listener chooses another. */
    val phoneLanguage: String? = null,
    /** Lists the phone's voices again, through [ReadAloudController.onVoices]. */
    val refreshVoices: () -> Unit = {},
    /**
     * issue #757 — downloads a voice the phone lists but hasn't got, then lists them again, or
     * says [ReadAloudController.onVoiceFailed]. Null where every voice listed is there (iOS).
     */
    val downloadVoice: ((id: String) -> Unit)? = null,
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
    /**
     * "en-US", from the book's metadata; null when it doesn't say. issue #764 — only read in when
     * there's neither a chosen language nor the phone's: books often give the wrong one.
     */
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
    /** issue #758 — whether there's a screen to ask on: online voices, or the phone's own. */
    private val canAsk: Boolean = true,
    /** The end of the book was read: the reader goes on to the end-of-book page, if it shows one. */
    private val onFinished: () -> Unit = {},
    private val now: () -> Long,
) : NarrationControls {
    private val _state = MutableStateFlow(ReadAlongUiState())
    override val state: StateFlow<ReadAlongUiState> = _state.asStateFlow()

    private val _preferences = MutableStateFlow(ReadAlongPreferences())
    override val preferences: StateFlow<ReadAlongPreferences> = _preferences.asStateFlow()

    /** The picks as they're saved: under each speech engine's name on Android (issue #764). */
    private var saved: Map<String, String> = emptyMap()

    private val _picks = MutableStateFlow<Map<String, String>>(emptyMap())
    /** The voice picked for each language (base code to voice id), of the phone's speech engine. */
    val picks: StateFlow<Map<String, String>> = _picks.asStateFlow()

    /** issue #764 — the speech engine the voices are from ("com.samsung.SMT"); null on iOS. */
    private var voiceEngine: String? = null

    private val _engineLabel = MutableStateFlow<String?>(null)
    /** issue #764 — that engine's name, "Samsung text-to-speech engine", for the picker. */
    val engineLabel: StateFlow<String?> = _engineLabel.asStateFlow()

    private val _engineNote = MutableStateFlow<String?>(null)
    /** issue #773 — why the voices aren't from the phone's preferred engine, when it's closed to apps. */
    val engineNote: StateFlow<String?> = _engineNote.asStateFlow()

    private val _voices = MutableStateFlow<List<ReadAloudVoice>>(emptyList())
    /** The phone's voices, once the engine has listed them. */
    val voices: StateFlow<List<ReadAloudVoice>> = _voices.asStateFlow()

    private val _language = MutableStateFlow<String?>(null)
    /**
     * issue #764 — the language and country chosen to read aloud in ("en-US"), saved for every
     * book; null until one is chosen.
     */
    val chosenLanguage: StateFlow<String?> = _language.asStateFlow()

    /**
     * The language being read in: the one chosen, else the phone's. The book's own only when
     * neither is known: books often give the wrong one (issue #764).
     */
    val readingLanguage: String? get() = _language.value ?: engine.phoneLanguage ?: book.language

    val canGetMoreVoices: Boolean get() = engine.getMoreVoices != null
    val phoneLanguage: String? get() = engine.phoneLanguage

    private val _online = MutableStateFlow<Boolean?>(null)
    /** Whether the best online voice reads when none is picked; null until it's been asked. */
    val online: StateFlow<Boolean?> = _online.asStateFlow()

    private val _asking = MutableStateFlow(false)
    /** issue #758 — waiting for the choice between online voices and the phone's own. */
    val asking: StateFlow<Boolean> = _asking.asStateFlow()

    private val _downloading = MutableStateFlow<String?>(null)
    /** issue #757 — the voice being downloaded. */
    val downloading: StateFlow<String?> = _downloading.asStateFlow()

    private val _voiceNote = MutableStateFlow<String?>(null)
    /** Why the last voice asked for couldn't be had, for the picker. */
    val voiceNote: StateFlow<String?> = _voiceNote.asStateFlow()

    /** The phone has no voice for the language yet, and reading starts once one is downloaded. */
    private var waiting = false
    /** The pick a download replaces, to go back to if it fails. */
    private var pickBefore: String? = null

    /** The voice isn't to start yet: there's a question to answer, or no voice for the language. */
    val held: Boolean get() = _asking.value || waiting

    /** The voice reading now; null when the phone hasn't listed them, or has none. */
    fun speakingVoice(): ReadAloudVoice? = speaking(readingLanguage)

    private fun speaking(language: String?) =
        ReadAloudVoices.speaking(_voices.value, _picks.value, language, engine.phoneLanguage, _online.value == true)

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
                if (prefs.voices != saved || prefs.onlineVoices != _online.value || prefs.language != _language.value ||
                    !loadedPreferences
                ) {
                    saved = prefs.voices
                    _online.value = prefs.onlineVoices
                    _language.value = prefs.language
                    refreshPicks()
                    applyVoices()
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
        _state.update { it.copy(active = true, playing = true, loading = true, error = null) }
        settleVoice()
        engine.start(locatorJson)
    }

    override fun togglePlay() {
        if (_state.value.playing) pause() else play()
    }

    override fun play() {
        if (released || _asking.value) return
        if (!started) return startHere()
        _state.update { it.copy(active = true, playing = true, error = null) }
        settleVoice()
        if (!held) engine.play()
    }

    override fun pause() {
        waiting = false
        engine.pause()
        _state.update { it.copy(playing = false, loading = false) }
    }

    override fun stop() {
        if (!_state.value.active) return
        _asking.value = false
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

    /**
     * The voice picker's choice. It makes its language and country the one read in (issue #764),
     * for every book.
     */
    fun chooseVoice(voice: ReadAloudVoice) {
        val base = ReadAloudVoices.baseLanguage(voice.language) ?: return
        setLanguage(voice.language)
        pickBefore = _picks.value[base].takeIf { it != voice.id }
        setPick(base, voice.id)
        changeVoice()
    }

    /**
     * No voice picked for [language] (the one being read, unless another is given): the best
     * one, [online] or on the phone.
     */
    fun chooseBest(online: Boolean, language: String? = readingLanguage) {
        setLanguage(language)
        _online.value = online
        scope.launch { updatePreferences { it.copy(onlineVoices = online) } }
        ReadAloudVoices.baseLanguage(readingLanguage)?.let { setPick(it, null) }
        changeVoice()
    }

    /** Saves voice [id] (null: none, the best) for [base], under the engine it belongs to. */
    private fun setPick(base: String, id: String?) {
        val key = ReadAloudVoices.pickKey(voiceEngine, base)
        saved = saved.with(key, id)
        refreshPicks()
        scope.launch { updatePreferences { it.copy(voices = it.voices.with(key, id)) } }
    }

    private fun refreshPicks() {
        _picks.value = ReadAloudVoices.picksFor(saved, voiceEngine, _voices.value)
    }

    private fun Map<String, String>.with(key: String, id: String?): Map<String, String> =
        if (id == null) this - key else this + (key to id)

    /**
     * issue #764 — reads in [language] ("en-GB", the picker's menu), for every book; null goes
     * back to the phone's language. A voice picked for another country of it gives way to that
     * country's best.
     */
    fun chooseLanguage(language: String?) {
        setLanguage(language)
        val locale = ReadAloudVoices.localeOf(language)
        val base = ReadAloudVoices.baseLanguage(language)
        val picked = ReadAloudVoices.chosen(_voices.value, _picks.value, language)
        if (base != null && picked != null && locale != base && ReadAloudVoices.localeOf(picked.language) != locale) {
            setPick(base, null)
        }
        changeVoice()
    }

    private fun setLanguage(language: String?) {
        val chosen = language?.let { ReadAloudVoices.localeOf(it) ?: it }
        if (chosen == _language.value) return
        _language.value = chosen
        scope.launch { updatePreferences { it.copy(language = chosen) } }
    }

    /** issue #758 — the answer to [asking]: reading starts with that voice. */
    fun answerOnline(online: Boolean) {
        if (!_asking.value) return
        _asking.value = false
        _online.value = online
        scope.launch { updatePreferences { it.copy(onlineVoices = online) } }
        applyVoices()
        play()
    }

    /** The question was left unanswered: nothing is read, and it's asked again next time. */
    fun dismissOnline() {
        if (_asking.value) stop()
    }

    /** The voice, or the language, was changed: the engine has it at once, or it's downloaded first. */
    private fun changeVoice() {
        _voiceNote.value = null
        applyVoices()
        fetchMissingVoice()
        val state = _state.value
        // issue #764 — a language with no voice yet waits for it, rather than being read in another.
        if (state.active && state.playing && !held && _downloading.value != null && _voices.value.isNotEmpty() && speakingVoice() == null) {
            waiting = true
            engine.pause()
            _state.update { it.copy(loading = true) }
            return
        }
        // The old voice had stopped on an error (no internet, no data for its language): the new one carries on.
        if (state.active && state.error != null && !held) play()
    }

    /**
     * Tells the engine the language to read in and its voice. issue #764 — always the listener's
     * language (the book's, and each page's, are not asked), and always with the voice that
     * speaks it, so what the bar shows is what's heard.
     */
    private fun applyVoices() {
        val language = readingLanguage
        val voices = _voices.value
        if (voices.isEmpty()) {
            // Not listed yet: the pick for it, if any (the engine only uses one it has).
            val base = ReadAloudVoices.baseLanguage(language)
            return engine.setVoices(language, _picks.value.filterKeys { it == base })
        }
        val speech = ReadAloudVoices.speech(voices, _picks.value, language, engine.phoneLanguage, _online.value == true)
        engine.setVoices(speech.language, speech.voices)
    }

    /** Before the voice starts: asks, or waits for a voice, when it has to. */
    private fun settleVoice() {
        val voices = _voices.value
        val state = _state.value
        if (voices.isEmpty() || !state.active || !state.playing) return
        val language = readingLanguage
        if (canAsk && _online.value == null && ReadAloudVoices.chosen(voices, _picks.value, language) == null &&
            ReadAloudVoices.groups(voices, language).needsInternet.isNotEmpty()
        ) {
            _asking.value = true
            engine.pause()
            _state.update { it.copy(playing = false, loading = false) }
            return
        }
        fetchMissingVoice()
        waiting = _downloading.value != null && speaking(language) == null
        if (waiting) {
            engine.pause()
            _state.update { it.copy(playing = true, loading = true) }
        }
    }

    private fun fetchMissingVoice() {
        val download = engine.downloadVoice ?: return
        val missing = ReadAloudVoices.toDownload(
            _voices.value,
            _picks.value,
            readingLanguage,
            engine.phoneLanguage,
            _online.value == true,
        ) ?: return
        if (_downloading.value == missing.id) return
        _downloading.value = missing.id
        download(missing.id)
    }

    /** The picker is opening: voices may have been added or removed since they were listed. */
    fun refreshVoices() {
        _voiceNote.value = null
        engine.refreshVoices()
    }

    fun getMoreVoices() {
        engine.getMoreVoices?.invoke()
    }

    // ---- from the platform ----

    /**
     * The engine has listed the phone's voices. issue #764 — on Android, [engineId] is the speech
     * engine they're from ("com.samsung.SMT", the phone's preferred one), named [engineLabel]:
     * only picks of its voices count.
     *
     * issue #773 — [blockedEngineId] is the phone's preferred engine when it's closed to other
     * apps (Samsung's), named [blockedEngineLabel]; [engineId] is then the one Android gave the
     * app instead, and picks saved under the closed one move to it.
     */
    fun onVoices(
        voices: List<ReadAloudVoice>,
        engineId: String? = null,
        engineLabel: String? = null,
        blockedEngineId: String? = null,
        blockedEngineLabel: String? = null,
    ) {
        if (released) return
        voiceEngine = engineId
        _engineLabel.value = engineLabel
        _engineNote.value = blockedEngineId?.let { ReadAloudVoices.engineNote(blockedEngineId, blockedEngineLabel, engineLabel) }
        _voices.value = voices
        if (engineId != null) {
            fun Map<String, String>.settled(): Map<String, String> {
                val moved = if (blockedEngineId == null) this else ReadAloudVoices.moveEngine(this, blockedEngineId, engineId, voices)
                return ReadAloudVoices.adopt(moved, engineId, voices)
            }
            val adopted = saved.settled()
            if (adopted != saved) {
                saved = adopted
                scope.launch { updatePreferences { it.copy(voices = it.voices.settled()) } }
            }
        }
        refreshPicks()
        // Done, or one of an engine that's no longer the phone's.
        if (voices.none { it.id == _downloading.value && !it.usable }) _downloading.value = null
        applyVoices()
        if (waiting && speakingVoice() != null) {
            waiting = false
            play()
        } else if (!held) {
            settleVoice()
        }
    }

    /** The voice [id] couldn't be downloaded; [message] says why. */
    fun onVoiceFailed(id: String, message: String) {
        if (released || _downloading.value != id) return
        _downloading.value = null
        _voiceNote.value = message
        _picks.value.entries.firstOrNull { it.value == id }?.let { setPick(it.key, pickBefore) }
        applyVoices()
        if (waiting) {
            waiting = false
            onError(message)
        }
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
        if (released || !started || held) return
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

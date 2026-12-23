package net.dexxicon.reader.shared.reader.readalong.ai

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import net.dexxicon.reader.core.common.Logger
import net.dexxicon.reader.core.data.pairing.audioPlaceFor
import net.dexxicon.reader.core.data.pairing.bookPlaceOf
import net.dexxicon.reader.core.data.pairing.chapterAt
import net.dexxicon.reader.core.datastore.ReadAlongPreferences
import net.dexxicon.reader.core.datastore.ReadAlongSentence
import net.dexxicon.reader.shared.reader.readalong.NarrationControls
import net.dexxicon.reader.shared.reader.readalong.ReadAlongAudio
import net.dexxicon.reader.shared.reader.readalong.ReadAlongAudioListener
import net.dexxicon.reader.shared.reader.readalong.ReadAlongSleep
import net.dexxicon.reader.shared.reader.readalong.ReadAlongUiState
import net.dexxicon.reader.shared.reader.readaloud.ReadAloudPage
import net.dexxicon.reader.shared.reader.xray.XRayModelFiles
import net.dexxicon.reader.shared.reader.xray.XRayModelState

/** issue #870 — where shading is, for the narration bar's second line. */
enum class AiShade {
    /** The listening model is still downloading: the audiobook plays unshaded. */
    WAITING_FOR_MODEL,

    /** The first stretch is being matched. */
    MATCHING,

    /** After a jump to a stretch not matched yet. */
    MATCHING_HERE,

    /** The sentence being read is shaded. */
    SHADING,

    /** Playing has run past what's matched (a fast speed on a slow phone). */
    CATCHING_UP,

    /** The audiobook doesn't match the book: it plays unshaded. */
    NO_MATCH,

    /** The listening model can't run here, or the audio can't be read: it plays unshaded. */
    UNAVAILABLE,
}

/** issue #870 — the notes shown once over the narration bar. */
enum class AiNote { NO_MATCH, BEHIND }

/**
 * issue #870 — Read Along (AI): the book's paired audiobook plays while this phone's listening
 * model ([ReadAlongSpeech]) hears it a piece at a time, and [ReadAlongMatcher] finds the sentences
 * it's reading, which are shaded on the page as they're read. Shared by both platforms: they
 * supply the player ([ReadAlongAudio]), the page ([ReadAloudPage]), the decoded sound
 * ([ReadAlongPcm]) and the book's sentences.
 *
 * The first 30 seconds from where it starts are matched first, then the audio about five minutes
 * ahead of the voice, a piece at a time; a jump to somewhere not matched yet starts there afresh.
 * What's matched is kept ([ReadAlongTimingsStore]), so listening again needs nothing. When it doesn't
 * match (another edition, a translation), nothing is kept and it plays unshaded.
 *
 * Unlike read-along with a book's own narration, the audio isn't moved to follow the text: the
 * audiobook plays as it is, and the page follows the voice.
 */
class AiReadAlongController(
    val bookKey: String,
    /** The book's language ("en-US"), for the listening model and the numbers in words. */
    private val bookLanguage: String?,
    val audiobook: AiAudiobook,
    /** The book's sentences, found by the platform (slow the first time): asked once. */
    private val loadSentences: suspend () -> List<BookSentence>,
    private val audio: ReadAlongAudio,
    private val scope: CoroutineScope,
    preferences: Flow<ReadAlongPreferences>,
    private val updatePreferences: suspend ((ReadAlongPreferences) -> ReadAlongPreferences) -> Unit,
    val model: XRayModelFiles,
    private val speech: ReadAlongSpeech,
    private val pcm: ReadAlongPcm,
    private val store: ReadAlongTimingsStore,
    /** One thread: whisper.cpp's calls block. */
    private val worker: CoroutineDispatcher,
    private val now: () -> Long,
    /** Where the matching itself runs. */
    private val compute: CoroutineDispatcher = Dispatchers.Default,
) : NarrationControls, ReadAlongAudioListener {
    private val _state = MutableStateFlow(ReadAlongUiState())
    override val state: StateFlow<ReadAlongUiState> = _state.asStateFlow()

    private val _preferences = MutableStateFlow(ReadAlongPreferences())
    override val preferences: StateFlow<ReadAlongPreferences> = _preferences.asStateFlow()

    private val _shade = MutableStateFlow(AiShade.MATCHING)
    val shade: StateFlow<AiShade> = _shade.asStateFlow()

    private val _note = MutableStateFlow<AiNote?>(null)
    val note: StateFlow<AiNote?> = _note.asStateFlow()

    /** The listening model's download is being asked about. */
    private val _downloadAsk = MutableStateFlow(false)
    val downloadAsk: StateFlow<Boolean> = _downloadAsk.asStateFlow()

    private val language = bookLanguage?.substringBefore('-')?.substringBefore('_')?.lowercase()?.takeIf { it.isNotBlank() }
    private val trackStarts = audiobook.tracks.map { it.startMs / 1000.0 }
    private val trackEnds = audiobook.tracks.map { (it.startMs + it.durationMs) / 1000.0 }
    private val totalSeconds = max(audiobook.durationMs, audiobook.tracks.lastOrNull()?.let { it.startMs + it.durationMs } ?: 0L) / 1000.0

    private var page: ReadAloudPage? = null
    private var released = false
    private var loaded = false
    private var wantPlaying = false
    private var pendingStart: AiPagePlace? = null
    private var pendingAsked = false

    /** Where the voice is, in seconds through the whole audiobook. */
    private var playhead = 0.0

    /** Where the voice last started (Listen, or a jump), for the first piece to hear from there. */
    private var voiceFrom: Double? = null

    /** The sentence shaded, by its number in the book. */
    private var current: Int? = null

    private var sentences: List<BookSentence>? = null
    private var sentencesJob: Deferred<List<BookSentence>>? = null
    private var matcher: ReadAlongMatcher? = null
    private var textHash = 0L

    private val times = HashMap<Int, SentenceTime>()

    /** [times] in the audio's order (file, then start), for finding the sentence being read. */
    private var timeline: List<SentenceTime> = emptyList()
    private val coverage = AiCoverage()
    private var savedLoaded = false

    private var matchJob: Job? = null
    private var sleepJob: Job? = null
    private var inFlight: ClosedFloatingPointRange<Double>? = null
    private var speechLoaded = false
    private var afterJump = false
    private var piecesDone = 0
    private var readFailures = 0
    private var behindNoted = false

    // How the matching's going: decided once, then kept.
    private var processedSeconds = 0.0
    private var matchedTotal = 0
    private var spannedTotal = 0
    private var judged = false
    private var noMatch = false
    private var unavailable = false

    // The last words heard, to match a sentence that runs over into the next piece.
    private var tail: List<HeardWord> = emptyList()
    private var tailEnd = -1.0
    private var tailTrack = -1

    init {
        scope.launch {
            preferences.collect { prefs ->
                val old = _preferences.value
                _preferences.value = prefs
                if (prefs.speed != old.speed || !loaded) audio.setSpeed(prefs.speed)
                _state.update { it.copy(speed = prefs.speed) }
                if (prefs.sentence != old.sentence) showCurrent()
                refreshTimes()
            }
        }
    }

    /** The screen's page comes and goes with rotations; the sentence is shaded again on it. */
    fun attachPage(page: ReadAloudPage?) {
        this.page = page
        showCurrent()
    }

    /**
     * Listen › Read Along (AI): the audiobook from where the page is ([place]), or from the start.
     * Without the listening model, its download is asked first.
     */
    fun startHere(place: AiPagePlace?) {
        if (released) return
        scope.launch {
            when (model.refresh()) {
                is XRayModelState.Ready, is XRayModelState.Downloading, is XRayModelState.Checking -> begin(place)
                else -> {
                    pendingStart = place
                    pendingAsked = true
                    _downloadAsk.value = true
                }
            }
        }
    }

    /** The download sheet's answer: Download starts it and the audiobook; Not now leaves both. */
    fun downloadAnswered(download: Boolean) {
        _downloadAsk.value = false
        if (!pendingAsked) return
        pendingAsked = false
        val place = pendingStart
        pendingStart = null
        if (!download) return
        model.start()
        scope.launch { begin(place) }
    }

    /** The download bar's Try again. */
    fun retryDownload() = model.start()

    fun dismissNote() {
        _note.value = null
    }

    override fun togglePlay() {
        if (_state.value.playing) pause() else play()
    }

    override fun play() {
        if (!loaded) {
            startHere(null)
            return
        }
        wantPlaying = true
        audio.play()
        _state.update { it.copy(active = true, playing = true, error = null) }
        startMatching()
    }

    override fun pause() {
        wantPlaying = false
        audio.pause()
        _state.update { it.copy(playing = false, loading = false) }
    }

    override fun stop() {
        if (!_state.value.active) return
        pause()
        _state.update { it.copy(active = false) }
        current = null
        page?.showSentence?.invoke(null, _preferences.value.sentence)
        stopMatching()
    }

    /** The next sentence matched after the voice, else 15 seconds on. */
    override fun next() {
        val target = timeline.firstOrNull { globalOf(it) > playhead + 0.3 }
        seekGlobal(target?.let(::globalOf) ?: min(playhead + SKIP_SECONDS, totalSeconds))
    }

    /** The start of the sentence being read (or the one before, near its start), else 15 seconds back. */
    override fun previous() {
        val target = timeline.lastOrNull { globalOf(it) < playhead - 1.5 }
        seekGlobal(target?.let(::globalOf) ?: max(playhead - SKIP_SECONDS, 0.0))
    }

    override fun cycleSpeed(speeds: List<Float>) {
        val now = _preferences.value.speed
        val next = speeds.firstOrNull { it > now + 0.001f } ?: speeds.first()
        setSpeed(next)
    }

    override fun setSpeed(speed: Float) {
        _preferences.update { it.copy(speed = speed) }
        audio.setSpeed(speed)
        _state.update { it.copy(speed = speed) }
        refreshTimes()
        scope.launch { updatePreferences { it.copy(speed = speed) } }
    }

    override fun setSentence(sentence: ReadAlongSentence) {
        _preferences.update { it.copy(sentence = sentence) }
        showCurrent()
        scope.launch { updatePreferences { it.copy(sentence = sentence) } }
    }

    override fun setFollowVoice(follow: Boolean) {
        _preferences.update { it.copy(followVoice = follow) }
        if (follow) current?.let { locatorOf(it) }?.let { page?.followSentence?.invoke(it) }
        scope.launch { updatePreferences { it.copy(followVoice = follow) } }
    }

    override fun setKeepScreenOn(on: Boolean) {
        _preferences.update { it.copy(keepScreenOn = on) }
        scope.launch { updatePreferences { it.copy(keepScreenOn = on) } }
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

    override fun onAudioProgress(audioIndex: Int, seconds: Double, playing: Boolean, buffering: Boolean) {
        if (released || !loaded) return
        val global = (trackStarts.getOrNull(audioIndex) ?: 0.0) + seconds
        val jumped = abs(global - playhead) > JUMP_SECONDS
        val chapterBefore = chapterIndexAt(playhead)
        playhead = global
        if (jumped) onJump()
        val chapterNow = chapterIndexAt(global)
        if (!jumped && chapterBefore != null && chapterNow != chapterBefore && _state.value.sleep == ReadAlongSleep.EndOfChapter) {
            // The chapter it was set for is over: stop at the start of the next.
            _state.update { it.copy(sleep = null) }
            pause()
        }
        _state.update { it.copy(playing = playing || (wantPlaying && buffering), loading = buffering) }
        follow(audioIndex, seconds)
        refreshTimes()
        refreshShade()
    }

    override fun onAudioEnded() {
        wantPlaying = false
        audio.pause()
        _state.update { it.copy(playing = false, loading = false) }
    }

    override fun onAudioError(message: String) {
        wantPlaying = false
        _state.update { it.copy(playing = false, loading = false, error = message) }
    }

    /** Stops for good (the reader is closing). */
    fun release() {
        if (released) return
        released = true
        sleepJob?.cancel()
        stopMatching()
        audio.release()
        page?.showSentence?.invoke(null, _preferences.value.sentence)
    }

    private suspend fun begin(place: AiPagePlace?) {
        if (released) return
        _state.update { it.copy(active = true, playing = true, loading = true, error = null, speed = _preferences.value.speed) }
        loadSaved()
        val start = place?.let { timedStart(it) } ?: place?.let { placeStart(it) } ?: playhead.takeIf { loaded } ?: 0.0
        val track = trackAt(start)
        val local = start - trackStarts[track]
        playhead = start
        voiceFrom = start
        if (!loaded) {
            audio.load(audiobook.tracks.map { it.url }, track, local)
            audio.setSpeed(_preferences.value.speed)
            loaded = true
        } else {
            audio.seek(track, local)
        }
        wantPlaying = true
        audio.play()
        afterJump = piecesDone > 0
        refreshTimes()
        refreshShade()
        startMatching()
    }

    /** The sentence at the top of the page, when it's matched: its start in the audio. */
    private suspend fun timedStart(place: AiPagePlace): Double? {
        if (times.isEmpty()) return null
        val list = sentencesNow() ?: return null
        val first = list.indexOfFirst { it.spine > place.spine || (it.spine == place.spine && it.progression >= place.progression - 0.001) }
        if (first < 0) return null
        for (s in first until min(list.size, first + 25)) {
            times[s]?.let { return globalOf(it) }
        }
        return null
    }

    /** Where the audiobook picks up the page when nothing's matched there yet: the start of its chapter. */
    private fun placeStart(place: AiPagePlace): Double? {
        val at = audioPlaceFor(bookPlaceOf(place.locatorJson, place.totalProgression), audiobook.chapters, audiobook.durationMs)
        return at?.positionMs?.let { it / 1000.0 }
    }

    private suspend fun sentencesNow(): List<BookSentence>? {
        sentences?.let { return it }
        val job = sentencesJob ?: scope.async {
            loadSentences().also { list ->
                sentences = list
                textHash = hashOf(list)
                matcher = withContext(compute) { ReadAlongMatcher(list.map { it.text }, bookLanguage, if (language == "zh" || language == "yue") ::simplifiedChinese else ({ it })) }
            }
        }.also { sentencesJob = it }
        return runCatching { job.await() }.onFailure {
            if (it is CancellationException) throw it
            Logger.w(TAG, "Couldn't read the book's sentences: ${it.message}")
        }.getOrNull()
    }

    /** The timings kept from an earlier listen, when they're for this audiobook and this book. */
    private suspend fun loadSaved() {
        if (savedLoaded) return
        savedLoaded = true
        val saved = store.timings(bookKey) ?: return
        if (saved.audiobook != audiobook.key || saved.trackMs != audiobook.tracks.map { it.durationMs }) return
        val list = sentencesNow() ?: return
        if (saved.sentences != list.size || saved.textHash != textHash) return
        saved.sentenceTimes().forEach { times[it.sentence] = it }
        saved.coveredRanges().forEach { coverage.add(it.start, it.endInclusive) }
        rebuildTimeline()
        judged = true
        Logger.i(TAG, "Read Along (AI): ${times.size} sentences already matched")
    }

    private fun startMatching() {
        if (noMatch || unavailable || released || matchJob?.isActive == true) return
        if (coverage.coversAll(totalSeconds)) return
        matchJob = scope.launch {
            try {
                matchLoop()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Logger.w(TAG, "Read Along (AI) stopped matching: ${e.message}")
                unavailable = true
                refreshShade()
            } finally {
                withContext(NonCancellable) { unloadSpeech() }
            }
        }
    }

    private fun stopMatching() {
        speech.cancel()
        matchJob?.cancel()
        matchJob = null
        inFlight = null
    }

    private suspend fun unloadSpeech() {
        if (speechLoaded) {
            speechLoaded = false
            withContext(worker) { speech.unload() }
        }
        LocalModelTurns.readAlongEnds()
    }

    private suspend fun matchLoop() {
        model.awaitReady()
        refreshShade()
        val matcher = run {
            sentencesNow()
            matcher
        } ?: throw IllegalStateException("no sentences")
        if (matcher.wordCount == 0) throw IllegalStateException("the book has no text")
        loadSaved()
        LocalModelTurns.readAlongStarts()
        if (!withContext(worker) { speech.load(model.path) }) throw IllegalStateException("the listening model didn't load")
        speechLoaded = true
        while (currentCoroutineContext().isActive && !noMatch) {
            if (coverage.coversAll(totalSeconds)) return
            val piece = nextPiece()
            if (piece == null) {
                delay(WAIT_MS)
                continue
            }
            runPiece(matcher, piece)
        }
    }

    private class Piece(val track: Int, val start: Double, val end: Double)

    /** What to match next: from the voice when it's past what's matched, else on from there up to five minutes ahead. */
    private fun nextPiece(): Piece? {
        val p = playhead.coerceIn(0.0, max(0.0, totalSeconds - 0.01))
        val start: Double
        val length: Double
        if (!coverage.contains(p)) {
            // From where the voice started, when that's only just behind it (the model was still
            // loading): the first sentences heard are shaded too.
            val from = voiceFrom?.takeIf { it <= p && p - it < FIRST_PIECE_SECONDS / 2 && !coverage.contains(it) }
            start = from ?: p
            length = FIRST_PIECE_SECONDS + (p - start)
        } else {
            val end = coverage.endOf(p)
            if (end >= totalSeconds - 0.5 || end - p >= AHEAD_SECONDS) return null
            start = end
            length = PIECE_SECONDS
        }
        voiceFrom = null
        val track = trackAt(start)
        val stop = minOf(start + length, trackEnds[track], coverage.nextStart(start) ?: Double.MAX_VALUE)
        if (stop - start < 0.5) {
            // A sliver between two matched stretches (or at a file's end): nothing to hear in it.
            coverage.add(start, max(stop, start + 0.5))
            return null
        }
        return Piece(track, start, stop)
    }

    private fun wanted(piece: Piece): Boolean {
        val p = playhead
        return coverage.contains(p) || p in (piece.start - 1.0)..piece.end || p < piece.start
    }

    private suspend fun runPiece(matcher: ReadAlongMatcher, piece: Piece) {
        val trackStart = trackStarts[piece.track]
        val localA = piece.start - trackStart
        val localB = piece.end - trackStart
        val from = max(0.0, localA - OVERLAP_SECONDS)
        val to = min(trackEnds[piece.track] - trackStart, localB + OVERLAP_SECONDS)
        inFlight = piece.start..piece.end
        refreshShade()
        val started = now()
        val samples = try {
            pcm.read(piece.track, from, to)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Logger.w(TAG, "Couldn't read the audiobook at ${piece.start}: ${e.message}")
            null
        }
        if (samples == null) {
            inFlight = null
            if (++readFailures >= MAX_READ_FAILURES) {
                unavailable = true
                refreshShade()
                currentCoroutineContext()[Job]?.cancel()
            } else {
                delay(RETRY_MS)
            }
            return
        }
        readFailures = 0
        if (!wanted(piece)) {
            inFlight = null
            return
        }
        val decoded = now()
        val text = withContext(worker) { speech.transcribe(samples, language) }
        inFlight = null
        if (text == null) return // cancelled by a jump: the loop starts where the voice is now
        // Words from where the stretch starts; at the start of a matched run, the moments before it
        // too (the voice usually starts mid-sentence), since nothing earlier has heard them.
        val keepFrom = if (coverage.contains(piece.start - 0.01)) localA else from
        val heard = HeardWord.parse(text, from).filter { it.start >= keepFrom && it.start < localB }
        val context = if (tailTrack == piece.track && abs(tailEnd - piece.start) < 0.01) tail else emptyList()
        val result = withContext(compute) { matcher.match(context + heard, piece.track) }
        // At least the last [TAIL_SECONDS]: a "word" can be one Chinese character (issue #898).
        val recent = heard.lastOrNull()?.let { last -> heard.count { it.start >= last.end - TAIL_SECONDS } } ?: 0
        tail = heard.takeLast(max(TAIL_WORDS, recent))
        tailEnd = piece.end
        tailTrack = piece.track
        result.times.forEach { times[it.sentence] = it }
        rebuildTimeline()
        coverage.add(piece.start, piece.end)
        piecesDone++
        processedSeconds += piece.end - piece.start
        matchedTotal += result.matched
        spannedTotal += result.spanned
        Logger.i(
            TAG,
            "Read Along (AI): ${(piece.end - piece.start).toInt()} s at ${piece.start.toInt()} s in ${now() - started} ms " +
                "(audio ${decoded - started} ms), " +
                "${heard.size} words heard, ${result.matched} of ${result.spanned} sentences matched",
        )
        if (coverage.contains(playhead)) afterJump = false
        judge()
        if (noMatch) return
        if (judged) save()
        val (track, local) = localOf(playhead)
        follow(track, local)
        refreshShade()
    }

    /**
     * Whether the audiobook matches the book, once enough is heard (or plenty matched early):
     * under 60% of the sentences in what's heard matched means it doesn't.
     */
    private suspend fun judge() {
        if (judged) return
        val ratio = if (spannedTotal == 0) 0.0 else matchedTotal.toDouble() / spannedTotal
        val heardAll = coverage.coversAll(totalSeconds)
        when {
            matchedTotal >= EARLY_GOOD_SENTENCES && ratio >= GOOD_RATIO -> judged = true
            processedSeconds >= JUDGE_AFTER_SECONDS || heardAll -> {
                judged = true
                if (matchedTotal < MIN_SENTENCES || ratio < GOOD_RATIO) {
                    Logger.i(TAG, "Read Along (AI): no match ($matchedTotal of $spannedTotal sentences in ${processedSeconds.toInt()} s)")
                    noMatch = true
                    times.clear()
                    rebuildTimeline()
                    current = null
                    showCurrent()
                    _note.value = AiNote.NO_MATCH
                    store.forgetTimings(bookKey)
                    refreshShade()
                }
            }
        }
    }

    private suspend fun save() {
        store.saveTimings(
            bookKey,
            SavedTimings.of(
                model = ReadAlongAi.WHISPER.id,
                audiobook = audiobook.key,
                trackMs = audiobook.tracks.map { it.durationMs },
                sentences = sentences?.size ?: 0,
                textHash = textHash,
                covered = coverage.ranges(),
                times = times.values,
            ),
        )
    }

    private fun onJump() {
        val flight = inFlight
        if (!coverage.contains(playhead) && (flight == null || playhead !in flight)) {
            afterJump = true
            if (flight != null) speech.cancel()
        }
    }

    private fun seekGlobal(target: Double) {
        if (!loaded) return
        val (track, local) = localOf(target)
        playhead = target
        voiceFrom = target
        audio.seek(track, local)
        onJump()
        follow(track, local)
        refreshTimes()
        refreshShade()
    }

    /** Shades the sentence being read at [seconds] into file [track], and turns the page to it. */
    private fun follow(track: Int, seconds: Double) {
        if (noMatch) return
        val found = sentenceAt(track, seconds)
        if (found == current) return
        current = found
        showCurrent()
        if (found != null && _preferences.value.followVoice) locatorOf(found)?.let { page?.followSentence?.invoke(it) }
    }

    private fun sentenceAt(track: Int, seconds: Double): Int? {
        val list = timeline
        var low = 0
        var high = list.size
        while (low < high) {
            val mid = (low + high) ushr 1
            val t = list[mid]
            if (t.track < track || (t.track == track && t.begin <= seconds)) low = mid + 1 else high = mid
        }
        val t = list.getOrNull(low - 1) ?: return null
        return if (t.track == track && seconds <= t.end + HOLD_SECONDS) t.sentence else null
    }

    private fun showCurrent() {
        val locator = current?.let(::locatorOf)
        page?.showSentence?.invoke(locator, _preferences.value.sentence)
    }

    private fun locatorOf(sentence: Int): String? = sentences?.getOrNull(sentence)?.locator

    private fun rebuildTimeline() {
        timeline = times.values.sortedWith(compareBy({ it.track }, { it.begin }))
    }

    private fun refreshShade() {
        val model = model.state.value
        val shade = when {
            noMatch -> AiShade.NO_MATCH
            unavailable -> AiShade.UNAVAILABLE
            model !is XRayModelState.Ready -> AiShade.WAITING_FOR_MODEL
            coverage.contains(playhead) -> AiShade.SHADING
            afterJump -> AiShade.MATCHING_HERE
            piecesDone == 0 -> AiShade.MATCHING
            else -> AiShade.CATCHING_UP
        }
        if (shade == AiShade.CATCHING_UP && !behindNoted && _preferences.value.speed >= BEHIND_NOTE_SPEED && _note.value == null) {
            behindNoted = true
            _note.value = AiNote.BEHIND
        }
        _shade.value = shade
    }

    private fun refreshTimes() {
        if (!loaded) return
        val speed = _preferences.value.speed.toDouble().coerceAtLeast(0.1)
        val chapters = audiobook.chapters
        val index = chapterIndexAt(playhead)
        val chapterEnd = index?.let { chapters.getOrNull(it + 1)?.startMs?.div(1000.0) } ?: totalSeconds
        _state.update {
            it.copy(
                chapter = index?.let { i -> chapters[i].title.takeIf { t -> t.isNotBlank() } },
                chapterLeftSeconds = ((chapterEnd - playhead) / speed).coerceAtLeast(0.0),
                bookLeftSeconds = ((totalSeconds - playhead) / speed).coerceAtLeast(0.0),
                progress = if (totalSeconds > 0) (playhead / totalSeconds).toFloat().coerceIn(0f, 1f) else 0f,
            )
        }
    }

    private fun chapterIndexAt(seconds: Double): Int? = chapterAt(audiobook.chapters, (seconds * 1000).toLong())

    private fun trackAt(global: Double): Int {
        var index = 0
        for (i in trackStarts.indices) if (trackStarts[i] <= global + 1e-6) index = i
        return index
    }

    private fun localOf(global: Double): Pair<Int, Double> {
        val track = trackAt(global)
        return track to (global - trackStarts[track]).coerceAtLeast(0.0)
    }

    private fun globalOf(time: SentenceTime): Double = (trackStarts.getOrNull(time.track) ?: 0.0) + time.begin

    private companion object {
        const val TAG = "ReadAlongAi"

        /** The first stretch matched from where the voice starts (or lands after a jump). */
        const val FIRST_PIECE_SECONDS = 30.0

        /** Each stretch after that, kept about one ahead of the voice. */
        const val PIECE_SECONDS = 300.0
        const val AHEAD_SECONDS = 300.0

        /** Heard either side of a stretch, so words at its edges are heard whole. */
        const val OVERLAP_SECONDS = 2.0
        const val TAIL_WORDS = 60
        const val TAIL_SECONDS = 24.0

        /** A move of more than this between two reports is a jump (they come five times a second). */
        const val JUMP_SECONDS = 4.0

        /** The last sentence stays shaded this long after its end, through a pause. */
        const val HOLD_SECONDS = 3.0
        const val SKIP_SECONDS = 15.0
        const val WAIT_MS = 500L
        const val RETRY_MS = 2_000L
        const val MAX_READ_FAILURES = 3

        /** Judged after this much is heard: under [GOOD_RATIO] of the sentences matched is no match. */
        const val JUDGE_AFTER_SECONDS = 480.0
        const val GOOD_RATIO = 0.6
        const val MIN_SENTENCES = 10
        const val EARLY_GOOD_SENTENCES = 40

        /** At this speed or faster, falling behind says why once. */
        const val BEHIND_NOTE_SPEED = 1.5f
    }
}

/** The book's sentences, as one number: saved timings are only used for the same text. */
internal fun hashOf(sentences: List<BookSentence>): Long {
    var h = 1125899906842597L
    for (s in sentences) h = 31 * h + s.text.hashCode()
    return h
}

/**
 * issue #870 — the stretches of the audiobook already matched, in seconds through the whole of
 * it: kept apart and in order, joined where they meet.
 */
internal class AiCoverage {
    private val list = ArrayList<ClosedFloatingPointRange<Double>>()

    fun ranges(): List<ClosedFloatingPointRange<Double>> = list.toList()

    fun add(start: Double, end: Double) {
        if (end <= start) return
        var from = start
        var to = end
        val kept = ArrayList<ClosedFloatingPointRange<Double>>()
        for (r in list) {
            if (r.endInclusive < from - JOIN || r.start > to + JOIN) {
                kept += r
            } else {
                from = min(from, r.start)
                to = max(to, r.endInclusive)
            }
        }
        kept += from..to
        kept.sortBy { it.start }
        list.clear()
        list.addAll(kept)
    }

    /** Whether [at] is in a matched stretch (its end not included). */
    fun contains(at: Double): Boolean = list.any { at >= it.start && at < it.endInclusive }

    /** The end of the stretch [at] is in, or [at] when it's in none. */
    fun endOf(at: Double): Double = list.firstOrNull { at >= it.start && at < it.endInclusive }?.endInclusive ?: at

    /** Where the next stretch after [at] starts. */
    fun nextStart(at: Double): Double? = list.firstOrNull { it.start > at }?.start

    fun coversAll(total: Double): Boolean = total > 0 && list.size == 1 && list[0].start <= 0.5 && list[0].endInclusive >= total - 0.5

    private companion object {
        /** Stretches this close are one. */
        const val JOIN = 0.05
    }
}

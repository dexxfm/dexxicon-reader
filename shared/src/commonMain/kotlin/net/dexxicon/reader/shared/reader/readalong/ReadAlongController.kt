package net.dexxicon.reader.shared.reader.readalong

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import net.dexxicon.reader.core.datastore.ReadAlongPreferences
import net.dexxicon.reader.core.datastore.ReadAlongSentence
import net.dexxicon.reader.core.model.NarrationClip
import net.dexxicon.reader.core.model.NarrationPlaylist
import net.dexxicon.reader.core.model.NarrationPosition

/**
 * issue #495 — the platform's audio player, as read-along drives it. The audio files are one
 * playlist, in [NarrationPlaylist.audioHrefs] order; positions are (file index, seconds into it).
 * The player reports back through [ReadAlongController.onAudioProgress] and
 * [ReadAlongController.onAudioEnded] — closures rather than an interface, the shape the rest of
 * the Swift bridge uses.
 */
class ReadAlongAudio(
    /** Loads [urls] as the playlist, ready at file [index], [seconds] in, without playing. */
    val load: (urls: List<String>, index: Int, seconds: Double) -> Unit,
    val play: () -> Unit,
    val pause: () -> Unit,
    val seek: (index: Int, seconds: Double) -> Unit,
    val setSpeed: (Float) -> Unit,
    val release: () -> Unit,
)

/**
 * issue #870 — what the platform's player reports to: read-along's [ReadAlongController], or
 * Read Along (AI)'s [net.dexxicon.reader.shared.reader.readalong.ai.AiReadAlongController].
 */
interface ReadAlongAudioListener {
    /** Where the player is: file [audioIndex] at [seconds], a few times a second while playing, and on any seek. */
    fun onAudioProgress(audioIndex: Int, seconds: Double, playing: Boolean, buffering: Boolean)

    /** The last audio file played to its end. */
    fun onAudioEnded()

    fun onAudioError(message: String)
}

/** issue #495 — the reader page, as read-along drives it. Implemented by each platform's embed. */
class ReadAlongPage(
    /** Marks [clip]'s sentence in [style], or clears the mark for null. */
    val showSentence: (clip: NarrationClip?, style: ReadAlongSentence) -> Unit,
    /** Turns to the page [clip]'s sentence is on, when it isn't in view. */
    val followSentence: (clip: NarrationClip) -> Unit,
)

/** The sleep timer: off, a number of minutes, or the end of the chapter being read. */
sealed interface ReadAlongSleep {
    data class Minutes(val minutes: Int, val endsAtMillis: Long) : ReadAlongSleep
    data object EndOfChapter : ReadAlongSleep
}

/** What the narration bar shows. */
data class ReadAlongUiState(
    /** Narration has started in this book: the bar is up. */
    val active: Boolean = false,
    val playing: Boolean = false,
    /** The audio is loading or buffering. */
    val loading: Boolean = false,
    /** "Letter 1" — the chapter being read, when the book names it. */
    val chapter: String? = null,
    /** Seconds (at the current speed) to the end of the chapter, and of the book. */
    val chapterLeftSeconds: Double = 0.0,
    val bookLeftSeconds: Double = 0.0,
    /** 0.0–1.0 through the book's narration. */
    val progress: Float = 0f,
    val speed: Float = 1f,
    val sleep: ReadAlongSleep? = null,
    val error: String? = null,
)

/**
 * issue #495 — read-along's engine, shared by both platforms: keeps the sentence being read in
 * step with the audio, moves the player past stretches the narration skips, and runs the sleep
 * timer and the saves. The platform supplies the player ([ReadAlongAudio]) and the page
 * ([ReadAlongPage]); everything that decides *which* sentence lives here.
 */
class ReadAlongController(
    val playlist: NarrationPlaylist,
    /** The audio files' URLs, in [NarrationPlaylist.audioHrefs] order. */
    private val audioUrls: List<String>,
    private val audio: ReadAlongAudio,
    private val page: ReadAlongPage,
    private val scope: CoroutineScope,
    preferences: Flow<ReadAlongPreferences>,
    private val updatePreferences: suspend ((ReadAlongPreferences) -> ReadAlongPreferences) -> Unit,
    /** Saves the narration position (BookOrbit keeps it beside the text one). */
    private val save: suspend (NarrationPosition, NarrationClip) -> Unit,
    private val now: () -> Long,
) : NarrationControls, ReadAlongAudioListener {
    private val _state = MutableStateFlow(ReadAlongUiState())
    override val state: StateFlow<ReadAlongUiState> = _state.asStateFlow()

    private val _preferences = MutableStateFlow(ReadAlongPreferences())
    override val preferences: StateFlow<ReadAlongPreferences> = _preferences.asStateFlow()

    /** The sentence being read, as an index into [NarrationPlaylist.clips]. */
    var clipIndex: Int? = null
        private set

    private var loaded = false
    private var wantPlaying = false
    private var lastSeconds = 0.0
    private var lastSaveAt = 0L
    private var sleepJob: Job? = null
    private var released = false

    init {
        scope.launch {
            preferences.collect { prefs ->
                val old = _preferences.value
                _preferences.value = prefs
                if (prefs.speed != old.speed || !loaded) audio.setSpeed(prefs.speed)
                _state.update { it.copy(speed = prefs.speed) }
                if (prefs.sentence != old.sentence) page.showSentence(currentClip(), prefs.sentence)
                refreshTimes()
            }
        }
    }

    /** Starts (or restarts) the narration at sentence [index], playing. */
    fun playFrom(index: Int) {
        if (released || playlist.isEmpty) return
        val target = index.coerceIn(0, playlist.clips.lastIndex)
        val clip = playlist.clips[target]
        moveTo(target, follow = true)
        val file = playlist.audioIndexOf(clip)
        if (!loaded) {
            audio.load(audioUrls, file, clip.begin)
            loaded = true
        } else {
            audio.seek(file, clip.begin)
        }
        lastSeconds = clip.begin
        wantPlaying = true
        audio.play()
        _state.update { it.copy(active = true, playing = true, loading = true, error = null) }
    }

    /** Starts at the sentence in [href] with element [fragment], else that document's first. */
    fun playFrom(href: String, fragment: String?) {
        val index = playlist.clipFor(href, fragment) ?: playlist.clipFor(href) ?: 0
        playFrom(index)
    }

    override fun togglePlay() {
        if (_state.value.playing) pause() else play()
    }

    override fun play() {
        val current = clipIndex
        if (current == null || !loaded) {
            playFrom(current ?: 0)
            return
        }
        wantPlaying = true
        audio.play()
        _state.update { it.copy(active = true, playing = true, error = null) }
    }

    override fun pause() {
        wantPlaying = false
        audio.pause()
        _state.update { it.copy(playing = false, loading = false) }
        saveNow()
    }

    override fun stop() {
        if (!_state.value.active) return
        pause()
        _state.update { it.copy(active = false) }
        page.showSentence(null, _preferences.value.sentence)
        // The next start marks its sentence afresh, even the same one.
        clipIndex = null
    }

    override fun next() {
        val current = clipIndex ?: return playFrom(0)
        if (current < playlist.clips.lastIndex) jumpTo(current + 1)
    }

    override fun previous() {
        val current = clipIndex ?: return playFrom(0)
        jumpTo((current - 1).coerceAtLeast(0))
    }

    /** Next speed in the list, wrapping round — the bar's speed button. */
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
        page.showSentence(currentClip(), sentence)
        scope.launch { updatePreferences { it.copy(sentence = sentence) } }
    }

    override fun setFollowVoice(follow: Boolean) {
        _preferences.update { it.copy(followVoice = follow) }
        if (follow) currentClip()?.let(page.followSentence)
        scope.launch { updatePreferences { it.copy(followVoice = follow) } }
    }

    override fun setKeepScreenOn(on: Boolean) {
        _preferences.update { it.copy(keepScreenOn = on) }
        scope.launch { updatePreferences { it.copy(keepScreenOn = on) } }
    }

    /** Sets the sleep timer; null turns it off. */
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
     * Where the player is: file [audioIndex] at [seconds]. Called by the platform a few times a
     * second while playing, and on any seek.
     */
    override fun onAudioProgress(audioIndex: Int, seconds: Double, playing: Boolean, buffering: Boolean) {
        if (released) return
        lastSeconds = seconds
        val found = playlist.clipAt(audioIndex, seconds)
        val current = clipIndex
        if (found != null && found != current) {
            val chapterEnded = current != null &&
                playlist.clips[found].sectionIndex != playlist.clips[current].sectionIndex
            if (chapterEnded && _state.value.sleep == ReadAlongSleep.EndOfChapter) {
                // The chapter it was set for is over: stop at the start of the next.
                _state.update { it.copy(sleep = null) }
                moveTo(found, follow = true)
                pause()
                return
            }
            moveTo(found, follow = true)
        }
        // The sentence is over and the next one isn't straight after it in the audio: go there.
        val at = clipIndex
        if (at != null && playing && playlist.audioIndexOf(playlist.clips[at]) == audioIndex) {
            val end = playlist.endOf(at)
            if (end != null && seconds >= end - END_SLACK && !playlist.followsOn(at)) {
                if (at < playlist.clips.lastIndex) jumpTo(at + 1) else finish()
                return
            }
        }
        _state.update { it.copy(playing = playing || (wantPlaying && buffering), loading = buffering) }
        refreshTimes()
        if (playing && now() - lastSaveAt >= SAVE_EVERY_MS) saveNow()
    }

    /** The last audio file played to its end. */
    override fun onAudioEnded() {
        finish()
    }

    override fun onAudioError(message: String) {
        wantPlaying = false
        _state.update { it.copy(playing = false, loading = false, error = message) }
    }

    /** Stops the narration for good (the reader is closing). */
    fun release() {
        if (released) return
        // The reader's own scope is being cancelled as it closes (Android clears the ViewModel's
        // scope before onCleared), so the last position is saved outside it.
        clipIndex?.let { index ->
            val position = playlist.positionOf(index, lastSeconds)
            val clip = playlist.clips[index]
            CoroutineScope(SupervisorJob() + Dispatchers.Default).launch { save(position, clip) }
        }
        released = true
        sleepJob?.cancel()
        audio.release()
        page.showSentence(null, _preferences.value.sentence)
    }

    private fun finish() {
        wantPlaying = false
        audio.pause()
        _state.update { it.copy(playing = false, loading = false) }
        saveNow()
    }

    private fun jumpTo(index: Int) {
        val clip = playlist.clips[index]
        moveTo(index, follow = true)
        audio.seek(playlist.audioIndexOf(clip), clip.begin)
        lastSeconds = clip.begin
        if (wantPlaying) audio.play()
        refreshTimes()
    }

    private fun moveTo(index: Int, follow: Boolean) {
        if (clipIndex == index) return
        clipIndex = index
        val clip = playlist.clips[index]
        page.showSentence(clip, _preferences.value.sentence)
        if (follow && _preferences.value.followVoice) page.followSentence(clip)
        _state.update { it.copy(chapter = playlist.sectionLabel(index)) }
    }

    private fun currentClip(): NarrationClip? = clipIndex?.let { playlist.clips.getOrNull(it) }

    private fun refreshTimes() {
        val index = clipIndex ?: return
        val speed = _preferences.value.speed.toDouble().coerceAtLeast(0.1)
        val here = playlist.positionOf(index, lastSeconds)
        val chapterEnd = playlist.lastClipOfSection(index).let { last ->
            playlist.positionOf(last, playlist.endOf(last) ?: playlist.clips[last].begin).seconds
        }
        _state.update {
            it.copy(
                chapterLeftSeconds = ((chapterEnd - here.seconds) / speed).coerceAtLeast(0.0),
                bookLeftSeconds = ((playlist.durationSeconds - here.seconds) / speed).coerceAtLeast(0.0),
                progress = here.fraction.toFloat(),
            )
        }
    }

    private fun saveNow() {
        val index = clipIndex ?: return
        lastSaveAt = now()
        val position = playlist.positionOf(index, lastSeconds)
        val clip = playlist.clips[index]
        scope.launch { save(position, clip) }
    }

    private companion object {
        /** How long before a sentence's end counts as its end (the player reports in steps). */
        const val END_SLACK = 0.05
        const val SAVE_EVERY_MS = 15_000L
    }
}

/** "6 m left", "1 h 5 m left" — the narration bar's times. */
fun readAlongDuration(seconds: Double): String {
    val minutes = ((seconds + 59) / 60).toLong().coerceAtLeast(0)
    return if (minutes >= 60) "${minutes / 60} h ${minutes % 60} m" else "$minutes m"
}

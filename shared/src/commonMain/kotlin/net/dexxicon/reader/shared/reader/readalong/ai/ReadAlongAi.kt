package net.dexxicon.reader.shared.reader.readalong.ai

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import net.dexxicon.reader.shared.reader.xray.XRayModelSpec

/**
 * issue #870 — the listening model on this phone: whisper.cpp (Android's JNI library, the iPhone's
 * framework through Swift). Every call blocks and is made from one background thread; [cancel] may
 * come from any thread and stops a [transcribe].
 */
interface ReadAlongSpeech {
    /** Loads the model at [path]; false when it can't. */
    fun load(path: String): Boolean

    /**
     * What's said in [pcm] (16 kHz mono, -1..1), one word a line as "start_ms\tend_ms\tword"
     * ([HeardWord.parse]); null when it failed or was cancelled. [language] is the book's ("en").
     */
    fun transcribe(pcm: FloatArray, language: String?): String?

    fun cancel()

    fun unload()
}

/** issue #870 — the audiobook's sound, as the listening model hears it: decoded by the platform. */
fun interface ReadAlongPcm {
    /**
     * Track [track]'s sound from [fromSeconds] to [toSeconds], as 16 kHz mono samples; null when it
     * can't be read (the file's gone, the connection dropped).
     */
    suspend fun read(track: Int, fromSeconds: Double, toSeconds: Double): FloatArray?
}

/** issue #870 — one sentence of the book, as Read Along (AI) matches and shades it. */
data class BookSentence(
    val text: String,
    /** Where it is, as the platform's reader marks it (a Readium locator's JSON). */
    val locator: String,
    /** Its file in the book's reading order, and how far through that file it starts (0–1). */
    val spine: Int,
    val progression: Double,
)

/** issue #870 — where the reader's page is, for where Read Along (AI) starts. */
data class AiPagePlace(
    val spine: Int,
    val progression: Double,
    /** The page's locator (its JSON), for the chapter it's in and how far through the book. */
    val locatorJson: String?,
    val totalProgression: Double?,
)

/** issue #870 — one file of the paired audiobook, where it sits in the whole. */
data class AiTrack(val url: String, val startMs: Long, val durationMs: Long)

/** issue #870 — the audiobook Read Along (AI) plays with a book: its files and chapters. */
data class AiAudiobook(
    /** The audiobook's "serverId::bookId": saved timings belong to it. */
    val key: String,
    val tracks: List<AiTrack>,
    val chapters: List<net.dexxicon.reader.core.model.Chapter>,
    val durationMs: Long,
)

/**
 * issue #870 — the listening model and its pieces, set as the app starts: the files by the app's
 * container, the engine by the platform when this build has whisper.cpp for this phone.
 */
object ReadAlongAi {
    /**
     * Whisper base, quantized (q5_1): about 60 MB, multilingual. Pinned to whisper.cpp's model
     * repository at a fixed commit, with its size and SHA-256 (owner, 2026-12-20).
     */
    val WHISPER = XRayModelSpec(
        id = "whisper-base-q5_1",
        fileName = "ggml-base-q5_1.bin",
        url = "https://huggingface.co/ggerganov/whisper.cpp/resolve/5359861c739e955e79d9a303bcbc70fb988958b1/ggml-base-q5_1.bin",
        bytes = 59_707_625L,
        sha256 = "422f1ae452ade6f30a004d7e5c6a43195e4433bc370bf23fac9cc591f01a8898",
    )

    private var source: (() -> ReadAlongSpeech?)? = null
    private var made = false
    private var madeSpeech: ReadAlongSpeech? = null

    /** Android: how to make whisper.cpp, when a book first asks. */
    fun install(source: () -> ReadAlongSpeech?) {
        this.source = source
        made = false
    }

    /** iPhone: Swift hands over whisper.cpp as the app starts. */
    fun setSpeech(speech: ReadAlongSpeech) = install { speech }

    /** Whether this platform has set up an engine at all (cheap; nothing is loaded). Hides the setting until it has. */
    val installed: Boolean get() = source != null

    /**
     * Whether this build has a listening model engine for this phone (part of whether Read Along
     * (AI) is offered). The first ask loads it (a moment): ask off the main thread.
     */
    val available: Boolean get() = speech != null

    /** This phone's whisper.cpp, made the first time a book asks; null when it has none. */
    val speech: ReadAlongSpeech?
        get() {
            if (!made) {
                made = true
                madeSpeech = source?.invoke()
            }
            return madeSpeech
        }
}

/**
 * issue #870 — the two downloaded models take turns: X-Ray's (Qwen, about 1 GB loaded) waits while
 * Read Along (AI) listens, and is freed when it starts, so both are never in memory at once.
 */
object LocalModelTurns {
    private val _readAlong = MutableStateFlow(false)

    /** Read Along (AI) is listening. */
    val readAlong: StateFlow<Boolean> = _readAlong.asStateFlow()

    private val freers = MutableStateFlow<List<suspend () -> Unit>>(emptyList())

    /** X-Ray's model registers how to free itself. */
    fun register(free: suspend () -> Unit) = freers.update { it + free }

    fun unregister(free: suspend () -> Unit) = freers.update { list -> list.filter { it !== free } }

    /** Read Along (AI) starts: X-Ray's model is freed first. */
    suspend fun readAlongStarts() {
        _readAlong.value = true
        freers.value.forEach { runCatching { it() } }
    }

    fun readAlongEnds() {
        _readAlong.value = false
    }

    /** X-Ray waits here before loading its model. */
    suspend fun awaitXRayTurn() {
        readAlong.first { !it }
    }
}

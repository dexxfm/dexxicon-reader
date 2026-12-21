package net.dexxicon.reader.shared.reader.xray

import android.content.Context
import com.google.mlkit.genai.common.DownloadStatus
import com.google.mlkit.genai.common.FeatureStatus
import com.google.mlkit.genai.common.GenAiException
import com.google.mlkit.genai.prompt.Generation
import com.google.mlkit.genai.prompt.GenerativeModel
import com.google.mlkit.genai.prompt.TextPart
import com.google.mlkit.genai.prompt.generateContentRequest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import net.dexxicon.reader.core.common.Logger
import net.dexxicon.reader.shared.reader.lookup.MlKitStart

/**
 * issue #811, part 2 — Gemini Nano, the AI built into some Android phones (AICore), through ML Kit's
 * GenAI Prompt API. [builtIn] says whether this phone has it ready, has it still to download, or
 * hasn't got it.
 *
 * issue #844 — a phone that has Gemini Nano still to download (or downloading) counts as having
 * built-in AI: X-Ray starts ML Kit's own download when it's turned on ([GeminiNanoDownload]), and
 * the phone is never offered the model X-Ray downloads (part 3) instead. AICore keeps the model,
 * not the app.
 */
object GeminiNano {
    private const val TAG = "XRay"

    /** The input limit when the phone doesn't say: what ML Kit documents for Gemini Nano. */
    const val DEFAULT_TOKEN_LIMIT = 4_000

    /** The most an answer can be: Gemini Nano's limit through ML Kit. */
    const val MAX_OUTPUT_TOKENS = 256

    private val lock = Mutex()
    private var ready: GeminiNanoModel? = null

    /** The download under way (or stopped), kept for the run of the app so every book follows the same one. */
    private var coming: GeminiNanoDownload? = null

    /** The download outlives the book that started it: it's the phone's, for every book. */
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /**
     * Gemini Nano as this phone has it. Once ready it's kept for the run of the app; until then
     * each book asks again (a model that finished downloading counts).
     */
    suspend fun builtIn(context: Context): XRayBuiltIn = lock.withLock {
        ready?.let { return@withLock XRayBuiltIn.Ready(it) }
        coming?.takeIf { it.state.value is XRayModelState.Ready }?.let { done ->
            ready = done.model
            coming = null
            return@withLock XRayBuiltIn.Ready(done.model)
        }
        try {
            // ML Kit doesn't start with the app (the manifest stops it, #619): it starts once, here or
            // for translation, whichever comes first (#871).
            MlKitStart.ensure(context)
            val generation = Generation.getClient()
            val status = generation.checkStatus()
            when (GeminiNanoStatus.of(status)) {
                GeminiNanoStatus.READY -> {
                    val model = coming?.model?.also { generation.close() } ?: GeminiNanoModel(generation)
                    model.contextTokens = tokenLimit(model.generation)
                    coming = null
                    ready = model
                    XRayBuiltIn.Ready(model)
                }
                GeminiNanoStatus.COMING -> {
                    Logger.i(TAG, "Gemini Nano is still to be downloaded on this phone (status $status): X-Ray downloads it when turned on")
                    val download = coming?.also { generation.close() }
                        ?: GeminiNanoDownload(GeminiNanoModel(generation), scope).also { coming = it }
                    XRayBuiltIn.Coming(download.model, download)
                }
                GeminiNanoStatus.NONE -> {
                    Logger.i(TAG, "Gemini Nano isn't on this phone (status $status): X-Ray reads without it")
                    generation.close()
                    XRayBuiltIn.None
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            // No AICore at all (most phones), or an AICore too old for this ML Kit.
            Logger.i(TAG, "No Gemini Nano on this phone: ${e.javaClass.simpleName} ${e.message}")
            XRayBuiltIn.None
        }
    }

    /** The phone's input limit for Gemini Nano, or ML Kit's documented one when it doesn't say. */
    internal suspend fun tokenLimit(generation: GenerativeModel): Int =
        runCatching { generation.getTokenLimit() }.getOrNull()?.takeIf { it > 0 } ?: DEFAULT_TOKEN_LIMIT
}

/** issue #844 — ML Kit's FeatureStatus as X-Ray's three answers: pure, so it's tested on its own. */
enum class GeminiNanoStatus {
    /** On the phone: X-Ray reads with it. */
    READY,

    /** Built in, still to be downloaded or downloading: X-Ray downloads it (ML Kit, AICore), never the model of its own. */
    COMING,

    /** Not on this phone: X-Ray offers its own model (6 GB phones and up) or reads the plain way. */
    NONE,
    ;

    companion object {
        fun of(status: Int): GeminiNanoStatus = when (status) {
            FeatureStatus.AVAILABLE -> READY
            FeatureStatus.DOWNLOADABLE, FeatureStatus.DOWNLOADING -> COMING
            else -> NONE
        }
    }
}

/**
 * issue #844 — ML Kit's download of Gemini Nano, as the download pill shows it. [start] asks ML Kit
 * to download (for a phone that's downloading already, the same call follows that download). A
 * download that stops shows the pill's Try again; X-Ray doesn't read until it's done.
 */
internal class GeminiNanoDownload(val model: GeminiNanoModel, private val scope: CoroutineScope) : XRayBuiltInDownload {
    private val _state = MutableStateFlow<XRayModelState>(XRayModelState.Absent)
    override val state: StateFlow<XRayModelState> = _state.asStateFlow()
    private var job: Job? = null

    override fun start() {
        if (_state.value is XRayModelState.Ready || job?.isActive == true) return
        _state.value = GeminiNanoDownloads.starting(_state.value)
        job = scope.launch {
            try {
                model.generation.download().collect { status ->
                    if (status is DownloadStatus.DownloadCompleted) model.contextTokens = GeminiNano.tokenLimit(model.generation)
                    if (status is DownloadStatus.DownloadFailed) {
                        Logger.w(TAG, "Gemini Nano's download stopped: ${status.e.errorCode} ${status.e.message}")
                    }
                    _state.value = GeminiNanoDownloads.next(_state.value, status)
                }
                // The download ended without saying how: the phone says whether it's there.
                val now = _state.value
                if (now !is XRayModelState.Ready && now !is XRayModelState.Failed) {
                    val here = runCatching { model.generation.checkStatus() }.getOrNull() == FeatureStatus.AVAILABLE
                    if (here) model.contextTokens = GeminiNano.tokenLimit(model.generation)
                    _state.value = GeminiNanoDownloads.ended(now, here)
                }
                if (_state.value is XRayModelState.Ready) Logger.i(TAG, "Gemini Nano is downloaded: X-Ray reads with it")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                Logger.w(TAG, "Gemini Nano's download stopped: ${e.javaClass.simpleName} ${e.message}")
                _state.value = GeminiNanoDownloads.failed(_state.value, (e as? GenAiException)?.errorCode)
            }
        }
    }

    override suspend fun awaitReady() {
        state.first { it is XRayModelState.Ready }
    }

    private companion object {
        const val TAG = "XRay"
    }
}

/**
 * issue #844 — ML Kit's download news as the pill's [XRayModelState]: pure, so it's tested on its
 * own. ML Kit says the size when it starts ([DownloadStatus.DownloadStarted]); until then the
 * total is 0 and the pill shows no sizes.
 */
object GeminiNanoDownloads {
    fun starting(now: XRayModelState): XRayModelState = XRayModelState.Downloading(0, totalOf(now))

    fun next(now: XRayModelState, status: DownloadStatus): XRayModelState = when (status) {
        is DownloadStatus.DownloadStarted -> XRayModelState.Downloading(0, status.bytesToDownload.coerceAtLeast(0))
        is DownloadStatus.DownloadProgress -> XRayModelState.Downloading(status.totalBytesDownloaded.coerceAtLeast(0), totalOf(now))
        is DownloadStatus.DownloadCompleted -> XRayModelState.Ready(totalOf(now))
        is DownloadStatus.DownloadFailed -> failed(now, status.e.errorCode)
    }

    /** The download's news ended without Completed or Failed: [here] is whether the phone has the model now. */
    fun ended(now: XRayModelState, here: Boolean): XRayModelState =
        if (here) XRayModelState.Ready(totalOf(now)) else failed(now, null)

    /** Stopped: no space says so; anything else is the connection's Try again. Nothing is kept by the app. */
    fun failed(now: XRayModelState, code: Int?): XRayModelState {
        val problem = if (code == GenAiException.ErrorCode.NOT_ENOUGH_DISK_SPACE) XRayDownloadProblem.SPACE else XRayDownloadProblem.NETWORK
        return XRayModelState.Failed(problem, 0, totalOf(now))
    }

    private fun totalOf(state: XRayModelState): Long = when (state) {
        is XRayModelState.Downloading -> state.total
        is XRayModelState.Failed -> state.total
        is XRayModelState.Checking -> state.total
        is XRayModelState.Ready -> state.bytes
        XRayModelState.Absent, is XRayModelState.Waiting -> 0
    }
}

/**
 * One Gemini Nano: a prompt in, its text out, its errors as [XRayModelError]. [contextTokens] is
 * ML Kit's documented limit until the phone says (#844: once its download is done).
 */
internal class GeminiNanoModel(val generation: GenerativeModel) : XRayModel {
    override val id: String = "nano"
    override var contextTokens: Int = GeminiNano.DEFAULT_TOKEN_LIMIT
    override val maxOutputTokens: Int = GeminiNano.MAX_OUTPUT_TOKENS

    override suspend fun generate(task: XRayTask, instructions: String, prompt: String): String {
        // The instructions go first in the prompt: not every phone's Gemini Nano takes a system prompt.
        val request = generateContentRequest(TextPart("$instructions\n\n$prompt")) {
            temperature = if (task == XRayTask.READ) 0.1f else 0.3f
            topK = 16
            maxOutputTokens = this@GeminiNanoModel.maxOutputTokens
        }
        val response = try {
            generation.generateContent(request)
        } catch (e: CancellationException) {
            throw e
        } catch (e: GenAiException) {
            throw XRayModelException(
                GeminiNanoErrors.error(e.errorCode),
                "Gemini Nano: ${e.errorCode} ${e.message}",
                retryAfterMs = runCatching { e.retryDelay?.toMillis() }.getOrNull(),
                cause = e,
            )
        }
        return response.candidates.firstOrNull()?.text
            ?: throw XRayModelException(XRayModelError.OTHER, "Gemini Nano gave no answer")
    }
}

/** ML Kit's error codes as X-Ray's: pure, so it's tested on its own. */
object GeminiNanoErrors {
    fun error(code: Int): XRayModelError = when (code) {
        GenAiException.ErrorCode.BUSY -> XRayModelError.BUSY
        GenAiException.ErrorCode.PER_APP_BATTERY_USE_QUOTA_EXCEEDED -> XRayModelError.QUOTA
        GenAiException.ErrorCode.BACKGROUND_USE_BLOCKED -> XRayModelError.BACKGROUND
        GenAiException.ErrorCode.REQUEST_TOO_LARGE -> XRayModelError.TOO_LONG
        GenAiException.ErrorCode.NOT_AVAILABLE,
        GenAiException.ErrorCode.NOT_SUPPORTED,
        GenAiException.ErrorCode.NEEDS_SYSTEM_UPDATE,
        GenAiException.ErrorCode.AICORE_INCOMPATIBLE,
        GenAiException.ErrorCode.NOT_ENOUGH_DISK_SPACE,
        -> XRayModelError.UNAVAILABLE
        else -> XRayModelError.OTHER
    }
}

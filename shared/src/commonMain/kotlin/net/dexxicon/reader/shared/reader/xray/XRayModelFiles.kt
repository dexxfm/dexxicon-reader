package net.dexxicon.reader.shared.reader.xray

import io.ktor.client.HttpClient
import io.ktor.client.plugins.ResponseException
import io.ktor.client.request.header
import io.ktor.client.request.prepareGet
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.utils.io.readAvailable
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import net.dexxicon.reader.core.common.Logger
import net.dexxicon.reader.core.network.NO_AUTH_HEADER
import net.dexxicon.reader.core.network.NetworkStatus
import okio.FileSystem
import okio.Path
import okio.Path.Companion.toPath
import okio.SYSTEM
import okio.buffer
import okio.use
import org.kotlincrypto.hash.sha2.SHA256

/** issue #811 — one model file: where it comes from, and what it must be. */
data class XRayModelSpec(
    val id: String,
    val fileName: String,
    val url: String,
    val bytes: Long,
    val sha256: String,
) {
    companion object {
        val QWEN = XRayModelSpec(XRayQwen.ID, XRayQwen.FILE_NAME, XRayQwen.URL, XRayQwen.BYTES, XRayQwen.SHA256)

        /**
         * Debug builds only: the model to download instead of [QWEN], from [XRayModelFiles.TEST_SPEC]
         * in the model's folder ({"url", "bytes", "sha256"}), so the download can be tried against
         * a local server on an emulator or simulator. Null when there's no such file, or it doesn't parse.
         */
        fun testFile(directory: String, fs: FileSystem = FileSystem.SYSTEM): XRayModelSpec? = runCatching {
            val test = fs.read(directory.toPath() / XRayModelFiles.TEST_SPEC) { TEST_JSON.decodeFromString(TestSpec.serializer(), readUtf8()) }
            XRayModelSpec("debug-test", "debug-test.gguf", test.url, test.bytes, test.sha256.lowercase())
        }.getOrNull()

        @Serializable
        private data class TestSpec(val url: String, val bytes: Long, val sha256: String)

        private val TEST_JSON = Json { ignoreUnknownKeys = true }
    }
}

/** issue #811 — the downloaded model, as the download pill and Settings show it. */
sealed interface XRayModelState {
    /** Not on the phone (never downloaded, or removed). */
    data object Absent : XRayModelState

    /** [done] of [total] bytes here; [metered] while on mobile data. */
    data class Downloading(val done: Long, val total: Long, val metered: Boolean = false) : XRayModelState {
        val fraction: Float get() = if (total <= 0) 0f else (done.toFloat() / total).coerceIn(0f, 1f)
    }

    /** Downloaded; its checksum is being worked out ([done] of [total] bytes read). */
    data class Checking(val done: Long, val total: Long) : XRayModelState {
        val fraction: Float get() = if (total <= 0) 0f else (done.toFloat() / total).coerceIn(0f, 1f)
    }

    /** On the phone and checked. */
    data class Ready(val bytes: Long) : XRayModelState

    /** Stopped; [done] bytes are kept, and the next try carries on from there (unless [problem] is [XRayDownloadProblem.DAMAGED]). */
    data class Failed(val problem: XRayDownloadProblem, val done: Long, val total: Long) : XRayModelState

    /**
     * issue #848 — the phone's built-in AI is there but not ready, and the app can't download it
     * (Apple Intelligence still getting ready, or switched off): X-Ray waits, and says [reason].
     */
    data class Waiting(val reason: XRayWaitReason) : XRayModelState
}

/** issue #848 — why X-Ray is waiting for the phone's built-in AI. */
enum class XRayWaitReason {
    /** Its model is still downloading (or the phone hasn't said why): it starts by itself. */
    GETTING_READY,

    /** Switched off in the phone's Settings: the reader turns it on. */
    TURNED_OFF,
}

enum class XRayDownloadProblem {
    /** No connection, or it dropped. */
    NETWORK,

    /** Not enough free space on the phone. */
    SPACE,

    /** The file came down, but isn't the file pinned (size or checksum): it's thrown away. */
    DAMAGED,

    /** The site answered with an error. */
    SERVER,
}

/**
 * issue #811, part 3 — the AI model X-Ray downloads once and uses for every book ([XRayModelSpec]),
 * in a folder that isn't backed up. The download goes on when the book closes (it belongs to the
 * app, not the book), carries on from where it stopped after a dropped connection, and is checked
 * against its pinned size and SHA-256 before it's used. A file that fails the check is deleted.
 *
 * Also keeps the one-time speed test's answer (Android's GPU or processor) beside the model.
 */
class XRayModelFiles(
    private val client: HttpClient,
    directory: String,
    private val io: CoroutineDispatcher,
    private val scope: CoroutineScope,
    private val networkStatus: () -> NetworkStatus = { NetworkStatus.UNMETERED },
    val spec: XRayModelSpec = XRayModelSpec.QWEN,
    private val freeBytes: (String) -> Long? = { null },
    private val fs: FileSystem = FileSystem.SYSTEM,
) {
    private val root = directory.toPath()
    private val file: Path = root / spec.fileName
    private val partial: Path = root / "${spec.fileName}.part"
    private val marker: Path = root / "${spec.id}.json"

    /** The model file, for llama.cpp. */
    val path: String get() = file.toString()

    private val _state = MutableStateFlow<XRayModelState>(XRayModelState.Absent)
    val state: StateFlow<XRayModelState> = _state.asStateFlow()

    private val lock = Mutex()
    private var job: Job? = null
    private var looked = false

    /** Whether the model's on the phone, checked (the file and its mark are there; it isn't read again). */
    suspend fun refresh(): XRayModelState = withContext(io) {
        lock.withLock {
            if (looked && _state.value !is XRayModelState.Absent) return@withLock _state.value
            looked = true
            val ready = checkedBefore()
            if (ready) {
                _state.value = XRayModelState.Ready(spec.bytes)
            } else if (_state.value is XRayModelState.Absent) {
                val have = fs.metadataOrNull(partial)?.size ?: 0L
                if (have > 0) _state.value = XRayModelState.Failed(XRayDownloadProblem.NETWORK, have, spec.bytes)
            }
            removeOthers()
            _state.value
        }
    }

    /** Whether the phone is on mobile data now (the download sheet says so). */
    fun metered(): Boolean = networkStatus() == NetworkStatus.AVAILABLE

    /** Starts the download, or carries it on; nothing when it's here or already coming. */
    fun start() {
        val now = _state.value
        if (now is XRayModelState.Ready || now is XRayModelState.Downloading || now is XRayModelState.Checking) return
        if (job?.isActive == true) return
        // The pill shows the download at once, from where a stopped one got to.
        _state.value = XRayModelState.Downloading((now as? XRayModelState.Failed)?.done ?: 0L, spec.bytes, metered())
        job = scope.launch { download() }
    }

    /** Suspends until the model is here and checked. */
    suspend fun awaitReady() {
        refresh()
        state.first { it is XRayModelState.Ready }
    }

    /** Settings' Remove: the model, a part download, and the speed test's answer. */
    suspend fun remove() = withContext(io) {
        job?.cancel()
        job = null
        lock.withLock {
            runCatching { fs.delete(file) }
            runCatching { fs.delete(partial) }
            runCatching { fs.delete(marker) }
            runCatching { fs.delete(root / SPEED) }
            _state.value = XRayModelState.Absent
        }
    }

    /** The speed test's answer, once made: whether llama.cpp uses the GPU; null before the test. */
    suspend fun savedGpu(): Boolean? = withContext(io) {
        runCatching { fs.read(root / SPEED) { readUtf8().trim() } }.getOrNull()?.let { saved ->
            when (saved) {
                "gpu" -> true
                "cpu" -> false
                else -> null
            }
        }
    }

    suspend fun saveGpu(gpu: Boolean) = withContext(io) {
        runCatching {
            fs.createDirectories(root)
            fs.write(root / SPEED) { writeUtf8(if (gpu) "gpu" else "cpu") }
        }
        Unit
    }

    private suspend fun download() = withContext(io) {
        val metered = networkStatus() == NetworkStatus.AVAILABLE
        try {
            fs.createDirectories(root)
            var have = fs.metadataOrNull(partial)?.size ?: 0L
            if (have > spec.bytes) {
                fs.delete(partial)
                have = 0
            }
            val free = freeBytes(root.toString())
            if (free != null && free < spec.bytes - have + SPARE_BYTES) {
                _state.value = XRayModelState.Failed(XRayDownloadProblem.SPACE, have, spec.bytes)
                return@withContext
            }
            _state.value = XRayModelState.Downloading(have, spec.bytes, metered)
            if (have < spec.bytes) fetch(have, metered)
            check()
        } catch (e: CancellationException) {
            val have = fs.metadataOrNull(partial)?.size ?: 0L
            _state.value = if (have > 0) XRayModelState.Failed(XRayDownloadProblem.NETWORK, have, spec.bytes) else XRayModelState.Absent
            throw e
        } catch (e: Exception) {
            val have = fs.metadataOrNull(partial)?.size ?: 0L
            val problem = problemOf(e)
            Logger.w(TAG, "Model ${spec.id} download stopped at $have bytes: $problem ${e.message}")
            _state.value = XRayModelState.Failed(problem, have, spec.bytes)
        }
    }

    /** Downloads from byte [from] on, adding to the part file; a site that ignores the range starts it again. */
    private suspend fun fetch(from: Long, metered: Boolean) {
        client.prepareGet(spec.url) {
            header(NO_AUTH_HEADER, "1")
            if (from > 0) header(HttpHeaders.Range, "bytes=$from-")
        }.execute { response ->
            val resumed = response.status == HttpStatusCode.PartialContent
            var done = if (resumed) from else 0L
            val channel = response.bodyAsChannel()
            val sink = if (resumed) fs.appendingSink(partial) else fs.sink(partial)
            sink.buffer().use { out ->
                val buffer = ByteArray(BUFFER)
                var shown = done
                while (!channel.isClosedForRead) {
                    val read = channel.readAvailable(buffer, 0, buffer.size)
                    if (read <= 0) continue
                    done += read
                    if (done > spec.bytes) throw DamagedException("larger than ${spec.bytes} bytes")
                    out.write(buffer, 0, read)
                    if (done - shown >= PROGRESS_STEP) {
                        shown = done
                        _state.value = XRayModelState.Downloading(done, spec.bytes, metered)
                    }
                }
            }
            _state.value = XRayModelState.Downloading(done, spec.bytes, metered)
            if (done < spec.bytes) throw kotlinx.io.IOException("The download was cut off at $done bytes.")
        }
    }

    /** Checks the whole file against its size and SHA-256, then puts it in place with its mark. */
    private suspend fun check() {
        val size = fs.metadataOrNull(partial)?.size ?: 0L
        if (size != spec.bytes) throw DamagedException("$size bytes, not ${spec.bytes}")
        _state.value = XRayModelState.Checking(0, size)
        val sum = sha256(partial) { done -> _state.value = XRayModelState.Checking(done, size) }
        if (!sum.equals(spec.sha256, ignoreCase = true)) {
            fs.delete(partial)
            throw DamagedException("checksum $sum")
        }
        lock.withLock {
            fs.atomicMove(partial, file)
            fs.write(marker) { writeUtf8(JSON.encodeToString(Mark.serializer(), Mark(spec.id, spec.bytes, spec.sha256))) }
            _state.value = XRayModelState.Ready(spec.bytes)
        }
        Logger.i(TAG, "Model ${spec.id} is downloaded and checked")
    }

    private suspend fun sha256(path: Path, progress: (Long) -> Unit): String {
        val digest = SHA256()
        val buffer = ByteArray(BUFFER)
        var done = 0L
        var shown = 0L
        fs.source(path).buffer().use { source ->
            while (true) {
                val read = source.read(buffer, 0, buffer.size)
                if (read < 0) break
                digest.update(buffer, 0, read)
                done += read
                if (done - shown >= PROGRESS_STEP) {
                    shown = done
                    progress(done)
                    kotlinx.coroutines.yield()
                }
            }
        }
        return digest.digest().joinToString("") { (it.toInt() and 0xFF).toString(16).padStart(2, '0') }
    }

    /** Whether the file was checked before: its mark matches this spec, and it's the right size. */
    private fun checkedBefore(): Boolean {
        val mark = runCatching { fs.read(marker) { JSON.decodeFromString(Mark.serializer(), readUtf8()) } }.getOrNull() ?: return false
        if (mark.id != spec.id || mark.sha256 != spec.sha256) return false
        return fs.metadataOrNull(file)?.size == spec.bytes
    }

    /** Files left by an earlier model: a new model replaces the old one. */
    private fun removeOthers() {
        val keep = setOf(spec.fileName, "${spec.fileName}.part", "${spec.id}.json", SPEED, LOW_MEMORY_MARK, TEST_SPEC, NO_BUILT_IN_MARK, APPLE_AI_MARK, SUMMARY_ERROR_MARK)
        runCatching {
            fs.list(root).filter { it.name !in keep }.forEach { runCatching { fs.delete(it) } }
        }
    }

    private fun problemOf(e: Exception): XRayDownloadProblem {
        val text = (e.message ?: "") + " " + (e.cause?.message ?: "")
        return when {
            e is DamagedException -> XRayDownloadProblem.DAMAGED
            e is ResponseException -> XRayDownloadProblem.SERVER
            "ENOSPC" in text || "No space" in text || "space left" in text -> XRayDownloadProblem.SPACE
            else -> XRayDownloadProblem.NETWORK
        }
    }

    private class DamagedException(message: String) : Exception(message)

    @Serializable
    private data class Mark(val id: String, val bytes: Long, val sha256: String)

    companion object {
        private const val TAG = "XRay"
        private const val SPEED = "speed-test"

        /** Debug builds: this file in the model's folder lets X-Ray try the model with too little memory. */
        const val LOW_MEMORY_MARK = "allow-low-memory"

        /** Debug builds: a test model to download instead ([XRayModelSpec.testFile]). */
        const val TEST_SPEC = "test-model.json"

        /** Debug builds: this file in the model's folder hides the phone's built-in AI from X-Ray. */
        const val NO_BUILT_IN_MARK = "ignore-built-in-ai"

        /**
         * Debug builds, iPhone (#848): this file in the model's folder holds an Apple Intelligence
         * availability code ([AppleAiStatus]) that X-Ray uses instead of the phone's, checked each time
         * it looks, so a simulator can show the waiting states and then (file removed) the ready one.
         */
        const val APPLE_AI_MARK = "apple-ai-availability"

        /**
         * Debug builds (#852): while this file is in the model's folder, every summary fails with the
         * [XRayModelError] named in it (`EMPTY`: an empty answer), read at each summary, so an
         * emulator can show the card's reasons ([XRayDebugSummaries]).
         */
        const val SUMMARY_ERROR_MARK = "summary-error"
        private const val BUFFER = 256 * 1024
        private const val PROGRESS_STEP = 4L * 1024 * 1024

        /** Room left over after the download, so the phone isn't filled to the last byte. */
        const val SPARE_BYTES = 200L * 1024 * 1024
        private val JSON = Json { ignoreUnknownKeys = true }
    }
}

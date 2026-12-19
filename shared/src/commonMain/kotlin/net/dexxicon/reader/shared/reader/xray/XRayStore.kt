package net.dexxicon.reader.shared.reader.xray

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.okio.decodeFromBufferedSource
import kotlinx.serialization.json.okio.encodeToBufferedSink
import net.dexxicon.reader.core.common.Logger
import okio.FileSystem
import okio.Path.Companion.toPath
import org.kotlincrypto.hash.sha2.SHA256

/**
 * issue #811 — X-Ray's files: one per book ([XRaySaved] as JSON), in a folder of the app's own
 * that isn't backed up (it can be read again), plus a mark once the first-time sheet was answered.
 * Files rather than a database table: one book's results are read and written whole.
 */
@OptIn(ExperimentalSerializationApi::class)
class XRayStore(directory: String, private val io: CoroutineDispatcher = Dispatchers.Default) {
    private val root = directory.toPath()
    private val fs get() = FileSystem.SYSTEM
    private val mutex = Mutex()

    suspend fun load(serverId: String, bookId: String): XRaySaved? = withContext(io) {
        mutex.withLock {
            val path = root / fileName(serverId, bookId)
            try {
                if (!fs.exists(path)) return@withLock null
                fs.read(path) { JSON.decodeFromBufferedSource(XRaySaved.serializer(), this) }
                    .takeIf { it.version == XRaySaved.VERSION }
            } catch (e: Throwable) {
                // Throwable: running out of memory on a huge file loses X-Ray's findings, not the app.
                if (e is kotlinx.coroutines.CancellationException) throw e
                Logger.w(TAG, "Couldn't read X-Ray's file for $bookId: $e")
                null
            }
        }
    }

    suspend fun save(serverId: String, bookId: String, saved: XRaySaved) = withContext(io) {
        mutex.withLock {
            try {
                fs.createDirectories(root)
                val path = root / fileName(serverId, bookId)
                val partial = root / "${fileName(serverId, bookId)}.part"
                // Streamed: one string of a long book's findings ran the app out of memory.
                fs.write(partial) { JSON.encodeToBufferedSink(XRaySaved.serializer(), saved, this) }
                fs.atomicMove(partial, path)
            } catch (e: Throwable) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                Logger.w(TAG, "Couldn't save X-Ray's file for $bookId: $e")
            }
        }
    }

    /** Whether the first-time "Turn on X-Ray?" sheet has been answered with Turn on. */
    suspend fun introSeen(): Boolean = withContext(io) { fs.exists(root / INTRO) }

    suspend fun setIntroSeen() = withContext(io) {
        runCatching {
            fs.createDirectories(root)
            fs.write(root / INTRO) { writeUtf8("1") }
        }
    }

    companion object {
        private const val TAG = "XRay"
        private const val INTRO = "intro-seen"
        private val JSON = Json { ignoreUnknownKeys = true; encodeDefaults = false }

        /** A book's file: its server and id, hashed (an id can hold any character). */
        fun fileName(serverId: String, bookId: String): String {
            val digest = SHA256().let { it.update("$serverId\u0000$bookId".encodeToByteArray()); it.digest() }
            return digest.take(12).joinToString("") { (it.toInt() and 0xFF).toString(16).padStart(2, '0') } + ".json"
        }
    }
}

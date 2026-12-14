package net.dexxicon.reader.core.data.lookup

import io.ktor.client.HttpClient
import io.ktor.client.request.header
import io.ktor.client.request.prepareGet
import io.ktor.client.statement.bodyAsChannel
import io.ktor.utils.io.readAvailable
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.io.IOException
import net.dexxicon.reader.core.network.NO_AUTH_HEADER
import okio.FileSystem
import okio.HashingSink
import okio.Path
import okio.Path.Companion.toPath
import okio.SYSTEM
import okio.blackholeSink
import okio.buffer
import okio.openZip
import okio.use

/** Whether the English dictionary is on the device. */
sealed interface DictionaryState {
    data object Absent : DictionaryState

    /** [fraction] from 0 to 1. */
    data class Downloading(val fraction: Float) : DictionaryState

    /** [bytes] is the room it takes on the device. */
    data class Ready(val bytes: Long) : DictionaryState
}

/** The file the dictionary is downloaded as, fixed so what arrives is what was tested. */
data class DictionaryRelease(val url: String, val bytes: Long, val sha256: String) {
    companion object {
        /** Open English WordNet 2026, from its own project's release page (CC BY 4.0). */
        val WORDNET_2026 = DictionaryRelease(
            url = "https://github.com/globalwordnet/english-wordnet/releases/download/2026-edition/english-wordnet-2026.zip",
            bytes = 9_620_739,
            sha256 = "8a53511788bc8c93192bb4abb27a9a0bc257cebe09bfece2a1f6b364d350fb20",
        )
    }
}

/**
 * issue #619 — the English dictionary on the device: downloaded once, checked against the size
 * and checksum it was tested with, then unpacked and used without internet.
 */
class EnglishDictionary(
    private val client: HttpClient,
    directory: String,
    private val io: CoroutineDispatcher,
    private val release: DictionaryRelease = DictionaryRelease.WORDNET_2026,
    private val fs: FileSystem = FileSystem.SYSTEM,
) {
    private val root = directory.toPath()
    private val folder = root / "english"
    private val mutex = Mutex()
    private val _state = MutableStateFlow<DictionaryState>(DictionaryState.Absent)
    private var checked = false
    private var dictionary: WordNetDictionary? = null

    /** [load] looks for it first; until then this says [DictionaryState.Absent]. */
    val state: StateFlow<DictionaryState> = _state.asStateFlow()

    suspend fun load(): DictionaryState = withContext(io) {
        // Not the lock: a download holds it for as long as it runs.
        if (_state.value !is DictionaryState.Downloading) mutex.withLock { findInstalled() }
        _state.value
    }

    private fun findInstalled() {
        if (checked) return
        checked = true
        if (FILES.all { fs.exists(folder / it) }) ready()
    }

    private fun ready() {
        dictionary = WordNetDictionary(folder, fs)
        _state.value = DictionaryState.Ready(FILES.sumOf { fs.metadataOrNull(folder / it)?.size ?: 0L })
    }

    /** The entries for [word]; empty when it has none, or the dictionary isn't here. */
    suspend fun lookUp(word: String): List<WordEntry> = withContext(io) {
        mutex.withLock {
            findInstalled()
            dictionary?.lookUp(word).orEmpty()
        }
    }

    /** Null once it's ready, or why it isn't. */
    suspend fun download(): LookUpFailure? = withContext(io) {
        mutex.withLock {
            findInstalled()
            if (dictionary != null) return@withLock null
            val zip = root / "english.zip.pending"
            val staging = root / "english.pending"
            _state.value = DictionaryState.Downloading(0f)
            try {
                fs.createDirectories(root)
                fs.deleteRecursively(staging)
                fetch(zip)
                unpack(zip, staging)
                fs.deleteRecursively(folder)
                fs.atomicMove(staging, folder)
                ready()
                null
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                lookUpFailure(e)
            } finally {
                if (dictionary == null) _state.value = DictionaryState.Absent
                runCatching { fs.delete(zip) }
                runCatching { fs.deleteRecursively(staging) }
            }
        }
    }

    suspend fun remove() = withContext(io) {
        mutex.withLock {
            checked = true
            dictionary = null
            _state.value = DictionaryState.Absent
            fs.deleteRecursively(folder)
        }
    }

    private suspend fun fetch(target: Path) {
        client.prepareGet(release.url) {
            header(NO_AUTH_HEADER, "1")
            header("User-Agent", LOOKUP_USER_AGENT)
        }.execute { response ->
            val channel = response.bodyAsChannel()
            var total = 0L
            fs.sink(target).buffer().use { sink ->
                val buffer = ByteArray(64 * 1024)
                while (!channel.isClosedForRead) {
                    val read = channel.readAvailable(buffer, 0, buffer.size)
                    if (read <= 0) continue
                    total += read
                    check(total <= release.bytes) { "The dictionary file is larger than expected." }
                    sink.write(buffer, 0, read)
                    _state.value = DictionaryState.Downloading(total.toFloat() / release.bytes)
                }
            }
            if (total < release.bytes) throw IOException("The dictionary download was cut off.")
        }
        val hash = HashingSink.sha256(blackholeSink())
        fs.source(target).buffer().use { source -> hash.use { source.readAll(it) } }
        check(hash.hash.hex() == release.sha256) { "The dictionary file isn't the one expected." }
    }

    /** Only the files that are read: the release's largest index is for looking up by meaning, which the app doesn't do. */
    private fun unpack(zip: Path, staging: Path) {
        fs.createDirectories(staging)
        val archive = fs.openZip(zip)
        val paths = archive.listRecursively("/".toPath()).toList()
        FILES.forEach { name ->
            val entry = checkNotNull(paths.firstOrNull { it.name == name }) { "The dictionary file has no $name." }
            archive.source(entry).buffer().use { source -> fs.sink(staging / name).buffer().use { it.writeAll(source) } }
        }
    }

    private companion object {
        val FILES = WordNetPart.entries.flatMap { listOf("index.${it.file}", "data.${it.file}", "${it.file}.exc") }
    }
}

/** What the sites asked are told about who's asking: the app's name, and nothing about the reader. */
internal const val LOOKUP_USER_AGENT = "DexxiconReader"

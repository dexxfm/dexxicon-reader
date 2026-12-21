package net.dexxicon.reader.shared.reader.readalong.ai

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import net.dexxicon.reader.core.common.Logger
import okio.FileSystem
import okio.Path
import okio.Path.Companion.toPath
import okio.SYSTEM

/**
 * issue #870 — what Read Along (AI) has matched of one book and its audiobook, so listening again
 * needs no matching: which stretches of the audio are done ([covered], seconds through the whole
 * audiobook, in pairs) and when each matched sentence is read ([times], four numbers a sentence:
 * sentence, file, start and end in milliseconds into the file). Kept on the phone only.
 */
@Serializable
data class SavedTimings(
    val version: Int = VERSION,
    val model: String,
    /** The audiobook's "serverId::bookId" and its files' lengths: another audiobook, or another edition of it, starts afresh. */
    val audiobook: String,
    val trackMs: List<Long>,
    /** How many sentences the book had, and a hash of their words, so a changed book starts afresh. */
    val sentences: Int,
    val textHash: Long,
    val covered: List<Double> = emptyList(),
    val times: List<Long> = emptyList(),
) {
    fun sentenceTimes(): List<SentenceTime> = times.chunked(4).mapNotNull { c ->
        if (c.size < 4) null else SentenceTime(c[0].toInt(), c[1].toInt(), c[2] / 1000.0, c[3] / 1000.0)
    }

    fun coveredRanges(): List<ClosedFloatingPointRange<Double>> = covered.chunked(2).mapNotNull { pair ->
        if (pair.size == 2 && pair[1] > pair[0]) pair[0]..pair[1] else null
    }

    companion object {
        const val VERSION = 1

        fun of(
            model: String,
            audiobook: String,
            trackMs: List<Long>,
            sentences: Int,
            textHash: Long,
            covered: List<ClosedFloatingPointRange<Double>>,
            times: Collection<SentenceTime>,
        ) = SavedTimings(
            model = model,
            audiobook = audiobook,
            trackMs = trackMs,
            sentences = sentences,
            textHash = textHash,
            covered = covered.flatMap { listOf(it.start, it.endInclusive) },
            times = times.sortedBy { it.sentence }.flatMap {
                listOf(it.sentence.toLong(), it.track.toLong(), (it.begin * 1000).toLong(), (it.end * 1000).toLong())
            },
        )
    }
}

/** issue #870 — a book's sentences as the platform found them, kept so a second listen starts at once. */
@Serializable
data class SavedSentences(
    val version: Int = VERSION,
    /** The book's files, so a changed book is read again. */
    val signature: String,
    val text: List<String>,
    val locator: List<String>,
    val spine: List<Int>,
    val progression: List<Double>,
) {
    fun sentences(): List<BookSentence> = text.indices.map { BookSentence(text[it], locator[it], spine[it], progression[it]) }

    companion object {
        const val VERSION = 1

        fun of(signature: String, sentences: List<BookSentence>) = SavedSentences(
            signature = signature,
            text = sentences.map { it.text },
            locator = sentences.map { it.locator },
            spine = sentences.map { it.spine },
            progression = sentences.map { it.progression },
        )
    }
}

/**
 * issue #870 — Read Along (AI)'s files, one folder a book, in a folder that isn't backed up.
 * Removing the listening model leaves them: they don't need it.
 */
class ReadAlongTimingsStore(
    directory: String,
    private val io: CoroutineDispatcher,
    private val fs: FileSystem = FileSystem.SYSTEM,
) {
    private val root = directory.toPath()

    private fun folder(bookKey: String): Path = root / bookKey.map { if (it.isLetterOrDigit() || it == '-' || it == '_') it else '_' }.joinToString("")

    suspend fun timings(bookKey: String): SavedTimings? = withContext(io) {
        read(folder(bookKey) / TIMINGS) { JSON.decodeFromString(SavedTimings.serializer(), it) }
            ?.takeIf { it.version == SavedTimings.VERSION }
    }

    suspend fun saveTimings(bookKey: String, timings: SavedTimings) = withContext(io) {
        write(folder(bookKey) / TIMINGS, JSON.encodeToString(SavedTimings.serializer(), timings))
    }

    /** The audiobook doesn't match the book: nothing is kept. */
    suspend fun forgetTimings(bookKey: String) = withContext(io) {
        runCatching { fs.delete(folder(bookKey) / TIMINGS) }
        Unit
    }

    suspend fun sentences(bookKey: String, signature: String): List<BookSentence>? = withContext(io) {
        read(folder(bookKey) / SENTENCES) { JSON.decodeFromString(SavedSentences.serializer(), it) }
            ?.takeIf { it.version == SavedSentences.VERSION && it.signature == signature }
            ?.sentences()
    }

    suspend fun saveSentences(bookKey: String, signature: String, sentences: List<BookSentence>) = withContext(io) {
        write(folder(bookKey) / SENTENCES, JSON.encodeToString(SavedSentences.serializer(), SavedSentences.of(signature, sentences)))
    }

    private fun <T> read(path: Path, parse: (String) -> T): T? = runCatching {
        if (!fs.exists(path)) return null
        parse(fs.read(path) { readUtf8() })
    }.onFailure { Logger.w(TAG, "Couldn't read $path: ${it.message}") }.getOrNull()

    private fun write(path: Path, text: String) {
        runCatching {
            path.parent?.let(fs::createDirectories)
            val part = path.parent!! / "${path.name}.part"
            fs.write(part) { writeUtf8(text) }
            fs.atomicMove(part, path)
        }.onFailure { Logger.w(TAG, "Couldn't save $path: ${it.message}") }
    }

    private companion object {
        const val TAG = "ReadAlongAi"
        const val TIMINGS = "timings.json"
        const val SENTENCES = "sentences.json"
        val JSON = Json { ignoreUnknownKeys = true }
    }
}

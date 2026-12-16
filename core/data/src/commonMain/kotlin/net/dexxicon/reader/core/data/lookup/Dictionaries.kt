package net.dexxicon.reader.core.data.lookup

import io.ktor.client.HttpClient
import io.ktor.client.request.head
import io.ktor.client.request.header
import io.ktor.client.request.prepareGet
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.HttpHeaders
import io.ktor.http.isSuccess
import io.ktor.utils.io.readAvailable
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.io.IOException
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import net.dexxicon.reader.core.common.currentTimeMillis
import net.dexxicon.reader.core.network.NO_AUTH_HEADER
import okio.FileSystem
import okio.Path
import okio.Path.Companion.toPath
import okio.SYSTEM
import okio.buffer
import okio.openZip
import okio.use

enum class DictionaryKind {
    /** Wiktionary, by reader.dict: downloaded from its site, a language at a time. */
    READER_DICT,

    /** Open English WordNet, the compact English dictionary from 2.4.0. */
    WORDNET,

    /** A StarDict dictionary the reader added from a file. */
    OWN,
}

/** issue #768 — a dictionary on this phone. [language] is the books it's for, a base code ("fr"). */
@Serializable
data class ShelfDictionary(
    val id: String,
    val kind: DictionaryKind,
    val name: String,
    val language: String,
    val bytes: Long,
    val words: Int = 0,
    /** reader.dict's ETag (or date) for the file downloaded, to tell when there's a newer one. */
    val version: String? = null,
    /** The file it was added from, for one of your own. */
    val fileName: String? = null,
)

/** A download under way: [key] is [Dictionaries.readerDictId]'s, or [Dictionaries.WORDNET_ID]. */
data class DictionaryDownload(val key: String, val done: Long, val total: Long) {
    val fraction: Float get() = if (total <= 0) 0f else (done.toFloat() / total).coerceIn(0f, 1f)
}

data class Shelf(
    /** In the reader's order; a book uses the ones for its language, first to last. */
    val dictionaries: List<ShelfDictionary> = emptyList(),
    val downloads: Map<String, DictionaryDownload> = emptyMap(),
    /** reader.dict files with a newer version on its site. */
    val newer: Set<String> = emptySet(),
    /** False until the phone's dictionaries have been looked for. */
    val loaded: Boolean = false,
) {
    fun forLanguage(language: String): List<ShelfDictionary> = dictionaries.filter { it.language == language }
}

/** A dictionary of your own, unpacked and checked, waiting for the reader to say which books it's for. */
data class DictionaryImport(
    val name: String,
    val words: Int,
    val bytes: Long,
    val fileName: String,
    /** A guess from its name and words; StarDict doesn't say. */
    val language: String,
    internal val folder: Path,
)

/** Why a file couldn't be added. */
enum class ImportProblem {
    /** No .ifo, .idx and .dict files among those chosen. */
    NOT_STARDICT,

    /** The files are there, but don't make a whole dictionary. */
    DAMAGED,
}

sealed interface ImportResult {
    data class Ready(val import: DictionaryImport) : ImportResult
    data class Failed(val problem: ImportProblem) : ImportResult
}

/**
 * issue #768 — reader.dict's dictionaries: Wiktionary, turned into StarDict files by the
 * reader.dict project and rebuilt about twice a month. Their files aren't fixed the way WordNet's
 * is, so a download is checked by reading it whole instead of against a checksum.
 */
object ReaderDict {
    const val CREDIT = "From Wiktionary, by reader.dict. Shared under CC BY-SA 4.0."

    fun url(language: String) = "https://www.reader-dict.com/file/$language/dict-$language-$language.zip"

    /** The languages it has, with their files' sizes in December 2026, for "About 41 MB" before asking its site. */
    val SIZES: Map<String, Long> = mapOf(
        "bg" to 2_140_790, "ca" to 4_373_616, "cs" to 4_215_209, "da" to 675_748, "de" to 18_591_219,
        "el" to 13_046_011, "en" to 63_184_946, "eo" to 2_115_618, "es" to 11_179_941, "eu" to 500_390,
        "fi" to 9_548_654, "fr" to 40_670_114, "hu" to 4_941_944, "it" to 7_195_191, "ja" to 8_216_032,
        "ko" to 2_450_014, "la" to 367_333, "lt" to 2_523_689, "mg" to 8_731_828, "nl" to 17_899_747,
        "no" to 1_063_451, "pl" to 9_915_637, "pt" to 7_150_606, "ro" to 6_871_285, "ru" to 45_585_573,
        "sv" to 6_295_609, "th" to 2_118_882, "tr" to 7_429_790, "uk" to 2_676_721, "zh" to 4_126_528,
    )

    fun has(language: String?): Boolean = language != null && language in SIZES

    /** Far more than any of its files: a download growing past this is something else. */
    const val MOST_BYTES = 400L * 1024 * 1024
}

/**
 * issue #768 — the dictionaries on this phone: reader.dict's, WordNet, and the reader's own,
 * each in a folder of its own under [directory], listed in "shelf.json" in the reader's order.
 */
class Dictionaries(
    private val client: HttpClient,
    directory: String,
    private val io: CoroutineDispatcher,
    private val wordNet: EnglishDictionary,
    private val fs: FileSystem = FileSystem.SYSTEM,
    private val now: () -> Long = ::currentTimeMillis,
    private val readerDictUrl: (String) -> String = ReaderDict::url,
) {
    private val root = directory.toPath()
    private val listFile = root / "shelf.json"
    private val mutex = Mutex()
    private val _shelf = MutableStateFlow(Shelf())
    private val opened = HashMap<String, StarDictBook>()
    private var checkedAt = 0L
    private val json = Json { ignoreUnknownKeys = true }

    val shelf: StateFlow<Shelf> = _shelf.asStateFlow()

    @Serializable
    private data class ShelfFile(val dictionaries: List<ShelfDictionary> = emptyList(), val checkedAt: Long = 0, val newer: Set<String> = emptySet())

    /** Reads the list once. WordNet downloaded before 2.4.1 is put on it, so it's kept. */
    suspend fun load(): Shelf = withContext(io) {
        mutex.withLock { loadLocked() }
        _shelf.value
    }

    private suspend fun loadLocked() {
        if (_shelf.value.loaded) return
        val saved = runCatching { json.decodeFromString<ShelfFile>(fs.read(listFile) { readUtf8() }) }.getOrNull()
        checkedAt = saved?.checkedAt ?: 0
        // A dictionary whose folder has gone (or never finished) isn't listed.
        var list = saved?.dictionaries.orEmpty().filter { it.kind == DictionaryKind.WORDNET || fs.exists(folder(it.id) / StarDictFiles.STARTS) }
        val wordNetHere = wordNet.load() is DictionaryState.Ready
        list = if (wordNetHere) {
            if (list.none { it.kind == DictionaryKind.WORDNET }) list + wordNetEntry() else list
        } else {
            list.filterNot { it.kind == DictionaryKind.WORDNET }
        }
        _shelf.update { it.copy(dictionaries = list, newer = saved?.newer.orEmpty().filter { id -> list.any { d -> d.id == id } }.toSet(), loaded = true) }
        if (saved == null || list != saved.dictionaries) save()
    }

    private suspend fun wordNetEntry(): ShelfDictionary {
        val bytes = (wordNet.load() as? DictionaryState.Ready)?.bytes ?: 0L
        return ShelfDictionary(WORDNET_ID, DictionaryKind.WORDNET, WORDNET_NAME, "en", bytes)
    }

    private fun save() {
        val file = ShelfFile(_shelf.value.dictionaries, checkedAt, _shelf.value.newer)
        fs.createDirectories(root)
        val pending = root / "shelf.json.pending"
        fs.write(pending) { writeUtf8(json.encodeToString(ShelfFile.serializer(), file)) }
        fs.atomicMove(pending, listFile)
    }

    /**
     * What every dictionary for [language] says about [word], in the reader's order, leaving
     * out the ones without it.
     */
    suspend fun lookUp(word: String, language: String): List<WordDefinition> = withContext(io) {
        val dictionaries = mutex.withLock {
            loadLocked()
            _shelf.value.forLanguage(language)
        }
        dictionaries.mapNotNull { dictionary ->
            val parts = runCatching { articles(dictionary, word) }.getOrNull() ?: return@mapNotNull null
            if (parts.entries.isEmpty()) return@mapNotNull null
            WordDefinition(
                entries = parts.entries,
                source = DictionarySource.ON_DEVICE,
                pronunciation = parts.pronunciation,
                history = parts.history,
                dictionaryId = dictionary.id,
            )
        }
    }

    private suspend fun articles(dictionary: ShelfDictionary, word: String): ArticleParts? {
        if (dictionary.kind == DictionaryKind.WORDNET) {
            val entries = wordNet.lookUp(word)
            return ArticleParts(null, entries, emptyList())
        }
        val book = mutex.withLock { opened.getOrPut(dictionary.id) { StarDictFiles.open(fs, folder(dictionary.id)) } }
        val found = book.lookUp(word).take(MAX_ARTICLES)
        if (found.isEmpty()) return null
        val readerDictLayout = dictionary.kind == DictionaryKind.READER_DICT || book.info.name.startsWith("reader.dict")
        val parts = found.map { article ->
            val html = article.fields.firstOrNull { it.type == 'h' }
            if (readerDictLayout && html != null) ArticleText.readerDict(article.headword, html.text) else ArticleText.anyDictionary(article.headword, article.fields)
        }
        return ArticleParts(
            pronunciation = parts.firstNotNullOfOrNull { it.pronunciation },
            entries = parts.flatMap { it.entries },
            history = parts.flatMap { it.history }.distinct(),
        )
    }

    // --- Downloads ------------------------------------------------------------------------------

    /** Null once reader.dict's dictionary for [language] is here, or why it isn't. */
    suspend fun download(language: String): LookUpFailure? = withContext(io) {
        val id = readerDictId(language)
        if (id in _shelf.value.downloads) return@withContext null
        val expected = ReaderDict.SIZES[language] ?: return@withContext LookUpFailure.UNAVAILABLE
        _shelf.update { it.copy(downloads = it.downloads + (id to DictionaryDownload(id, 0, expected))) }
        val zip = root / "$id.zip.pending"
        val staging = root / "$id.pending"
        try {
            fs.createDirectories(root)
            fs.deleteRecursively(staging)
            val version = fetch(readerDictUrl(language), zip, id, expected)
            val info = unpackZip(zip, staging) ?: throw IOException("The download has no dictionary in it.")
            install(staging, ShelfDictionary(id, DictionaryKind.READER_DICT, READER_DICT_NAME, language, 0, info.words, version))
            null
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            lookUpFailure(e)
        } finally {
            _shelf.update { it.copy(downloads = it.downloads - id) }
            runCatching { fs.delete(zip) }
            runCatching { fs.deleteRecursively(staging) }
        }
    }

    /** The compact English dictionary: Open English WordNet, as in 2.4.0. */
    suspend fun downloadCompact(): LookUpFailure? = withContext(io) {
        if (WORDNET_ID in _shelf.value.downloads) return@withContext null
        val total = DictionaryRelease.WORDNET_2026.bytes
        _shelf.update { it.copy(downloads = it.downloads + (WORDNET_ID to DictionaryDownload(WORDNET_ID, 0, total))) }
        try {
            val failure = coroutineScope {
                val progress = launch {
                    wordNet.state.collect { state ->
                        if (state !is DictionaryState.Downloading) return@collect
                        val done = DictionaryDownload(WORDNET_ID, (state.fraction * total).toLong(), total)
                        _shelf.update { it.copy(downloads = it.downloads + (WORDNET_ID to done)) }
                    }
                }
                wordNet.download().also { progress.cancel() }
            }
            if (failure == null) {
                val entry = wordNetEntry()
                mutex.withLock {
                    loadLocked()
                    _shelf.update { shelf -> shelf.copy(dictionaries = shelf.dictionaries.filterNot { it.id == WORDNET_ID } + entry) }
                    save()
                }
            }
            failure
        } finally {
            _shelf.update { it.copy(downloads = it.downloads - WORDNET_ID) }
        }
    }

    /** Downloads [url] to [target]; returns the file's version (its ETag or date) for later checks. */
    private suspend fun fetch(url: String, target: Path, key: String, expected: Long): String? {
        var version: String? = null
        client.prepareGet(url) {
            header(NO_AUTH_HEADER, "1")
            header("User-Agent", LOOKUP_USER_AGENT)
        }.execute { response ->
            if (!response.status.isSuccess()) throw ResponseException(response.status.value)
            version = versionOf(response)
            val total = response.headers[HttpHeaders.ContentLength]?.toLongOrNull()?.takeIf { it > 0 } ?: expected
            check(total <= ReaderDict.MOST_BYTES) { "The dictionary file is far larger than expected." }
            val channel = response.bodyAsChannel()
            var done = 0L
            fs.sink(target).buffer().use { sink ->
                val buffer = ByteArray(64 * 1024)
                while (!channel.isClosedForRead) {
                    val read = channel.readAvailable(buffer, 0, buffer.size)
                    if (read <= 0) continue
                    done += read
                    check(done <= ReaderDict.MOST_BYTES) { "The dictionary file is far larger than expected." }
                    sink.write(buffer, 0, read)
                    _shelf.update { it.copy(downloads = it.downloads + (key to DictionaryDownload(key, done, total))) }
                }
            }
            if (response.headers[HttpHeaders.ContentLength] != null && done < total) throw IOException("The dictionary download was cut off.")
        }
        return version
    }

    private fun versionOf(response: HttpResponse): String? =
        response.headers[HttpHeaders.ETag]?.trim('"', ' ') ?: response.headers[HttpHeaders.LastModified]

    /** Takes a StarDict dictionary's files out of [zip] into [staging], under [StarDictFiles]' names. */
    private fun unpackZip(zip: Path, staging: Path): StarDictInfo? {
        fs.createDirectories(staging)
        val archive = fs.openZip(zip)
        val paths = archive.listRecursively("/".toPath()).filter { archive.metadataOrNull(it)?.isRegularFile == true }.toList()
        // The first dictionary in it, when there's more than one.
        val info = paths.firstOrNull { StarDictFiles.role(it.name) == StarDictFiles.INFO } ?: return null
        val stem = info.name.dropLast(4)
        paths.filter { it.parent == info.parent && it.name.startsWith(stem) }.forEach { entry ->
            val role = StarDictFiles.role(entry.name) ?: return@forEach
            archive.source(entry).buffer().use { source -> fs.sink(staging / role).buffer().use { it.writeAll(source) } }
        }
        return StarDictFiles.prepare(fs, staging)
    }

    /** Moves a prepared dictionary from [staging] into its place, replacing an older one under the same id. */
    private suspend fun install(staging: Path, dictionary: ShelfDictionary) {
        val bytes = fs.list(staging).sumOf { fs.metadataOrNull(it)?.size ?: 0L }
        mutex.withLock {
            loadLocked()
            opened.remove(dictionary.id)
            val target = folder(dictionary.id)
            fs.deleteRecursively(target)
            fs.atomicMove(staging, target)
            val entry = dictionary.copy(bytes = bytes)
            _shelf.update { shelf ->
                val at = shelf.dictionaries.indexOfFirst { it.id == entry.id }
                val list = if (at >= 0) {
                    shelf.dictionaries.toMutableList().also { it[at] = entry }
                } else {
                    // A full dictionary goes before the compact one it's bigger than.
                    val wordNetAt = shelf.dictionaries.indexOfFirst { it.kind == DictionaryKind.WORDNET && it.language == entry.language }
                    if (entry.kind == DictionaryKind.READER_DICT && wordNetAt >= 0) {
                        shelf.dictionaries.toMutableList().also { it.add(wordNetAt, entry) }
                    } else {
                        shelf.dictionaries + entry
                    }
                }
                shelf.copy(dictionaries = list, newer = shelf.newer - entry.id)
            }
            save()
        }
    }

    // --- Your own ---------------------------------------------------------------------------------

    /**
     * Unpacks and checks the files the reader chose ([files], already copied somewhere the app
     * can read): a .zip, or a dictionary's .ifo, .idx, .dict (or .dict.dz) and .syn files.
     */
    suspend fun inspect(files: List<Path>, displayName: String): ImportResult = withContext(io) {
        val staging = root / "import-${unique()}.pending"
        try {
            fs.deleteRecursively(staging)
            fs.createDirectories(staging)
            val zip = files.firstOrNull { it.name.lowercase().endsWith(".zip") }
            val info = if (zip != null) {
                unpackZip(zip, staging)
            } else {
                files.forEach { file -> StarDictFiles.role(file.name)?.let { role -> fs.copy(file, staging / role) } }
                if (fs.exists(staging / StarDictFiles.INFO) && fs.exists(staging / StarDictFiles.INDEX)) StarDictFiles.prepare(fs, staging) else null
            }
            if (info == null) {
                fs.deleteRecursively(staging)
                return@withContext ImportResult.Failed(ImportProblem.NOT_STARDICT)
            }
            val bytes = fs.list(staging).sumOf { fs.metadataOrNull(it)?.size ?: 0L }
            val language = LanguageGuess.guess(info.name, displayName, sampleWords(staging))
            ImportResult.Ready(DictionaryImport(info.name, info.words, bytes, displayName, language, staging))
        } catch (e: CancellationException) {
            fs.deleteRecursively(staging)
            throw e
        } catch (e: Exception) {
            fs.deleteRecursively(staging)
            ImportResult.Failed(ImportProblem.DAMAGED)
        }
    }

    /** [inspect] for files named by their paths. */
    suspend fun inspectFiles(files: List<String>, displayName: String): ImportResult = inspect(files.map { it.toPath() }, displayName)

    /** A few hundred of its words, from all through it, for guessing its language. */
    private fun sampleWords(folder: Path): List<String> {
        val info = StarDictInfo.parse(fs.read(folder / StarDictFiles.INFO) { readUtf8() }) ?: return emptyList()
        val words = mutableListOf<String>()
        fs.read(folder / StarDictFiles.INDEX) {
            val tail = (if (info.offsetBits == 64) 8L else 4L) + 4
            var count = 0
            while (!exhausted() && count < SAMPLE_SCAN) {
                val end = indexOf(0)
                if (end < 0) break
                val word = readUtf8(end)
                skip(1 + tail)
                if (count % SAMPLE_EVERY == 0) words += word
                count++
            }
        }
        return words
    }

    suspend fun add(import: DictionaryImport, language: String) = withContext(io) {
        val id = "own-${unique()}"
        install(import.folder, ShelfDictionary(id, DictionaryKind.OWN, import.name, language, import.bytes, import.words, fileName = import.fileName))
    }

    suspend fun discard(import: DictionaryImport) = withContext(io) {
        fs.deleteRecursively(import.folder)
    }

    // --- The list ---------------------------------------------------------------------------------

    suspend fun remove(id: String) = withContext(io) {
        if (id == WORDNET_ID) wordNet.remove()
        mutex.withLock {
            loadLocked()
            opened.remove(id)
            if (id != WORDNET_ID) fs.deleteRecursively(folder(id))
            _shelf.update { shelf -> shelf.copy(dictionaries = shelf.dictionaries.filterNot { it.id == id }, newer = shelf.newer - id) }
            save()
        }
    }

    /** Puts [order], a language's dictionaries in their new order, in place of the old one. */
    suspend fun reorder(language: String, order: List<String>) = withContext(io) {
        mutex.withLock {
            loadLocked()
            _shelf.update { shelf ->
                val mine = order.mapNotNull { id -> shelf.dictionaries.firstOrNull { it.id == id && it.language == language } }
                if (mine.size != shelf.forLanguage(language).size) return@update shelf
                val queue = ArrayDeque(mine)
                shelf.copy(dictionaries = shelf.dictionaries.map { if (it.language == language) queue.removeFirst() else it })
            }
            save()
        }
    }

    /**
     * Asks reader.dict's site whether any of its files here has a newer version: at most once a
     * week, and only its files' dates are asked for, nothing about the reader.
     */
    suspend fun checkForUpdates() = withContext(io) {
        val dictionaries = mutex.withLock {
            loadLocked()
            if (now() - checkedAt < WEEK) return@withContext
            _shelf.value.dictionaries.filter { it.kind == DictionaryKind.READER_DICT && it.version != null }
        }
        if (dictionaries.isEmpty()) return@withContext
        val newer = dictionaries.mapNotNull { dictionary ->
            val response = runCatching {
                client.head(readerDictUrl(dictionary.language)) {
                    header(NO_AUTH_HEADER, "1")
                    header("User-Agent", LOOKUP_USER_AGENT)
                }
            }.getOrNull() ?: return@withContext
            val version = versionOf(response)?.takeIf { response.status.isSuccess() }
            dictionary.id.takeIf { version != null && version != dictionary.version }
        }
        mutex.withLock {
            checkedAt = now()
            _shelf.update { it.copy(newer = it.newer + newer) }
            save()
        }
    }

    private fun folder(id: String): Path = root / id

    /** A name no folder here has yet. */
    private fun unique(): String {
        var name = now().toString()
        var n = 1
        while (fs.exists(root / "own-$name") || fs.exists(root / "import-$name.pending")) name = "${now()}-${n++}"
        return name
    }

    companion object {
        const val WORDNET_ID = "wordnet"
        const val WORDNET_NAME = "Open English WordNet"
        const val READER_DICT_NAME = "reader.dict"
        private const val WEEK = 7L * 24 * 60 * 60 * 1000
        private const val MAX_ARTICLES = 6
        private const val SAMPLE_SCAN = 200_000
        private const val SAMPLE_EVERY = 97

        fun readerDictId(language: String) = "readerdict-$language"
    }
}

/** An answer from a site that wasn't the file. */
internal class ResponseException(val status: Int) : Exception("The site answered $status.")

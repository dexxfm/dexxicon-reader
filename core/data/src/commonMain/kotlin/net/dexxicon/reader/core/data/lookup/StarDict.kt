package net.dexxicon.reader.core.data.lookup

import okio.Buffer
import okio.BufferedSource
import okio.FileHandle
import okio.FileSystem
import okio.Inflater
import okio.InflaterSource
import okio.Path
import okio.buffer
import okio.use

/**
 * issue #768 — a StarDict dictionary's .ifo file: "key=value" lines under a fixed first line.
 * It says what the dictionary is called and how many words it has, but not its language.
 */
data class StarDictInfo(
    val name: String,
    val words: Int,
    val synonyms: Int = 0,
    val idxBytes: Long = 0,
    /** 64 when the .idx file's offsets are eight bytes long. */
    val offsetBits: Int = 32,
    /** One letter a part of every article ("h" is HTML), when every article has the same parts. */
    val types: String? = null,
    val description: String? = null,
    val date: String? = null,
) {
    companion object {
        private const val FIRST_LINE = "StarDict's dict ifo file"

        /** Null when [text] isn't a dictionary's .ifo file. */
        fun parse(text: String): StarDictInfo? {
            val lines = text.removePrefix("﻿").lines()
            if (lines.firstOrNull()?.trim() != FIRST_LINE) return null
            val values = lines.drop(1).mapNotNull { line ->
                val at = line.indexOf('=')
                if (at <= 0) null else line.substring(0, at).trim() to line.substring(at + 1).trim()
            }.toMap()
            val name = values["bookname"]?.takeIf { it.isNotBlank() } ?: return null
            val words = values["wordcount"]?.toIntOrNull()?.takeIf { it >= 0 } ?: return null
            return StarDictInfo(
                name = name,
                words = words,
                synonyms = values["synwordcount"]?.toIntOrNull() ?: 0,
                idxBytes = values["idxfilesize"]?.toLongOrNull() ?: 0,
                offsetBits = if (values["idxoffsetbits"] == "64") 64 else 32,
                types = values["sametypesequence"]?.takeIf { it.isNotBlank() },
                description = values["description"]?.takeIf { it.isNotBlank() },
                date = values["date"]?.takeIf { it.isNotBlank() },
            )
        }
    }
}

/** One part of an article: its type letter and its text. */
data class StarDictField(val type: Char, val text: String)

/** One article found for a word: the spelling it's under, and what it says. */
data class StarDictArticle(val headword: String, val fields: List<StarDictField>)

/**
 * issue #768 — a sorted .idx or .syn file: a word, a zero byte, then [tail] bytes of numbers,
 * again and again. Lines can't be found by halving the file as WordNet's can (the numbers may
 * hold any byte), so where every [EVERY]th record starts is written down once, when the
 * dictionary is added, and a word is found by halving that list and reading on from there.
 */
internal class SortedRecords(private val file: Path, private val tail: Int, private val starts: LongArray, private val fs: FileSystem) {
    /** Every record whose word is [key] when ASCII letters are lowered, in file order. */
    fun find(key: String): List<Pair<String, ByteArray>> {
        if (starts.isEmpty()) return emptyList()
        val wanted = key.encodeToByteArray()
        return fs.openReadOnly(file).use { handle ->
            // The last sampled record before the key; everything from there on is read in order.
            var low = 0
            var high = starts.size - 1
            var from = 0
            while (low <= high) {
                val middle = (low + high) ushr 1
                val word = wordAt(handle, starts[middle])
                if (compareCaseless(word, wanted) < 0) {
                    from = middle
                    low = middle + 1
                } else {
                    high = middle - 1
                }
            }
            val found = mutableListOf<Pair<String, ByteArray>>()
            handle.source(starts[from]).buffer().use { source ->
                while (!source.exhausted()) {
                    val (word, numbers) = readRecord(source) ?: break
                    val order = compareCaseless(word, wanted)
                    if (order > 0) break
                    if (order == 0) found += word.decodeToString() to numbers
                }
            }
            found
        }
    }

    /** The record numbered [index] (from 0), for a .syn file's pointers into the .idx file. */
    fun at(index: Int): Pair<String, ByteArray>? {
        if (index < 0) return null
        val sample = index / EVERY
        if (sample >= starts.size) return null
        return fs.openReadOnly(file).use { handle ->
            handle.source(starts[sample]).buffer().use { source ->
                repeat(index - sample * EVERY) { readRecord(source) ?: return@use null }
                readRecord(source)?.let { (word, numbers) -> word.decodeToString() to numbers }
            }
        }
    }

    private fun wordAt(handle: FileHandle, start: Long): ByteArray =
        handle.source(start).buffer().use { source -> readRecord(source)?.first ?: ByteArray(0) }

    private fun readRecord(source: BufferedSource): Pair<ByteArray, ByteArray>? {
        val end = source.indexOf(0)
        if (end < 0) return null
        val word = source.readByteArray(end)
        source.skip(1)
        if (!source.request(tail.toLong())) return null
        return word to source.readByteArray(tail.toLong())
    }

    companion object {
        const val EVERY = 32

        /**
         * Reads [file] once and returns where every [EVERY]th record starts, and how many there
         * are. Throws when a record is cut off or the words aren't in StarDict's order.
         */
        fun sample(fs: FileSystem, file: Path, tail: Int): Pair<LongArray, Int> {
            val starts = ArrayList<Long>()
            var count = 0
            var position = 0L
            var previous: ByteArray? = null
            fs.source(file).buffer().use { source ->
                while (!source.exhausted()) {
                    val end = source.indexOf(0)
                    check(end >= 0) { "A word in the dictionary's index has no end." }
                    val word = source.readByteArray(end)
                    source.skip(1)
                    check(source.request(tail.toLong())) { "The dictionary's index is cut off." }
                    source.skip(tail.toLong())
                    previous?.let { check(compare(it, word) <= 0) { "The dictionary's index isn't in order." } }
                    previous = word
                    if (count % EVERY == 0) starts += position
                    position += end + 1 + tail
                    count++
                }
            }
            return starts.toLongArray() to count
        }

        /** StarDict's order: ASCII letters as if lower case, then the bytes as they are. */
        fun compare(a: ByteArray, b: ByteArray): Int {
            val caseless = compareCaseless(a, b)
            return if (caseless != 0) caseless else compareBytes(a, b)
        }

        fun compareCaseless(a: ByteArray, b: ByteArray): Int {
            for (i in 0 until minOf(a.size, b.size)) {
                val order = lower(a[i]) - lower(b[i])
                if (order != 0) return order
            }
            return a.size - b.size
        }

        private fun compareBytes(a: ByteArray, b: ByteArray): Int {
            for (i in 0 until minOf(a.size, b.size)) {
                val order = (a[i].toInt() and 0xFF) - (b[i].toInt() and 0xFF)
                if (order != 0) return order
            }
            return a.size - b.size
        }

        private fun lower(b: Byte): Int {
            val c = b.toInt() and 0xFF
            return if (c in 'A'.code..'Z'.code) c + 32 else c
        }

        fun writeStarts(fs: FileSystem, target: Path, starts: LongArray) {
            fs.write(target) { starts.forEach { writeLong(it) } }
        }

        fun readStarts(fs: FileSystem, file: Path): LongArray = fs.read(file) {
            val bytes = readByteArray()
            LongArray(bytes.size / 8) { Buffer().write(bytes, it * 8, 8).readLong() }
        }
    }
}

/** Where the articles are: a plain .dict file, or one packed by dictzip in pieces that can be unpacked one at a time. */
internal interface ArticleData {
    fun read(offset: Long, size: Int): ByteArray
}

internal class PlainArticles(private val file: Path, private val fs: FileSystem) : ArticleData {
    override fun read(offset: Long, size: Int): ByteArray = fs.openReadOnly(file).use { handle ->
        val bytes = ByteArray(size)
        var done = 0
        while (done < size) {
            val read = handle.read(offset + done, bytes, done, size - done)
            if (read <= 0) break
            done += read
        }
        if (done == size) bytes else bytes.copyOf(done)
    }
}

/**
 * A .dict.dz file: gzip, with a table in its header ("RA") of pieces each [pieceSize] bytes
 * long once unpacked, packed one after another so any one can be unpacked on its own.
 */
internal class DictZipArticles private constructor(
    private val file: Path,
    private val fs: FileSystem,
    private val pieceSize: Int,
    private val pieceStarts: LongArray,
    private val pieceLengths: IntArray,
) : ArticleData {
    private val recent = LinkedHashMap<Int, ByteArray>()

    override fun read(offset: Long, size: Int): ByteArray {
        val out = Buffer()
        var at = offset
        val end = offset + size
        while (at < end) {
            val piece = (at / pieceSize).toInt()
            if (piece >= pieceStarts.size) break
            val bytes = piece(piece)
            val from = (at - piece.toLong() * pieceSize).toInt()
            val to = minOf(bytes.size.toLong(), end - piece.toLong() * pieceSize).toInt()
            if (from >= to) break
            out.write(bytes, from, to - from)
            at += to - from
        }
        return out.readByteArray()
    }

    private fun piece(index: Int): ByteArray {
        recent.remove(index)?.let {
            recent[index] = it
            return it
        }
        val packed = fs.openReadOnly(file).use { handle ->
            val bytes = ByteArray(pieceLengths[index])
            var done = 0
            while (done < bytes.size) {
                val read = handle.read(pieceStarts[index] + done, bytes, done, bytes.size - done)
                if (read <= 0) break
                done += read
            }
            bytes
        }
        val unpacked = Buffer()
        // Each piece is raw deflate that may not end its stream, so it's read until it runs out.
        val source = InflaterSource(Buffer().write(packed), Inflater(true))
        try {
            while (unpacked.size < pieceSize) {
                if (source.read(unpacked, pieceSize - unpacked.size) == -1L) break
            }
        } catch (_: okio.EOFException) {
            // The piece's input is used up: what's unpacked is all of it.
        }
        val bytes = unpacked.readByteArray()
        recent[index] = bytes
        if (recent.size > KEPT) recent.remove(recent.keys.first())
        return bytes
    }

    companion object {
        private const val KEPT = 4
        private const val FEXTRA = 4
        private const val FNAME = 8
        private const val FCOMMENT = 16
        private const val FHCRC = 2

        /** Null when [file] is gzip without dictzip's table, which has to be unpacked whole. */
        fun open(fs: FileSystem, file: Path): DictZipArticles? = fs.openReadOnly(file).use { handle ->
            handle.source(0).buffer().use { source ->
                check(source.readByte() == 0x1f.toByte() && source.readByte() == 0x8b.toByte()) { "The dictionary's .dz file isn't gzip." }
                source.skip(1)
                val flags = source.readByte().toInt() and 0xFF
                source.skip(6)
                var position = 10L
                if (flags and FEXTRA == 0) return@use null
                val extraLength = source.readShortLe().toInt() and 0xFFFF
                position += 2 + extraLength
                val extra = Buffer().write(source.readByteArray(extraLength.toLong()))
                var pieceSize = 0
                var lengths = IntArray(0)
                while (extra.size >= 4) {
                    val id1 = extra.readByte()
                    val id2 = extra.readByte()
                    val length = extra.readShortLe().toInt() and 0xFFFF
                    if (id1 == 'R'.code.toByte() && id2 == 'A'.code.toByte()) {
                        extra.skip(2)
                        pieceSize = extra.readShortLe().toInt() and 0xFFFF
                        val count = extra.readShortLe().toInt() and 0xFFFF
                        lengths = IntArray(count) { extra.readShortLe().toInt() and 0xFFFF }
                        extra.skip((length - 6 - count * 2).toLong().coerceAtLeast(0))
                    } else {
                        extra.skip(length.toLong())
                    }
                }
                if (pieceSize == 0 || lengths.isEmpty()) return@use null
                // A file name and a comment may follow, each ending in a zero byte.
                listOf(FNAME, FCOMMENT).filter { flags and it != 0 }.forEach { _ ->
                    val length = source.indexOf(0) + 1
                    source.skip(length)
                    position += length
                }
                if (flags and FHCRC != 0) position += 2
                val starts = LongArray(lengths.size)
                var at = position
                lengths.forEachIndexed { i, length ->
                    starts[i] = at
                    at += length
                }
                DictZipArticles(file, fs, pieceSize, starts, lengths)
            }
        }
    }
}

/**
 * issue #768 — a StarDict dictionary in a folder, as [StarDictFiles] left it: read in place,
 * a few small reads a word.
 */
class StarDictBook internal constructor(
    val info: StarDictInfo,
    private val words: SortedRecords,
    private val synonyms: SortedRecords?,
    private val articles: ArticleData,
) {
    /**
     * Every article under [word] or a form of it the dictionary lists (".syn": "ran" for "run"),
     * the exact spelling first. Upper and lower case are tried both ways, for a word at the start
     * of a sentence.
     */
    fun lookUp(word: String): List<StarDictArticle> {
        val spellings = listOf(word, word.lowercase(), word.replaceFirstChar { it.uppercase() }).distinct()
        val found = LinkedHashMap<Pair<Long, Int>, String>()
        val keys = spellings.map { it.lowercase() }.distinct()
        val direct = keys.flatMap { words.find(it) }.distinct().sortedBy { (headword, _) -> rank(headword, word) }
        direct.forEach { (headword, numbers) -> found.getOrPut(place(numbers)) { headword } }
        synonyms?.let { syn ->
            keys.flatMap { syn.find(it) }.distinct().sortedBy { (form, _) -> rank(form, word) }.forEach { (_, numbers) ->
                val index = Buffer().write(numbers).readInt()
                words.at(index)?.let { (headword, record) -> found.getOrPut(place(record)) { headword } }
            }
        }
        return found.map { (where, headword) -> StarDictArticle(headword, fields(articles.read(where.first, where.second))) }
            .filter { it.fields.isNotEmpty() }
    }

    /** The spelling looked up first, then one that only differs in case. */
    private fun rank(headword: String, word: String): Int = when {
        headword == word -> 0
        headword.equals(word, ignoreCase = true) -> 1
        else -> 2
    }

    private fun place(numbers: ByteArray): Pair<Long, Int> {
        val buffer = Buffer().write(numbers)
        val offset = if (info.offsetBits == 64) buffer.readLong() else buffer.readInt().toLong() and 0xFFFFFFFFL
        return offset to buffer.readInt()
    }

    private fun fields(bytes: ByteArray): List<StarDictField> {
        val data = Buffer().write(bytes)
        val fields = mutableListOf<StarDictField>()
        val types = info.types
        if (types != null) {
            types.forEachIndexed { i, type -> readField(data, type, last = i == types.lastIndex)?.let { fields += it } }
        } else {
            while (!data.exhausted()) {
                val type = data.readByte().toInt().toChar()
                readField(data, type, last = false)?.let { fields += it }
            }
        }
        return fields.filter { it.text.isNotBlank() }
    }

    /** Lower-case types are text ending in a zero byte; upper-case ones are sized binary, left out. */
    private fun readField(data: Buffer, type: Char, last: Boolean): StarDictField? {
        if (data.exhausted()) return null
        return if (type.isLowerCase()) {
            // The last part of a same-type article has no zero byte: it runs to the end.
            val end = data.indexOf(0)
            val text = if (end < 0) data.readUtf8() else data.readUtf8(end).also { data.skip(1) }
            StarDictField(type, text)
        } else {
            val size = if (last) data.size else data.readInt().toLong() and 0xFFFFFFFFL
            data.skip(minOf(size, data.size))
            null
        }
    }
}

/**
 * issue #768 — the files of a StarDict dictionary in a folder of their own, and what's worked
 * out from them once when it's added: [STARTS] and [SYN_STARTS], where to start reading.
 */
object StarDictFiles {
    const val INFO = "dictionary.ifo"
    const val INDEX = "dictionary.idx"
    const val SYNONYMS = "dictionary.syn"
    const val PLAIN = "dictionary.dict"
    const val PACKED = "dictionary.dict.dz"
    const val STARTS = "dictionary.idx.starts"
    const val SYN_STARTS = "dictionary.syn.starts"

    /**
     * Checks a dictionary just put in [folder] under the names above, unpacks its articles if
     * they're plain gzip, and writes down where to start reading. Throws when it isn't whole.
     */
    fun prepare(fs: FileSystem, folder: Path): StarDictInfo {
        val info = checkNotNull(StarDictInfo.parse(fs.read(folder / INFO) { readUtf8() })) { "The dictionary's .ifo file can't be read." }
        if (info.idxBytes > 0) {
            check(fs.metadata(folder / INDEX).size == info.idxBytes) { "The dictionary's index isn't the size its .ifo file says." }
        }
        val tail = (if (info.offsetBits == 64) 8 else 4) + 4
        val (starts, count) = SortedRecords.sample(fs, folder / INDEX, tail)
        check(count == info.words) { "The dictionary's index has $count words, not the ${info.words} its .ifo file says." }
        SortedRecords.writeStarts(fs, folder / STARTS, starts)
        if (fs.exists(folder / SYNONYMS)) {
            val (synStarts, _) = SortedRecords.sample(fs, folder / SYNONYMS, 4)
            SortedRecords.writeStarts(fs, folder / SYN_STARTS, synStarts)
        }
        if (fs.exists(folder / PACKED) && DictZipArticles.open(fs, folder / PACKED) == null) {
            // Plain gzip can't be read a piece at a time, so it's unpacked once.
            fs.write(folder / PLAIN) { fs.source(folder / PACKED).use { packed -> writeAll(okio.GzipSource(packed)) } }
            fs.delete(folder / PACKED)
        }
        check(fs.exists(folder / PLAIN) || fs.exists(folder / PACKED)) { "The dictionary has no .dict file." }
        return info
    }

    /** The dictionary [prepare] made ready in [folder]. */
    fun open(fs: FileSystem, folder: Path): StarDictBook {
        val info = checkNotNull(StarDictInfo.parse(fs.read(folder / INFO) { readUtf8() })) { "The dictionary's .ifo file can't be read." }
        val tail = (if (info.offsetBits == 64) 8 else 4) + 4
        val words = SortedRecords(folder / INDEX, tail, SortedRecords.readStarts(fs, folder / STARTS), fs)
        val synonyms = if (fs.exists(folder / SYNONYMS) && fs.exists(folder / SYN_STARTS)) {
            SortedRecords(folder / SYNONYMS, 4, SortedRecords.readStarts(fs, folder / SYN_STARTS), fs)
        } else {
            null
        }
        val articles = if (fs.exists(folder / PACKED)) {
            checkNotNull(DictZipArticles.open(fs, folder / PACKED)) { "The dictionary's .dz file can't be read." }
        } else {
            PlainArticles(folder / PLAIN, fs)
        }
        return StarDictBook(info, words, synonyms, articles)
    }

    /** What a file is to a StarDict dictionary, by its name; null when it's none of its files. */
    fun role(name: String): String? {
        val lower = name.lowercase()
        return when {
            lower.endsWith(".ifo") -> INFO
            lower.endsWith(".idx") -> INDEX
            lower.endsWith(".syn") -> SYNONYMS
            lower.endsWith(".dict.dz") || lower.endsWith(".dz") -> PACKED
            lower.endsWith(".dict") -> PLAIN
            else -> null
        }
    }
}

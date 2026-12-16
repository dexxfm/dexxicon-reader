package net.dexxicon.reader.core.data.lookup

import okio.FileHandle
import okio.FileSystem
import okio.Path
import okio.use

/**
 * issue #619 — Open English WordNet's files as they're published, read in place. Their index
 * files are sorted, so a word is found by halving the file until its line is reached (about 20
 * short reads), and that line says where in the data file each meaning is. Nothing has to be
 * loaded or built first, and the files stay exactly as their authors released them.
 */
class WordNetDictionary(private val folder: Path, private val fs: FileSystem) {
    private val exceptions = HashMap<WordNetPart, Map<String, List<String>>>()

    /** Every entry for [word], under its own form or the ones it comes from; the one with most meanings first. */
    fun lookUp(word: String): List<WordEntry> {
        if (EnglishForms.isLeftOut(word)) return emptyList()
        val spellings = EnglishForms.spellings(EnglishForms.key(word))
        return WordNetPart.entries
            .flatMap { part -> entries(spellings, part) }
            // This edition has no counts of how often a word is used as what, but the commoner a
            // word is, the more it has come to mean: "saw" is "see" before it's the tool.
            .sortedByDescending { it.meanings.size }
    }

    private fun entries(spellings: List<String>, part: WordNetPart): List<WordEntry> {
        val irregular = exceptions(part)
        val candidates = spellings.flatMap { listOf(it) + EnglishForms.baseForms(it, part, irregular) }.distinct()
        val found = fs.openReadOnly(folder / "index.${part.file}").use { index ->
            candidates.mapNotNull { findLine(index, it) }.mapNotNull(::indexEntry)
        }
        if (found.isEmpty()) return emptyList()
        return fs.openReadOnly(folder / "data.${part.file}").use { data ->
            found.map { wordEntry(it, part, data) }.filter { it.meanings.isNotEmpty() }
        }
    }

    private fun wordEntry(entry: IndexEntry, part: WordNetPart, data: FileHandle): WordEntry {
        val senses = entry.offsets.mapNotNull { parseSense(bytesAt(data, it).decodeToString()) }
        val words = senses.flatMap { it.words }
        // The index is all lower case; the data has "Dante" as it's written.
        val headword = words.firstOrNull { it.equals(entry.lemma, ignoreCase = true) } ?: entry.lemma
        val similar = words
            .filterNot { it.equals(entry.lemma, ignoreCase = true) }
            .distinctBy { it.lowercase() }
            .take(MAX_SIMILAR)
        return WordEntry(
            headword = headword.replace('_', ' '),
            partOfSpeech = part.label,
            meanings = senses.map { it.meaning },
            similar = similar.map { it.replace('_', ' ') },
        )
    }

    /** Irregular forms, "ran run" a line: short files, so each is read whole the first time. */
    private fun exceptions(part: WordNetPart): Map<String, List<String>> = exceptions.getOrPut(part) {
        fs.read(folder / "${part.file}.exc") { generateSequence { readUtf8Line() }.toList() }
            .map { it.trim().split(' ') }
            .filter { it.size >= 2 }
            .groupBy({ it.first() }, { it.drop(1) })
            .mapValues { (_, bases) -> bases.flatten().distinct() }
    }

    internal data class IndexEntry(val lemma: String, val offsets: List<Long>)

    internal data class Sense(val words: List<String>, val meaning: WordMeaning)

    internal companion object {
        private const val MAX_SIMILAR = 8
        private const val CHUNK = 512
        private const val NEWLINE = '\n'.code.toByte()
        private const val SPACE = ' '.code.toByte()
        private val EXAMPLE = Regex("\"([^\"]+)\"")

        /**
         * "lemma pos synsets pointers [pointer…] senses tagged offset…": the number of pointers
         * says where the rest starts.
         */
        fun indexEntry(line: String): IndexEntry? {
            val f = line.trim().split(' ')
            val synsets = f.getOrNull(2)?.toIntOrNull() ?: return null
            val pointers = f.getOrNull(3)?.toIntOrNull() ?: return null
            val offsets = f.drop(4 + pointers + 2).take(synsets).mapNotNull { it.toLongOrNull() }
            return IndexEntry(f[0], offsets)
        }

        /** "offset file type words(hex) word id [word id…] … | definition; "example"; "example"". */
        fun parseSense(line: String): Sense? {
            val f = line.substringBefore(" | ").split(' ')
            val count = f.getOrNull(3)?.toIntOrNull(16) ?: return null
            val words = (0 until count).mapNotNull { f.getOrNull(4 + it * 2) }
                // "(p)" and the like say where an adjective may stand.
                .map { it.substringBefore('(') }
            val gloss = line.substringAfter(" | ", "").trim()
            val quote = gloss.indexOf('"').let { if (it < 0) gloss.length else it }
            val definition = gloss.substring(0, quote).trim().trimEnd(';', ':', ',').trim()
            if (definition.isEmpty()) return null
            val examples = EXAMPLE.findAll(gloss, quote).map { it.groupValues[1].trim() }.filter { it.isNotEmpty() }.toList()
            return Sense(words, WordMeaning(definition, examples))
        }

        /** The line of a sorted file whose first word is [key], or null. */
        fun findLine(file: FileHandle, key: String): String? {
            val wanted = key.encodeToByteArray()
            var low = 0L
            var high = file.size()
            while (low < high) {
                val start = lineStart(file, (low + high) / 2, low)
                val line = bytesAt(file, start)
                val order = compareFirstWord(line, wanted)
                when {
                    order == 0 -> return line.decodeToString()
                    order < 0 -> low = start + line.size + 1
                    else -> high = start
                }
            }
            return null
        }

        private fun lineStart(file: FileHandle, position: Long, floor: Long): Long {
            val buffer = ByteArray(CHUNK)
            var end = position
            while (end > floor) {
                val from = maxOf(floor, end - CHUNK)
                val size = (end - from).toInt()
                var done = 0
                while (done < size) {
                    val read = file.read(from + done, buffer, done, size - done)
                    if (read <= 0) break
                    done += read
                }
                for (i in size - 1 downTo 0) if (buffer[i] == NEWLINE) return from + i + 1
                end = from
            }
            return floor
        }

        /** The line starting at [position], without its line break. */
        private fun bytesAt(file: FileHandle, position: Long): ByteArray {
            var line = ByteArray(0)
            val buffer = ByteArray(CHUNK)
            var at = position
            while (true) {
                val read = file.read(at, buffer, 0, CHUNK)
                if (read <= 0) return line
                val end = (0 until read).firstOrNull { buffer[it] == NEWLINE }
                line += buffer.copyOf(end ?: read)
                if (end != null) return line
                at += read
            }
        }

        /** Byte order, as the files are sorted; the licence at the top starts with spaces, before every word. */
        private fun compareFirstWord(line: ByteArray, key: ByteArray): Int {
            val length = line.indexOf(SPACE).let { if (it < 0) line.size else it }
            for (i in 0 until minOf(length, key.size)) {
                val order = (line[i].toInt() and 0xFF) - (key[i].toInt() and 0xFF)
                if (order != 0) return order
            }
            return length - key.size
        }
    }
}

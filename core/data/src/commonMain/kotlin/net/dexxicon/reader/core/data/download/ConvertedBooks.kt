package net.dexxicon.reader.core.data.download

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import net.dexxicon.reader.core.common.ebook.EbookConverter
import net.dexxicon.reader.core.common.ebook.EbookException
import okio.Buffer
import okio.FileSystem
import okio.Path
import okio.Path.Companion.toPath
import okio.buffer
import okio.use

/**
 * issue #620 — MOBI, AZW3 and FB2 books open as an EPUB made from them. The EPUB is kept next
 * to the book's file (`book.mobi` → `book.mobi.v1-<mark>.epub`), made once, and made again only
 * when [EbookConverter.VERSION] changes or the book's file is replaced (the mark comes from its
 * size, start and end; not its file time, which the reader's cache touches on every open). The
 * original stays as it is: it's what KOReader sync fingerprints and what a re-download replaces.
 */
object ConvertedBooks {
    private val mutex = Mutex()
    private val fs get() = FileSystem.SYSTEM

    /**
     * The EPUB made from the book at [original], made now if it isn't there yet. Throws
     * [EbookException] for a book that can't be converted (copy-protected, damaged, other
     * formats); its `userMessage` is what to show.
     */
    suspend fun epubFor(original: String): String = withContext(Dispatchers.Default) {
        mutex.withLock {
            val source = original.toPath()
            val target = "$original$SUFFIX_START${EbookConverter.VERSION}-${mark(source)}.epub".toPath()
            if (fs.exists(target)) return@withLock target.toString()
            removeOld(source)
            val input = fs.read(source) { readByteArray() }
            val partial = "$target.part".toPath()
            try {
                fs.sink(partial).buffer().use { sink ->
                    EbookConverter.convert(input) { bytes, offset, length -> sink.write(bytes, offset, length) }
                }
                fs.atomicMove(partial, target)
            } finally {
                runCatching { fs.delete(partial) }
            }
            target.toString()
        }
    }

    /** Deletes every EPUB made from [original], of any converter version. */
    fun delete(original: String) {
        runCatching { removeOld(original.toPath()) }
    }

    /** A short mark of the book's file: its size and its first and last [MARK_BYTES], hashed. */
    private fun mark(source: Path): String = fs.openReadOnly(source).use { file ->
        val size = file.size()
        val digest = Buffer().writeLong(size)
        fun copy(from: Long, count: Long) {
            val bytes = ByteArray(count.toInt())
            var done = 0
            while (done < bytes.size) {
                val read = file.read(from + done, bytes, done, bytes.size - done)
                if (read <= 0) break
                done += read
            }
            digest.write(bytes, 0, done)
        }
        copy(0, minOf(size, MARK_BYTES))
        if (size > MARK_BYTES) copy(maxOf(MARK_BYTES, size - MARK_BYTES), minOf(MARK_BYTES, size - MARK_BYTES))
        digest.md5().hex().take(12)
    }

    private fun removeOld(source: Path) {
        val dir = source.parent ?: return
        val prefix = source.name + SUFFIX_START
        fs.listOrNull(dir).orEmpty()
            .filter { it.name.startsWith(prefix) && (it.name.endsWith(".epub") || it.name.endsWith(".epub.part")) }
            .forEach { runCatching { fs.delete(it) } }
    }

    private const val SUFFIX_START = ".v"
    private const val MARK_BYTES = 64L * 1024
}

/** The message to show when a book can't be converted; [error] from [ConvertedBooks.epubFor]. */
fun conversionErrorMessage(error: Throwable): String =
    (error as? EbookException)?.userMessage ?: "Couldn't open this book: ${error.message ?: "unknown error"}"

package net.dexxicon.reader.core.data.pairing

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import net.dexxicon.reader.core.data.canonicalBookFileUrl
import net.dexxicon.reader.core.data.download.DownloadRepository
import net.dexxicon.reader.core.model.BookDetail
import net.dexxicon.reader.core.model.NarrationPlaylist
import net.dexxicon.reader.core.serverapi.epub.MediaOverlays
import okio.FileSystem
import okio.Path
import okio.Path.Companion.toPath
import okio.openZip
import okio.use

/**
 * issue #617 — narration kept inside the book's own EPUB (Storyteller's read-alongs, issue #529),
 * played without the text. Read from the kept copy of the narrated EPUB, as Read along reads it
 * ([MediaOverlays]); the audio player needs files of its own, so each audio file is copied out
 * of the book into [directory]. Only the book last listened to stays there.
 */
class EmbeddedNarration(
    private val downloads: DownloadRepository,
    directory: String,
    private val io: CoroutineDispatcher,
    private val fs: FileSystem = FileSystem.SYSTEM,
) {
    private val root = directory.toPath()

    /** The narration, and a `file://` address for each of its audio files in playing order. */
    class Narration(val playlist: NarrationPlaylist, val urls: List<String>, val audioBytes: Long)

    /** The kept copy of [book]'s narrated EPUB; null when there's none (or only its text is kept). */
    suspend fun bookFile(book: BookDetail): String? {
        val info = book.readAlong?.takeIf { it.embedded } ?: return null
        val serverId = book.summary.serverId
        val bookId = book.summary.id
        val path = downloads.localFile(serverId, bookId) ?: return null
        val source = canonicalBookFileUrl(downloads.get(serverId, bookId)?.sourceUrl)
        return path.takeIf { source == info.href }
    }

    /** [book]'s narration from its kept EPUB; null when it isn't kept, or carries none. */
    suspend fun narration(book: BookDetail): Narration? {
        val file = bookFile(book) ?: return null
        return withContext(io) {
            lock.withLock { read(file.toPath(), root / folderOf(book.summary.serverId, book.summary.id)) }
        }
    }

    private suspend fun read(file: Path, folder: Path): Narration? {
        val zip = runCatching { fs.openZip(file) }.getOrNull() ?: return null
        val text: suspend (String) -> String? = { path ->
            runCatching { zip.read(ZIP_ROOT / path) { readUtf8() } }.getOrNull()
        }
        val playlist = MediaOverlays.playlist(text) { MediaOverlays.contentsLabels(text) } ?: return null
        // Another book's narration goes: only the one being listened to is kept.
        runCatching { fs.listOrNull(root)?.filter { it != folder }?.forEach { fs.deleteRecursively(it) } }
        fs.createDirectories(folder)
        var bytes = 0L
        val urls = playlist.audioHrefs.mapIndexed { i, href ->
            val entry = ZIP_ROOT / href
            val size = zip.metadataOrNull(entry)?.size ?: return null
            bytes += size
            val ext = href.substringAfterLast('/').substringAfterLast('.', "").lowercase()
            val out = folder / (if (ext.isEmpty()) "$i" else "$i.$ext")
            if (fs.metadataOrNull(out)?.size != size) {
                val part = folder / "$i.part"
                zip.source(entry).use { source -> fs.sink(part).use { sink -> copy(source, sink) } }
                fs.atomicMove(part, out)
            }
            "file://$out"
        }
        return Narration(playlist, urls, bytes)
    }

    private fun copy(source: okio.Source, sink: okio.Sink) {
        val buffer = okio.Buffer()
        while (source.read(buffer, BUFFER) != -1L) sink.write(buffer, buffer.size)
    }

    private companion object {
        /** One copy at a time, for the whole app: Android has two of these (its Hilt graph too). */
        val lock = Mutex()
        val ZIP_ROOT = "/".toPath()
        const val BUFFER = 64L * 1024

        fun folderOf(serverId: String, bookId: String): String =
            "$serverId::$bookId".hashCode().toUInt().toString(16)
    }
}

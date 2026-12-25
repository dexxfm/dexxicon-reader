package net.dexxicon.reader.core.reader

import com.github.junrar.Archive
import com.github.junrar.UnrarCallback
import com.github.junrar.io.SeekableReadOnlyByteChannel
import com.github.junrar.rarfile.FileHeader
import com.github.junrar.volume.Volume
import com.github.junrar.volume.VolumeManager
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.File

/**
 * issue #923 — a CBR whose pages are unpacked one at a time, as they're asked for. It used to be
 * unpacked and repacked as a CBZ whole before its first page showed. Listing the pages reads only
 * each one's header.
 *
 * In a solid archive a page can only be unpacked after all those before it. Those are then kept
 * in [unpackedDir] (cleared when the comic closes), so going on, or back, never starts over.
 *
 * junrar reads RAR4 and RAR5 (issue #501). Not for use from two threads at once, except [close].
 */
internal class RarComic(private val source: RarSource, private val unpackedDir: File) : Closeable {
    private val archive = Archive(OneVolume(source), null as UnrarCallback?, null as String?)
    private val headers: List<FileHeader> = archive.fileHeaders
    private val solid = headers.any { it.isSolid }

    /** Where each page is in [headers], by its path in the archive. */
    private val pages: Map<String, Int> = headers.withIndex()
        .filter { (_, header) -> !header.isDirectory && header.path.hasImageExtension() }
        .associate { (index, header) -> header.path to index }

    /** How many of [headers] a solid archive has unpacked so far. */
    private var unpacked = 0

    val paths: Set<String> get() = pages.keys

    init {
        if (archive.isEncrypted || headers.any { it.isEncrypted }) {
            close()
            error("This comic is protected by a password")
        }
    }

    /** The page at [path], as the image file it is, or null when there's no such page. */
    fun page(path: String): ByteArray? {
        val index = pages[path] ?: return null
        if (!solid) return unpack(headers[index])
        val kept = keptPage(index)
        if (index < unpacked) return kept.readBytes()
        unpackedDir.mkdirs()
        while (true) {
            // Counted before it's unpacked: one that fails can't be gone back to, but the rest can be tried.
            val at = unpacked++
            val bytes = if (headers[at].isDirectory) ByteArray(0) else unpack(headers[at])
            if (at == index) return bytes.also(kept::writeBytes)
            if (at in pages.values) keptPage(at).writeBytes(bytes)
        }
    }

    private fun keptPage(index: Int) = File(unpackedDir, "$index")

    private fun unpack(header: FileHeader): ByteArray {
        source.expect(header.fullPackSize)
        val out = ByteArrayOutputStream(header.fullUnpackSize.coerceIn(0L, MAX_BUFFER).toInt())
        archive.extractFile(header, out)
        return out.toByteArray()
    }

    override fun close() {
        // The source first: it lets go of a page still waiting for its bytes.
        runCatching { source.close() }
        runCatching { archive.close() }
        unpackedDir.deleteRecursively()
    }

    private val FileHeader.path: String get() = fileName.replace('\\', '/')
}

/** [source] as junrar takes it: a RAR of one part. */
private class OneVolume(private val source: RarSource) : VolumeManager {
    override fun nextVolume(archive: Archive, lastVolume: Volume?): Volume? =
        if (lastVolume != null) null else object : Volume {
            private val channel = SourceChannel(source)
            override fun getChannel() = channel
            override fun getLength() = source.length
            override fun getArchive() = archive
        }
}

private class SourceChannel(private val source: RarSource) : SeekableReadOnlyByteChannel {
    private var at = 0L
    private val one = ByteArray(1)

    override fun getPosition() = at

    override fun setPosition(pos: Long) {
        at = pos
    }

    override fun read(): Int = if (read(one, 0, 1) < 1) -1 else one[0].toInt() and 0xFF

    override fun read(buffer: ByteArray, off: Int, count: Int): Int =
        source.read(at, buffer, off, count).also { if (it > 0) at += it }

    override fun readFully(buffer: ByteArray, count: Int): Int {
        var done = 0
        while (done < count) {
            val read = read(buffer, done, count - done)
            if (read <= 0) break
            done += read
        }
        return done
    }

    override fun close() = source.close()
}

/** A page's size is the archive's word, so it only sets aside this much up front. */
private const val MAX_BUFFER = 32L * 1024 * 1024

private fun String.hasImageExtension(): Boolean = substringAfterLast('.', "").lowercase() in IMAGE_EXTENSIONS

private val IMAGE_EXTENSIONS = setOf("jpg", "jpeg", "png", "gif", "webp", "bmp", "avif", "jxl")

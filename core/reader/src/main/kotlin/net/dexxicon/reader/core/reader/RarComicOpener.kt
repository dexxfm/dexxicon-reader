package net.dexxicon.reader.core.reader

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import net.dexxicon.reader.core.common.DexxiconDispatcher
import net.dexxicon.reader.core.common.DexxiconError
import net.dexxicon.reader.core.common.Dispatcher
import net.dexxicon.reader.core.common.Outcome
import net.dexxicon.reader.core.network.DexxiconHttpClient
import okhttp3.OkHttpClient
import org.readium.r2.shared.publication.Publication
import org.readium.r2.shared.util.mediatype.MediaType
import java.io.Closeable
import java.io.File
import java.io.RandomAccessFile
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.resume

/**
 * Opens comics that may be a CBR (RAR), which Readium can't read by itself: its archive support is
 * ZIP only. issue #923 — a CBR's pages are read straight from it, one at a time ([RarComic]), and
 * one on a server while it's still downloading ([ArrivingFile]).
 *
 * CB7 (7z) never reaches this class: issue #110 dropped it, so `ContentFormat` doesn't take it for
 * a `COMIC`.
 */
@Singleton
class RarComicOpener @Inject constructor(
    @ApplicationContext private val context: Context,
    @DexxiconHttpClient private val httpClient: OkHttpClient,
    private val streamer: PublicationStreamer,
    private val remoteBookCache: RemoteBookCache,
    @Dispatcher(DexxiconDispatcher.IO) private val io: CoroutineDispatcher,
) {
    /** Where solid archives keep the pages they've unpacked, while open. */
    private val unpackedDir: File by lazy {
        // The whole-comic copies versions before 2.7.2 made of every CBR; nothing cleared them.
        File(context.cacheDir, "comic-cbz").deleteRecursively()
        // And what a comic open when the app was stopped left behind.
        File(context.cacheDir, "comic-pages").apply { deleteRecursively() }
    }

    /** True when [href]/[mediaType] name a RAR-based comic archive. */
    fun looksLikeRar(href: String?, mediaType: String?): Boolean =
        comicSourceLooksLikeRar(href, mediaType)

    /** Opens the comic [file], a CBZ or a CBR, whatever it's called. */
    suspend fun open(file: File): Outcome<Publication> = withContext(io) {
        if (!isRarArchive(file)) return@withContext streamer.open(file, MediaType.CBZ)
        openRar { FileRarSource(file).also(it::add) }
    }

    /**
     * Opens the comic at [url], which goes by the name of a CBR. One already fetched ([sizeBytes]
     * is the server's word for its size) opens from here. Many a ".cbr" is really a ZIP, and is
     * read from the server the way a CBZ is.
     */
    suspend fun open(url: String, sizeBytes: Long?): Outcome<Publication> = withContext(io) {
        remoteBookCache.copyOf(url, EXTENSION, sizeBytes)?.let { return@withContext open(it) }
        var isRar = true
        val arriving = openRar { opened ->
            ArrivingFile(httpClient, url, remoteBookCache.newPart()) { remoteBookCache.keep(url, EXTENSION, it) }
                .also(opened::add)
                .also { isRar = startsAsRar(it) }
                .takeIf { isRar }
        }
        if (arriving is Outcome.Success) return@withContext arriving
        if (!isRar) streamer.open(url, MediaType.CBZ).let { if (it is Outcome.Success) return@withContext it }
        // Neither way worked: the whole file, then.
        val whole = runCatching { remoteBookCache.fetch(url, EXTENSION, sizeBytes) }.getOrNull()
            ?: return@withContext Outcome.Failure(DexxiconError.Network("Couldn't download this comic from the server"))
        open(whole)
    }

    /**
     * The comic in the archive [source] gives (null: not a RAR after all). It adds what it opens to
     * the list, which is closed when the comic can't be opened, or the reader leaves meanwhile —
     * reading a file that's still arriving can take a while.
     */
    private suspend fun openRar(source: (MutableList<Closeable>) -> RarSource?): Outcome<Publication> {
        val opened = CopyOnWriteArrayList<Closeable>()
        val comic = suspendCancellableCoroutine<RarComic?> { continuation ->
            continuation.invokeOnCancellation { opened.forEach { runCatching(it::close) } }
            val comic = runCatching {
                source(opened)?.let { RarComic(it, File(unpackedDir, UUID.randomUUID().toString())) }
            }.getOrNull()
            if (comic == null) opened.forEach { runCatching(it::close) }
            continuation.resume(comic)
        }
        if (comic == null) return Outcome.Failure(DexxiconError.Parse("Couldn't unpack this .cbr comic"))
        return streamer.openRar(comic).also { if (it !is Outcome.Success) comic.close() }
    }

    private fun startsAsRar(source: RarSource): Boolean {
        val head = ByteArray(RAR_SIGNATURE_SIZE)
        var done = 0
        while (done < head.size) {
            val read = source.read(done.toLong(), head, done, head.size - done)
            if (read <= 0) return false
            done += read
        }
        return isRarSignature(head)
    }

    private companion object {
        const val EXTENSION = "cbr"
    }
}

/**
 * Whether a comic to be opened by URL is a RAR archive, judged from the href extension or a
 * media-type hint. Split out so it can be unit-tested without an Android context.
 */
internal fun comicSourceLooksLikeRar(href: String?, mediaType: String?): Boolean {
    val h = href?.substringBefore('?')?.lowercase().orEmpty()
    val m = mediaType?.lowercase().orEmpty()
    return h.endsWith(".cbr") || h.endsWith(".rar") || "rar" in m || "cbr" in m
}

private const val RAR_SIGNATURE_SIZE = 8

/** Whether [file] starts with the RAR signature. */
internal fun isRarArchive(file: File): Boolean {
    if (!file.exists() || file.length() < RAR_SIGNATURE_SIZE) return false
    val head = ByteArray(RAR_SIGNATURE_SIZE)
    RandomAccessFile(file, "r").use { it.readFully(head) }
    return isRarSignature(head)
}

/** RAR4 and RAR5 share the first six bytes, so both are caught ("Rar!\x1A\x07", then 0x00 or 0x01). */
private fun isRarSignature(head: ByteArray): Boolean =
    head[0] == 'R'.code.toByte() && head[1] == 'a'.code.toByte() &&
        head[2] == 'r'.code.toByte() && head[3] == '!'.code.toByte() &&
        head[4] == 0x1A.toByte() && head[5] == 0x07.toByte()

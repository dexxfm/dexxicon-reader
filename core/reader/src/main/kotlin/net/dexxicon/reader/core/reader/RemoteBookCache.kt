package net.dexxicon.reader.core.reader

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import net.dexxicon.reader.core.common.DexxiconDispatcher
import net.dexxicon.reader.core.common.Dispatcher
import net.dexxicon.reader.core.network.DexxiconHttpClient
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.security.MessageDigest
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.abs

/**
 * issue #291 — whole-file copies of books an OPDS catalog serves as open-access downloads.
 * Readium streams a remote EPUB through ranged ZIP reads, which stalled on Project Gutenberg's
 * illustrated EPUBs (~25 MB, served from a CDN after a redirect): each range came back as most of
 * the file, and the page stayed blank. The iOS reader already downloads EPUBs in full for its own
 * reasons (`RemoteFileCache.swift`); this is the Android equivalent, used only for OPDS files.
 * Cached by URL in the app's cache dir, which the OS may clear.
 */
@Singleton
class RemoteBookCache @Inject constructor(
    @ApplicationContext private val context: Context,
    @DexxiconHttpClient private val httpClient: OkHttpClient,
    @Dispatcher(DexxiconDispatcher.IO) private val io: CoroutineDispatcher,
) {
    private val cacheDir: File by lazy { File(context.cacheDir, "remote-books").apply { mkdirs() } }

    /**
     * [url] downloaded in full (or the copy already here), named with [extension]. issue #707 —
     * with the server's [sizeBytes], a copy of another size is a replaced file and is fetched anew.
     */
    suspend fun fetch(url: String, extension: String, sizeBytes: Long? = null): File = withContext(io) {
        val out = File(cacheDir, "${sha1(url)}.$extension")
        if (isCurrentCopy(out.length(), sizeBytes)) {
            out.setLastModified(System.currentTimeMillis())
            return@withContext out
        }
        val tmp = File.createTempFile("book", ".part", cacheDir)
        try {
            httpClient.newCall(Request.Builder().url(url).build()).execute().use { response ->
                check(response.isSuccessful) { "HTTP ${response.code} fetching the book" }
                val body = response.body
                val buffer = ByteArray(64 * 1024)
                tmp.outputStream().use { sink ->
                    body.byteStream().use { source ->
                        while (true) {
                            ensureActive() // the reader was closed: stop downloading
                            val read = source.read(buffer)
                            if (read < 0) break
                            sink.write(buffer, 0, read)
                        }
                    }
                }
            }
            check(tmp.renameTo(out)) { "couldn't cache the book" }
            trim(keep = out)
            out
        } finally {
            tmp.delete()
        }
    }

    /** The copy of [url] already here, if it's still the server's file (see [fetch]). */
    internal fun copyOf(url: String, extension: String, sizeBytes: Long? = null): File? =
        File(cacheDir, "${sha1(url)}.$extension").takeIf { isCurrentCopy(it.length(), sizeBytes) }
            ?.also { it.setLastModified(System.currentTimeMillis()) }

    /** issue #923 — a file for [url] to download into, for [keep] to take once it's all here. */
    internal fun newPart(): File = File.createTempFile("book", ".part", cacheDir)

    /** [part] is all of [url]: the copy [copyOf] gives from now on. */
    internal fun keep(url: String, extension: String, part: File) {
        val out = File(cacheDir, "${sha1(url)}.$extension")
        if (part.renameTo(out)) trim(keep = out) else part.delete()
    }

    /** Keeps the copies read last, within [MAX_CACHE_BYTES]; the one being opened always stays. */
    private fun trim(keep: File) {
        val others = cacheDir.listFiles().orEmpty().filter { it != keep && it.extension != "part" }
        cachedBooksToDrop(others.map { CachedBook(it.name, it.length(), it.lastModified()) }, MAX_CACHE_BYTES - keep.length())
            .forEach { File(cacheDir, it).delete() }
    }

    private fun sha1(value: String): String =
        MessageDigest.getInstance("SHA-1").digest(value.toByteArray()).joinToString("") { "%02x".format(it) }
}

private const val MAX_CACHE_BYTES = 500_000_000L

internal class CachedBook(val name: String, val bytes: Long, val usedAt: Long)

/**
 * Whether a copy of [copyBytes] is the server's file of [serverBytes] (null: the server didn't
 * say). Grimmory counts in whole kilobytes, so a difference of less than one is none.
 */
internal fun isCurrentCopy(copyBytes: Long, serverBytes: Long?): Boolean =
    copyBytes > 0L && (serverBytes == null || serverBytes <= 0L || abs(serverBytes - copyBytes) < 1024L)

/** The names of the [books] that don't fit in [room] bytes, when those used last come first. */
internal fun cachedBooksToDrop(books: List<CachedBook>, room: Long): List<String> {
    var left = room
    return books.sortedByDescending { it.usedAt }.filter { book ->
        left -= book.bytes
        left < 0L
    }.map { it.name }
}

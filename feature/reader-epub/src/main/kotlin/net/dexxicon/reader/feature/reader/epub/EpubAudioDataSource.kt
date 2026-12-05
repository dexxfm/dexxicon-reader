package net.dexxicon.reader.feature.reader.epub

import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import java.io.IOException
import kotlinx.coroutines.runBlocking
import org.readium.r2.shared.publication.Publication
import org.readium.r2.shared.util.Url
import org.readium.r2.shared.util.resource.Resource

/**
 * issue #529 — narration audio kept inside the EPUB (a Storyteller read-along book): ExoPlayer
 * reads it through Readium, from the downloaded file or the server alike, a chunk at a time, so
 * a long chapter's audio never has to be copied out first. Its URLs are [uriFor]'s.
 */
@OptIn(UnstableApi::class)
internal class EpubAudioDataSource(private val publication: Publication) : BaseDataSource(/* isNetwork = */ false) {

    class Factory(private val publication: Publication) : DataSource.Factory {
        override fun createDataSource(): DataSource = EpubAudioDataSource(publication)
    }

    private var uri: Uri? = null
    private var resource: Resource? = null
    private var position = 0L
    private var remaining = 0L

    override fun open(dataSpec: DataSpec): Long {
        uri = dataSpec.uri
        transferInitializing(dataSpec)
        val path = pathOf(dataSpec.uri) ?: throw IOException("Not an EPUB audio file: ${dataSpec.uri}")
        val opened = resourceAt(path) ?: throw IOException("No audio at $path in this book")
        resource = opened
        val length = runBlocking { opened.length() }.getOrNull() ?: throw IOException("Couldn't size $path")
        position = dataSpec.position
        remaining = if (dataSpec.length != C.LENGTH_UNSET.toLong()) dataSpec.length else length - position
        if (remaining < 0) throw IOException("Read past the end of $path")
        transferStarted(dataSpec)
        return remaining
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        if (remaining == 0L) return C.RESULT_END_OF_INPUT
        val want = minOf(length.toLong(), remaining, CHUNK).toInt()
        val bytes = runBlocking { resource!!.read(position until position + want) }.getOrNull()
            ?: throw IOException("Couldn't read the narration audio")
        if (bytes.isEmpty()) return C.RESULT_END_OF_INPUT
        bytes.copyInto(buffer, offset)
        position += bytes.size
        remaining -= bytes.size
        bytesTransferred(bytes.size)
        return bytes.size
    }

    override fun getUri(): Uri? = uri

    override fun close() {
        resource?.close()
        resource = null
        if (uri != null) transferEnded()
        uri = null
    }

    private fun resourceAt(path: String): Resource? =
        (Url.fromDecodedPath(path) ?: Url(path))?.let(publication::get)

    companion object {
        const val SCHEME = "epub-audio"

        /** The player's URL for the audio at [path] (from the EPUB's root, decoded). */
        fun uriFor(path: String): String = Uri.Builder().scheme(SCHEME).authority("book").path(path).build().toString()

        internal fun pathOf(uri: Uri): String? =
            uri.takeIf { it.scheme == SCHEME }?.path?.trimStart('/')?.takeIf { it.isNotEmpty() }

        /** At most this much per read: ExoPlayer asks for small pieces, a remote book answers by range. */
        private const val CHUNK = 256L * 1024
    }
}

package net.dexxicon.reader.core.serverapi.browse

import io.ktor.client.HttpClient
import io.ktor.client.request.prepareGet
import io.ktor.client.request.put
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.ContentType
import io.ktor.http.contentType
import io.ktor.utils.io.ByteReadChannel
import io.ktor.utils.io.readAvailable
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.DeserializationStrategy
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.encoding.CompositeDecoder
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.okio.decodeFromBufferedSource
import net.dexxicon.reader.core.model.NarrationClip
import okio.Buffer
import okio.Source
import okio.Timeout
import okio.buffer

/**
 * issue #495 — BookOrbit's read-along routes (server 3.0+), the ones its own web reader uses:
 *   GET /api/v1/epub/{bookId}/media-overlay?fileId=            → [BookOrbitMediaOverlayPlaylist]
 *   GET /api/v1/epub/{bookId}/media-overlay/file/{path}?fileId= → one audio file (Range requests)
 *   PUT /api/v1/reading-progress                               → the narration position
 *   GET /api/v1/books/files/{fileId}/audioless-epub/download    → the EPUB without its audio
 */
class BookOrbitReadAlongApi(private val client: HttpClient) {
    suspend fun mediaOverlay(url: String): BookOrbitMediaOverlayPlaylist =
        read(url, BookOrbitMediaOverlayPlaylist.serializer())

    /** The same answer's list of files alone, for their sizes: its clips are passed over unread. */
    suspend fun mediaOverlayResources(url: String): List<BookOrbitMediaOverlayResource> =
        read(url, BookOrbitMediaOverlayResources.serializer()).resources

    /**
     * issue #890 — reads the answer as it arrives, never holding all of it: with word-by-word
     * highlighting it's one entry for every word of the book, close to 90 MB for a long novel.
     * Blocks its thread while it waits for the server, so call it on one that may.
     */
    @OptIn(ExperimentalSerializationApi::class)
    private suspend fun <T> read(url: String, answer: DeserializationStrategy<T>): T =
        client.prepareGet(url).execute { response ->
            JSON.decodeFromBufferedSource(answer, ChannelSource(response.bodyAsChannel()).buffer())
        }

    suspend fun saveProgress(url: String, body: BookOrbitProgressWrites) {
        client.put(url) {
            contentType(ContentType.Application.Json)
            setBody(body)
        }
    }

    private companion object {
        /** As the app's client reads every other answer. */
        val JSON = Json { ignoreUnknownKeys = true; isLenient = true; explicitNulls = false }
    }
}

/** An answer still arriving, as the JSON reader takes it. */
private class ChannelSource(private val channel: ByteReadChannel) : Source {
    private val chunk = ByteArray(CHUNK)

    override fun read(sink: Buffer, byteCount: Long): Long {
        if (byteCount == 0L) return 0L
        val most = minOf(byteCount, chunk.size.toLong()).toInt()
        var count = 0
        while (count == 0) count = runBlocking { channel.readAvailable(chunk, 0, most) }
        if (count < 0) return -1L
        sink.write(chunk, 0, count)
        return count.toLong()
    }

    override fun timeout(): Timeout = Timeout.NONE

    // The request that's being read closes the channel.
    override fun close() = Unit

    private companion object {
        const val CHUNK = 8192
    }
}

/** `EpubMediaOverlayPlaylist` (server `packages/types/src/epub.ts`), the fields used here. */
@Serializable
data class BookOrbitMediaOverlayPlaylist(
    val durationSeconds: Double? = null,
    @Serializable(with = NarrationClipsSerializer::class)
    val items: List<NarrationClip> = emptyList(),
    val sections: List<BookOrbitMediaOverlaySection> = emptyList(),
    /** Every file the narration uses: its audio (what "Book only" leaves out) and its SMIL. */
    val resources: List<BookOrbitMediaOverlayResource> = emptyList(),
)

/** [BookOrbitMediaOverlayPlaylist] without its items. */
@Serializable
private class BookOrbitMediaOverlayResources(
    val resources: List<BookOrbitMediaOverlayResource> = emptyList(),
)

@Serializable
data class BookOrbitMediaOverlayResource(
    val href: String,
    val mediaType: String? = null,
    val size: Long? = null,
)

/**
 * The playlist's items straight into clips, one at a time. Each names its text and its audio file
 * in full; the clips share one copy of each name.
 */
internal object NarrationClipsSerializer : KSerializer<List<NarrationClip>> {
    private val item = BookOrbitMediaOverlayItem.serializer()

    override val descriptor: SerialDescriptor = ListSerializer(item).descriptor

    override fun deserialize(decoder: Decoder): List<NarrationClip> {
        val hrefs = HashMap<String, String>()
        val clips = ArrayList<NarrationClip>()
        val list = decoder.beginStructure(descriptor)
        while (true) {
            val index = list.decodeElementIndex(descriptor)
            if (index == CompositeDecoder.DECODE_DONE) break
            val read = list.decodeSerializableElement(descriptor, index, item)
            clips += NarrationClip(
                textHref = hrefs.getOrPut(read.textHref) { read.textHref },
                fragment = read.textFragment,
                audioHref = hrefs.getOrPut(read.audioHref) { read.audioHref },
                begin = read.clipBeginSeconds,
                end = read.clipEndSeconds,
                sectionIndex = read.sectionIndex,
            )
        }
        list.endStructure(descriptor)
        clips.trimToSize()
        return clips
    }

    override fun serialize(encoder: Encoder, value: List<NarrationClip>): Unit =
        throw UnsupportedOperationException("The server's playlist is only read")
}

@Serializable
internal data class BookOrbitMediaOverlayItem(
    val sectionIndex: Int = 0,
    val textHref: String,
    val textFragment: String? = null,
    val audioHref: String,
    val clipBeginSeconds: Double = 0.0,
    val clipEndSeconds: Double? = null,
)

@Serializable
data class BookOrbitMediaOverlaySection(
    val index: Int,
    val href: String,
    val label: String? = null,
    val startSeconds: Double = 0.0,
)

/** `ReadingProgressWriteRequest`: one or more positions to save. */
@Serializable
data class BookOrbitProgressWrites(val writes: List<BookOrbitProgressWrite>)

/** A `kind: "narration"` write moves the file's narration position and leaves its text one. */
@Serializable
data class BookOrbitProgressWrite(
    val fileId: Long,
    val kind: String,
    /** 0–100. */
    val percentage: Double,
    val narration: BookOrbitNarrationPosition? = null,
)

@Serializable
data class BookOrbitNarrationPosition(
    val seconds: Double? = null,
    val fragment: String? = null,
    val sectionIndex: Int? = null,
)

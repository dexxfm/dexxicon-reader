package net.dexxicon.reader.core.data.pairing

import kotlin.math.max
import kotlin.math.roundToLong
import net.dexxicon.reader.core.data.ReadAlongRepository
import net.dexxicon.reader.core.model.Acquisition
import net.dexxicon.reader.core.model.AcquisitionRelation
import net.dexxicon.reader.core.model.AudioTrack
import net.dexxicon.reader.core.model.AudiobookInfo
import net.dexxicon.reader.core.model.BookDetail
import net.dexxicon.reader.core.model.Chapter
import net.dexxicon.reader.core.model.ContentFormat
import net.dexxicon.reader.core.model.FormatCopy
import net.dexxicon.reader.core.model.NarrationPlaylist
import net.dexxicon.reader.core.model.ServerType

/**
 * issue #617 — a read-along book's narration, played without its text in the audio player
 * (decision 4: Listen appears with a read-along too, a paired audiobook first). The player knows
 * it as an audiobook of its own, under the book's id with [SUFFIX], so its place is kept apart
 * from the book's and nothing is sent to the server under that id.
 */
object NarrationAudio {
    private const val SUFFIX = "~narration"

    fun idOf(bookId: String): String = bookId + SUFFIX

    /** The book a narration id belongs to; null for any other id. */
    fun bookIdOf(id: String): String? = if (isNarration(id)) id.removeSuffix(SUFFIX) else null

    fun isNarration(id: String): Boolean = id.endsWith(SUFFIX) && id.length > SUFFIX.length

    /**
     * Whether [book]'s narration can play on its own: an EPUB with a read-along, whose server
     * streams the narration, or whose own file carries it
     * ([net.dexxicon.reader.core.model.ReadAlongInfo.embedded]; it plays from the kept copy).
     */
    fun canListen(book: BookDetail): Boolean =
        book.summary.format == ContentFormat.EPUB && book.readAlong != null
}

/**
 * issue #617 — a book's audiobook kept by the same server under the same book (Storyteller: one
 * book can hold an ebook and an audiobook; issue #755, BookOrbit: a book merged with its
 * audiobook; issue #873, Audiobookshelf: an item holding an audiobook and an ebook). Listed as an
 * audiobook of its own, with the book's id and [SUFFIX], so it pairs with its book like an
 * audiobook on another server would.
 */
object AudiobookHalf {
    private const val SUFFIX = "~audiobook"

    fun idOf(bookId: String): String = bookId + SUFFIX

    /** The book an audiobook half belongs to; null for any other id. */
    fun bookIdOf(id: String): String? = if (isHalf(id)) id.removeSuffix(SUFFIX) else null

    fun isHalf(id: String): Boolean = id.endsWith(SUFFIX) && id.length > SUFFIX.length

    /** The server's own id for [id]: an audiobook half's or another format's book, else [id] itself. */
    fun serverBookId(id: String): String = bookIdOf(id) ?: FormatCopy.wholeId(id)

    /**
     * issue #755 — whether [serverType] keeps an audiobook half's place apart from its book's
     * (BookOrbit: the text's place per file, the audiobook's in its `playback-state`; issue #873,
     * Audiobookshelf: `ebookLocation` and `currentTime` side by side in the item's one record).
     */
    fun syncsPlace(serverType: ServerType?): Boolean =
        serverType == ServerType.BOOKORBIT || serverType == ServerType.AUDIOBOOKSHELF

    /** Whether [a] and [b] (`serverId::bookId` keys) are one server book's book and audiobook. */
    fun sameBook(a: String, b: String): Boolean {
        val (serverA, copyA) = a.split("::", limit = 2).takeIf { it.size == 2 } ?: return false
        val (serverB, copyB) = b.split("::", limit = 2).takeIf { it.size == 2 } ?: return false
        val idA = FormatCopy.wholeId(copyA)
        val idB = FormatCopy.wholeId(copyB)
        return serverA == serverB && (bookIdOf(idA) == idB || bookIdOf(idB) == idA)
    }
}

/**
 * issue #617 — whether [bookId]'s place stays on this device: a book's narration, and an
 * audiobook half, whose server book is the text's — its place goes to the server once, as the
 * book's, never a second time as the audiobook's.
 *
 * issue #755 — except an audiobook half on BookOrbit or Audiobookshelf ([serverType], see
 * [AudiobookHalf.syncsPlace]), which keeps an audiobook's place apart from the text's: it goes
 * there, as the book's, with [AudiobookHalf.serverBookId].
 */
fun keepsPlaceOnDevice(bookId: String, serverType: ServerType?): Boolean =
    NarrationAudio.isNarration(bookId) || (AudiobookHalf.isHalf(bookId) && !AudiobookHalf.syncsPlace(serverType))

/**
 * The narration as an audiobook: its audio files one after another (the player's tracks, in the
 * order narration reaches them), and a chapter where each named section's narration starts.
 * A file runs as far as its last sentence, which is all the playlist says about its length.
 */
fun narrationAudiobook(playlist: NarrationPlaylist, urls: List<String>): AudiobookInfo {
    val files = playlist.audioHrefs
    val ends = DoubleArray(files.size)
    playlist.clips.forEachIndexed { i, clip ->
        val a = playlist.audioIndexOf(clip)
        ends[a] = max(ends[a], playlist.endOf(i) ?: clip.begin)
    }
    val starts = LongArray(files.size)
    var total = 0L
    files.indices.forEach { a ->
        starts[a] = total
        total += (ends[a] * 1000.0).roundToLong()
    }
    val chapters = buildList {
        var last: String? = null
        playlist.clips.forEachIndexed { i, clip ->
            // The same section has the same name.
            if (i > 0 && playlist.clips[i - 1].sectionIndex == clip.sectionIndex) return@forEachIndexed
            val label = playlist.sectionLabel(i)?.trim()?.takeIf { it.isNotEmpty() } ?: return@forEachIndexed
            if (label == last) return@forEachIndexed
            last = label
            add(Chapter(label, starts[playlist.audioIndexOf(clip)] + (clip.begin * 1000.0).roundToLong()))
        }
    }.sortedBy { it.startMs }
    val tracks = if (files.size > 1 && urls.size == files.size) {
        files.indices.map { a ->
            AudioTrack(
                url = urls[a],
                startMs = starts[a],
                durationMs = (ends[a] * 1000.0).roundToLong(),
                fileExtension = files[a].substringAfterLast('/').substringAfterLast('.', "").lowercase().takeIf { it.isNotEmpty() },
            )
        }
    } else emptyList()
    return AudiobookInfo(durationMs = total, chapters = chapters, tracks = tracks)
}

/**
 * issue #617 — [book]'s narration as an audiobook's details, for the player: the same book, with
 * the narration id ([NarrationAudio.idOf]), its audio files and chapters. Null when it has none
 * to play: the server streams none, or (narration inside the EPUB) the narrated EPUB isn't kept.
 */
class NarrationAudiobooks(
    private val readAlong: ReadAlongRepository?,
    private val embedded: EmbeddedNarration? = null,
) {
    /** Whether [book]'s narration is only in its EPUB, and that EPUB isn't kept on the device. */
    suspend fun needsDownload(book: BookDetail): Boolean =
        book.readAlong?.embedded == true && embedded?.bookFile(book) == null

    suspend fun detail(book: BookDetail): BookDetail? {
        if (!NarrationAudio.canListen(book)) return null
        val info = book.readAlong ?: return null
        val serverId = book.summary.serverId
        val bookId = book.summary.id
        val playlist: NarrationPlaylist
        val urls: List<String>
        val audioBytes: Long?
        if (info.embedded) {
            val narration = embedded?.narration(book) ?: return null
            playlist = narration.playlist
            urls = narration.urls
            audioBytes = narration.audioBytes
        } else {
            val server = readAlong ?: return null
            playlist = server.playlist(serverId, bookId, info.fileId) ?: return null
            urls = playlist.audioHrefs.map { server.audioUrl(serverId, bookId, info.fileId, it) ?: return null }
            audioBytes = playlist.audioBytes
        }
        if (urls.isEmpty()) return null
        return book.copy(
            summary = book.summary.copy(id = NarrationAudio.idOf(bookId), format = ContentFormat.AUDIOBOOK),
            acquisitions = listOf(
                Acquisition(
                    href = urls.first(),
                    mediaType = ContentFormat.AUDIOBOOK.name,
                    format = ContentFormat.AUDIOBOOK,
                    relation = AcquisitionRelation.ACQUIRE,
                    sizeBytes = audioBytes,
                ),
            ),
            fileSizeBytes = audioBytes,
            audio = narrationAudiobook(playlist, urls),
            readAlong = null,
        )
    }
}

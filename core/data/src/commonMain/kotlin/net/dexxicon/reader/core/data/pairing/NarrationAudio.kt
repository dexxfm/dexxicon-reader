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
import net.dexxicon.reader.core.model.NarrationPlaylist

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
     * Whether [book]'s narration can play on its own: an EPUB whose server streams its narration.
     * Narration only inside the EPUB ([net.dexxicon.reader.core.model.ReadAlongInfo.embedded])
     * has no stream to play from.
     */
    fun canListen(book: BookDetail): Boolean =
        book.summary.format == ContentFormat.EPUB && book.readAlong?.embedded == false
}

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
 * the server can stream.
 */
class NarrationAudiobooks(private val readAlong: ReadAlongRepository) {
    suspend fun detail(book: BookDetail): BookDetail? {
        if (!NarrationAudio.canListen(book)) return null
        val info = book.readAlong ?: return null
        val serverId = book.summary.serverId
        val bookId = book.summary.id
        val playlist = readAlong.playlist(serverId, bookId, info.fileId) ?: return null
        val urls = playlist.audioHrefs.map { readAlong.audioUrl(serverId, bookId, info.fileId, it) ?: return null }
        if (urls.isEmpty()) return null
        return book.copy(
            summary = book.summary.copy(id = NarrationAudio.idOf(bookId), format = ContentFormat.AUDIOBOOK),
            acquisitions = listOf(
                Acquisition(
                    href = urls.first(),
                    mediaType = ContentFormat.AUDIOBOOK.name,
                    format = ContentFormat.AUDIOBOOK,
                    relation = AcquisitionRelation.ACQUIRE,
                    sizeBytes = playlist.audioBytes,
                ),
            ),
            fileSizeBytes = playlist.audioBytes,
            audio = narrationAudiobook(playlist, urls),
            readAlong = null,
        )
    }
}

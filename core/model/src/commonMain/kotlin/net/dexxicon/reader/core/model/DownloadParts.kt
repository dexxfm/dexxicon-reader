package net.dexxicon.reader.core.model

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** issue #674 — one file of a downloaded audiobook made of several. */
data class DownloadPart(
    /** Where the file is fetched from. */
    val url: String,
    val durationMs: Long,
    /** Lower-case, no dot (`mp3`); null when unknown. */
    val fileExtension: String? = null,
    /** The server's size for the file, when it gave one. */
    val sizeBytes: Long? = null,
) {
    /** The name the file is saved under in the book's folder: `001.mp3`, `002.mp3`, ... */
    fun fileName(index: Int): String =
        "${(index + 1).toString().padStart(3, '0')}.${fileExtension?.takeIf { it.isSafeExtension() } ?: UNKNOWN_AUDIO_EXTENSION}"
}

/** What the name of a part ends in when nobody knows its type. */
const val UNKNOWN_AUDIO_EXTENSION = "audio"

private fun String.isSafeExtension() = length in 1..8 && all { it in 'a'..'z' || it in '0'..'9' }

/** The parts of [AudiobookInfo.tracks] to download, or empty for a book of one file. */
fun AudiobookInfo.downloadParts(): List<DownloadPart> =
    if (tracks.size < 2) emptyList() else tracks.map { DownloadPart(it.url, it.durationMs, it.fileExtension, it.sizeBytes) }

/**
 * The tracks to play a downloaded book from: each part's file in [folder], as a `file://`
 * address, placed end to end by the lengths the server gave.
 */
fun List<DownloadPart>.localTracks(folder: String): List<AudioTrack> {
    var start = 0L
    return mapIndexed { i, part ->
        AudioTrack(
            url = "file://${folder.trimEnd('/')}/${part.fileName(i)}",
            startMs = start,
            durationMs = part.durationMs,
            fileExtension = part.fileExtension,
            sizeBytes = part.sizeBytes,
        ).also { start += part.durationMs }
    }
}

/**
 * The whole book's size for its download progress. The server's sizes when it gave them all;
 * otherwise worked out from the files measured so far ([measured], by index), at their bytes
 * per second, over the whole book's length. Null until something is known.
 */
fun List<DownloadPart>.estimatedTotalBytes(measured: Map<Int, Long>): Long? {
    if (isEmpty()) return null
    val sizes = mapIndexed { i, part -> measured[i] ?: part.sizeBytes }
    if (sizes.all { it != null }) return sizes.sumOf { it!! }
    var knownBytes = 0L
    var knownMs = 0L
    forEachIndexed { i, part ->
        val size = sizes[i] ?: return@forEachIndexed
        knownBytes += size
        knownMs += part.durationMs
    }
    if (knownBytes == 0L || knownMs <= 0L) return null
    val totalMs = sumOf { it.durationMs }
    return maxOf(knownBytes, (knownBytes.toDouble() * totalMs / knownMs).toLong())
}

/** How [Download.parts] and [Download.chapters] are kept in the downloads table. */
object DownloadPartsCodec {
    private val json = Json { ignoreUnknownKeys = true; explicitNulls = false }

    @Serializable
    private data class Stored(val parts: List<StoredPart> = emptyList(), val chapters: List<StoredChapter> = emptyList())

    @Serializable
    private data class StoredPart(val url: String, val durationMs: Long, val ext: String? = null, val size: Long? = null)

    @Serializable
    private data class StoredChapter(val title: String, val startMs: Long)

    /** Null for a download of one file. */
    fun encode(parts: List<DownloadPart>, chapters: List<Chapter>): String? =
        if (parts.isEmpty()) {
            null
        } else {
            json.encodeToString(
                Stored.serializer(),
                Stored(
                    parts = parts.map { StoredPart(it.url, it.durationMs, it.fileExtension, it.sizeBytes) },
                    chapters = chapters.map { StoredChapter(it.title, it.startMs) },
                ),
            )
        }

    /** Empty lists for null or unreadable text. */
    fun decode(text: String?): Pair<List<DownloadPart>, List<Chapter>> {
        val stored = text?.let { runCatching { json.decodeFromString(Stored.serializer(), it) }.getOrNull() }
            ?: return emptyList<DownloadPart>() to emptyList()
        return stored.parts.map { DownloadPart(it.url, it.durationMs, it.ext, it.size) } to
            stored.chapters.map { Chapter(it.title, it.startMs) }
    }
}

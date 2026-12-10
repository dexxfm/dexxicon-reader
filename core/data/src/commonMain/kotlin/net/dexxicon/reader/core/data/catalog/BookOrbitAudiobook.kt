package net.dexxicon.reader.core.data.catalog

import net.dexxicon.reader.core.model.AudioTrack
import net.dexxicon.reader.core.model.AudiobookInfo
import net.dexxicon.reader.core.model.Chapter
import net.dexxicon.reader.core.serverapi.browse.BookOrbitAudiobookManifest
import net.dexxicon.reader.core.serverapi.browse.BookOrbitFile

/**
 * issue #640 — a BookOrbit audiobook made of several files, as its 2.10+ manifest lays it out:
 * one asset per file, played in `sequence` order, each streamed from its own `content` route.
 * The result feeds the same multi-file path as Audiobookshelf, Storyteller and WebDAV
 * ([AudiobookInfo.tracks]); positions and chapters run across the whole book.
 *
 * Null when the book has one file (it plays as the book's acquisition, as before), or when a
 * file's length is unknown both in the manifest and in the book's file list: without every
 * length the app can't tell where a file starts, so such a book keeps playing its first file
 * only, as before.
 */
internal fun bookOrbitMultiFileAudio(
    resolve: (String) -> String,
    bookId: String,
    manifest: BookOrbitAudiobookManifest,
    files: List<BookOrbitFile>,
    metadataChapters: List<Chapter>,
): AudiobookInfo? {
    val assets = manifest.orderedAssets
    if (assets.size < 2) return null
    val fileById = files.associateBy { it.id }
    val lengths = assets.map { asset ->
        asset.durationMs?.takeIf { it > 0 }
            ?: asset.fileId?.let { fileById[it] }?.durationSeconds?.takeIf { it > 0 }?.times(1000L)
            ?: return null
    }
    var elapsed = 0L
    val tracks = assets.mapIndexed { i, asset ->
        val file = asset.fileId?.let { fileById[it] }
        AudioTrack(
            url = resolve("/api/v1/audiobooks/$bookId/assets/${asset.assetId}/content"),
            startMs = elapsed,
            durationMs = lengths[i],
            fileExtension = (asset.format ?: file?.format ?: file?.filename?.substringAfterLast('.', ""))
                ?.lowercase()?.takeIf { it.isNotBlank() },
        ).also { elapsed += lengths[i] }
    }
    val manifestChapters = manifest.chapters.sortedBy { it.startMs }.mapIndexed { i, c ->
        Chapter(c.title?.takeIf { it.isNotBlank() } ?: "Chapter ${i + 1}", c.startMs.coerceAtLeast(0L))
    }
    // A book with no chapters of its own: the files are the chapters, named as Audiobookshelf does.
    val fileChapters = tracks.mapIndexed { i, track ->
        val name = assets[i].fileId?.let { fileById[it] }?.filename
            ?.substringAfterLast('/')?.substringBeforeLast('.')?.takeIf { it.isNotBlank() }
        Chapter(name ?: "Part ${i + 1}", track.startMs)
    }
    return AudiobookInfo(
        durationMs = elapsed,
        chapters = manifestChapters.ifEmpty { metadataChapters }.ifEmpty { fileChapters },
        tracks = tracks,
    )
}

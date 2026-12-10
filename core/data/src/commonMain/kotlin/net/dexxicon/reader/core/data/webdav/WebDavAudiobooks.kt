package net.dexxicon.reader.core.data.webdav

import net.dexxicon.reader.core.model.AudioTrack
import net.dexxicon.reader.core.model.AudiobookInfo
import net.dexxicon.reader.core.model.Chapter
import net.dexxicon.reader.core.serverapi.webdav.WebDavEntry

/**
 * issue #642 — audiobooks in a WebDAV folder: which audio files make one book, and how a book's
 * files play end to end.
 *
 * **The folder rule.** A folder is one audiobook, its files played in order, when:
 *  - it isn't a library's own top folder (the folder ticked under Libraries, or the whole address
 *    when none is ticked) — loose audio files there are each a book of their own; and
 *  - it holds two or more audio files directly that aren't M4B.
 *
 * Otherwise each audio file is a book of its own. An M4B file is always a whole book, even beside
 * others. Folders inside an audiobook's folder are looked at on their own, by the same rule.
 *
 * The files play in natural name order (`2` before `10`), unless every one has a track number
 * in its tags and no two share one (disc, then track).
 */
object WebDavAudiobooks {

    private val MEDIA_TYPES = mapOf(
        "mp3" to "audio/mpeg",
        "m4b" to "audio/mp4",
        "m4a" to "audio/mp4",
        "flac" to "audio/flac",
    )

    fun isAudio(fileName: String): Boolean = extension(fileName) in MEDIA_TYPES

    /** M4B files are whole books: never grouped with others. */
    fun isWholeBook(fileName: String): Boolean = extension(fileName) == "m4b"

    fun mediaType(fileName: String): String = MEDIA_TYPES[extension(fileName)] ?: "application/octet-stream"

    fun extension(fileName: String): String = fileName.substringAfterLast('.', "").lowercase()

    /**
     * The files of the audiobook a folder holding [entries] is, in name order; empty when the
     * folder isn't one (see the rule above). [isLibraryTop]: the folder is a library's own.
     */
    fun bookParts(entries: List<WebDavEntry>, isLibraryTop: Boolean): List<WebDavEntry> {
        if (isLibraryTop) return emptyList()
        val parts = entries.filter { !it.isFolder && !WebDavFormats.isHidden(it.name) && isAudio(it.name) && !isWholeBook(it.name) }
        return if (parts.size >= 2) parts.sortedWith(compareBy(NaturalOrder) { it.name }) else emptyList()
    }

    /** A folder's own cover picture: `cover`, `folder` or `front`, else its only picture. */
    fun coverImage(entries: List<WebDavEntry>): WebDavEntry? {
        val images = entries.filter { !it.isFolder && !WebDavFormats.isHidden(it.name) && BookFileReader.imageExtension(it.name) != null }
        return images.firstOrNull { it.name.substringBeforeLast('.').lowercase() in COVER_NAMES } ?: images.singleOrNull()
    }

    private val COVER_NAMES = setOf("cover", "folder", "front")

    /** One file of a book, as read: where it is, how long it is, what it's called, its chapters. */
    data class Part(
        val url: String,
        val fileName: String,
        val durationMs: Long,
        val title: String? = null,
        val chapters: List<Chapter> = emptyList(),
        val track: Int? = null,
        val disc: Int? = null,
    )

    /** [parts] in the order they play: by disc and track when every file has its own, else by name. */
    fun playOrder(parts: List<Part>): List<Part> {
        val byName = parts.sortedWith(compareBy(NaturalOrder) { it.fileName })
        val numbered = parts.all { it.track != null } &&
            parts.map { (it.disc ?: 1) to it.track }.toSet().size == parts.size
        return if (numbered) byName.sortedWith(compareBy<Part> { it.disc ?: 1 }.thenBy { it.track }) else byName
    }

    /**
     * The book [parts] make, in that order. One file plays alone with its own chapters. Several
     * play end to end: a file with chapters of its own keeps them, moved to where it starts; a
     * file without is one chapter, named by its title tag where each file has a different one,
     * else by its file name.
     */
    fun info(parts: List<Part>): AudiobookInfo {
        if (parts.size == 1) {
            val only = parts.single()
            return AudiobookInfo(durationMs = only.durationMs, chapters = named(only.chapters))
        }
        val titles = parts.map { it.title?.trim()?.takeIf { t -> t.isNotEmpty() } }
        val titlesTell = titles.none { it == null } && titles.toSet().size == parts.size
        var start = 0L
        val tracks = mutableListOf<AudioTrack>()
        val chapters = mutableListOf<Chapter>()
        parts.forEachIndexed { i, part ->
            tracks += AudioTrack(part.url, start, part.durationMs, extension(part.fileName).takeIf { it.isNotEmpty() })
            if (part.chapters.isNotEmpty()) {
                chapters += part.chapters.filter { it.startMs < part.durationMs || part.durationMs <= 0 }
                    .map { it.copy(startMs = start + it.startMs) }
            } else {
                chapters += Chapter(if (titlesTell) titles[i]!! else WebDavFormats.titleFromFileName(part.fileName), start)
            }
            start += part.durationMs
        }
        return AudiobookInfo(durationMs = start, chapters = named(chapters), tracks = tracks)
    }

    /** Chapters without a title get "Chapter n". */
    private fun named(chapters: List<Chapter>): List<Chapter> =
        chapters.mapIndexed { i, c -> if (c.title.isBlank()) c.copy(title = "Chapter ${i + 1}") else c }
}

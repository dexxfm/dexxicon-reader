package net.dexxicon.reader.core.data.webdav

import net.dexxicon.reader.core.model.AudioTrack
import net.dexxicon.reader.core.model.AudiobookInfo
import net.dexxicon.reader.core.model.Chapter
import net.dexxicon.reader.core.serverapi.webdav.WebDavEntry
import net.dexxicon.reader.core.serverapi.webdav.WebDavPaths

/** issue #642 — whether this platform's player plays OGG and Opus files (Android yes, iOS no). */
internal expect val platformPlaysOgg: Boolean

/**
 * issue #642 — audiobooks in a WebDAV folder: which audio files make one book, and how a book's
 * files play end to end.
 *
 * **The folder rule.** A folder is one audiobook, its files played in order, when:
 *  1. it isn't a library's own top folder (the folder ticked under Libraries, or the whole
 *     address when none is ticked) — loose audio files there are each a book of their own;
 *  2. it holds two or more audio files that aren't M4B, directly or in its disc and part
 *     folders ([discNumber]: `CD1`, `Disc Two`, `Part 3`, `Pt. 4 - Title`…), which are joined in
 *     their number order; and
 *  3. the files' album tags agree ([albumsAgree]): once their details have been read, files with
 *     two different album names are each a book of their own. A file without an album tag, or
 *     whose details haven't been read yet, doesn't count against it.
 *
 * Otherwise each audio file is a book of its own. An M4B file is always a whole book, even beside
 * others. Folders inside an audiobook's folder that aren't disc folders are looked at on their
 * own, by the same rule.
 *
 * The files play in disc folder order, then natural name order (`2` before `10`), unless every
 * one has a track number in its tags and no two share one (disc, then track).
 */
object WebDavAudiobooks {

    private val MEDIA_TYPES = mapOf(
        "mp3" to "audio/mpeg",
        "m4b" to "audio/mp4",
        "m4a" to "audio/mp4",
        "flac" to "audio/flac",
    )

    /** issue #642 — listed only where the player plays them: Android, not iPhone or iPad. */
    private val OGG_TYPES = mapOf(
        "ogg" to "audio/ogg",
        "oga" to "audio/ogg",
        "opus" to "audio/ogg",
    )

    fun isAudio(fileName: String, playsOgg: Boolean = platformPlaysOgg): Boolean =
        extension(fileName).let { it in MEDIA_TYPES || (playsOgg && it in OGG_TYPES) }

    /** M4B files are whole books: never grouped with others. */
    fun isWholeBook(fileName: String): Boolean = extension(fileName) == "m4b"

    fun mediaType(fileName: String): String = extension(fileName).let { MEDIA_TYPES[it] ?: OGG_TYPES[it] } ?: "application/octet-stream"

    fun extension(fileName: String): String = fileName.substringAfterLast('.', "").lowercase()

    private val NUMBER_WORDS = listOf(
        "one", "two", "three", "four", "five", "six", "seven", "eight", "nine", "ten",
        "eleven", "twelve", "thirteen", "fourteen", "fifteen", "sixteen", "seventeen", "eighteen", "nineteen", "twenty",
    )
    private val ORDINAL_WORDS = listOf(
        "first", "second", "third", "fourth", "fifth", "sixth", "seventh", "eighth", "ninth", "tenth",
        "eleventh", "twelfth", "thirteenth", "fourteenth", "fifteenth", "sixteenth", "seventeenth", "eighteenth", "nineteenth", "twentieth",
    )

    /** Longest first, so "seventeen" isn't read as "seven". */
    private val WORDS = (NUMBER_WORDS + ORDINAL_WORDS).sortedByDescending { it.length }.joinToString("|")

    private val DISC = Regex(
        "^(?:cd|disc|disk|part|pt\\.?)" +
            // A number in digits (`2`, `02`, `2nd`), or after a space or mark, in words (`Two`, `Second`).
            "(?:[\\s._-]*(\\d{1,3})(?:st|nd|rd|th)?|[\\s._-]+($WORDS))" +
            "(?:\\s+of\\s+(?:\\d{1,3}|$WORDS))?" +
            // Anything after it follows a mark: `Disc 2 - Title`, `CD 3 (Bonus)`, not `Disc One Extras`.
            "(?:\\s*[-_.,:;(\\[].*)?$",
        RegexOption.IGNORE_CASE,
    )

    /**
     * A disc or part folder's number (issue #642): `CD1`, `CD 01`, `cd-2`, `Disc 3`, `Disk_4`,
     * `Disc 5 - The Return`, `Disc One`, `CD Two`, `Part 1`, `Part One`, `Pt. 2`, `Part 3 of 4`,
     * `Part Second` (number words run from one to twenty, first to twentieth). Null for any other name:
     * `Discography`, `CDs`, `Parts`, `Part Time`, `Disc One Extras` (words after the number,
     * without a mark before them, are taken to name something else), `Book 2`.
     */
    fun discNumber(folderName: String): Int? {
        val match = DISC.matchEntire(folderName.trim()) ?: return null
        match.groupValues[1].takeIf { it.isNotEmpty() }?.let { return it.toIntOrNull() }
        val word = match.groupValues[2].lowercase()
        return (NUMBER_WORDS.indexOf(word).takeIf { it >= 0 } ?: ORDINAL_WORDS.indexOf(word).takeIf { it >= 0 })?.plus(1)
    }

    /** One audio file of a folder book: its path under the book's folder, and its disc folder's number. */
    data class BookFile(val relativePath: String, val entry: WebDavEntry, val disc: Int? = null)

    /**
     * The files of the audiobook a folder holding [entries] is (rules 1 and 2 above), in disc and
     * name order; empty when it isn't one. [discs] are its disc folders' names and contents.
     * [isLibraryTop]: the folder is a library's own. Rule 3 needs the files' tags: see [albumsAgree].
     */
    fun bookParts(
        entries: List<WebDavEntry>,
        isLibraryTop: Boolean,
        discs: List<Pair<String, List<WebDavEntry>>> = emptyList(),
        playsOgg: Boolean = platformPlaysOgg,
    ): List<BookFile> {
        if (isLibraryTop) return emptyList()
        fun audio(list: List<WebDavEntry>) = list.filter {
            !it.isFolder && !WebDavFormats.isHidden(it.name) && isAudio(it.name, playsOgg) && !isWholeBook(it.name)
        }.sortedWith(compareBy(NaturalOrder) { it.name })
        val own = audio(entries).map { BookFile(it.name, it) }
        val fromDiscs = discs.mapNotNull { (name, list) -> discNumber(name)?.let { Triple(it, name, list) } }
            .sortedWith(compareBy<Triple<Int, String, List<WebDavEntry>>> { it.first }.thenBy(NaturalOrder) { it.second })
            .flatMap { (disc, name, list) -> audio(list).map { BookFile(WebDavPaths.join(name, it.name), it, disc) } }
        val parts = own + fromDiscs
        return if (parts.size >= 2) parts else emptyList()
    }

    /** A folder's disc folders, as [entries] lists them. */
    fun discFolders(entries: List<WebDavEntry>): List<WebDavEntry> =
        entries.filter { it.isFolder && !WebDavFormats.isHidden(it.name) && discNumber(it.name) != null }

    private val DISC_SUFFIX = Regex(
        "[\\s,:;_-]*[(\\[]?\\s*(?:cd|disc|disk)\\s*(?:\\d+|$WORDS)\\s*(?:of\\s*(?:\\d+|$WORDS))?\\s*[)\\]]?\\s*$",
        RegexOption.IGNORE_CASE,
    )

    /**
     * An album name without a trailing disc number: "Night Ferry (Disc 2)" and "Night Ferry, CD
     * Two" are "Night Ferry". A part number stays: "Saga (Part 1)" and "Saga (Part 2)" may well
     * be two books, so they're judged as two albums.
     */
    fun bookAlbum(album: String?): String? = album?.replace(DISC_SUFFIX, "")?.trim()?.takeIf { it.isNotEmpty() }

    /**
     * Rule 3: the files' [albums] (null: no tag, or not read yet) name at most one book, ignoring
     * case, spacing and disc numbers.
     */
    fun albumsAgree(albums: List<String?>): Boolean =
        albums.mapNotNull { bookAlbum(it)?.lowercase()?.replace(Regex("\\s+"), " ") }.toSet().size <= 1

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
        /** The number of the disc folder it's in, if any. */
        val folderDisc: Int? = null,
        /** issue #674 — the file's size, for download progress. */
        val sizeBytes: Long? = null,
    )

    /**
     * [parts] in the order they play: by disc and track when every file has its own, else by disc
     * folder and name.
     */
    fun playOrder(parts: List<Part>): List<Part> {
        val byName = parts.sortedWith(compareBy<Part> { it.folderDisc ?: 0 }.thenBy(NaturalOrder) { it.fileName })
        val key = { p: Part -> (p.disc ?: p.folderDisc ?: 1) to p.track }
        val numbered = parts.all { it.track != null } && parts.map(key).toSet().size == parts.size
        return if (numbered) byName.sortedWith(compareBy<Part> { key(it).first }.thenBy { it.track }) else byName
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
            tracks += AudioTrack(part.url, start, part.durationMs, extension(part.fileName).takeIf { it.isNotEmpty() }, part.sizeBytes)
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

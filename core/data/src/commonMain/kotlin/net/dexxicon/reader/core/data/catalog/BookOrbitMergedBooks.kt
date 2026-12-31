package net.dexxicon.reader.core.data.catalog

import net.dexxicon.reader.core.model.Acquisition
import net.dexxicon.reader.core.model.AcquisitionRelation
import net.dexxicon.reader.core.model.BookFormatFile
import net.dexxicon.reader.core.model.ContentFormat
import net.dexxicon.reader.core.model.Server
import net.dexxicon.reader.core.model.pickableFormats
import net.dexxicon.reader.core.serverapi.browse.BookOrbitBook
import net.dexxicon.reader.core.serverapi.browse.BookOrbitFile

/*
 * issue #755 — a BookOrbit book merged with its audiobook: one book holding a text file (an EPUB,
 * a PDF, ...) and an audiobook. The app lists it as two titles, the way it lists a Storyteller
 * book with both (issue #617): the text under the book's id, the audiobook under its
 * [net.dexxicon.reader.core.data.pairing.AudiobookHalf] id. The library's format priority decides which file BookOrbit calls primary,
 * so the text is looked for among all of the book's files, not just the primary one.
 */

/** What the app opens a BookOrbit file as, by the `format` the server gives it. */
internal fun bookOrbitFormatOf(format: String?): ContentFormat = when (format?.lowercase()) {
    "epub", "kepub" -> ContentFormat.EPUB
    "pdf" -> ContentFormat.PDF
    "cbz", "cbr" -> ContentFormat.COMIC // cb7 deliberately excluded — issue #110
    "m4b", "mp3", "m4a", "opus", "ogg", "flac", "aac" -> ContentFormat.AUDIOBOOK
    "mobi", "prc" -> ContentFormat.MOBI
    "azw3", "azw" -> ContentFormat.AZW3
    "fb2" -> ContentFormat.FB2
    else -> ContentFormat.UNKNOWN
}

internal fun BookOrbitFile.isAudio(): Boolean = bookOrbitFormatOf(format) == ContentFormat.AUDIOBOOK

private fun BookOrbitFile.isText(): Boolean = bookOrbitFormatOf(format).let { it != ContentFormat.AUDIOBOOK && it != ContentFormat.UNKNOWN }

/** A file of the book itself, not its cover or a sidecar (an older server names no role). */
private fun BookOrbitFile.isContent(): Boolean =
    role == null || role.equals("primary", ignoreCase = true) || role.equals("content", ignoreCase = true)

/**
 * The book's text: the primary file when it's text, else its first EPUB, else its first other
 * text file. issue #620 — a MOBI, AZW3 or FB2 primary gives way to an EPUB of the same book.
 */
internal fun BookOrbitBook.textFile(): BookOrbitFile? {
    val content = files.filter { it.isContent() }
    val epub = content.firstOrNull { bookOrbitFormatOf(it.format) == ContentFormat.EPUB }
    return primaryFile?.takeIf { it.isText() && it in content && !(epub != null && bookOrbitFormatOf(it.format).needsConversion) }
        ?: epub
        ?: content.firstOrNull { it.isText() }
}

/** issue #932 — the book's text files, [main] being the one its own id opens. */
internal fun BookOrbitBook.textFormats(server: Server, main: BookOrbitFile?): List<BookFormatFile> = pickableFormats(
    files.filter { it.isContent() && it.isText() }.map { file ->
        val format = bookOrbitFormatOf(file.format)
        BookFormatFile(
            acquisition = Acquisition(
                href = server.resolve("/api/v1/books/files/${file.id}/serve"),
                mediaType = format.name,
                format = format,
                relation = AcquisitionRelation.ACQUIRE,
                sizeBytes = file.sizeBytes,
            ),
            fileExtension = file.format?.trim()?.lowercase(),
            main = file.id == main?.id,
        )
    },
)

/** The book's audiobook: the primary file when it's audio, else its first audio file. */
internal fun BookOrbitBook.audioFile(): BookOrbitFile? {
    val content = files.filter { it.isContent() }
    return primaryFile?.takeIf { it.isAudio() && it in content } ?: content.firstOrNull { it.isAudio() }
}

/** Whether the book holds both a text and an audiobook. */
internal fun BookOrbitBook.isMerged(): Boolean = textFile() != null && audioFile() != null

/** BookOrbit's medium for a merged book's cover (`?medium=`): each half shows its own cover. */
private const val EBOOK_COVER = "ebook"
private const val AUDIO_COVER = "audio"

internal fun bookOrbitCoverUrl(server: Server, bookId: Long, medium: String? = null): String =
    server.resolve("/api/v1/books/$bookId/cover") + (medium?.let { "?medium=$it" } ?: "")

/** The cover of the book as the app lists it under its own id: a merged book's is the text's. */
internal fun BookOrbitBook.coverUrl(server: Server): String =
    bookOrbitCoverUrl(server, id, EBOOK_COVER.takeIf { isMerged() })

/** The cover of a merged book's audiobook half. */
internal fun BookOrbitBook.audiobookCoverUrl(server: Server): String = bookOrbitCoverUrl(server, id, AUDIO_COVER)

/** What the app opens the book's own id as: a merged book's text, else its file to read (issue #620). */
internal fun BookOrbitBook.format(): ContentFormat =
    bookOrbitFormatOf((if (isMerged()) textFile() else readerFile)?.format)

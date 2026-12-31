package net.dexxicon.reader.core.model

/**
 * issue #932 — one of the formats a server keeps a book in (an EPUB and a PDF of the same book).
 * [main] marks the one the book's own id has always opened; the others have a [FormatCopy] id.
 */
data class BookFormatFile(
    val acquisition: Acquisition,
    /** The file's extension, lower-case, no dot. */
    val fileExtension: String? = null,
    val main: Boolean = false,
) {
    val format: ContentFormat get() = acquisition.format
}

/**
 * issue #932 — a book's other formats, each kept on this device as a book of its own: its
 * download, reading position and highlights are stored under the book's id with the format added.
 * The server only knows the book's own id, [wholeId].
 */
object FormatCopy {
    private const val MARK = "~format-"

    fun idOf(bookId: String, format: ContentFormat): String = wholeId(bookId) + MARK + format.name.lowercase()

    /** The format [id] names; null for a book's own id and any other. */
    fun formatOf(id: String): ContentFormat? {
        val at = id.lastIndexOf(MARK)
        if (at <= 0) return null
        val name = id.substring(at + MARK.length)
        return ContentFormat.entries.firstOrNull { it.name.lowercase() == name }
    }

    fun isCopy(id: String): Boolean = formatOf(id) != null

    /** The book's own id: [id] without the format, or [id] itself. */
    fun wholeId(id: String): String = if (isCopy(id)) id.substring(0, id.lastIndexOf(MARK)) else id
}

/** issue #932 — [files] as a book's formats to pick from, EPUB first; none when there is only one. */
fun pickableFormats(files: List<BookFormatFile>): List<BookFormatFile> =
    files.sortedByDescending { it.main }
        .distinctBy { it.format }
        .sortedBy { it.format.priority }
        .takeIf { it.size > 1 }
        .orEmpty()

/**
 * issue #932 — the book as its [format]: that file, under its own id. Null when the server has no
 * such format of it. Every other format stays in [BookDetail.formats], so it can be changed back.
 */
fun BookDetail.inFormat(format: ContentFormat): BookDetail? {
    if (formats.isEmpty()) return takeIf { summary.format == format && !FormatCopy.isCopy(summary.id) }
    val file = formats.firstOrNull { it.format == format } ?: return null
    val bookId = FormatCopy.wholeId(summary.id)
    return copy(
        summary = summary.copy(
            id = if (file.main) bookId else FormatCopy.idOf(bookId, format),
            format = format,
        ),
        acquisitions = listOf(file.acquisition),
        fileExtension = file.fileExtension,
        fileSizeBytes = file.acquisition.sizeBytes,
    )
}

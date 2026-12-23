package net.dexxicon.reader.core.data.webdav

import net.dexxicon.reader.core.model.ContentFormat
import net.dexxicon.reader.core.serverapi.webdav.BookFileXml
import net.dexxicon.reader.core.serverapi.webdav.FileBookInfo

/** issue #616 — a book's details as read from inside its file, with its cover image if any. */
class BookFileDetails(
    val info: FileBookInfo,
    val cover: ByteArray?,
    /** The cover's extension (`jpg`, `png`…), for the file it's kept in. */
    val coverExtension: String?,
)

/**
 * issue #616 — reads a book's details from inside the file, a few byte ranges at a time:
 *  - EPUB: the OPF package (title, authors, series, language, description) and its cover image.
 *  - CBZ: `ComicInfo.xml` if there is one, and the first page as the cover.
 *  - Anything else (PDF, CBR): nothing to read cheaply; the file name stands for the title.
 */
object BookFileReader {

    suspend fun read(reader: RangeReader, size: Long, fileName: String): BookFileDetails? {
        val extension = fileName.substringAfterLast('.', "").lowercase()
        return when (WebDavFormats.formatOf(fileName)) {
            ContentFormat.EPUB -> epub(reader, size)
            ContentFormat.COMIC -> if (extension == "cbz") comic(reader, size) else null
            else -> null
        }
    }

    private suspend fun epub(reader: RangeReader, size: Long): BookFileDetails? {
        val zip = RemoteZip.open(reader, size) ?: return null
        val container = zip.entry("META-INF/container.xml")?.let { zip.read(it) }?.decodeToString() ?: return null
        val opfPath = BookFileXml.epubRootFile(container) ?: return null
        val opf = zip.entry(opfPath)?.let { zip.read(it) }?.decodeToString() ?: return null
        val info = BookFileXml.epub(opf, opfPath)
        val coverEntry = info.coverEntry?.let(zip::entry)
        val cover = coverEntry?.let { zip.read(it) }
        return BookFileDetails(info, cover, coverEntry?.name?.let(::imageExtension))
    }

    private suspend fun comic(reader: RangeReader, size: Long): BookFileDetails? {
        val zip = RemoteZip.open(reader, size) ?: return null
        val info = zip.entries.firstOrNull { it.name.substringAfterLast('/').equals("ComicInfo.xml", ignoreCase = true) }
            ?.let { zip.read(it, 1024 * 1024) }
            ?.let { BookFileXml.comicInfo(it.decodeToString()) }
            ?: FileBookInfo()
        val first = firstPage(zip.entries.map { it.name })?.let(zip::entry)
        return BookFileDetails(info, first?.let { zip.read(it) }, first?.name?.let(::imageExtension))
    }

    /** A comic's first page: the first image in natural order, leaving out macOS's resource forks. */
    internal fun firstPage(names: List<String>): String? = names
        .filter { name ->
            imageExtension(name) != null && !name.startsWith("__MACOSX/") &&
                !name.substringAfterLast('/').startsWith(".")
        }
        .minWithOrNull(NaturalOrder)

    internal fun imageExtension(name: String): String? =
        name.substringAfterLast('.', "").lowercase().takeIf { it in IMAGE_EXTENSIONS }

    private val IMAGE_EXTENSIONS = setOf("jpg", "jpeg", "png", "gif", "webp")
}

/** Names with numbers compared by value: `page2` before `page10`. */
internal val NaturalOrder: Comparator<String> = numbersByValue(compareBy { it })

private val CHUNK = Regex("""\d+|\D+""")

/** Numbers by their value, and the lower-case text between them in the order of [text]. */
internal fun numbersByValue(text: Comparator<String>): Comparator<String> = Comparator { a, b ->
    val x = CHUNK.findAll(a.lowercase()).map { it.value }.toList()
    val y = CHUNK.findAll(b.lowercase()).map { it.value }.toList()
    for (i in 0 until minOf(x.size, y.size)) {
        val p = x[i]
        val q = y[i]
        val c = if (p[0].isDigit() && q[0].isDigit()) {
            p.trimStart('0').length.compareTo(q.trimStart('0').length).takeIf { it != 0 }
                ?: p.trimStart('0').compareTo(q.trimStart('0'))
        } else {
            text.compare(p, q)
        }
        if (c != 0) return@Comparator c
    }
    x.size.compareTo(y.size)
}

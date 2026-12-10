package net.dexxicon.reader.core.serverapi.webdav

import net.dexxicon.reader.core.serverapi.annotation.EpubPackage
import net.dexxicon.reader.core.serverapi.opds.XmlTree

/** issue #616 — what a book file says about itself: read from inside the file, not the server. */
data class FileBookInfo(
    val title: String? = null,
    val authors: List<String> = emptyList(),
    val series: String? = null,
    val seriesIndex: Double? = null,
    val language: String? = null,
    val description: String? = null,
    val publisher: String? = null,
    /** The cover image's path inside the file, if it names one. */
    val coverEntry: String? = null,
)

/**
 * issue #616 — the XML inside EPUBs (`META-INF/container.xml`, the OPF package) and comic
 * archives (`ComicInfo.xml`). Anything malformed reads as "nothing known".
 */
object BookFileXml {

    /** The OPF package's path, from `META-INF/container.xml`. */
    fun epubRootFile(containerXml: String): String? = EpubPackage.rootFilePath(containerXml)

    /** An EPUB's title, authors, series, language and cover, from its OPF package at [opfPath]. */
    fun epub(opfXml: String, opfPath: String): FileBookInfo = runCatching {
        val root = XmlTree.parse(opfXml)
        val meta = root.child("metadata") ?: return FileBookInfo()
        val manifest = root.child("manifest")?.all("item").orEmpty()
        val metas = meta.all("meta")
        val creators = meta.all("creator")
        // EPUB 3 marks authors with a refining meta (role "aut"); EPUB 2 with opf:role. Without
        // either, every creator counts.
        val authors = creators.filter { c ->
            val role = c.attr("role") ?: c.attr("id")?.let { id ->
                metas.firstOrNull { it.attr("refines") == "#$id" && it.attr("property") == "role" }?.deepText?.trim()
            }
            role == null || role == "aut"
        }.ifEmpty { creators }.mapNotNull { it.deepText.trim().takeIf(String::isNotEmpty) }
        // EPUB 3 names the cover by property; EPUB 2 by a `<meta name="cover">` pointing at an item.
        val coverHref = manifest.firstOrNull { it.attr("properties")?.split(' ')?.contains("cover-image") == true }?.attr("href")
            ?: metas.firstOrNull { it.attr("name") == "cover" }?.attr("content")?.let { id ->
                manifest.firstOrNull { it.attr("id") == id }?.attr("href")
            }
            ?: manifest.firstOrNull { item ->
                item.attr("media-type")?.startsWith("image/") == true &&
                    (item.attr("id")?.contains("cover", true) == true || item.attr("href")?.contains("cover", true) == true)
            }?.attr("href")
        val series = metas.firstOrNull { it.attr("name") == "calibre:series" }?.attr("content")
            ?: metas.firstOrNull { it.attr("property") == "belongs-to-collection" }?.deepText?.trim()
        val seriesIndex = metas.firstOrNull { it.attr("name") == "calibre:series_index" }?.attr("content")?.toDoubleOrNull()
            ?: metas.firstOrNull { it.attr("property") == "group-position" }?.deepText?.trim()?.toDoubleOrNull()
        FileBookInfo(
            title = meta.child("title")?.deepText?.trim()?.takeIf { it.isNotEmpty() },
            authors = authors,
            series = series?.takeIf { it.isNotBlank() },
            seriesIndex = seriesIndex,
            language = meta.child("language")?.deepText?.trim()?.takeIf { it.isNotEmpty() },
            description = meta.child("description")?.deepText?.trim()?.takeIf { it.isNotEmpty() },
            publisher = meta.child("publisher")?.deepText?.trim()?.takeIf { it.isNotEmpty() },
            coverEntry = coverHref?.let { resolveEntry(opfPath, it) },
        )
    }.getOrDefault(FileBookInfo())

    /** A comic's `ComicInfo.xml` (the ComicRack format most comic tools write). */
    fun comicInfo(xml: String): FileBookInfo = runCatching {
        val root = XmlTree.parse(xml)
        fun text(name: String) = root.child(name)?.deepText?.trim()?.takeIf { it.isNotEmpty() }
        FileBookInfo(
            title = text("Title"),
            authors = text("Writer")?.split(',')?.map { it.trim() }?.filter { it.isNotEmpty() }.orEmpty(),
            series = text("Series"),
            seriesIndex = text("Number")?.toDoubleOrNull(),
            language = text("LanguageISO"),
            description = text("Summary"),
            publisher = text("Publisher"),
        )
    }.getOrDefault(FileBookInfo())

    /** [href] (relative to the OPF, maybe `%`-encoded) as a path inside the archive. */
    internal fun resolveEntry(opfPath: String, href: String): String {
        val base = opfPath.substringBeforeLast('/', "")
        val parts = ArrayDeque<String>()
        (base.split('/') + WebDavPaths.decode(href.substringBefore('#')).split('/')).forEach { seg ->
            when (seg) {
                "", "." -> Unit
                ".." -> parts.removeLastOrNull()
                else -> parts.addLast(seg)
            }
        }
        return parts.joinToString("/")
    }
}

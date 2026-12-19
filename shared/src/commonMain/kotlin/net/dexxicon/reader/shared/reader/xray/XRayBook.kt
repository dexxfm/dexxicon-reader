package net.dexxicon.reader.shared.reader.xray

import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

/**
 * issue #811 — the book as X-Ray reads it, from the platform's reader: its files in reading order
 * (each with its pages, Readium's positions), its contents, and each file's HTML.
 */
interface XRayBookText {
    /** The reading order with each file's pages. Waits until the reader has counted them. */
    suspend fun files(): List<XRayFile>

    /** The book's contents, flattened, in order. */
    suspend fun contents(): List<XRayContentsEntry>

    /** A file's HTML, by its [XRayFile.href]; null when it can't be read. */
    suspend fun html(href: String): String?
}

/** A file of the reading order: [firstPage] is its first Readium position (1-based), [pages] how many it has. */
data class XRayFile(val href: String, val type: String, val firstPage: Int, val pages: Int)

/** A contents entry: its title and where it goes ([href] may carry a #fragment). */
data class XRayContentsEntry(val title: String, val href: String)

/** Where the reader is: the file, how far into it (0 to 1), the page (Readium position), and the locator to come back to. */
data class XRayPlace(val href: String, val progression: Double, val page: Int?, val locatorJson: String?)

/** The book's files and contents together, with what X-Ray works out from them. */
class XRayBook(val files: List<XRayFile>, val contents: List<XRayContentsEntry>) {
    /** Changes when the book's files do (another edition): what was found is then read again. */
    val signature: String = files.joinToString("|") { it.href }.let { "${files.size}:${it.hashCode()}" }

    private val byHref: Map<String, Int> = files.withIndex().associate { (i, f) -> bare(f.href) to i }

    /** For each file, the index in [contents] of the entry it's in (the last one starting at or before it), or null before the first. */
    private val contentsIndex: List<Int?> = run {
        val firstEntryOf = mutableMapOf<Int, Int>()
        contents.forEachIndexed { i, entry -> byHref[bare(entry.href)]?.let { file -> if (file !in firstEntryOf) firstEntryOf[file] = i } }
        var last: Int? = null
        files.indices.map { file ->
            firstEntryOf[file]?.let { last = it }
            last
        }
    }

    fun fileOf(href: String): Int? = byHref[bare(href)]

    /** The page [offset] of [length] characters into [file] is on. */
    fun pageAt(file: Int, offset: Int, length: Int): Int {
        val f = files.getOrNull(file) ?: return 0
        if (f.pages <= 1 || length <= 0) return f.firstPage
        val step = (offset.toLong() * f.pages / length).toInt().coerceIn(0, f.pages - 1)
        return f.firstPage + step
    }

    /** The chapter label, as the reader's footer numbers chapters: "Chapter 3", from the contents. */
    fun chapterNumber(file: Int): Int? = contentsIndex.getOrNull(file)?.plus(1)

    fun chapterTitle(file: Int): String? = contentsIndex.getOrNull(file)?.let { contents.getOrNull(it)?.title }

    /** A locator a reader can go to and underline: [text] at [offset] of [length] characters into [file]. */
    fun locatorJson(file: Int, offset: Int, length: Int, text: String, before: String, after: String, page: Int?): String? {
        val f = files.getOrNull(file) ?: return null
        val progression = if (length > 0) (offset.toDouble() / length).coerceIn(0.0, 1.0) else 0.0
        return buildJsonObject {
            put("href", f.href)
            // Readium needs a media type; iOS doesn't pass one, and a book's text is XHTML.
            put("type", f.type.ifBlank { "application/xhtml+xml" })
            putJsonObject("locations") {
                put("progression", progression)
                if (page != null && page > 0) put("position", page)
            }
            putJsonObject("text") {
                put("before", before)
                put("highlight", text)
                put("after", after)
            }
        }.toString()
    }

    companion object {
        fun bare(href: String): String = href.substringBefore('#')
    }
}

/** issue #811 — a file's text in chunks a brain can take, ending at a paragraph or sentence where it can. */
object XRayChunks {
    fun split(text: String, size: Int): List<IntRange> {
        if (text.isBlank()) return emptyList()
        val ranges = mutableListOf<IntRange>()
        var start = 0
        while (start < text.length) {
            var end = minOf(text.length, start + size)
            if (end < text.length) {
                val window = text.substring(start + size / 2, end)
                val paragraph = window.lastIndexOf('\n')
                val sentence = maxOf(window.lastIndexOf(". "), window.lastIndexOf("? "), window.lastIndexOf("! "), window.lastIndexOf("” "))
                val space = window.lastIndexOf(' ')
                val cut = when {
                    paragraph >= 0 -> paragraph + 1
                    sentence >= 0 -> sentence + 2
                    space >= 0 -> space + 1
                    else -> window.length
                }
                end = start + size / 2 + cut
            }
            if (text.substring(start, end).isNotBlank()) ranges += start until end
            start = end
        }
        return ranges
    }

    /** The chunk of [ranges] holding [offset]; the last one past the end. */
    fun at(ranges: List<IntRange>, offset: Int): Int {
        val i = ranges.indexOfFirst { offset <= it.last }
        return if (i < 0) ranges.lastIndex else i
    }
}

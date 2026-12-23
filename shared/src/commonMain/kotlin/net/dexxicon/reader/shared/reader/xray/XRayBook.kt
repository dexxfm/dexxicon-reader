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

    /**
     * Part 4: a file's text with where each of its pages starts, for a book whose pages are known
     * exactly (a PDF's); null to read [html] and work pages out from where the text is in the file.
     */
    suspend fun pages(href: String): XRayPages? = null
}

/**
 * A file of the reading order: [firstPage] is its first Readium position (1-based), [pages] how many
 * it has. [label] heads its mentions when no contents entry covers it ("Pages 1–20" in a PDF).
 */
data class XRayFile(val href: String, val type: String, val firstPage: Int, val pages: Int, val label: String? = null)

/** Part 4: a file's [text], and the offset in it where each of its pages starts (one per page, in order). */
data class XRayPages(val text: String, val starts: List<Int>)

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

    /**
     * Part 4: whether the book's pages are exact (a PDF's own pages), so no spoiler leeway is
     * needed ([XRaySpoilers.limit]).
     */
    val exactPages: Boolean = files.isNotEmpty() && files.all { it.type == XRayPdfText.TYPE }

    /** Part 4: where each page starts in a file's text, for a book that says ([XRayBookText.pages]). */
    private val pageStarts = mutableMapOf<Int, List<Int>>()

    /** The file [href] is, or (a PDF) the file holding page [pageHref]. */
    fun fileOf(href: String): Int? {
        byHref[bare(href)]?.let { return it }
        val page = pageOfHref(href) ?: return null
        return files.indexOfFirst { page >= it.firstPage && page < it.firstPage + maxOf(1, it.pages) }.takeIf { it >= 0 }
    }

    /** Part 4: [file]'s page starts, once its text has been read. */
    fun setPageStarts(file: Int, starts: List<Int>) {
        if (starts.isNotEmpty()) pageStarts[file] = starts
    }

    /** Where [page] starts in [file]'s text, when its pages are known exactly; null otherwise. */
    fun offsetOfPage(file: Int, page: Int?): Int? {
        val starts = pageStarts[file] ?: return null
        val f = files.getOrNull(file) ?: return null
        return page?.let { starts.getOrNull(it - f.firstPage) }
    }

    /** The page [offset] of [length] characters into [file] is on. */
    fun pageAt(file: Int, offset: Int, length: Int): Int {
        val f = files.getOrNull(file) ?: return 0
        pageStarts[file]?.let { starts ->
            // The last page starting at or before the offset (an empty page starts where the next does).
            val i = starts.indexOfLast { it <= offset }.coerceAtLeast(0)
            return f.firstPage + i
        }
        if (f.pages <= 1 || length <= 0) return f.firstPage
        val step = (offset.toLong() * f.pages / length).toInt().coerceIn(0, f.pages - 1)
        return f.firstPage + step
    }

    /** The chapter label, as the reader's footer numbers chapters: "Chapter 3", from the contents. */
    fun chapterNumber(file: Int): Int? = contentsIndex.getOrNull(file)?.plus(1)

    fun chapterTitle(file: Int): String? = contentsIndex.getOrNull(file)?.let { contents.getOrNull(it)?.title }

    /** What heads [file]'s mentions: its chapter, else the file's own label ("Pages 1–20"). */
    fun heading(file: Int): String {
        val number = chapterNumber(file)
        val title = chapterTitle(file)
        val label = files.getOrNull(file)?.label
        return if (number == null && title == null && label != null) label else XRayText.chapterHeading(number, title)
    }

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

        private const val PAGE_HREF = "pdf-page:"

        /** Part 4: where a PDF reader is, as X-Ray takes it: page [page] (1-based). */
        fun pageHref(page: Int): String = "$PAGE_HREF$page"

        fun pageOfHref(href: String): Int? = href.takeIf { it.startsWith(PAGE_HREF) }?.removePrefix(PAGE_HREF)?.toIntOrNull()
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
                // issue #897 — Chinese and Japanese have no space after a sentence.
                val fullStop = window.lastIndexOfAny(charArrayOf('。', '！', '？'))
                val cut = when {
                    paragraph >= 0 -> paragraph + 1
                    sentence >= 0 -> sentence + 2
                    fullStop >= 0 -> fullStop + 1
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

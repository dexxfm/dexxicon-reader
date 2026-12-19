package net.dexxicon.reader.shared.reader.xray

/**
 * issue #811, part 4 — a PDF's text for X-Ray, from the platform's own PDF library (Android's
 * PdfRenderer, the iPhone's PDFKit), a page at a time.
 *
 * X-Ray reads a book file by file; a PDF has no files, so its pages are put in groups that stand in
 * for them: one per chapter of the PDF's contents (long ones cut into parts of [XRayPdfPages.MOST_PAGES]),
 * or parts of that many pages when it has no contents. Each group's text comes with where each of its
 * pages starts ([XRayPages]), so a mention's page is exact, and a jump goes straight to it.
 *
 * The lines that run along the top or bottom of every page (the book's title, the page number) are
 * left out, so they aren't taken for names.
 */
class XRayPdfText(
    pageCount: Int,
    /** The PDF's contents, flattened, in order: each entry's title and page (1-based). */
    private val outline: List<Pair<String, Int>>,
    /** A page's text (1-based); null or blank for a page with none (a scanned page). */
    private val pageText: suspend (Int) -> String?,
) : XRayBookText {
    private val pageCount = pageCount.coerceAtLeast(0)
    private val groups: List<IntRange> = XRayPdfPages.groups(this.pageCount, outline.map { it.second })

    override suspend fun files(): List<XRayFile> = groups.map { range ->
        XRayFile(href = hrefOf(range), type = TYPE, firstPage = range.first, pages = range.count(), label = XRayPdfPages.label(range))
    }

    override suspend fun contents(): List<XRayContentsEntry> = outline.mapNotNull { (title, page) ->
        groups.firstOrNull { page in it }?.let { XRayContentsEntry(title, hrefOf(it)) }
    }

    override suspend fun pages(href: String): XRayPages? {
        val range = groups.firstOrNull { hrefOf(it) == href } ?: return null
        // A few pages either side as well, to tell the lines every page has, in a short chapter.
        val around = (maxOf(1, range.first - NEIGHBOURS)..minOf(pageCount, range.last + NEIGHBOURS))
        val lines = around.associateWith { XRayPdfPages.lines(pageText(it).orEmpty()) }
        val running = XRayPdfPages.runningLines(lines.values.toList())
        return XRayPdfPages.join(range.map { page -> XRayPdfPages.withoutRunning(lines[page].orEmpty(), running) })
    }

    /** The group's text as HTML, a paragraph a line, for reading the book's cast list or glossary. */
    override suspend fun html(href: String): String? = pages(href)?.let { XRayPdfPages.html(it.text) }

    /** Whether the PDF has text to read: false for scanned pages with none (X-Ray isn't offered then). */
    suspend fun hasText(): Boolean = XRayPdfPages.readable(XRayPdfPages.samplePages(pageCount).map { pageText(it) })

    private fun hrefOf(range: IntRange): String = "pdf-pages:${range.first}-${range.last}"

    internal companion object {
        /** The type of a PDF's page groups ([XRayFile.type]). */
        const val TYPE = "application/pdf"
        private const val NEIGHBOURS = 3
    }
}

/** issue #811, part 4 — the pure work on a PDF's pages: grouping, cleaning, joining. */
object XRayPdfPages {
    /** The most pages in one group: a long chapter (or a PDF with no contents) is read in parts this long. */
    const val MOST_PAGES = 20

    /** How many pages [readable] looks at, spread through the book. */
    const val SAMPLES = 12

    /** The letters a page needs to count as having text. */
    const val LETTERS = 50

    /** The pages as groups: from each contents entry's page to the next, at most [MOST_PAGES] long. */
    fun groups(pageCount: Int, starts: List<Int>): List<IntRange> {
        if (pageCount <= 0) return emptyList()
        val firsts = (starts.filter { it in 1..pageCount } + 1).distinct().sorted()
        val groups = mutableListOf<IntRange>()
        firsts.forEachIndexed { i, first ->
            val last = (firsts.getOrNull(i + 1) ?: (pageCount + 1)) - 1
            var from = first
            while (from <= last) {
                val to = minOf(last, from + MOST_PAGES - 1)
                groups += from..to
                from = to + 1
            }
        }
        return groups
    }

    /** "Pages 21–40", "Page 7". */
    fun label(range: IntRange): String = if (range.first == range.last) "Page ${range.first}" else "Pages ${range.first}–${range.last}"

    /**
     * A page's text as tidy lines: line breaks made one kind, spaces tidied, empty lines out, and a
     * word cut by a hyphen at the end of a line joined again ("Mar-" "garet" is "Margaret").
     */
    fun lines(text: String): List<String> {
        val raw = text
            .replace("\r\n", "\n").replace('\r', '\n')
            // PDFium marks a hyphen that ends a line this way; a soft hyphen is one too.
            .replace('\u0002', '-').replace('­', '-')
            .split('\n')
            .map { line -> line.map { if (it == '\t' || it == ' ' || it.isISOControl()) ' ' else it }.joinToString("").replace(SPACES, " ").trim() }
            .filter { it.isNotEmpty() }
        val out = mutableListOf<String>()
        for (line in raw) {
            val previous = out.lastOrNull()
            if (previous != null && previous.length > 1 && previous.endsWith('-') && previous[previous.length - 2].isLetter() && line.first().isLowerCase()) {
                out[out.lastIndex] = previous.dropLast(1) + line
            } else {
                out += line
            }
        }
        return out
    }

    /**
     * The lines that run along the top or bottom of the pages: among the first and last two lines of
     * each page, those (numbers aside) on at least three pages and two in five of them.
     */
    fun runningLines(pages: List<List<String>>): Set<String> {
        val withText = pages.filter { it.isNotEmpty() }
        if (withText.size < 3) return emptySet()
        val counts = mutableMapOf<String, Int>()
        for (lines in withText) {
            val edges = (lines.take(2) + lines.takeLast(2)).map(::key).filter { it.isNotEmpty() }.toSet()
            edges.forEach { counts[it] = (counts[it] ?: 0) + 1 }
        }
        val needed = maxOf(3, (withText.size * 2 + 4) / 5)
        return counts.filterValues { it >= needed }.keys
    }

    /** [lines] without the page number and the [running] lines, at the top and bottom of the page. */
    fun withoutRunning(lines: List<String>, running: Set<String>): List<String> {
        fun edge(line: String) = isPageNumber(line) || key(line) in running
        var from = 0
        var to = lines.size
        while (from < to && from < 2 && edge(lines[from])) from++
        while (to > from && lines.size - to < 2 && edge(lines[to - 1])) to--
        return lines.subList(from, to)
    }

    /** The pages' lines as one text, a line a line, with where each page starts. */
    fun join(pages: List<List<String>>): XRayPages {
        val text = StringBuilder()
        val starts = ArrayList<Int>(pages.size)
        // Pages with no text since the last that had some: they start where the next one does.
        var empty = 0
        for (lines in pages) {
            if (lines.isEmpty()) {
                empty++
                continue
            }
            if (text.isNotEmpty()) text.append('\n')
            repeat(empty + 1) { starts += text.length }
            empty = 0
            lines.forEachIndexed { i, line ->
                if (i > 0) text.append('\n')
                text.append(line)
            }
        }
        repeat(empty) { starts += text.length }
        return XRayPages(text.toString(), starts)
    }

    /** [text] as HTML with each line a paragraph: [XRayHtml.text] gives [text] back. */
    fun html(text: String): String = buildString {
        append("<html><body>")
        text.split('\n').filter { it.isNotEmpty() }.forEach { line ->
            append("<p>")
            line.forEach { c ->
                when (c) {
                    '&' -> append("&amp;")
                    '<' -> append("&lt;")
                    '>' -> append("&gt;")
                    else -> append(c)
                }
            }
            append("</p>")
        }
        append("</body></html>")
    }

    /** The pages [readable] looks at: up to [SAMPLES], spread from the first to the last. */
    fun samplePages(pageCount: Int): List<Int> {
        if (pageCount <= 0) return emptyList()
        if (pageCount <= SAMPLES) return (1..pageCount).toList()
        return (0 until SAMPLES).map { 1 + (it.toLong() * (pageCount - 1) / (SAMPLES - 1)).toInt() }.distinct()
    }

    /** Whether there's text to read: a quarter of the [samples] (one at least) with [LETTERS] letters. */
    fun readable(samples: List<String?>): Boolean {
        if (samples.isEmpty()) return false
        val withText = samples.count { page -> (page?.count { it.isLetter() } ?: 0) >= LETTERS }
        return withText >= maxOf(1, samples.size / 4)
    }

    /** A line as compared with the others: no numbers, no case, spaces tidied. */
    private fun key(line: String): String = line.lowercase().filterNot { it.isDigit() }.replace(SPACES, " ").trim()

    /** "12", "xii", "Page 12", "12 of 300", "- 12 -". */
    private fun isPageNumber(line: String): Boolean = PAGE_NUMBER.matches(line.trim())

    private val SPACES = Regex("\\s+")
    private val PAGE_NUMBER = Regex(
        "(?i)[-–—\\s]*(page\\s+)?(\\d{1,5}|(?=[ivxlcdm])m{0,3}(cm|cd|d?c{0,3})(xc|xl|l?x{0,3})(ix|iv|v?i{0,3}))(\\s*(of|/)\\s*\\d{1,5})?[-–—\\s]*",
    )
}

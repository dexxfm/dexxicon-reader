package net.dexxicon.reader.core.common.ebook

/**
 * issue #620 — cuts a book's body into EPUB pages: at the source's own page breaks, and where a
 * page has grown long (Readium lays out a chapter at a time, so a whole book in one page opens
 * slowly). A cut inside nested elements closes them on one page and opens copies on the next,
 * so both pages stay well-formed; only the first copy keeps an element's id.
 */
internal object Pages {
    /** Characters of text after which a page is cut at the next block. */
    const val MAX_PAGE_CHARS = 100_000

    private val BLOCKS = setOf(
        "p", "div", "h1", "h2", "h3", "h4", "h5", "h6", "blockquote", "table", "ul", "ol", "dl", "section",
        "pre", "hr", "figure", "center", "aside",
    )
    private val NO_CUT_INSIDE = setOf("table", "ul", "ol", "dl", "pre", "svg", "math", "figure")
    private val CONTENT = setOf("img", "svg", "image", "hr", "video", "audio", "table", "math")

    fun split(body: List<MNode>, isBreak: (MElement) -> Boolean, maxChars: Int = MAX_PAGE_CHARS): List<List<MNode>> {
        val splitter = Splitter(isBreak, maxChars)
        body.forEach(splitter::walk)
        return splitter.finish()
    }

    private class Splitter(val isBreak: (MElement) -> Boolean, val maxChars: Int) {
        val pages = ArrayList<List<MNode>>()
        var current = ArrayList<MNode>()
        val path = ArrayList<Pair<MElement, MElement>>()
        var size = 0
        var hasContent = false

        fun target(): MutableList<MNode> = if (path.isEmpty()) current else path.last().second.children

        fun walk(node: MNode) {
            when (node) {
                is MText -> {
                    target() += node
                    size += node.text.length
                    if (!hasContent && node.text.isNotBlank()) hasContent = true
                }
                is MElement -> {
                    if (isBreak(node)) {
                        newPage()
                        return
                    }
                    if (size >= maxChars && node.name in BLOCKS && path.none { it.first.name in NO_CUT_INSIDE }) newPage()
                    val copy = node.shallowCopy()
                    target() += copy
                    if (node.name in CONTENT) hasContent = true
                    path += node to copy
                    for (child in node.children) walk(child)
                    path.removeAt(path.lastIndex)
                }
            }
        }

        fun newPage() {
            if (!hasContent) return
            pages += current
            current = ArrayList()
            size = 0
            hasContent = false
            var into: MutableList<MNode> = current
            for (k in path.indices) {
                val reopened = path[k].first.shallowCopy(keepId = false)
                into += reopened
                path[k] = path[k].first to reopened
                into = reopened.children
            }
        }

        fun finish(): List<List<MNode>> {
            if (hasContent || pages.isEmpty()) pages += current
            return pages
        }
    }

    /** Which page each id is on (its first one). */
    fun idsByPage(pages: List<List<MNode>>): Map<String, Int> {
        val ids = HashMap<String, Int>()
        pages.forEachIndexed { index, page ->
            for (node in page) {
                if (node !is MElement) continue
                node["id"]?.let { if (it !in ids) ids[it] = index }
                for (e in node.descendants()) e["id"]?.let { if (it !in ids) ids[it] = index }
            }
        }
        return ids
    }

    /** Points every `#id` link at the page that has the id. */
    fun linkAcross(pages: List<List<MNode>>, fileNames: List<String>) {
        val ids = idsByPage(pages)
        pages.forEachIndexed { index, page ->
            for (node in page) {
                if (node !is MElement) continue
                (sequenceOf(node) + node.descendants()).forEach { e ->
                    for (attr in LINK_ATTRS) {
                        val href = e[attr] ?: continue
                        if (!href.startsWith("#")) continue
                        val target = ids[href.substring(1)] ?: continue
                        if (target != index) e[attr] = fileNames[target] + href
                    }
                }
            }
        }
    }

    private val LINK_ATTRS = listOf("href", "xlink:href")
}

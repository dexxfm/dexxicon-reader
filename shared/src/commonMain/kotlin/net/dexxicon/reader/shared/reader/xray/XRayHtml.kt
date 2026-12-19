package net.dexxicon.reader.shared.reader.xray

/**
 * issue #811 — a book file's text, as X-Ray reads it. [text] is what the page's DOM calls the
 * body's `textContent`: tags taken out, entities decoded, the file's own spaces and line breaks
 * kept. That's what Readium's decorations match a quote against (both platforms), so a name's
 * place found here can be underlined on the page.
 */
object XRayHtml {
    /** The body's text, as the page has it, with a line break where two blocks would run together. */
    fun text(html: String): String {
        val body = bodyOf(html)
        val out = StringBuilder(body.length)
        // A block ended or began with no space since the last text: a line break before the next.
        var pendingBreak = false
        fun add(text: CharSequence) {
            if (text.isEmpty()) return
            if (pendingBreak && !text[0].isWhitespace()) out.append('\n')
            pendingBreak = false
            out.append(text)
        }
        var i = 0
        while (i < body.length) {
            val c = body[i]
            when {
                c == '<' -> {
                    if (breaksText(body, i) && out.isNotEmpty() && !out.last().isWhitespace()) pendingBreak = true
                    i = skipTag(body, i)
                }
                c == '&' -> {
                    val decoded = StringBuilder()
                    i = decodeEntity(body, i, decoded)
                    add(decoded)
                }
                else -> {
                    add(c.toString())
                    i++
                }
            }
        }
        return out.toString()
    }

    /**
     * The file's blocks (paragraphs, list items, table cells, headings), each as one line of text
     * with its spaces tidied, and where it starts in [text]'s terms. For reading a cast list or a
     * glossary entry by entry. A `<dt>` and the `<dd>` after it come as one block, "term: text".
     */
    fun blocks(html: String): List<XRayBlock> {
        val body = bodyOf(html)
        val blocks = mutableListOf<XRayBlock>()
        val current = StringBuilder()
        var start = 0
        var offset = 0
        var term: XRayBlock? = null
        fun close(tag: String?) {
            val line = current.toString().replace(SPACES, " ").trim()
            current.setLength(0)
            if (line.isEmpty()) return
            val block = XRayBlock(line, start)
            if (tag == "dt") {
                term = block
                return
            }
            val pending = term
            term = null
            if (tag == "dd" && pending != null) {
                blocks += XRayBlock("${pending.text}: ${block.text}", pending.offset)
            } else {
                pending?.let { blocks += it }
                blocks += block
            }
        }
        var lastSpace = false
        var pendingBreak = false
        var started = false
        fun add(text: CharSequence) {
            for (ch in text) {
                if (pendingBreak && !ch.isWhitespace()) offset++
                pendingBreak = false
                lastSpace = ch.isWhitespace()
                if (!started && !ch.isWhitespace()) {
                    started = true
                    start = offset
                }
                current.append(ch)
                offset++
            }
        }
        var i = 0
        while (i < body.length) {
            val c = body[i]
            when {
                c == '<' -> {
                    val name = tagName(body, i)
                    val end = skipTag(body, i)
                    if (name != null && name.removePrefix("/") in BLOCK_TAGS) {
                        // As [text] does: a line break between blocks that run together.
                        if (offset > 0 && !lastSpace) pendingBreak = true
                        close(name.removePrefix("/").takeIf { name.startsWith("/") })
                        started = false
                    }
                    i = end
                }
                c == '&' -> {
                    val decoded = StringBuilder()
                    i = decodeEntity(body, i, decoded)
                    add(decoded)
                }
                else -> {
                    add(c.toString())
                    i++
                }
            }
        }
        close(null)
        term?.let { blocks += it }
        return blocks
    }

    /**
     * Whether the tag at [at] starts or ends a block. The page shows blocks on lines of their own,
     * but `textContent` runs "The Harbour" and "Mara had" together when nothing is between their
     * tags; [text] puts a line break there, so a name at the start of a paragraph is a word of its
     * own. Readium matches a quote loosely, so the underline still finds its place.
     */
    private fun breaksText(html: String, at: Int): Boolean =
        tagName(html, at)?.removePrefix("/")?.let { it in BLOCK_TAGS } == true

    private fun bodyOf(html: String): String {
        val open = BODY_OPEN.find(html) ?: return html
        val close = html.lastIndexOf("</body", ignoreCase = true).takeIf { it > open.range.last } ?: html.length
        return html.substring(open.range.last + 1, close)
    }

    /** Past the tag at [at]; past its whole content too for one whose text isn't shown. */
    private fun skipTag(html: String, at: Int): Int {
        if (html.startsWith("<!--", at)) {
            val end = html.indexOf("-->", at + 4)
            return if (end < 0) html.length else end + 3
        }
        if (html.startsWith("<![CDATA[", at)) {
            val end = html.indexOf("]]>", at)
            return if (end < 0) html.length else end + 3
        }
        val end = html.indexOf('>', at)
        if (end < 0) return html.length
        val name = tagName(html, at)
        if (name != null && name in HIDDEN_TAGS && html[end - 1] != '/') {
            val close = html.indexOf("</$name", end, ignoreCase = true)
            if (close < 0) return html.length
            val closeEnd = html.indexOf('>', close)
            return if (closeEnd < 0) html.length else closeEnd + 1
        }
        return end + 1
    }

    private fun tagName(html: String, at: Int): String? {
        var i = at + 1
        val sb = StringBuilder()
        if (i < html.length && html[i] == '/') {
            sb.append('/')
            i++
        }
        while (i < html.length && (html[i].isLetterOrDigit() || html[i] == ':' || html[i] == '-')) {
            sb.append(html[i].lowercaseChar())
            i++
        }
        // An XHTML file can carry a prefix, as in <h:p>.
        val name = sb.toString().substringAfter(':')
        return name.takeIf { it.isNotEmpty() && it != "/" }
    }

    private fun decodeEntity(html: String, at: Int, out: StringBuilder): Int {
        val end = html.indexOf(';', at)
        if (end < 0 || end - at > 12) {
            out.append('&')
            return at + 1
        }
        val name = html.substring(at + 1, end)
        val decoded: String? = when {
            name.startsWith("#x") || name.startsWith("#X") -> name.substring(2).toIntOrNull(16)?.let(::codePoint)
            name.startsWith("#") -> name.substring(1).toIntOrNull()?.let(::codePoint)
            else -> ENTITIES[name]
        }
        if (decoded == null) {
            out.append('&')
            return at + 1
        }
        out.append(decoded)
        return end + 1
    }

    private fun codePoint(value: Int): String? = when {
        value < 0 || value > 0x10FFFF -> null
        value < 0x10000 -> value.toChar().toString()
        else -> {
            val v = value - 0x10000
            charArrayOf((0xD800 + (v shr 10)).toChar(), (0xDC00 + (v and 0x3FF)).toChar()).concatToString()
        }
    }

    private val BODY_OPEN = Regex("<(?:[a-zA-Z]+:)?body\\b[^>]*>", RegexOption.IGNORE_CASE)
    private val SPACES = Regex("\\s+")
    private val HIDDEN_TAGS = setOf("script", "style", "title", "head")
    private val BLOCK_TAGS = setOf(
        "p", "div", "li", "dt", "dd", "td", "th", "tr", "h1", "h2", "h3", "h4", "h5", "h6",
        "br", "blockquote", "section", "article", "aside", "header", "footer", "ul", "ol", "dl", "table",
    )
    private val ENTITIES = mapOf(
        "amp" to "&", "lt" to "<", "gt" to ">", "quot" to "\"", "apos" to "'", "nbsp" to " ",
        "rsquo" to "’", "lsquo" to "‘", "rdquo" to "”", "ldquo" to "“", "mdash" to "—", "ndash" to "–",
        "hellip" to "…", "shy" to "­", "thinsp" to " ", "ensp" to " ", "emsp" to " ",
        "laquo" to "«", "raquo" to "»", "eacute" to "é", "egrave" to "è", "aacute" to "á", "agrave" to "à",
        "ouml" to "ö", "uuml" to "ü", "auml" to "ä", "szlig" to "ß", "ccedil" to "ç", "copy" to "©",
        "middot" to "·", "bull" to "•", "zwj" to "‍", "zwnj" to "‌",
    )
}

/** One paragraph, list item or table cell of a file, and where its text starts in [XRayHtml.text]. */
data class XRayBlock(val text: String, val offset: Int)

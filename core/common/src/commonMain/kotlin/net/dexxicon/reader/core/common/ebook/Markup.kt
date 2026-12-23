package net.dexxicon.reader.core.common.ebook

/**
 * issue #620 — a forgiving HTML/XML reader and an XHTML writer, in common code (there's no DOM
 * on iOS or in Kotlin's common library). MOBI's HTML is loose (unclosed tags, bare attributes,
 * `mbp:` tags), and an EPUB's pages must be well-formed XHTML or Readium shows nothing, so
 * every page the converter writes goes through [Xhtml], which can only produce well-formed
 * output whatever it was given.
 */
internal sealed class MNode

internal class MText(val text: String) : MNode()

internal class MElement(
    var name: String,
    val attrs: LinkedHashMap<String, String> = LinkedHashMap(),
    val children: MutableList<MNode> = ArrayList(),
) : MNode() {
    operator fun get(attr: String): String? = attrs[attr]

    operator fun set(attr: String, value: String) {
        attrs[attr] = value
    }

    /** The element's descendants, in document order (not itself). */
    fun descendants(): Sequence<MElement> = sequence {
        val stack = ArrayList<Iterator<MNode>>()
        stack += children.iterator()
        while (stack.isNotEmpty()) {
            val top = stack.last()
            if (!top.hasNext()) {
                stack.removeAt(stack.lastIndex)
                continue
            }
            val node = top.next()
            if (node is MElement) {
                yield(node)
                stack += node.children.iterator()
            }
        }
    }

    fun firstChild(name: String): MElement? = children.firstOrNull { it is MElement && it.name == name } as MElement?

    fun childElements(name: String? = null): List<MElement> =
        children.filterIsInstance<MElement>().filter { name == null || it.name == name }

    fun textContent(): String = buildString { appendText(this@MElement) }

    private fun StringBuilder.appendText(element: MElement) {
        for (child in element.children) {
            when (child) {
                is MText -> append(child.text)
                is MElement -> appendText(child)
            }
        }
    }

    /** The element alone, with its attributes but not its children (and without its id when [keepId] is false). */
    fun shallowCopy(keepId: Boolean = true): MElement =
        MElement(name, LinkedHashMap(attrs).also { if (!keepId) it.remove("id") })
}

/** Text with runs of whitespace made single spaces, trimmed. */
internal fun String.normalizeSpace(): String {
    val sb = StringBuilder(length)
    var space = false
    for (c in this) {
        if (c == ' ' || c == '\n' || c == '\r' || c == '\t' || c == '\u000C') {
            space = sb.isNotEmpty()
        } else {
            if (space) sb.append(' ')
            space = false
            sb.append(c)
        }
    }
    return sb.toString()
}

internal object Markup {
    /**
     * Reads [text] into a tree under a `#document` element. [html] makes names case-insensitive
     * (except in SVG and MathML), knows HTML's empty elements and closes what HTML closes by
     * itself (a `<p>` ends at the next block); otherwise tags nest only as written.
     */
    fun parse(text: String, html: Boolean): MElement = Parser(text, html).run()

    /** [text] with its character references (`&amp;`, `&#8220;`, `&eacute;`) replaced by what they stand for. */
    fun decodeEntities(text: String, from: Int = 0, to: Int = text.length): String {
        if (indexIn(text, '&', from, to) < 0) return text.substring(from, to)
        val sb = StringBuilder(to - from)
        appendDecoded(sb, text, from, to)
        return sb.toString()
    }

    internal fun appendDecoded(sb: StringBuilder, s: String, from: Int, to: Int) {
        var i = from
        while (i < to) {
            val amp = indexIn(s, '&', i, to)
            if (amp < 0) {
                sb.append(s, i, to)
                return
            }
            sb.append(s, i, amp)
            i = amp + 1
            val semi = indexIn(s, ';', i, minOf(to, i + 33))
            if (semi < 0 || semi == i) {
                sb.append('&')
                continue
            }
            val ref = s.substring(i, semi)
            val code = if (ref[0] == '#') {
                if (ref.length > 1 && (ref[1] == 'x' || ref[1] == 'X')) ref.substring(2).toIntOrNull(16) else ref.substring(1).toIntOrNull()
            } else {
                HtmlEntities.byName[ref]
            }
            if (code == null) {
                sb.append('&')
                continue
            }
            appendCodePoint(sb, code)
            i = semi + 1
        }
    }

    /**
     * Where [c] first appears in [s] between [from] and [to], else -1. The search stops at [to]:
     * a plain indexOf over a whole book for every piece of text made big books slow to convert.
     */
    private fun indexIn(s: String, c: Char, from: Int, to: Int): Int {
        var k = from
        while (k < to) {
            if (s[k] == c) return k
            k++
        }
        return -1
    }

    private fun appendCodePoint(sb: StringBuilder, code: Int) {
        when {
            code <= 0 || code > 0x10FFFF || code in 0xD800..0xDFFF -> sb.append('�')
            code < 0x10000 -> sb.append(code.toChar())
            else -> {
                val c = code - 0x10000
                sb.append((0xD800 + (c shr 10)).toChar())
                sb.append((0xDC00 + (c and 0x3FF)).toChar())
            }
        }
    }

    val VOID = setOf("area", "base", "br", "col", "embed", "hr", "img", "input", "link", "meta", "param", "source", "track", "wbr")

    internal val CLOSES_P = setOf(
        "address", "article", "aside", "blockquote", "center", "details", "dir", "div", "dl", "fieldset", "figcaption",
        "figure", "footer", "form", "h1", "h2", "h3", "h4", "h5", "h6", "header", "hr", "main", "menu", "nav", "ol",
        "p", "pre", "section", "table", "ul", "li", "dd", "dt", "blockquote",
    )
    private val SCOPE = setOf("table", "td", "th", "caption", "html", "body", "button", "object", "svg", "math", "#document")
    private val HEADINGS = setOf("h1", "h2", "h3", "h4", "h5", "h6")
    private const val MAX_DEPTH = 200

    private class Parser(val s: String, val html: Boolean) {
        var i = 0
        val root = MElement("#document")
        val stack = arrayListOf(root)
        val text = StringBuilder()
        var foreign = 0

        fun run(): MElement {
            while (i < s.length) {
                val lt = s.indexOf('<', i)
                if (lt < 0) {
                    appendDecoded(text, s, i, s.length)
                    break
                }
                if (lt > i) appendDecoded(text, s, i, lt)
                i = lt
                if (!tag()) {
                    text.append('<')
                    i++
                }
            }
            flush()
            return root
        }

        private fun flush() {
            if (text.isEmpty()) return
            stack.last().children += MText(text.toString())
            text.clear()
        }

        private fun tag(): Boolean {
            val next = s.getOrNull(i + 1) ?: return false
            when {
                s.startsWith("<!--", i) -> {
                    val end = s.indexOf("-->", i + 4)
                    i = if (end < 0) s.length else end + 3
                }
                s.startsWith("<![CDATA[", i) -> {
                    val end = s.indexOf("]]>", i + 9)
                    text.append(s, i + 9, if (end < 0) s.length else end)
                    i = if (end < 0) s.length else end + 3
                }
                next == '!' || next == '?' -> {
                    val end = s.indexOf('>', i)
                    i = if (end < 0) s.length else end + 1
                }
                next == '/' -> {
                    val start = i + 2
                    var p = start
                    while (p < s.length && isNameChar(s[p])) p++
                    if (p == start) return false
                    val name = s.substring(start, p)
                    val end = s.indexOf('>', p)
                    i = if (end < 0) s.length else end + 1
                    close(name)
                }
                next.isLetter() -> startTag()
                else -> return false
            }
            return true
        }

        private fun startTag() {
            var p = i + 1
            while (p < s.length && isNameChar(s[p])) p++
            val rawName = s.substring(i + 1, p)
            val keepCase = !html || foreign > 0 || rawName.equals("svg", true) || rawName.equals("math", true)
            val attrs = LinkedHashMap<String, String>()
            var selfClosing = false
            while (p < s.length) {
                val c = s[p]
                when {
                    c == '>' -> {
                        p++
                        break
                    }
                    c == '/' && s.getOrNull(p + 1) == '>' -> {
                        selfClosing = true
                        p += 2
                        break
                    }
                    c.isWhitespace() || c == '/' -> p++
                    else -> {
                        val nameStart = p
                        while (p < s.length && !s[p].isWhitespace() && s[p] != '=' && s[p] != '>' &&
                            !(s[p] == '/' && s.getOrNull(p + 1) == '>')
                        ) p++
                        if (p == nameStart) {
                            p++
                            continue
                        }
                        val attrName = s.substring(nameStart, p)
                        var q = p
                        while (q < s.length && s[q].isWhitespace()) q++
                        var value = attrName
                        if (q < s.length && s[q] == '=') {
                            q++
                            while (q < s.length && s[q].isWhitespace()) q++
                            val quote = s.getOrNull(q)
                            if (quote == '"' || quote == '\'') {
                                val end = s.indexOf(quote, q + 1).let { if (it < 0) s.indexOf('>', q + 1).let { e -> if (e < 0) s.length else e } else it }
                                value = decodeEntities(s, q + 1, end)
                                p = if (end < s.length && s[end] == quote) end + 1 else end
                            } else {
                                var e = q
                                while (e < s.length && !s[e].isWhitespace() && s[e] != '>') e++
                                value = decodeEntities(s, q, e)
                                p = e
                            }
                        }
                        val key = if (keepCase) attrName else attrName.lowercase()
                        if (key !in attrs) attrs[key] = value
                    }
                }
            }
            i = p
            open(rawName, attrs, selfClosing)
        }

        private fun open(rawName: String, attrs: LinkedHashMap<String, String>, selfClosing: Boolean) {
            flush()
            val lower = rawName.lowercase()
            val name = if (html && (foreign == 0 || lower == "svg" || lower == "math")) lower else rawName
            if (html && foreign == 0) closeImplied(name)
            val element = MElement(name, attrs)
            if (stack.size > MAX_DEPTH) popTo(stack.size - 1)
            stack.last().children += element
            if (selfClosing || (html && foreign == 0 && name in VOID)) return
            if (html && (name == "script" || name == "style")) {
                val end = indexOfIgnoreCase(s, "</$name", i)
                val content = s.substring(i, if (end < 0) s.length else end)
                if (name == "style") element.children += MText(content)
                i = if (end < 0) s.length else (s.indexOf('>', end).let { if (it < 0) s.length else it + 1 })
                return
            }
            if (name == "svg" || name == "math") foreign++
            stack += element
        }

        private fun closeImplied(name: String) {
            if (name in CLOSES_P) closeInScope("p")
            when (name) {
                "li" -> closeInScope("li", setOf("ul", "ol"))
                "dt", "dd" -> {
                    closeInScope("dt", setOf("dl"))
                    closeInScope("dd", setOf("dl"))
                }
                "tr" -> {
                    closeInScope("td", setOf("tr", "table"))
                    closeInScope("th", setOf("tr", "table"))
                    closeInScope("tr", setOf("table"))
                }
                "td", "th" -> {
                    closeInScope("td", setOf("tr", "table"))
                    closeInScope("th", setOf("tr", "table"))
                }
                "option" -> closeInScope("option")
            }
            if (name in HEADINGS && stack.last().name in HEADINGS) stack.removeAt(stack.lastIndex)
        }

        /** Closes the open [name] element, unless a scope boundary (a table cell, …) comes first. */
        private fun closeInScope(name: String, boundaries: Set<String> = emptySet()) {
            for (k in stack.indices.reversed()) {
                val n = stack[k].name
                if (n == name) {
                    popTo(k)
                    return
                }
                if (n in SCOPE || n in boundaries) return
            }
        }

        private fun close(rawName: String) {
            flush()
            for (k in stack.indices.reversed()) {
                if (k == 0) return
                val n = stack[k].name
                if (n == rawName || (html && n.equals(rawName, ignoreCase = true))) {
                    popTo(k)
                    return
                }
            }
        }

        private fun popTo(k: Int) {
            while (stack.size > k) {
                val gone = stack.removeAt(stack.lastIndex)
                if (gone.name == "svg" || gone.name == "math") foreign = (foreign - 1).coerceAtLeast(0)
            }
        }

        private fun isNameChar(c: Char) = c.isLetterOrDigit() || c == ':' || c == '-' || c == '_' || c == '.'
    }

    private fun indexOfIgnoreCase(s: String, target: String, from: Int): Int {
        var k = from
        while (true) {
            val lt = s.indexOf('<', k)
            if (lt < 0) return -1
            if (s.regionMatches(lt, target, 0, target.length, ignoreCase = true)) return lt
            k = lt + 1
        }
    }
}

/** Writes trees as well-formed XHTML, whatever they hold. */
internal object Xhtml {
    const val XHTML_NS = "http://www.w3.org/1999/xhtml"
    private const val SVG_NS = "http://www.w3.org/2000/svg"
    private const val MATHML_NS = "http://www.w3.org/1998/Math/MathML"

    /** Elements written with nothing inside them. */
    private val DROPPED = setOf(
        "script", "noscript", "head", "title", "meta", "link", "base", "style", "iframe", "frame", "frameset",
        "guide", "reference", "embed", "object", "applet", "template", "#comment",
    )

    /** Elements whose content is kept but not the element itself. */
    private val UNWRAPPED = setOf("html", "body", "#document")

    private val NAME = Regex("[A-Za-z_][A-Za-z0-9._-]*")
    private val ALLOWED_PREFIXED = setOf("xml:lang", "xml:space", "xlink:href", "epub:type")

    /** A whole page: [head] is already-written XHTML for inside `<head>`, after the title. */
    fun document(title: String, language: String?, head: String, bodyAttrs: Map<String, String>, body: List<MNode>): String {
        val sb = StringBuilder(4096)
        sb.append("<?xml version=\"1.0\" encoding=\"utf-8\"?>\n<!DOCTYPE html>\n")
        sb.append("<html xmlns=\"").append(XHTML_NS).append("\" xmlns:epub=\"http://www.idpf.org/2007/ops\" xmlns:xlink=\"http://www.w3.org/1999/xlink\"")
        if (!language.isNullOrBlank()) {
            sb.append(" lang=\"").appendEscaped(language, true).append("\" xml:lang=\"").appendEscaped(language, true).append('"')
        }
        sb.append(">\n<head>\n<title>").appendEscaped(title, false).append("</title>\n").append(head).append("</head>\n<body")
        appendAttrs(sb, bodyAttrs, svg = false)
        sb.append(">\n")
        for (node in body) appendNode(sb, node, svg = false)
        sb.append("\n</body>\n</html>\n")
        return sb.toString()
    }

    fun appendNode(sb: StringBuilder, node: MNode, svg: Boolean) {
        when (node) {
            is MText -> sb.appendEscaped(node.text, false)
            is MElement -> appendElement(sb, node, svg)
        }
    }

    private fun appendElement(sb: StringBuilder, element: MElement, svg: Boolean) {
        var name = element.name
        val colon = name.indexOf(':')
        if (colon >= 0) {
            val prefix = name.substring(0, colon)
            name = if (prefix == "svg" && (svg || name.substring(colon + 1) == "svg")) name.substring(colon + 1) else ""
        }
        val lower = name.lowercase()
        if (lower in DROPPED && !svg) return
        if (name.isEmpty() || lower in UNWRAPPED || !NAME.matches(name)) {
            for (child in element.children) appendNode(sb, child, svg)
            return
        }
        val startsSvg = !svg && lower == "svg"
        val inSvg = svg || startsSvg
        val tag = if (inSvg) name else lower
        sb.append('<').append(tag)
        if (startsSvg) sb.append(" xmlns=\"").append(SVG_NS).append('"')
        if (!svg && lower == "math") sb.append(" xmlns=\"").append(MATHML_NS).append('"')
        appendAttrs(sb, element.attrs, inSvg)
        when {
            !inSvg && tag in Markup.VOID -> sb.append("/>")
            element.children.isEmpty() && inSvg -> sb.append("/>")
            else -> {
                sb.append('>')
                for (child in element.children) appendNode(sb, child, inSvg)
                sb.append("</").append(tag).append('>')
            }
        }
    }

    private fun appendAttrs(sb: StringBuilder, attrs: Map<String, String>, svg: Boolean) {
        val seen = HashSet<String>()
        for ((rawName, value) in attrs) {
            val name = if (svg || rawName.contains(':')) rawName else rawName.lowercase()
            val ok = if (name.contains(':')) name in ALLOWED_PREFIXED else NAME.matches(name) && !name.startsWith("xmlns") && !name.startsWith("on")
            if (!ok || !seen.add(name)) continue
            sb.append(' ').append(name).append("=\"").appendEscaped(value, true).append('"')
        }
    }

    /** Text with `& < >` (and `"` in an attribute) escaped, and characters XML forbids left out. */
    fun StringBuilder.appendEscaped(text: String, attribute: Boolean): StringBuilder {
        var k = 0
        while (k < text.length) {
            val c = text[k]
            when {
                c == '&' -> append("&amp;")
                c == '<' -> append("&lt;")
                c == '>' -> append("&gt;")
                c == '"' && attribute -> append("&quot;")
                (c == '\n' || c == '\t' || c == '\r') && attribute -> append(' ')
                c == '\n' || c == '\t' || c == '\r' -> append(c)
                c < ' ' || c == '￾' || c == '￿' -> Unit
                c.isHighSurrogate() -> {
                    val low = text.getOrNull(k + 1)
                    if (low != null && low.isLowSurrogate()) {
                        append(c).append(low)
                        k++
                    }
                }
                c.isLowSurrogate() -> Unit
                else -> append(c)
            }
            k++
        }
        return this
    }

    fun escape(text: String, attribute: Boolean = false): String = StringBuilder(text.length + 16).appendEscaped(text, attribute).toString()
}

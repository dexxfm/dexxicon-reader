package net.dexxicon.reader.core.common.ebook

/**
 * issue #889 — writes a broken page again as well-formed XHTML, in one pass. Everything is copied
 * as it's written (tags, attributes, comments, entities the page declares) except what XML
 * refuses. Unlike [Markup] and [Xhtml], which build new pages out of a MOBI's HTML, this keeps the
 * page's own head, scripts, styles, namespaces and unknown tags.
 *
 * With [html] off, tags must pair up as written, and [run] answers null when they don't. With it
 * on, tags that don't pair up are closed where HTML would close them, or left out.
 */
internal class PageRebuilder(private val s: String, private val html: Boolean) {
    private class Open(val name: String, val foreign: Boolean, val prefixes: List<String>) {
        /** Its end tag came while a block inside it was still open: it closes with that block. */
        var closeNext = false
    }

    /** An attribute, with where its value starts and ends ([from] is negative when it has none). */
    private class Attr(val name: String, val from: Int, val to: Int, val quote: Char)

    private val out = StringBuilder(s.length + s.length / 16 + 512)
    private val stack = ArrayList<Open>()
    private var i = 0
    private var gaveUp = false
    private var headSeen = false
    private var bodySeen = false
    private var docType: Xml.DocType? = null

    /** Where in [out] the root's attributes go, and the namespace prefixes nothing declares. */
    private var rootAttrs = -1
    private val undeclared = LinkedHashSet<String>()

    /** Where a `<body>` the page didn't have was written, for the attributes of a real one coming later. */
    private var madeBodyAttrs = -1
    private var lateBodyAttrs = ""

    /** Closing marks already looked for and not found, so a page full of unclosed ones isn't searched again for each. */
    private val absent = HashSet<String>()

    /** The names with an end tag somewhere in the page. */
    private val endTagNames: Set<String> by lazy {
        val names = HashSet<String>()
        var k = s.indexOf("</")
        while (k >= 0) {
            val end = Xml.nameEnd(s, k + 2)
            if (end > k + 2) names += tagName(k + 2, end).lowercase()
            k = s.indexOf("</", k + 2)
        }
        names
    }

    fun run(): String? {
        while (i < s.length && !gaveUp) {
            val lt = s.indexOf('<', i).let { if (it < 0) s.length else it }
            if (lt > i) {
                text(i, lt)
                i = lt
            } else {
                markup()
            }
        }
        if (html) popTo(0) else if (stack.isNotEmpty()) return null
        if (gaveUp || rootAttrs < 0) return null
        // The later place first: writing at the root moves it.
        if (madeBodyAttrs >= 0) out.insert(madeBodyAttrs, lateBodyAttrs)
        out.insert(rootAttrs, undeclared.joinToString("") { " xmlns:$it=\"${NAMESPACES[it] ?: "urn:prefix:$it"}\"" })
        return out.toString()
    }

    // Text

    private fun text(from: Int, to: Int) {
        val blank = (from until to).all { s[it].isWhitespace() || s[it] == '\uFEFF' }
        if (stack.isEmpty()) {
            if (blank) {
                if (out.isNotEmpty()) for (k in from until to) if (Xml.isSpace(s[k])) out.append(s[k])
                return
            }
            if (!html) {
                gaveUp = true
                return
            }
        }
        if (!blank) needBody()
        appendText(from, to, quote = null)
    }

    /** [s] from [from] to [to] as text, or as the value of an attribute in [quote]s, with what XML refuses put right. */
    private fun appendText(from: Int, to: Int, quote: Char?) {
        var k = from
        while (k < to) {
            val c = s[k]
            when {
                c == '&' -> {
                    k = appendReference(k, to, quote != null)
                    continue
                }
                c == '<' -> out.append("&lt;")
                c == '>' && quote == null && out.endsWith("]]") -> out.append("&gt;")
                c == quote -> out.append(if (c == '"') "&quot;" else "&apos;")
                Xml.isAllowed(s, k) -> out.append(c)
            }
            k++
        }
    }

    /** Writes the reference (or the bare `&`) at [at], and answers where it ends. */
    private fun appendReference(at: Int, to: Int, attribute: Boolean): Int {
        if (at + 1 < to && s[at + 1] == '#') {
            // `&#X4E07;` is fine in HTML, not in XML.
            val number = Xml.number(s, at, to, anyCase = true)
            if (number != null) {
                val (code, end) = number
                if (Xml.isAllowed(code)) out.append("&#").append(code).append(';')
                return if (end < to && s[end] == ';') end + 1 else end
            }
        } else {
            val end = minOf(Xml.nameEnd(s, at + 1), to)
            if (end > at + 1) {
                val name = s.substring(at + 1, end)
                val code = HtmlEntities.byName[name] ?: HtmlEntities.byName[name.lowercase()]
                if (end < to && s[end] == ';') {
                    val known = Xml.isPredefined(name) || docType?.entities?.contains(name) == true
                    if (known || code != null) {
                        if (known) out.append('&').append(name).append(';') else out.append("&#").append(code).append(';')
                        return end + 1
                    }
                } else if (!attribute && name in BARE_ENTITIES) {
                    out.append("&#").append(code).append(';')
                    return end
                }
            }
        }
        out.append("&amp;")
        return at + 1
    }

    // Markup

    private fun markup() {
        val next = s.getOrNull(i + 1)
        when {
            s.startsWith("<!--", i) -> comment()
            s.startsWith("<![CDATA[", i) -> cdata()
            s.startsWith("<!doctype", i, ignoreCase = true) -> docType()
            next == '?' -> instruction()
            next == '!' -> skipTo('>')
            next == '/' -> endTag()
            next != null && next != ':' && Xml.isNameStart(next) -> startTag()
            else -> literal()
        }
    }

    /** The `<` here is only a character. */
    private fun literal() {
        if (stack.isEmpty() && !html) {
            gaveUp = true
            return
        }
        needBody()
        out.append("&lt;")
        i++
    }

    private fun skipTo(end: Char) {
        val at = s.indexOf(end, i)
        i = if (at < 0) s.length else at + 1
    }

    private fun find(mark: String, from: Int): Int {
        if (mark in absent) return -1
        val at = s.indexOf(mark, from)
        if (at < 0) absent += mark
        return at
    }

    private fun comment() {
        if (s.startsWith("<!-->", i)) {
            i += 5
            return
        }
        val end = find("-->", i + 4)
        if (end < 0) return skipTo('>') // never closed: it can't be allowed to take the rest of the page
        var content = allowed(s, i + 4, end)
        while ("--" in content) content = content.replace("--", "- -")
        if (content.endsWith('-')) content += ' '
        out.append("<!--").append(content).append("-->")
        i = end + 3
    }

    private fun allowed(text: String, from: Int, to: Int): String =
        buildString(to - from) { for (k in from until to) if (Xml.isAllowed(text, k)) append(text[k]) }

    private fun cdata() {
        val end = find("]]>", i + 9)
        if (end < 0) {
            i += 9
            return
        }
        if (stack.isEmpty() && !html) {
            gaveUp = true
            return
        }
        needBody()
        out.append("<![CDATA[").append(allowed(s, i + 9, end)).append("]]>")
        i = end + 3
    }

    private fun docType() {
        val found = Xml.docType(s, i)
        if (docType == null && rootAttrs < 0) {
            docType = found ?: Xml.DocType(0, xhtml = false, entities = emptySet())
            out.append(if (found == null) "<!DOCTYPE html>" else s.substring(i, found.end))
        }
        if (found != null) i = found.end else skipTo('>')
    }

    private fun instruction() {
        val nameEnd = Xml.nameEnd(s, i + 2)
        val name = s.substring(i + 2, nameEnd)
        if (name.equals("xml", ignoreCase = true)) {
            if (out.isEmpty()) {
                val end = Xml.declarationEnd(s, i)
                out.append(if (end < 0) "<?xml version=\"1.0\" encoding=\"UTF-8\"?>" else s.substring(i, end))
            }
            return skipTo('>')
        }
        val end = find("?>", nameEnd)
        val proper = name.isNotEmpty() && ':' !in name && end >= 0 && (end == nameEnd || Xml.isSpace(s[nameEnd])) &&
            (nameEnd until end).none { s[it] == '<' || s[it] == '>' }
        // Word's `<?xml:namespace … />` never closes as one of these should.
        if (!proper) return skipTo('>')
        out.append(allowed(s, i, end + 2))
        i = end + 2
    }

    /** The tag name from [from] to [to], without a colon that isn't a prefix's. */
    private fun tagName(from: Int, to: Int): String {
        val name = s.substring(from, to)
        val colon = name.indexOf(':')
        val prefixed = colon < 0 || Xml.isPrefixColon(name, colon, 0, name.length) && !name.startsWith("xmlns:")
        return if (prefixed) name else name.replace(":", "")
    }

    // Start tags

    private fun startTag() {
        val tagStart = i
        val nameEnd = Xml.nameEnd(s, i + 1)
        val raw = tagName(i + 1, nameEnd)
        val lower = raw.lowercase()
        val attrs = ArrayList<Attr>()
        i = nameEnd
        val selfClosing = attributes(attrs)
        val foreignParent = stack.lastOrNull()?.let { it.foreign && it.name.lowercase() !in INTEGRATION } == true
        val known = foreignParent || ':' in raw || lower in ELEMENTS || lower in FOREIGN_ROOTS
        // `<万历皇帝>` or `<John>`: words in angle brackets, which a parser would take for a tag and lose.
        if (!known && !selfClosing && lower !in endTagNames && (raw.any { it >= '\u0080' } || attrs.all { it.from < 0 })) {
            i = tagStart
            return literal()
        }
        if (html) startHtml(raw, lower, attrs, selfClosing, foreignParent) else startAsWritten(raw, attrs, selfClosing)
    }

    private fun startAsWritten(raw: String, attrs: List<Attr>, selfClosing: Boolean) {
        if (stack.isEmpty() && (raw != "html" || rootAttrs >= 0)) {
            gaveUp = true
            return
        }
        // Readium needs a head to put its styles in, with an end tag of its own.
        if (stack.size == 1 && raw == "head") headSeen = true
        if (stack.size == 1 && raw == "body" && !headSeen) out.append("<head></head>")
        val structure = raw == "head" || raw == "body" || raw == "html"
        write(raw, attrs, selfClosing && !structure, foreign = false)
        if (selfClosing) {
            if (structure) popTo(stack.size - 1)
        } else if (raw == "script" || raw == "style") {
            rawContent(raw)
        }
    }

    private fun startHtml(raw: String, lower: String, attrs: List<Attr>, selfClosing: Boolean, foreignParent: Boolean) {
        if (foreignParent) {
            if (lower !in BREAKS_OUT) return write(raw, attrs, selfClosing, foreign = true)
            popTo(stack.indexOfFirst { it.foreign })
        }
        when (lower) {
            "html" -> {
                if (stack.isEmpty()) write(lower, attrs, false, foreign = false)
                return
            }
            "head" -> {
                needRoot()
                if (!headSeen && !bodySeen) {
                    headSeen = true
                    write(lower, attrs, false, foreign = false)
                    if (selfClosing) popTo(1)
                }
                return
            }
            "body" -> {
                if (!bodySeen) {
                    startBody(attrs)
                } else if (madeBodyAttrs >= 0 && lateBodyAttrs.isEmpty()) {
                    for (attr in attrs) needPrefix(attr.name, emptyList())
                    lateBodyAttrs = written(attrs, lower = true)
                }
                return
            }
        }
        if (lower in HEAD_ONLY && !bodySeen) {
            needRoot()
            if (stack.size == 1 && !headSeen) {
                headSeen = true
                write("head", emptyList(), false, foreign = false)
            }
        } else {
            needBody(block = lower in BLOCKS)
        }
        closeImplied(lower)
        // Tags nested deeper than any page means to be (one left open in every paragraph, say) go side by side.
        if (stack.size >= MAX_DEPTH) popTo(stack.size - 1)
        val foreign = lower in FOREIGN_ROOTS
        val name = if (':' in raw || foreign) raw else lower
        if (lower in Markup.VOID) return write(name, attrs, true, foreign = false)
        write(name, attrs, selfClosing, foreign)
        if (!selfClosing && (lower == "script" || lower == "style")) rawContent(name)
    }

    /** Reads the attributes from [i] past the end of the tag, and answers whether it closes itself. */
    private fun attributes(into: MutableList<Attr>): Boolean {
        while (i < s.length) {
            val c = s[i]
            when {
                c == '>' -> {
                    i++
                    return false
                }
                // The tag was never finished: the next one starts here, or the text does.
                c == '<' || c >= '\u0080' && Xml.isNameStart(c) -> return false
                c == '/' && s.getOrNull(i + 1) == '>' -> {
                    i += 2
                    return true
                }
                !Xml.isNameStart(c) -> i++
                else -> into += attribute()
            }
        }
        return false
    }

    private fun attribute(): Attr {
        val from = i
        i = Xml.nameEnd(s, i)
        val name = s.substring(from, i)
        var k = i
        while (k < s.length && s[k].isWhitespace()) k++
        if (s.getOrNull(k) != '=') return Attr(name, -1, -1, '"')
        k++
        while (k < s.length && s[k].isWhitespace()) k++
        val quote = s.getOrNull(k)
        if (quote != '"' && quote != '\'') {
            i = k
            while (i < s.length && !s[i].isWhitespace() && s[i] != '>' && s[i] != '<' && !s.startsWith("/>", i)) i++
            return Attr(name, k, i, '"')
        }
        val close = s.indexOf(quote, k + 1)
        val tagEnd = s.indexOf('>', k + 1).let { if (it < 0) s.length else it }
        // A `>` inside, then a tag, then more of a name: the quote that seems to close this one opens another.
        val missing = close < 0 || tagEnd < close && s.indexOf('<', tagEnd).let { it in 0 until close } &&
            s.getOrNull(close + 1).let { it != null && !it.isWhitespace() && it != '>' && it != '/' }
        i = if (missing) tagEnd else close + 1
        return Attr(name, k + 1, if (missing) tagEnd else close, quote)
    }

    private fun write(name: String, given: List<Attr>, selfClosing: Boolean, foreign: Boolean) {
        val attrs = given.filterNot { (it.name == "xmlns" || it.name.startsWith("xmlns:")) && it.from >= it.to }
        val prefixes = attrs.mapNotNull { attr -> attr.name.takeIf { it.startsWith("xmlns:") }?.substring(6) }
        needPrefix(name, prefixes)
        for (attr in attrs) needPrefix(attr.name, prefixes)
        out.append('<').append(name)
        val root = stack.isEmpty()
        if (root) rootAttrs = out.length
        if (attrs.none { it.name == "xmlns" }) {
            val lower = name.lowercase()
            if (root) out.append(" xmlns=\"").append(Xhtml.XHTML_NS).append('"')
            else if (foreign && lower in FOREIGN_ROOTS && !stack.last().foreign) {
                out.append(" xmlns=\"").append(NAMESPACES.getValue(lower)).append('"')
            }
        }
        out.append(written(attrs, lower = html && !foreign))
        if (selfClosing) {
            out.append("/>")
        } else {
            out.append('>')
            stack += Open(name, foreign, prefixes)
        }
    }

    /** Attributes as XML: quoted, with a value, each only once. */
    private fun written(attrs: List<Attr>, lower: Boolean): String {
        if (attrs.isEmpty()) return ""
        val seen = HashSet<String>()
        val start = out.length
        for (attr in attrs) {
            val name = if (lower && ':' !in attr.name) attr.name.lowercase() else attr.name
            val colon = name.indexOf(':')
            if (colon >= 0 && !Xml.isPrefixColon(name, colon, 0, name.length) || !seen.add(name)) continue
            out.append(' ').append(name).append('=').append(attr.quote)
            if (attr.from < 0) out.append(name) else appendText(attr.from, attr.to, attr.quote)
            out.append(attr.quote)
        }
        val text = out.substring(start)
        out.setLength(start)
        return text
    }

    private fun needPrefix(name: String, own: List<String>) {
        val prefix = name.substringBefore(':', "")
        if (prefix.isEmpty() || !Xml.isPrefixColon(name, prefix.length, 0, name.length) || prefix == "xml" || prefix == "xmlns" || prefix in own) return
        if (stack.none { prefix in it.prefixes }) undeclared += prefix
    }

    /** What's inside the `<script>` or `<style>` just opened, up to its end tag: text, whatever it looks like. */
    private fun rawContent(name: String) {
        var end = s.indexOf("</$name", i, ignoreCase = true)
        if (end < 0) end = i // never closed: it can't be allowed to take the rest of the page
        val content = s.substring(i, end)
        if (WellFormed.checkContent(content)) {
            out.append(content)
        } else {
            val plain = content.replace("<![CDATA[", "").replace("]]>", "")
            out.append("<![CDATA[").append(allowed(plain, 0, plain.length)).append("]]>")
        }
        i = end
        if (s.startsWith("</$name", end, ignoreCase = true)) skipTo('>')
        popTo(stack.size - 1)
    }

    // End tags

    private fun endTag() {
        var from = i + 2
        while (from < s.length && Xml.isSpace(s[from])) from++
        val nameEnd = Xml.nameEnd(s, from)
        val raw = tagName(from, nameEnd)
        if (!html) {
            if (raw != stack.lastOrNull()?.name) {
                gaveUp = true
                return
            }
            skipEndTag(nameEnd)
            return popTo(stack.size - 1)
        }
        if (raw.any { it >= '\u0080' } && stack.none { it.name.equals(raw, ignoreCase = true) }) return literal()
        skipEndTag(nameEnd)
        when (val lower = raw.lowercase()) {
            // What comes after the end of the page still belongs to it, so it closes when the text runs out.
            "", "html" -> Unit
            "body" -> if (bodySeen) popTo(BODY_DEPTH)
            "head" -> if (!bodySeen && stack.size > 1) popTo(1)
            // Some books write their line breaks so.
            "br" -> if (!out.endsWith("/>")) {
                needBody()
                out.append("<br/>")
            }
            else -> if (stack.lastOrNull()?.foreign == true || lower !in Markup.VOID) close(lower)
        }
    }

    private fun skipEndTag(from: Int) {
        i = from
        while (i < s.length && s[i] != '>' && s[i] != '<') i++
        if (i < s.length && s[i] == '>') i++
    }

    /** Closes the open element an end tag called [name] is for, if there's one it can reach. */
    private fun close(name: String) {
        val heading = name in HEADINGS
        val inline = name !in BLOCKS
        val boundaries = if (name in TABLE_PARTS) TABLE else CELLS
        var blocked = false
        for (k in stack.indices.reversed()) {
            if (k < floor()) break
            val open = stack[k]
            val openName = open.name.lowercase()
            if (openName == name || heading && openName in HEADINGS) {
                if (blocked) open.closeNext = true else popTo(k)
                return
            }
            if (openName in boundaries) break
            if (inline && openName in BLOCKS) blocked = true
        }
        // `<h2>Title</p>`: the wrong end tag, but it ends the title all the same.
        if (name == "p") closeOpen(HEADINGS, OTHER_BLOCKS)
    }

    /** How much of the stack must stay: the page, and its body once there is one. */
    private fun floor(): Int = if (bodySeen) BODY_DEPTH else 1

    private fun popTo(size: Int) {
        while (stack.size > size) pop()
        while (stack.size > floor() && stack.last().closeNext) pop()
    }

    private fun pop() {
        out.append("</").append(stack.removeAt(stack.lastIndex).name).append('>')
    }

    /** Closes what the start of [name] ends by itself in HTML: a `<p>` at the next block, a list item at the next. */
    private fun closeImplied(name: String) {
        if (name in Markup.CLOSES_P) closeOpen(P, CELLS)
        when (name) {
            "li" -> closeOpen(LI, LISTS)
            "dt", "dd" -> closeOpen(DEFINITIONS, LISTS)
            "tr" -> closeOpen(ROW, TABLE)
            "td", "th" -> closeOpen(CELL, ROW_OR_TABLE)
            "thead", "tbody", "tfoot" -> closeOpen(SECTION, TABLE)
            "option" -> closeOpen(OPTION, BLOCKS)
            "rb", "rt", "rp" -> closeOpen(RUBY, RUBY_PARENT)
            "a" -> closeOpen(A, BLOCKS)
        }
        // A title left open would make the whole chapter one: it ends at the next block, unless it does have an end.
        if (name in Markup.CLOSES_P && stack.any { it.name in HEADINGS } && (name in HEADINGS || !headingClosesLater())) {
            closeOpen(HEADINGS, OTHER_BLOCKS)
        }
    }

    private fun closeOpen(names: Set<String>, boundaries: Set<String>) {
        for (k in stack.indices.reversed()) {
            if (k < floor()) return
            val name = stack[k].name
            if (name in names) return popTo(k)
            if (name in boundaries) return
        }
    }

    /** Whether the open heading has an end tag of its own nearby, rather than running on into the text. */
    private fun headingClosesLater(): Boolean {
        val limit = minOf(s.length, i + 4000)
        var k = s.indexOf('<', i)
        while (k in 0 until limit) {
            val end = s.getOrNull(k + 1) == '/'
            val at = if (end) k + 2 else k + 1
            if ((s.getOrNull(at) == 'h' || s.getOrNull(at) == 'H') && s.getOrNull(at + 1) in '1'..'6') return end
            k = s.indexOf('<', k + 1)
        }
        return false
    }

    // The page around the text

    private fun needRoot() {
        if (stack.isEmpty()) write("html", emptyList(), false, foreign = false)
    }

    /** Makes sure text, or an element, lands in the body, for a page that never opened one. */
    private fun needBody(block: Boolean = false) {
        if (!html || bodySeen) return
        needRoot()
        // Inside a `<title>` it's the title's text.
        if (!block && stack.size > 1 && stack.last().name != "head") return
        startBody(emptyList())
        madeBodyAttrs = out.length - 1
    }

    private fun startBody(attrs: List<Attr>) {
        needRoot()
        popTo(1)
        if (!headSeen) out.append("<head></head>")
        headSeen = true
        write("body", attrs, false, foreign = false)
        bodySeen = true
    }

    private companion object {
        const val MAX_DEPTH = 200

        /** `<html>` and `<body>`. */
        const val BODY_DEPTH = 2

        val BARE_ENTITIES = setOf("nbsp", "amp", "lt", "gt", "quot")

        val NAMESPACES = mapOf(
            "epub" to "http://www.idpf.org/2007/ops",
            "ops" to "http://www.idpf.org/2007/ops",
            "xlink" to "http://www.w3.org/1999/xlink",
            "svg" to "http://www.w3.org/2000/svg",
            "math" to "http://www.w3.org/1998/Math/MathML",
            "mml" to "http://www.w3.org/1998/Math/MathML",
            "m" to "http://www.w3.org/1998/Math/MathML",
            "xhtml" to Xhtml.XHTML_NS,
            "html" to Xhtml.XHTML_NS,
            "h" to Xhtml.XHTML_NS,
            "xsi" to "http://www.w3.org/2001/XMLSchema-instance",
            "opf" to "http://www.idpf.org/2007/opf",
            "dc" to "http://purl.org/dc/elements/1.1/",
            "ibooks" to "http://vocabulary.itunes.apple.com/rdf/ibooks/vocabulary-extensions-1.0/",
        )

        val FOREIGN_ROOTS = setOf("svg", "math")

        /** Elements of SVG and MathML that hold HTML. */
        val INTEGRATION = setOf("foreignobject", "annotation-xml")
        val HEAD_ONLY = setOf("title", "meta", "link", "style", "base", "script")
        val HEADINGS = setOf("h1", "h2", "h3", "h4", "h5", "h6")
        val P = setOf("p")
        val A = setOf("a")
        val LI = setOf("li")
        val LISTS = setOf("ul", "ol", "menu", "dir", "dl", "table", "td", "th", "caption")
        val DEFINITIONS = setOf("dt", "dd")
        val ROW = setOf("tr")
        val CELL = setOf("td", "th")
        val SECTION = setOf("thead", "tbody", "tfoot")
        val TABLE = setOf("table")
        val ROW_OR_TABLE = setOf("tr", "table")
        val OPTION = setOf("option")
        val RUBY = setOf("rb", "rt", "rp")
        val RUBY_PARENT = setOf("ruby", "rtc")
        val CELLS = setOf("table", "td", "th", "caption")
        val TABLE_PARTS = setOf("table", "thead", "tbody", "tfoot", "tr", "td", "th", "caption", "colgroup")
        val BLOCKS = Markup.CLOSES_P + TABLE_PARTS + setOf("html", "body", "head", "legend", "hgroup", "search")
        val OTHER_BLOCKS = BLOCKS - HEADINGS

        /** HTML that can't be inside an SVG drawing: one was left open. */
        val BREAKS_OUT = Markup.CLOSES_P + setOf("body", "head", "img", "br", "span", "em", "strong", "b", "i", "ruby")

        val ELEMENTS = BLOCKS + Markup.VOID + HEAD_ONLY + setOf(
            "a", "abbr", "acronym", "applet", "audio", "b", "bdi", "bdo", "big", "blink", "button", "canvas", "cite", "code",
            "data", "datalist", "del", "dfn", "dialog", "em", "font", "frame", "frameset", "i", "iframe", "ins", "kbd", "keygen",
            "label", "map", "mark", "marquee", "meter", "nobr", "noframes", "noscript", "object", "optgroup", "option", "output",
            "picture", "progress", "q", "rb", "rp", "rt", "rtc", "ruby", "s", "samp", "select", "slot", "small", "span", "strike",
            "strong", "sub", "summary", "sup", "template", "textarea", "time", "tt", "u", "var", "video",
        )
    }
}

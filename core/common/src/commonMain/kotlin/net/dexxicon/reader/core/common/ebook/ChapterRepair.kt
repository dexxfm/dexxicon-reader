package net.dexxicon.reader.core.common.ebook

/**
 * issue #889 — EPUB chapters that aren't well-formed XML. A web view given `application/xhtml+xml`
 * refuses such a page: the reader sees the browser's red error box instead of the text. Both
 * platforms pass every XHTML file of a book through [repair] before Readium reads it, so the page,
 * search, X-Ray and reading aloud all get the same text.
 *
 * A well-formed chapter is never touched, not by a byte, so highlights and saved places in it
 * can't move. A broken one keeps everything it says: only what XML refuses is changed.
 */
object ChapterRepair {
    /** Larger files than this are left alone: no real chapter is this long, and it bounds the cost. */
    private const val MAX_BYTES = 12 * 1024 * 1024

    /** Ends every page [repair] had to rebuild. */
    private const val MARK = "<!--dexxicon:repaired-->"

    /**
     * [bytes] as a page a web view accepts, in UTF-8, or null to serve them as they are: they're
     * already fine, they can't be repaired, or they're in an encoding nothing here can read.
     */
    fun repair(bytes: ByteArray): ByteArray? {
        if (bytes.isEmpty() || bytes.size > MAX_BYTES) return null
        return try {
            val page = ChapterText.read(bytes) ?: return null
            val text = page.text.trimStart()
            val fixed = if (WellFormed.check(text)) {
                // Whitespace before the XML declaration is an error too, but it's outside the page.
                text.takeIf { page.changed || (it.length != page.text.length && it.startsWith("<?xml")) }
            } else {
                rebuild(text)
            }
            fixed?.encodeToByteArray()
        } catch (_: Throwable) {
            // Whatever went wrong (out of memory included), the page as it came is the fallback.
            null
        }
    }

    /**
     * Whether [html] is a page [repair] rebuilt. Its elements may not be the ones in the book's
     * file, so an EPUB CFI (which counts elements) means nothing between the two.
     */
    fun isRepaired(html: String): Boolean = html.endsWith(MARK)

    private fun rebuild(text: String): String? {
        // First with the tags nested just as they are; HTML's rules for tags that don't pair up
        // move things about, so they're only for a page that needs them.
        val page = PageRebuilder(text, html = false).run() ?: PageRebuilder(text, html = true).run() ?: return null
        return (page + MARK).takeIf { WellFormed.check(it) }
    }
}

/** A chapter's text, and whether it differs from what a UTF-8 reader would make of its bytes. */
internal class ChapterText(val text: String, val changed: Boolean) {
    companion object {
        /**
         * Reads a chapter in whatever encoding it's in, or null when that can't be told or read.
         * Readium takes every page for UTF-8, so one in another encoding is made UTF-8 and its
         * declaration says so.
         */
        fun read(bytes: ByteArray): ChapterText? {
            fun at(i: Int) = if (i < bytes.size) bytes[i].toInt() and 0xFF else -1
            val utf16 = when {
                at(0) == 0xFF && at(1) == 0xFE -> "utf-16le"
                at(0) == 0xFE && at(1) == 0xFF -> "utf-16be"
                at(0) == '<'.code && at(1) == 0 && at(2) > 0 && at(3) == 0 -> "utf-16le"
                at(0) == 0 && at(1) == '<'.code && at(2) == 0 && at(3) > 0 -> "utf-16be"
                else -> null
            }
            if (utf16 != null) {
                val from = if (at(0) >= 0xFE) 2 else 0
                return ChapterText(declareUtf8(TextCodecs.decode(bytes, utf16, from)), changed = true)
            }
            val from = if (at(0) == 0xEF && at(1) == 0xBB && at(2) == 0xBF) 3 else 0
            val start = CharArray(minOf(bytes.size - from, 1024)) { at(from + it).toChar() }.concatToString()
            val declared = DECLARED.find(start)?.groupValues?.get(1)?.lowercase()
            val sevenBit = declared != null && (declared.startsWith("iso-2022") || declared.startsWith("hz") || declared == "utf-7")
            if (!sevenBit) {
                val text = try {
                    bytes.decodeToString(from, bytes.size, throwOnInvalidSequence = true)
                } catch (_: CharacterCodingException) {
                    null
                }
                if (text != null) {
                    // Declared as something else, but UTF-8 all the same: the web view would believe the declaration.
                    val misdeclared = declared != null && declared != "utf-8" && declared != "utf8" && text.any { it.code >= 0x80 }
                    return if (misdeclared) ChapterText(declareUtf8(text), changed = true) else ChapterText(text, changed = false)
                }
            }
            val name = declared?.takeIf { it != "utf-8" && it != "utf8" } ?: META_CHARSET.find(start)?.groupValues?.get(1)?.lowercase()
            if (name != null && name != "utf-8" && name != "utf8") {
                val text = if (TextCodecs.isKnown(name)) TextCodecs.decode(bytes, name, from) else decodeCharset(bytes, name)
                return text?.let { ChapterText(declareUtf8(it), changed = true) }
            }
            // UTF-8 with a few bad bytes in it: each shows as "�". With many, it's another encoding.
            val text = bytes.decodeToString(from, bytes.size)
            val bad = text.count { it == '\uFFFD' }
            val other = text.count { it.code >= 0x80 } - bad
            return if (bad <= 3 || bad <= other / 10) ChapterText(text, changed = true) else null
        }

        private fun declareUtf8(text: String): String {
            val at = text.indexOf("<?xml")
            if (at < 0 || at > 16) return text
            val encoding = ENCODING.find(text, at)?.takeIf { it.range.first < text.indexOf("?>", at) } ?: return text
            return text.replaceRange(encoding.range, "encoding=\"UTF-8\"")
        }

        private val DECLARED = Regex("""^\s*<\?xml[^>]*?\sencoding\s*=\s*["']([A-Za-z0-9._:-]+)["']""")
        private val META_CHARSET = Regex("""<meta[^>]*?charset\s*=\s*["']?\s*([A-Za-z0-9._:-]+)""", RegexOption.IGNORE_CASE)
        private val ENCODING = Regex("""encoding\s*=\s*("[^"]*"|'[^']*')""")
    }
}

/** [bytes] as text in [charset], or null when this device doesn't have it or they aren't valid in it. */
internal expect fun decodeCharset(bytes: ByteArray, charset: String): String?

/** GBK and GB2312 text often holds characters only their superset GB18030 has; browsers read them so too. */
internal fun wideCharset(name: String): String = when (name.lowercase().replace('_', '-')) {
    "gbk", "x-gbk", "gb2312", "gb-2312-80", "csgb2312", "cp936", "ms936", "windows-936", "euc-cn", "chinese" -> "GB18030"
    else -> name
}

/** XML's own rules, as far as a page is concerned. */
internal object Xml {
    fun isSpace(c: Char): Boolean = c == ' ' || c == '\n' || c == '\r' || c == '\t'

    fun isNameStart(c: Char): Boolean = when {
        c < '\u0080' -> c in 'a'..'z' || c in 'A'..'Z' || c == '_' || c == ':'
        else -> c in '\u00C0'..'\u02FF' && c != '\u00D7' && c != '\u00F7' || c in '\u0370'..'\u1FFF' && c != '\u037E' ||
            c == '\u200C' || c == '\u200D' || c in '\u2070'..'\u218F' || c in '\u2C00'..'\u2FEF' || c in '\u3001'..'\uDFFF' ||
            c in '\uF900'..'\uFDCF' || c in '\uFDF0'..'\uFFFD'
    }

    fun isNameChar(c: Char): Boolean = isNameStart(c) || c in '0'..'9' || c == '-' || c == '.' || c == '\u00B7' ||
        c in '\u0300'..'\u036F' || c == '\u203F' || c == '\u2040'

    /** Whether the colon at [at] in the name from [from] to [to] is the only one, with something on both sides. */
    fun isPrefixColon(s: CharSequence, at: Int, from: Int, to: Int): Boolean {
        if (at == from || at == to - 1 || !isNameStart(s[at + 1])) return false
        for (k in at + 1 until to) if (s[k] == ':') return false
        return true
    }

    fun nameEnd(s: String, from: Int): Int {
        if (from >= s.length || !isNameStart(s[from])) return from
        var i = from + 1
        while (i < s.length && isNameChar(s[i])) i++
        return i
    }

    /** Whether the character at [i] is one XML allows: no control characters, no half of a pair. */
    fun isAllowed(s: String, i: Int): Boolean {
        val c = s[i]
        return when {
            c < ' ' -> c == '\n' || c == '\r' || c == '\t'
            c < '\uD800' -> true
            c.isHighSurrogate() -> i + 1 < s.length && s[i + 1].isLowSurrogate()
            c.isLowSurrogate() -> i > 0 && s[i - 1].isHighSurrogate()
            else -> c != '\uFFFE' && c != '\uFFFF'
        }
    }

    fun isAllowed(code: Int): Boolean =
        code == 9 || code == 10 || code == 13 || code in 0x20..0xD7FF || code in 0xE000..0xFFFD || code in 0x10000..0x10FFFF

    /**
     * The code of the number reference whose `&#` is at [i], with where its digits end; null when
     * there are none. XML takes only a small `x` for hexadecimal, HTML [anyCase].
     */
    fun number(s: String, i: Int, to: Int = s.length, anyCase: Boolean = false): Pair<Int, Int>? {
        val hex = i + 2 < to && (s[i + 2] == 'x' || anyCase && s[i + 2] == 'X')
        var k = if (hex) i + 3 else i + 2
        val start = k
        var code = 0
        while (k < to) {
            val digit = s[k].digitToIntOrNull(if (hex) 16 else 10)?.takeIf { s[k] < '\u0080' } ?: break
            if (code <= 0x10FFFF) code = code * (if (hex) 16 else 10) + digit
            k++
        }
        return if (k == start) null else code to k
    }

    private const val LITERAL = """(?:"[^"]*"|'[^']*')"""
    private const val ENCODING = "[A-Za-z][A-Za-z0-9._-]*"
    private val DECLARATION = Regex(
        """<\?xml\s+version\s*=\s*(?:"1\.[01]"|'1\.[01]')(?:\s+encoding\s*=\s*(?:"$ENCODING"|'$ENCODING'))?""" +
            """(?:\s+standalone\s*=\s*(?:"yes"|"no"|'yes'|'no'))?\s*\?>""",
    )
    private val DOCTYPE = Regex("""<!DOCTYPE\s+[A-Za-z_:][\w:.-]*(?:\s+(?:SYSTEM\s+$LITERAL|PUBLIC\s+($LITERAL)\s+$LITERAL))?\s*(\[[^\]]*]\s*)?>""")
    private val ENTITY = Regex("""<!ENTITY\s+([^\s%"'>]+)\s""")

    /** Where the XML declaration at [i] ends, or -1 when it's not a proper one. */
    fun declarationEnd(s: String, i: Int): Int = DECLARATION.matchAt(s, i)?.let { it.range.last + 1 } ?: -1

    /** The document type at [i], or null when it's not a proper one. */
    fun docType(s: String, i: Int): DocType? = DOCTYPE.matchAt(s, i)?.let { match ->
        DocType(
            end = match.range.last + 1,
            // Browsers know HTML's entities (`&nbsp;`) by themselves only under XHTML's own document types.
            xhtml = "DTD XHTML" in match.groupValues[1],
            entities = ENTITY.findAll(match.groupValues[2]).map { it.groupValues[1] }.toSet(),
        )
    }

    class DocType(val end: Int, val xhtml: Boolean, val entities: Set<String>)

    fun isPredefined(name: String): Boolean = name == "amp" || name == "lt" || name == "gt" || name == "quot" || name == "apos"
}

/** Whether a page is XML a web view takes: one pass over the text, nothing kept but the open tags. */
internal class WellFormed private constructor(private val s: String) {
    private var i = 0
    private var docType: Xml.DocType? = null

    /** Where each open element's name starts and ends. */
    private var open = IntArray(64)
    private var depth = 0

    /** Declared namespace prefixes, with the depth each was declared at. */
    private val prefixes = ArrayList<Pair<String, Int>>()

    private fun page(): Boolean {
        if (s.startsWith("<?xml") && s.length > 5 && Xml.isSpace(s[5])) {
            i = Xml.declarationEnd(s, 0)
            if (i < 0) return false
        }
        var rootSeen = false
        while (i < s.length) {
            if (s[i] != '<') {
                if (depth == 0) {
                    if (!Xml.isSpace(s[i])) return false
                    i++
                } else if (!text()) return false
                continue
            }
            when {
                s.startsWith("<!--", i) -> if (!comment()) return false
                s.startsWith("<![CDATA[", i) -> if (depth == 0 || !cdata()) return false
                s.startsWith("<?", i) -> if (!instruction()) return false
                s.startsWith("<!", i) -> {
                    if (rootSeen || docType != null) return false
                    i = Xml.docType(s, i)?.also { docType = it }?.end ?: return false
                }
                s.startsWith("</", i) -> if (!endTag()) return false
                else -> {
                    if (depth == 0 && rootSeen) return false
                    rootSeen = true
                    if (!startTag()) return false
                }
            }
        }
        return rootSeen && depth == 0
    }

    /** What's inside a `<script>` or `<style>`: anything but tags. */
    private fun content(): Boolean {
        while (i < s.length) {
            val ok = when {
                s[i] != '<' -> text()
                s.startsWith("<!--", i) -> comment()
                s.startsWith("<![CDATA[", i) -> cdata()
                else -> false
            }
            if (!ok) return false
        }
        return true
    }

    private fun text(): Boolean {
        while (i < s.length) {
            val c = s[i]
            when {
                c == '<' -> return true
                c == '&' -> if (!reference()) return false
                c == '>' && i >= 2 && s[i - 1] == ']' && s[i - 2] == ']' -> return false
                !Xml.isAllowed(s, i) -> return false
                else -> i++
            }
        }
        return true
    }

    private fun reference(): Boolean {
        val end: Int
        if (i + 1 < s.length && s[i + 1] == '#') {
            val (code, digitsEnd) = Xml.number(s, i) ?: return false
            if (!Xml.isAllowed(code)) return false
            end = digitsEnd
        } else {
            end = Xml.nameEnd(s, i + 1)
            if (end == i + 1) return false
            val name = s.substring(i + 1, end)
            if (!Xml.isPredefined(name) && docType?.let { it.xhtml || name in it.entities } != true) return false
        }
        if (end >= s.length || s[end] != ';') return false
        i = end + 1
        return true
    }

    private fun allowed(from: Int, to: Int): Boolean {
        for (k in from until to) if (!Xml.isAllowed(s, k)) return false
        return true
    }

    private fun comment(): Boolean {
        val dashes = s.indexOf("--", i + 4)
        if (dashes < 0 || s.getOrNull(dashes + 2) != '>' || !allowed(i, dashes)) return false
        i = dashes + 3
        return true
    }

    private fun cdata(): Boolean {
        val end = s.indexOf("]]>", i + 9)
        if (end < 0 || !allowed(i, end)) return false
        i = end + 3
        return true
    }

    private fun instruction(): Boolean {
        val nameEnd = Xml.nameEnd(s, i + 2)
        if (nameEnd == i + 2 || s.substring(i + 2, nameEnd).equals("xml", ignoreCase = true)) return false
        val end = s.indexOf("?>", nameEnd)
        if (end < 0 || (end > nameEnd && !Xml.isSpace(s[nameEnd])) || !allowed(i, end)) return false
        i = end + 2
        return true
    }

    private fun endTag(): Boolean {
        if (depth == 0) return false
        val from = open[depth * 2 - 2]
        val length = open[depth * 2 - 1] - from
        if (!s.regionMatches(i + 2, s, from, length)) return false
        i += 2 + length
        while (i < s.length && Xml.isSpace(s[i])) i++
        if (i >= s.length || s[i] != '>') return false
        i++
        closed()
        return true
    }

    private fun closed() {
        while (prefixes.isNotEmpty() && prefixes.last().second == depth) prefixes.removeAt(prefixes.lastIndex)
        depth--
    }

    private fun startTag(): Boolean {
        val nameStart = i + 1
        i = Xml.nameEnd(s, nameStart)
        if (i == nameStart) return false
        if (depth * 2 + 2 > open.size) open = open.copyOf(open.size * 2)
        open[depth * 2] = nameStart
        open[depth * 2 + 1] = i
        depth++
        // Attribute names as start and end: a page's tags have few, so comparing each is cheapest.
        var attrs: IntArray? = null
        var count = 0
        while (true) {
            val before = i
            while (i < s.length && Xml.isSpace(s[i])) i++
            if (i >= s.length) return false
            val c = s[i]
            if (c == '>') {
                i++
                break
            }
            if (c == '/') {
                if (s.getOrNull(i + 1) != '>') return false
                i += 2
                val ok = declared(nameStart, attrs, count)
                closed()
                return ok
            }
            if (i == before) return false
            val from = i
            i = Xml.nameEnd(s, i)
            val to = i
            if (to == from) return false
            val names = attrs?.let { if (count * 2 == it.size) it.copyOf(count * 4) else it } ?: IntArray(16)
            attrs = names
            for (k in 0 until count) {
                if (names[k * 2 + 1] - names[k * 2] == to - from && s.regionMatches(names[k * 2], s, from, to - from)) return false
            }
            names[count * 2] = from
            names[count * 2 + 1] = to
            count++
            while (i < s.length && Xml.isSpace(s[i])) i++
            if (i >= s.length || s[i] != '=') return false
            i++
            while (i < s.length && Xml.isSpace(s[i])) i++
            val quote = s.getOrNull(i) ?: return false
            if (quote != '"' && quote != '\'') return false
            i++
            val value = i
            while (true) {
                if (i >= s.length) return false
                val v = s[i]
                when {
                    v == quote -> break
                    v == '<' -> return false
                    v == '&' -> if (!reference()) return false
                    !Xml.isAllowed(s, i) -> return false
                    else -> i++
                }
            }
            i++
            if (s.startsWith("xmlns:", from)) {
                if (i - 1 == value) return false // a prefix can't stand for nothing
                prefixes += s.substring(from + 6, to) to depth
            }
        }
        return declared(nameStart, attrs, count)
    }

    /** Whether every namespace prefix in a start tag is declared. A web view shows its error box over one that isn't. */
    private fun declared(nameStart: Int, attrs: IntArray?, count: Int): Boolean {
        if (s.startsWith("xmlns:", nameStart) || !declared(nameStart, open[depth * 2 - 1])) return false
        for (k in 0 until count) if (!declared(attrs!![k * 2], attrs[k * 2 + 1])) return false
        return true
    }

    private fun declared(from: Int, to: Int): Boolean {
        for (k in from until to) {
            if (s[k] != ':') continue
            if (!Xml.isPrefixColon(s, k, from, to)) return false
            val prefix = s.substring(from, k)
            return prefix == "xml" || prefix == "xmlns" || prefixes.any { it.first == prefix }
        }
        return true
    }

    companion object {
        fun check(page: String): Boolean = WellFormed(page).page()

        /** Whether [content] can stand inside a `<script>` or `<style>` as it is. */
        fun checkContent(content: String): Boolean = WellFormed(content).content()
    }
}

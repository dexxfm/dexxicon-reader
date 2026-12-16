package net.dexxicon.reader.core.common.ebook

/**
 * issue #620 — FictionBook 2 to an [EpubBook]. The main body's top-level sections become pages
 * (long ones cut further, see [Pages]); further bodies (notes, comments) become one page of
 * notes that note links point to. Pictures come from the book's `<binary>` elements. The
 * element mapping follows foliate-js's fb2.js (MIT).
 */
internal object Fb2Converter {
    private const val CSS = "fb2.css"
    private const val NOTES = "notes.xhtml"

    fun convert(input: ByteArray): EpubBook {
        val data = if (ZipReader.isZip(input)) unzip(input) else input
        val doc = Markup.parse(decode(data), html = false)
        for (e in doc.descendants()) e.name = e.name.substringAfter(':')
        val root = doc.descendants().firstOrNull { it.name == "FictionBook" } ?: throw EbookException.Damaged("not a FictionBook")

        val images = HashMap<String, String>()
        val resources = ArrayList<EpubResource>()
        root.childElements("binary").forEachIndexed { i, bin ->
            val id = bin["id"] ?: return@forEachIndexed
            val bytes = Base64Lenient.decode(bin.textContent())
            val (ext, mime) = MediaSniffer.image(bytes) ?: MediaSniffer.imageForMime(bin["content-type"]) ?: return@forEachIndexed
            val name = "image${(i + 1).pad(4)}.$ext"
            images[id] = name
            resources += EpubResource(name, mime, bytes)
        }

        val description = root.firstChild("description")
        val info = description?.firstChild("title-info")
        val title = info?.firstChild("book-title")?.textContent()?.normalizeSpace()?.takeIf { it.isNotEmpty() } ?: "Untitled"
        val authors = info?.childElements("author").orEmpty().mapNotNull(::person)
        val language = info?.firstChild("lang")?.textContent()?.trim()?.takeIf { it.isNotEmpty() } ?: "und"
        val cover = info?.firstChild("coverpage")?.descendants()?.firstOrNull { it.name == "image" }?.let { imageFile(it, images) }
        val documentId = description?.firstChild("document-info")?.firstChild("id")?.textContent()?.trim()?.takeIf { it.isNotEmpty() }

        val converter = Converter(images)
        val bodies = root.childElements("body")
        val main = bodies.firstOrNull() ?: throw EbookException.Damaged("FictionBook has no body")
        val groups = ArrayList<List<MNode>>()
        val front = ArrayList<MNode>()
        for (child in main.children) {
            if (child is MElement && child.name == "section") {
                if (front.isNotEmpty()) groups += ArrayList(front).also { front.clear() }
                groups += converter.node(child, depth = 1)
            } else {
                front += converter.node(child, depth = 0)
            }
        }
        if (front.isNotEmpty()) groups += front
        val pages = ArrayList<List<MNode>>()
        for (group in groups) {
            if (group.none { it is MElement || (it is MText && it.text.isNotBlank()) }) continue
            pages += Pages.split(group, isBreak = { false })
        }
        if (pages.isEmpty()) pages += listOf(MElement("p"))
        val names = pages.indices.map { "text${(it + 1).pad(4)}.xhtml" }.toMutableList()

        val notesBodies = bodies.drop(1)
        var notesTitle: String? = null
        if (notesBodies.isNotEmpty()) {
            val notes = ArrayList<MNode>()
            for (body in notesBodies) notes += converter.notes(body)
            notesTitle = notesBodies.firstNotNullOfOrNull { b ->
                b.firstChild("title")?.textContent()?.normalizeSpace()?.takeIf { it.isNotEmpty() }
            } ?: "Notes"
            pages += notes
            names += NOTES
        }
        Pages.linkAcross(pages, names)
        val ids = Pages.idsByPage(pages)

        val toc = ArrayList<TocEntry>()
        for (page in pages.take(if (notesBodies.isNotEmpty()) pages.size - 1 else pages.size)) {
            for (node in page) if (node is MElement) toc += sectionToc(node, ids, names)
        }
        if (notesTitle != null) toc += TocEntry(notesTitle, NOTES)

        val head = "<link rel=\"stylesheet\" type=\"text/css\" href=\"$CSS\"/>\n"
        val chapters = pages.mapIndexed { i, page ->
            EpubChapter(names[i], Xhtml.document(title, language, head, emptyMap(), page))
        }
        return EpubBook(
            identifier = documentId?.let { "urn:fb2:$it" } ?: "urn:fb2:${Crc32.of(input)}",
            title = title,
            authors = authors,
            language = language,
            publisher = description?.firstChild("publish-info")?.firstChild("publisher")?.textContent()?.normalizeSpace()?.takeIf { it.isNotEmpty() },
            description = info?.firstChild("annotation")?.textContent()?.normalizeSpace()?.takeIf { it.isNotEmpty() },
            date = info?.firstChild("date")?.let { it["value"] ?: it.textContent().normalizeSpace() }?.takeIf { it.isNotEmpty() },
            subjects = info?.childElements("genre").orEmpty().map { it.textContent().trim() }.filter { it.isNotEmpty() },
            chapters = withCoverPage(chapters, cover, title, language, fixedLayout = false),
            resources = listOf(EpubResource(CSS, "text/css", STYLES.encodeToByteArray())) + resources,
            toc = toc,
            coverImage = cover,
            source = "fb2",
        )
    }

    /** The book's XML as text, in the encoding its byte-order mark or XML declaration names. */
    fun decode(bytes: ByteArray): String {
        if (bytes.size >= 3 && bytes.u8(0) == 0xEF && bytes.u8(1) == 0xBB && bytes.u8(2) == 0xBF) return TextCodecs.decode(bytes, "utf-8", 3)
        if (bytes.size >= 2 && bytes.u8(0) == 0xFF && bytes.u8(1) == 0xFE) return TextCodecs.decode(bytes, "utf-16le", 2)
        if (bytes.size >= 2 && bytes.u8(0) == 0xFE && bytes.u8(1) == 0xFF) return TextCodecs.decode(bytes, "utf-16be", 2)
        if (bytes.size >= 2 && bytes.u8(0) == 0 && bytes.u8(1) == '<'.code) return TextCodecs.decode(bytes, "utf-16be")
        if (bytes.size >= 2 && bytes.u8(0) == '<'.code && bytes.u8(1) == 0) return TextCodecs.decode(bytes, "utf-16le")
        val head = bytes.latin1(0, minOf(bytes.size, 256))
        val declared = Regex("^\\s*<\\?xml[^>]*encoding\\s*=\\s*[\"']([A-Za-z0-9._-]+)[\"']").find(head)?.groupValues?.get(1)
        return TextCodecs.decode(bytes, declared?.takeIf(TextCodecs::isKnown) ?: "utf-8")
    }

    /** The FB2 file in a `.fb2.zip`: the first entry named `.fb2`, else the first entry. */
    private fun unzip(input: ByteArray): ByteArray {
        val entries = ZipReader.entries(input).filter { !it.name.endsWith("/") }
        val entry = entries.firstOrNull { it.name.lowercase().endsWith(".fb2") } ?: entries.firstOrNull()
            ?: throw EbookException.Damaged("empty ZIP")
        return ZipReader.read(input, entry)
    }

    private fun person(e: MElement): String? {
        fun part(name: String) = e.firstChild(name)?.textContent()?.normalizeSpace().orEmpty()
        val full = listOf(part("first-name"), part("middle-name"), part("last-name")).filter { it.isNotEmpty() }.joinToString(" ")
        return full.ifEmpty { part("nickname") }.takeIf { it.isNotEmpty() }
    }

    private fun href(e: MElement): String? = e.attrs.entries.firstOrNull { it.key == "href" || it.key.endsWith(":href") }?.value

    private fun imageFile(e: MElement, images: Map<String, String>): String? =
        href(e)?.let { h -> images[h.removePrefix("#")] }

    /** Contents entries for a page's sections that have titles, nested as the sections are. */
    private fun sectionToc(node: MElement, ids: Map<String, Int>, names: List<String>): List<TocEntry> {
        if (node.name != "section") return node.childElements().flatMap { sectionToc(it, ids, names) }
        val children = node.childElements().flatMap { sectionToc(it, ids, names) }
        val id = node["id"]
        val label = node.childElements("div").firstOrNull { it["class"] == "title" }?.textContent()?.normalizeSpace()
        if (id == null || label.isNullOrEmpty()) return children
        val page = ids[id] ?: return children
        return listOf(TocEntry(label, names[page] + "#" + id, children))
    }

    private class Converter(val images: Map<String, String>) {
        private var sectionCount = 0

        fun node(n: MNode, depth: Int, inline: Boolean = false): List<MNode> = when (n) {
            is MText -> if (!inline && n.text.isBlank()) emptyList() else listOf(n)
            is MElement -> element(n, depth, inline)
        }

        private fun children(e: MElement, depth: Int, inline: Boolean) = e.children.flatMapTo(ArrayList()) { node(it, depth, inline) }

        private fun el(name: String, cls: String?, source: MElement, kids: MutableList<MNode>): MElement {
            val out = MElement(name, children = kids)
            source["id"]?.let { out["id"] = it }
            if (cls != null) out["class"] = cls
            return out
        }

        fun element(e: MElement, depth: Int, inline: Boolean): List<MNode> {
            val result: MElement = when (e.name) {
                "section" -> {
                    val out = el("section", "section", e, children(e, depth + 1, false))
                    if (out["id"] == null) out["id"] = "dx-section-${++sectionCount}"
                    out
                }
                "title" -> {
                    val level = depth.coerceIn(1, 6)
                    val kids = e.children.flatMapTo(ArrayList<MNode>()) { c ->
                        if (c is MElement && c.name == "p") listOf(el("h$level", null, c, children(c, depth, true)))
                        else node(c, depth, false)
                    }
                    el("div", if (depth == 0) "title book-title" else "title", e, kids)
                }
                "subtitle" -> el("p", "subtitle", e, children(e, depth, true))
                "p" -> el("p", null, e, children(e, depth, true))
                "v" -> el("p", "v", e, children(e, depth, true))
                "text-author" -> el("p", "text-author", e, children(e, depth, true))
                "date" -> el("p", "date", e, children(e, depth, true))
                "empty-line" -> MElement("br", linkedMapOf("class" to "empty-line"))
                "epigraph" -> el("blockquote", "epigraph", e, children(e, depth, false))
                "cite" -> el("blockquote", "cite", e, children(e, depth, false))
                "poem" -> el("div", "poem", e, children(e, depth, false))
                "stanza" -> el("div", "stanza", e, children(e, depth, false))
                "annotation" -> el("div", "annotation", e, children(e, depth, false))
                "table" -> el("table", null, e, children(e, depth, false))
                "tr" -> el("tr", null, e, children(e, depth, false))
                "td", "th" -> el(e.name, null, e, children(e, depth, true)).also { out ->
                    for (a in listOf("colspan", "rowspan", "align", "valign")) e[a]?.let { out[a] = it }
                }
                "strong" -> el("strong", null, e, children(e, depth, true))
                "emphasis" -> el("em", null, e, children(e, depth, true))
                "strikethrough" -> el("s", null, e, children(e, depth, true))
                "sub", "sup", "code" -> el(e.name, null, e, children(e, depth, true))
                "style" -> el("span", null, e, children(e, depth, true))
                "a" -> el("a", null, e, children(e, depth, true)).also { out ->
                    href(e)?.let { out["href"] = it }
                    if (e["type"] == "note") {
                        out["epub:type"] = "noteref"
                        out["class"] = "noteref"
                    }
                }
                "image" -> {
                    val file = images[href(e)?.removePrefix("#") ?: ""] ?: return emptyList()
                    val img = MElement("img", linkedMapOf("src" to file, "alt" to (e["alt"] ?: e["title"] ?: "")))
                    e["id"]?.let { img["id"] = it }
                    if (inline) img else MElement("div", linkedMapOf("class" to "image"), mutableListOf(img))
                }
                else -> return children(e, depth, inline)
            }
            return listOf(result)
        }

        /** A notes body: its title, then each note as an aside the note links can show. */
        fun notes(body: MElement): List<MNode> {
            val out = ArrayList<MNode>()
            for (child in body.children) {
                if (child !is MElement) continue
                if (child.name == "section") {
                    val aside = el("aside", "note", child, children(child, 2, false))
                    aside["epub:type"] = "footnote"
                    out += aside
                } else {
                    out += node(child, 1)
                }
            }
            return out
        }
    }

    private const val STYLES = """.title { margin: 1.5em 0 1em; text-align: center; }
.title h1, .title h2, .title h3, .title h4, .title h5, .title h6 { margin: 0.2em 0; text-indent: 0; }
p { margin: 0; text-indent: 1.5em; }
.subtitle { margin: 1em 0; text-align: center; font-weight: bold; text-indent: 0; }
.epigraph { margin: 1em 0 1em 25%; font-style: italic; }
.cite { margin: 1em 2em; }
.text-author { text-align: right; font-style: italic; text-indent: 0; }
.poem { margin: 1em 0 1em 2em; }
.stanza { margin: 1em 0; }
.v, .date { text-indent: 0; }
.image { margin: 1em 0; text-align: center; text-indent: 0; }
img { max-width: 100%; }
a.noteref { vertical-align: super; font-size: 0.75em; line-height: 1; text-decoration: none; }
aside.note { margin: 1em 0; }
"""
}

/** Base64 that skips line breaks and anything else outside the alphabet, as FB2 binaries need. */
internal object Base64Lenient {
    private val values = IntArray(128) { -1 }.also { t ->
        "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/".forEachIndexed { i, c -> t[c.code] = i }
        t['-'.code] = 62
        t['_'.code] = 63
    }

    fun decode(text: String): ByteArray {
        val out = ByteBuilder(text.length * 3 / 4 + 4)
        var buffer = 0
        var bits = 0
        for (c in text) {
            if (c == '=') break
            val v = if (c.code < 128) values[c.code] else -1
            if (v < 0) continue
            buffer = (buffer shl 6) or v
            bits += 6
            if (bits >= 8) {
                bits -= 8
                out.add(buffer shr bits)
                buffer = buffer and ((1 shl bits) - 1)
            }
        }
        return out.toByteArray()
    }
}

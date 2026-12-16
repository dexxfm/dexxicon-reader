package net.dexxicon.reader.core.common.ebook

/**
 * issue #620 — MOBI 6, KF8 (AZW3) and combined files to an [EpubBook]. A combined file's KF8
 * part is used (it has the publisher's styles); its MOBI 6 part only when the KF8 part can't
 * be read. Ported from foliate-js's mobi.js (MIT), with calibre's MOBI reader as the reference
 * for how KF8 positions point into the text.
 */
internal object MobiConverter {
    fun convert(pdb: Pdb): EpubBook {
        val first = MobiHeader(pdb.record(0))
        if (first.isProtected) throw EbookException.CopyProtected()
        if (!first.hasMobi) return PlainPalmDoc.convert(pdb, first)
        if (first.version >= 8) return Kf8(pdb, first, first, 0).convert()
        val boundary = first.exth?.number(121)?.toInt()
        if (boundary != null && boundary in 1 until pdb.count) {
            val kf8 = MobiHeader(pdb.record(boundary))
            if (kf8.isProtected) throw EbookException.CopyProtected()
            if (kf8.hasMobi && kf8.version >= 8) {
                try {
                    return Kf8(pdb, first, kf8, boundary).convert()
                } catch (e: EbookException.CopyProtected) {
                    throw e
                } catch (_: Exception) {
                    // A damaged KF8 part: the MOBI 6 part has the same book.
                }
            }
        }
        return Mobi6(pdb, first).convert()
    }
}

internal fun Int.pad(width: Int): String = toString().padStart(width, '0')

/** The book's images and fonts, written under names that follow their record numbers. */
internal class MobiResources(private val pdb: Pdb, private val base: Int) {
    private val loaded = HashMap<Int, EpubResource?>()

    /** The file name of resource [index] (0-based), or null when it isn't an image or a font. */
    fun file(index: Int): String? {
        if (index < 0 || base < 0) return null
        return loaded.getOrPut(index) { load(index) }?.fileName
    }

    private fun load(index: Int): EpubResource? {
        val record = pdb.record(base + index)
        if (record.size < 4) return null
        if (record.latin1(0, 4) == "FONT") {
            val font = runCatching { MobiFont.decode(record) }.getOrNull() ?: return null
            val (ext, mime) = MediaSniffer.font(font)
            return EpubResource("font${(index + 1).pad(5)}.$ext", mime, font)
        }
        val (ext, mime) = MediaSniffer.image(record) ?: return null
        return EpubResource("image${(index + 1).pad(5)}.$ext", mime, record)
    }

    fun all(): List<EpubResource> = loaded.values.filterNotNull().sortedBy { it.fileName }
}

/** Title, authors and the rest, from a MOBI header's EXTH block. */
internal class MobiMetadata(header: MobiHeader, pdb: Pdb) {
    private val exth = header.exth
    private fun clean(s: String?) = s?.let { Markup.decodeEntities(it).normalizeSpace() }?.takeIf { it.isNotEmpty() }

    val title: String = clean(exth?.string(503)) ?: clean(header.fullName) ?: clean(pdb.data.latin1(0, 32).substringBefore('\u0000')) ?: "Untitled"
    val authors: List<String> = exth?.all(100).orEmpty().mapNotNull(::clean)
    val language: String = exth?.string(524)?.trim() ?: header.language ?: "und"
    val publisher = clean(exth?.string(101))
    val description = exth?.string(103)?.let { Markup.parse(it, html = true).textContent().normalizeSpace() }?.takeIf { it.isNotEmpty() }
    val date = clean(exth?.string(106))
    val subjects = exth?.all(105).orEmpty().mapNotNull(::clean)
    val identifier: String = clean(exth?.string(113))?.let { "urn:mobi-asin:$it" }
        ?: clean(exth?.string(104))?.let { "urn:isbn:$it" }
        ?: "urn:mobi:${header.uid}"
    val coverIndex: Int? = (exth?.number(201) ?: exth?.number(202))?.toInt()
    val fixedLayout = exth?.string(122)?.trim().equals("true", ignoreCase = true)
    val rightToLeft = exth?.string(527)?.trim().equals("rtl", ignoreCase = true)
}

/** A cover page goes first unless the book's first page already shows the cover. */
internal fun withCoverPage(chapters: List<EpubChapter>, cover: String?, title: String, language: String, fixedLayout: Boolean): List<EpubChapter> {
    if (cover == null || fixedLayout) return chapters
    val first = chapters.firstOrNull()?.content.orEmpty()
    if (first.contains("src=\"$cover\"") || first.contains("href=\"$cover\"")) return chapters
    return listOf(EpubWriter.coverPage(cover, title, language)) + chapters
}

private const val MOBI_CSS = "mobi.css"
private const val MOBI_STYLES = "blockquote { margin: 0 0 0 1em; }\nimg { max-width: 100%; }\n"

/** MOBI 6: one HTML text, `filepos` links (byte offsets into it) and `recindex` images. */
private class Mobi6(private val pdb: Pdb, private val header: MobiHeader) {
    private val meta = MobiMetadata(header, pdb)
    private val resources = MobiResources(pdb, header.resourceStart)

    fun convert(): EpubBook {
        val raw = MobiText.read(pdb, header, 0)
        val ncx = runCatching { if (header.ncxIndex >= 0) MobiIndex.read(pdb, header.ncxIndex) else null }.getOrNull()
        val latin = raw.latin1()
        val targets = HashSet<Int>()
        FILEPOS.findAll(latin).forEach { m -> m.groupValues[1].toIntOrNull()?.let(targets::add) }
        ncx?.entries?.forEach { e -> e.tag(1)?.toInt()?.let(targets::add) }
        val text = TextCodecs.decode(withAnchors(raw, latin, targets), header.encoding)
        val doc = Markup.parse(text, html = true)
        val guide = doc.descendants().filter { it.name == "reference" }.toList()
        val body = doc.descendants().firstOrNull { it.name == "body" } ?: doc
        for (e in body.descendants().toList()) transform(e)
        val headingToc = if (ncx == null || ncx.entries.isEmpty()) headingTargets(body) else emptyList()

        val pages = Pages.split(body.children, isBreak = { it.name == "mbp:pagebreak" || it.name == "pagebreak" })
        val names = pages.indices.map { "text${(it + 1).pad(4)}.xhtml" }
        Pages.linkAcross(pages, names)
        val ids = Pages.idsByPage(pages)
        fun hrefOf(id: String): String? = ids[id]?.let { names[it] + "#" + id }

        val toc = when {
            ncx != null && ncx.entries.isNotEmpty() -> ncxToc(ncx) { e -> e.tag(1)?.let { hrefOf("filepos$it") } }
            else -> guideToc(guide, pages, names, ids) ?: headingToc.mapNotNull { (id, label) -> hrefOf(id)?.let { TocEntry(label, it) } }
        }
        val head = "<link rel=\"stylesheet\" type=\"text/css\" href=\"$MOBI_CSS\"/>\n"
        val chapters = pages.mapIndexed { i, page ->
            EpubChapter(names[i], Xhtml.document(meta.title, meta.language, head, emptyMap(), page))
        }
        val cover = meta.coverIndex?.let(resources::file)
        return EpubBook(
            identifier = meta.identifier,
            title = meta.title,
            authors = meta.authors,
            language = meta.language,
            publisher = meta.publisher,
            description = meta.description,
            date = meta.date,
            subjects = meta.subjects,
            chapters = withCoverPage(chapters, cover, meta.title, meta.language, fixedLayout = false),
            resources = listOf(EpubResource(MOBI_CSS, "text/css", MOBI_STYLES.encodeToByteArray())) + resources.all(),
            toc = toc,
            coverImage = cover,
            source = "mobi",
        )
    }

    /** The text with an `<a id="fileposN">` at each offset a link points to, moved out of any tag it falls in. */
    private fun withAnchors(raw: ByteArray, latin: String, targets: Set<Int>): ByteArray {
        val out = ByteBuilder(raw.size + targets.size * 32)
        var copied = 0
        for (t in targets.sorted()) {
            if (t < 0 || t > raw.size) continue
            var p = t
            val lt = latin.lastIndexOf('<', p - 1)
            val gt = latin.lastIndexOf('>', p - 1)
            if (lt > gt) p = lt
            // Not inside a character reference, nor a UTF-8 sequence.
            var amp = p - 1
            while (amp >= 0 && p - amp < 12 && latin[amp] != '&' && latin[amp] != ';') amp--
            if (amp >= 0 && p - amp < 12 && latin[amp] == '&') p = amp
            while (p > 0 && p < raw.size && (raw[p].toInt() and 0xC0) == 0x80) p--
            if (p < copied) p = copied
            out.add(raw, copied, p)
            out.add("<a id=\"filepos$t\"></a>".ascii())
            copied = p
        }
        out.add(raw, copied, raw.size)
        return out.toByteArray()
    }

    private fun transform(e: MElement) {
        e.attrs.remove("filepos")?.let { pos -> if (e.name == "a") e["href"] = "#filepos${pos.trimStart('0').ifEmpty { "0" }}" }
        if (e.name == "a" && e["id"] == null) e["name"]?.let { e["id"] = it }
        if (e.name == "img") {
            val index = (e["recindex"] ?: e["hirecindex"] ?: e["lowrecindex"])?.trim()?.toIntOrNull()
            listOf("recindex", "hirecindex", "lowrecindex").forEach(e.attrs::remove)
            val file = index?.let { resources.file(it - 1) }
            if (file == null) e.name = "#comment" else e["src"] = file
        }
        if (e.name == "p" || e.name == "div" || e.name == "blockquote") {
            val styles = ArrayList<String>()
            e.attrs.remove("width")?.let { w -> styles += "text-indent: ${cssLength(w)}" }
            e.attrs.remove("height")?.let { h ->
                val length = cssLength(h)
                styles += if (length.startsWith("-")) "margin-bottom: ${length.drop(1)}" else "margin-top: $length"
            }
            if (styles.isNotEmpty()) e["style"] = (listOfNotNull(e["style"]?.trimEnd(';')) + styles).joinToString("; ")
        }
    }

    private fun cssLength(raw: String): String {
        val v = raw.trim()
        return if (v.isNotEmpty() && v.all { it.isDigit() || it == '-' || it == '.' }) "${v}px" else v
    }

    /** Ids for the book's headings, when it has no contents of its own: (id, label). */
    private fun headingTargets(body: MElement): List<Pair<String, String>> {
        var n = 0
        return body.descendants().filter { it.name == "h1" || it.name == "h2" }.mapNotNull { h ->
            val label = h.textContent().normalizeSpace().takeIf { it.isNotEmpty() } ?: return@mapNotNull null
            val id = h["id"] ?: "dx-heading-${++n}".also { h["id"] = it }
            id to label
        }.toList()
    }

    /** The contents from the page the guide names as the table of contents: each link on it, in order. */
    private fun guideToc(guide: List<MElement>, pages: List<List<MNode>>, names: List<String>, ids: Map<String, Int>): List<TocEntry>? {
        val ref = guide.firstOrNull { it["type"]?.lowercase()?.split(' ')?.contains("toc") == true } ?: return null
        val pos = ref["filepos"]?.trimStart('0')?.ifEmpty { "0" } ?: return null
        val page = ids["filepos$pos"] ?: return null
        val nodes = pages[page]
        var started = false
        val entries = ArrayList<TocEntry>()
        for (node in nodes) {
            if (node !is MElement) continue
            for (e in sequenceOf(node) + node.descendants()) {
                if (e["id"] == "filepos$pos") started = true
                if (!started || e.name != "a") continue
                val href = e["href"] ?: continue
                if (href.startsWith("#") || names.any { href.startsWith(it) }) {
                    val label = e.textContent().normalizeSpace()
                    if (label.isNotEmpty()) entries += TocEntry(label, if (href.startsWith("#")) names[page] + href else href)
                }
            }
        }
        return entries.takeIf { it.isNotEmpty() }
    }

    companion object {
        val FILEPOS = Regex("filepos\\s*=\\s*['\"]?0*(\\d+)", RegexOption.IGNORE_CASE)
    }
}

/** A MOBI index used as contents: level-0 entries with their children. */
internal fun ncxToc(ncx: MobiIndex, hrefOf: (MobiIndex.Entry) -> String?): List<TocEntry> {
    val entries = ncx.entries
    val children = HashMap<Int, MutableList<Int>>()
    val roots = ArrayList<Int>()
    entries.forEachIndexed { i, e ->
        val parent = e.tag(21)?.toInt()
        if (parent != null && parent in entries.indices && parent != i) children.getOrPut(parent) { ArrayList() } += i
        else if ((e.tag(4) ?: 0L) == 0L || parent == null) roots += i
    }
    fun build(i: Int, depth: Int): TocEntry? {
        val e = entries[i]
        val href = hrefOf(e) ?: return null
        val label = ncx.strings[e.tag(3)?.toInt() ?: -1]?.let { Markup.decodeEntities(it).normalizeSpace() }.orEmpty()
        val kids = if (depth > 8) emptyList() else children[i].orEmpty().mapNotNull { build(it, depth + 1) }
        return TocEntry(label, href, kids)
    }
    return roots.mapNotNull { build(it, 0) }
}

/** A PalmDOC text without a MOBI header (`TEXtREAd`): plain text, one paragraph a line. */
private object PlainPalmDoc {
    fun convert(pdb: Pdb, header: MobiHeader): EpubBook {
        val text = TextCodecs.decode(MobiText.read(pdb, header, 0), "windows-1252")
        val paragraphs = text.split('\n').map { it.trimEnd('\r') }.filter { it.isNotBlank() }
            .map { MElement("p", children = mutableListOf(MText(it))) }
        val title = pdb.data.latin1(0, 32).substringBefore('\u0000').trim().ifEmpty { "Untitled" }
        val pages = Pages.split(paragraphs, isBreak = { false })
        val names = pages.indices.map { "text${(it + 1).pad(4)}.xhtml" }
        return EpubBook(
            identifier = "urn:palmdoc:${Crc32.of(pdb.data)}",
            title = title,
            authors = emptyList(),
            language = "und",
            chapters = pages.mapIndexed { i, page -> EpubChapter(names[i], Xhtml.document(title, null, "", emptyMap(), page)) },
            resources = emptyList(),
            toc = emptyList(),
            source = "palmdoc",
        )
    }
}

/**
 * KF8: the text is split into skeleton files with fragments to insert into them; links are
 * `kindle:pos:fid:F:off:O` (fragment F, byte O), resources `kindle:embed:N` and styles
 * `kindle:flow:N`, all base-32.
 */
private class Kf8(private val pdb: Pdb, first: MobiHeader, private val header: MobiHeader, private val start: Int) {
    private val meta = MobiMetadata(header, pdb)
    private val resources = MobiResources(pdb, first.resourceStart)
    private val flowFiles = HashMap<Int, EpubResource>()
    private lateinit var flows: List<ByteArray>

    private class Part(val bytes: ByteArray, val start: Int, val end: Int)
    private class Frag(val insertPos: Int, val length: Int)

    fun convert(): EpubBook {
        val raw = MobiText.read(pdb, header, start)
        flows = readFlows(raw)
        val text = flows[0]
        val skel = MobiIndex.read(pdb, start + header.skelIndex)
        val fragIndex = MobiIndex.read(pdb, start + header.fragIndex)
        val frags = fragIndex.entries.map { e ->
            Frag(insertPos = e.name.trim().toIntOrNull() ?: 0, length = e.tag(6, 1)?.toInt() ?: 0)
        }
        val parts = ArrayList<Part>()
        var fragPtr = 0
        for (s in skel.entries) {
            val count = s.tag(1)?.toInt() ?: 0
            val skelPos = s.tag(6, 0)?.toInt() ?: 0
            val skelLen = s.tag(6, 1)?.toInt() ?: 0
            var base = skelPos + skelLen
            val assembled = ByteBuilder()
            var skeleton = text.slice(skelPos, base)
            repeat(count) {
                val frag = frags.getOrNull(fragPtr++) ?: return@repeat
                val piece = text.slice(base, base + frag.length)
                val insert = (frag.insertPos - skelPos).coerceIn(0, skeleton.size)
                skeleton = skeleton.copyOfRange(0, insert) + piece + skeleton.copyOfRange(insert, skeleton.size)
                base += frag.length
            }
            assembled.add(skeleton)
            if (count > 0) parts += Part(assembled.toByteArray(), skelPos, base)
        }
        if (parts.isEmpty()) throw EbookException.Damaged("KF8 text has no parts")
        val names = parts.indices.map { "part${(it + 1).pad(4)}.xhtml" }

        // Every kindle:pos target, found as (part, attribute, value) in the raw parts.
        val ncx = runCatching { if (header.ncxIndex >= 0) MobiIndex.read(pdb, start + header.ncxIndex) else null }.getOrNull()
        val positions = LinkedHashSet<Pair<Int, Int>>()
        val decoded = parts.map { TextCodecs.decode(it.bytes, header.encoding) }
        decoded.forEach { s -> KINDLE_POS.findAll(s).forEach { m -> positions += m.groupValues[1].toInt(32) to m.groupValues[2].toInt(32) } }
        ncx?.entries?.forEach { e -> e.tag(6, 0)?.let { fid -> positions += fid.toInt() to (e.tag(6, 1) ?: 0L).toInt() } }
        val anchors = HashMap<Pair<Int, Int>, Triple<Int, String, String>?>()
        val latinParts = arrayOfNulls<String>(parts.size)
        for (p in positions) anchors[p] = locate(p, frags, parts) { i -> latinParts[i] ?: parts[i].bytes.latin1().also { latinParts[i] = it } }

        val docs = decoded.map { Markup.parse(it, html = true) }
        // Make each target an id: (part, attr, value) -> id.
        val idFor = HashMap<Triple<Int, String, String>, String>()
        val wanted = anchors.values.filterNotNull().groupBy { it.first }
        for ((part, list) in wanted) {
            val keys = list.map { it.second to it.third }.toSet()
            for (e in docs[part].descendants()) {
                for (attr in listOf("id", "name", "aid")) {
                    val v = e[attr] ?: continue
                    if (attr to v !in keys) continue
                    val id = e["id"] ?: (if (attr == "aid") "aid-$v" else v).also { e["id"] = it }
                    val key = Triple(part, attr, v)
                    if (key !in idFor) idFor[key] = id
                }
            }
        }
        fun hrefOf(pos: Pair<Int, Int>): String? {
            val target = anchors[pos] ?: return locatePart(pos, frags, parts)?.let { names[it] }
            val id = idFor[target] ?: return names[target.first]
            return names[target.first] + "#" + id
        }

        val chapters = docs.mapIndexed { i, doc ->
            val htmlEl = doc.descendants().firstOrNull { it.name == "html" }
            val headEl = doc.descendants().firstOrNull { it.name == "head" }
            val body = doc.descendants().firstOrNull { it.name == "body" } ?: doc
            for (e in body.descendants().toList()) rewrite(e, i, names, ::hrefOf)
            val head = StringBuilder()
            headEl?.descendants()?.forEach { h ->
                when (h.name) {
                    "link" -> if (h["rel"]?.lowercase()?.contains("stylesheet") == true) {
                        val href = resolveResource(h["href"]) ?: h["href"]?.takeUnless { it.contains(':') }
                        if (href != null) head.append("<link rel=\"stylesheet\" type=\"text/css\" href=\"").append(Xhtml.escape(href, true)).append("\"/>\n")
                    }
                    "style" -> head.append("<style>").append(Xhtml.escape(rewriteCss(h.textContent()))).append("</style>\n")
                    "meta" -> if (h["name"]?.lowercase() == "viewport") {
                        head.append("<meta name=\"viewport\" content=\"").append(Xhtml.escape(h["content"].orEmpty(), true)).append("\"/>\n")
                    }
                }
            }
            val bodyAttrs = body.attrs.filterKeys { it in BODY_ATTRS }.toMutableMap()
            if (body === doc) bodyAttrs.clear()
            body.attrs["style"]?.let { bodyAttrs["style"] = rewriteCss(it) }
            val language = htmlEl?.let { it["xml:lang"] ?: it["lang"] } ?: meta.language
            EpubChapter(names[i], Xhtml.document(meta.title, language, head.toString(), bodyAttrs, body.children))
        }

        val toc = ncx?.let { index ->
            ncxToc(index) { e -> e.tag(6, 0)?.let { fid -> hrefOf(fid.toInt() to (e.tag(6, 1) ?: 0L).toInt()) } }
        }.orEmpty()
        val cover = meta.coverIndex?.let(resources::file)
        return EpubBook(
            identifier = meta.identifier,
            title = meta.title,
            authors = meta.authors,
            language = meta.language,
            publisher = meta.publisher,
            description = meta.description,
            date = meta.date,
            subjects = meta.subjects,
            chapters = withCoverPage(chapters, cover, meta.title, meta.language, meta.fixedLayout),
            resources = flowFiles.values.sortedBy { it.fileName } + resources.all(),
            toc = toc,
            coverImage = cover,
            fixedLayout = meta.fixedLayout,
            rightToLeft = meta.rightToLeft,
            source = "kf8",
        )
    }

    private fun readFlows(raw: ByteArray): List<ByteArray> {
        if (header.fdst < 0) return listOf(raw)
        val fdst = pdb.record(start + header.fdst)
        if (fdst.size < 12 || fdst.latin1(0, 4) != "FDST") return listOf(raw)
        val count = fdst.i32(8)
        return (0 until count.coerceIn(0, 100_000)).map { k -> raw.slice(fdst.i32(12 + k * 8), fdst.i32(16 + k * 8)) }
            .ifEmpty { listOf(raw) }
    }

    /** Which part holds the position, by calibre's rule: the fragment's insert position plus the offset. */
    private fun locatePart(pos: Pair<Int, Int>, frags: List<Frag>, parts: List<Part>): Int? {
        val frag = frags.getOrNull(pos.first) ?: return null
        val at = frag.insertPos + pos.second
        return parts.indexOfFirst { at >= it.start && at < it.end }.takeIf { it >= 0 }
    }

    /**
     * The element a position points at, as (part, attribute, value): the id, name or aid of the tag
     * at (or just after) the position, else the last id before it.
     */
    private fun locate(pos: Pair<Int, Int>, frags: List<Frag>, parts: List<Part>, latinOf: (Int) -> String): Triple<Int, String, String>? {
        val partIndex = locatePart(pos, frags, parts) ?: return null
        val part = parts[partIndex]
        val s = latinOf(partIndex)
        val n = (frags[pos.first].insertPos + pos.second - part.start).coerceIn(0, s.length)
        val lt = s.lastIndexOf('<', n)
        val gt = s.lastIndexOf('>', (n - 1).coerceAtLeast(0))
        val tagStart = if (lt >= 0 && lt > gt) lt else s.indexOf('<', n).takeIf { it >= 0 } ?: return null
        val tagEnd = s.indexOf('>', tagStart).let { if (it < 0) s.length else it }
        val tag = s.substring(tagStart, tagEnd)
        for ((attr, pattern) in TARGET_ATTRS) {
            pattern.find(tag)?.let { return Triple(partIndex, attr, decodeUtf8(it.groupValues[1])) }
        }
        return lastIdBefore(s, tagStart)?.let { Triple(partIndex, "id", decodeUtf8(it)) }
    }

    /** The id of the last tag before [end] that has one, searching back one tag at a time. */
    private fun lastIdBefore(s: String, end: Int): String? {
        var gt = s.lastIndexOf('>', end - 1)
        while (gt >= 0) {
            val lt = s.lastIndexOf('<', gt)
            if (lt < 0) return null
            ID_ATTR.find(s.substring(lt, gt))?.let { return it.groupValues[1] }
            gt = s.lastIndexOf('>', lt - 1)
        }
        return null
    }

    private fun decodeUtf8(latin: String): String =
        Markup.decodeEntities(TextCodecs.decode(ByteArray(latin.length) { latin[it].code.toByte() }, header.encoding))

    private fun rewrite(e: MElement, part: Int, names: List<String>, hrefOf: (Pair<Int, Int>) -> String?) {
        e.attrs.remove("aid")
        for (attr in listOf("src", "href", "xlink:href", "poster")) {
            val value = e[attr] ?: continue
            when {
                value.startsWith("kindle:pos:") -> {
                    val m = KINDLE_POS.find(value)
                    val href = m?.let { hrefOf(it.groupValues[1].toInt(32) to it.groupValues[2].toInt(32)) }
                    if (href == null) e.attrs.remove(attr) else e[attr] = sameFile(href, names[part])
                }
                value.startsWith("kindle:") -> {
                    if (e.name == "img" && attr == "src" && isSvgFlow(value)) {
                        inlineSvg(e, value)
                        return
                    }
                    val file = resolveResource(value)
                    if (file == null) e.attrs.remove(attr) else e[attr] = file
                }
            }
        }
        e["style"]?.let { if (it.contains("kindle:")) e["style"] = rewriteCss(it) }
    }

    private fun sameFile(href: String, current: String): String = if (href.startsWith("$current#")) href.substring(current.length) else href

    private fun isSvgFlow(value: String) = value.startsWith("kindle:flow:") && value.contains("svg")

    /** An `<img>` of an SVG flow becomes the SVG itself, so the images inside it load. */
    private fun inlineSvg(img: MElement, value: String) {
        val index = KINDLE_RESOURCE.find(value)?.groupValues?.get(2)?.toIntOrNull(32) ?: return
        val flow = flows.getOrNull(index) ?: return
        val svg = Markup.parse(rewriteCss(TextCodecs.decode(flow, header.encoding)), html = true)
            .descendants().firstOrNull { it.name == "svg" } ?: return
        for (e in svg.descendants().toList()) {
            for (attr in listOf("xlink:href", "href")) {
                val v = e[attr] ?: continue
                if (v.startsWith("kindle:")) resolveResource(v)?.let { e[attr] = it }
            }
        }
        img.name = svg.name
        img.attrs.clear()
        img.attrs.putAll(svg.attrs)
        img.children.clear()
        img.children.addAll(svg.children)
    }

    /** `kindle:embed:N` to an image or font file, `kindle:flow:N` to a style sheet. */
    private fun resolveResource(value: String?): String? {
        val m = KINDLE_RESOURCE.find(value ?: return null) ?: return null
        val index = m.groupValues[2].toIntOrNull(32) ?: return null
        return when (m.groupValues[1]) {
            "embed" -> resources.file(index - 1)
            else -> flowFile(index, m.groupValues[3])
        }
    }

    private fun flowFile(index: Int, mime: String): String? {
        flowFiles[index]?.let { return it.fileName }
        val flow = flows.getOrNull(index) ?: return null
        val resource = when {
            mime.contains("css") || mime.isEmpty() ->
                EpubResource("flow${index.pad(4)}.css", "text/css", rewriteCss(TextCodecs.decode(flow, header.encoding)).encodeToByteArray())
            mime.contains("svg") -> EpubResource("flow${index.pad(4)}.svg", "image/svg+xml", flow)
            else -> return null
        }
        flowFiles[index] = resource
        return resource.fileName
    }

    /** CSS with its `kindle:embed`/`kindle:flow` addresses made file names. */
    private fun rewriteCss(css: String): String =
        KINDLE_RESOURCE.replace(css) { m -> resolveResource(m.value) ?: m.value }

    companion object {
        val TARGET_ATTRS = listOf("id", "name", "aid").map { it to Regex("\\s$it\\s*=\\s*['\"]([^'\"]*)['\"]") }
        val ID_ATTR = Regex("\\sid\\s*=\\s*['\"]([^'\"]+)['\"]")
        val KINDLE_POS = Regex("kindle:pos:fid:([0-9A-Va-v]+):off:([0-9A-Va-v]+)")
        val KINDLE_RESOURCE = Regex("kindle:(flow|embed):([0-9A-Va-v]+)(?:\\?mime=([\\w/+.-]+))?")
        val BODY_ATTRS = setOf("class", "id", "dir", "lang", "xml:lang", "epub:type")
    }
}

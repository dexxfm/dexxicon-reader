package net.dexxicon.reader.core.serverapi.epub

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import net.dexxicon.reader.core.common.Logger
import net.dexxicon.reader.core.model.NarrationClip
import net.dexxicon.reader.core.model.NarrationPlaylist
import net.dexxicon.reader.core.model.NarrationSection
import nl.adaptivity.xmlutil.EventType
import nl.adaptivity.xmlutil.xmlStreaming

/**
 * issue #529 — an EPUB's own narration (EPUB 3 Media Overlays), read on the device: the package
 * names a SMIL file for each narrated document, and each SMIL `par` pairs a sentence (`text
 * src="ch1.xhtml#s1"`) with the stretch of audio that reads it (`audio src clipBegin clipEnd`).
 * Storyteller's read-along books are made this way; BookOrbit serves the same thing already
 * flattened (issue #495), so both end up as one [NarrationPlaylist].
 *
 * Every path here is from the EPUB's root and percent-decoded, as the reader's links are.
 */
object MediaOverlays {

    /**
     * The narration of the EPUB whose files [read] returns (by path from its root; null when
     * missing). [labels] names chapters by document path, from the book's contents. Null when
     * the book has no narration, or none that can be read.
     */
    suspend fun playlist(read: suspend (String) -> String?, labels: Map<String, String> = emptyMap()): NarrationPlaylist? =
        playlist(read) { labels }

    /**
     * As above, with [labels] asked for only once the files are read: on iOS the narration is
     * set up while the book is still opening, and its contents are known only after that.
     *
     * issue #890 — a book marked word by word has a clip for every word: working them out is kept
     * off the caller's thread ([read] and [labels] stay on it), and a book whose narration can't
     * be read, or that there isn't the memory for, opens without it.
     */
    suspend fun playlist(read: suspend (String) -> String?, labels: suspend () -> Map<String, String>): NarrationPlaylist? = try {
        readPlaylist(read, labels)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Throwable) {
        Logger.w(TAG, "Couldn't read the book's narration: ${e.message}")
        null
    }

    private suspend fun readPlaylist(read: suspend (String) -> String?, labels: suspend () -> Map<String, String>): NarrationPlaylist? {
        val opfPath = read(CONTAINER)?.let(::rootFile) ?: return null
        val opf = read(opfPath) ?: return null
        val pkg = parsePackage(opf, directoryOf(opfPath))
        val spine = pkg.spine
        val sectionOf = spine.withIndex().associate { (i, href) -> href to i }

        val clips = ArrayList<NarrationClip>()
        for ((index, href) in spine.withIndex()) {
            val smilPath = pkg.overlays[href] ?: continue
            val smil = read(smilPath) ?: continue
            withContext(Dispatchers.Default) {
                for (par in parseSmil(smil, directoryOf(smilPath))) {
                    clips += NarrationClip(
                        textHref = par.textHref,
                        fragment = par.fragment,
                        audioHref = par.audioHref,
                        begin = par.begin,
                        end = par.end,
                        sectionIndex = sectionOf[par.textHref] ?: index,
                    )
                }
            }
        }
        if (clips.isEmpty()) return null
        val normalizedLabels = labels().mapKeys { NarrationPlaylist.normalizeHref(it.key) }
        val sections = spine.withIndex().map { (i, href) -> NarrationSection(i, href, normalizedLabels[href]) }
        return withContext(Dispatchers.Default) { NarrationPlaylist(clips, sections, durationSeconds = pkg.duration) }
    }

    /**
     * issue #617 — the chapter names in the book's contents (its EPUB 3 navigation document, else
     * its NCX), by document path from the root: [playlist]'s `labels` for a book read straight
     * from its file. Empty when the book has no contents, or they can't be read.
     */
    suspend fun contentsLabels(read: suspend (String) -> String?): Map<String, String> = try {
        val opfPath = read(CONTAINER)?.let(::rootFile)
        val opf = opfPath?.let { read(it) }
        if (opfPath == null || opf == null) {
            emptyMap()
        } else {
            val (nav, ncx) = contentsFiles(opf, directoryOf(opfPath))
            nav?.let { path -> read(path)?.let { navLabels(it, directoryOf(path)) } }?.takeIf { it.isNotEmpty() }
                ?: ncx?.let { path -> read(path)?.let { ncxLabels(it, directoryOf(path)) } }
                ?: emptyMap()
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        emptyMap()
    }

    /** The navigation document's and the NCX's paths, from the package's manifest. */
    internal fun contentsFiles(opf: String, base: String): Pair<String?, String?> {
        val reader = xmlStreaming.newReader(opf)
        var nav: String? = null
        var ncx: String? = null
        while (reader.hasNext()) {
            if (reader.next() != EventType.START_ELEMENT || reader.localName != "item") continue
            val href = attr(reader, "href") ?: continue
            val properties = attr(reader, "properties").orEmpty().split(' ')
            if (nav == null && "nav" in properties) nav = resolve(base, href)
            if (ncx == null && attr(reader, "media-type") == "application/x-dtbncx+xml") ncx = resolve(base, href)
        }
        return nav to ncx
    }

    /** Each link's text in the navigation document's table of contents, the first per document. */
    internal fun navLabels(xhtml: String, base: String): Map<String, String> {
        val reader = xmlStreaming.newReader(xhtml)
        val labels = mutableMapOf<String, String>()
        // The table of contents is the nav typed "toc", else the first nav there is.
        var navDepth = 0
        var inToc = false
        var tocSeen = false
        var href: String? = null
        val text = StringBuilder()
        while (reader.hasNext()) {
            when (reader.next()) {
                EventType.START_ELEMENT -> when (reader.localName) {
                    "nav" -> {
                        navDepth++
                        if (navDepth == 1 && !tocSeen) {
                            val type = attr(reader, "type").orEmpty().split(' ')
                            inToc = "toc" in type || type == listOf("")
                        }
                    }
                    "a" -> if (inToc) {
                        href = attr(reader, "href")
                        text.clear()
                    }
                }
                EventType.TEXT, EventType.CDSECT, EventType.ENTITY_REF -> if (href != null) text.append(reader.text)
                EventType.END_ELEMENT -> when (reader.localName) {
                    "a" -> href?.let { link ->
                        val label = text.toString().replace(Regex("\\s+"), " ").trim()
                        if (label.isNotEmpty() && !link.startsWith("#")) labels.getOrPut(resolve(base, link)) { label }
                        href = null
                    }
                    "nav" -> {
                        navDepth--
                        if (navDepth == 0 && inToc) {
                            inToc = false
                            tocSeen = true
                        }
                    }
                }
                else -> Unit
            }
        }
        return labels
    }

    /** Each `navPoint`'s label in an EPUB 2 NCX, the first per document. */
    internal fun ncxLabels(ncx: String, base: String): Map<String, String> {
        val reader = xmlStreaming.newReader(ncx)
        val labels = mutableMapOf<String, String>()
        // A navPoint's label comes before its content and its children.
        val pending = ArrayDeque<String?>()
        var inText = false
        val text = StringBuilder()
        while (reader.hasNext()) {
            when (reader.next()) {
                EventType.START_ELEMENT -> when (reader.localName) {
                    "navPoint" -> pending.addLast(null)
                    "text" -> if (pending.isNotEmpty()) {
                        inText = true
                        text.clear()
                    }
                    "content" -> {
                        val label = pending.lastOrNull()
                        val src = attr(reader, "src")
                        if (label != null && src != null) labels.getOrPut(resolve(base, src)) { label }
                    }
                }
                EventType.TEXT, EventType.CDSECT -> if (inText) text.append(reader.text)
                EventType.END_ELEMENT -> when (reader.localName) {
                    "text" -> if (inText) {
                        inText = false
                        val label = text.toString().replace(Regex("\\s+"), " ").trim()
                        if (pending.isNotEmpty() && pending.last() == null && label.isNotEmpty()) {
                            pending.removeLast()
                            pending.addLast(label)
                        }
                    }
                    "navPoint" -> pending.removeLastOrNull()
                }
                else -> Unit
            }
        }
        return labels
    }

    /** The package document's path, from `META-INF/container.xml`. */
    internal fun rootFile(container: String): String? {
        val reader = xmlStreaming.newReader(container)
        while (reader.hasNext()) {
            if (reader.next() == EventType.START_ELEMENT && reader.localName == "rootfile") {
                val path = attr(reader, "full-path") ?: continue
                val type = attr(reader, "media-type")
                if (type == null || type == "application/oebps-package+xml") return decode(path)
            }
        }
        return null
    }

    internal class Package(
        /** The reading order's documents. */
        val spine: List<String>,
        /** Each narrated document's SMIL file. */
        val overlays: Map<String, String>,
        /** The whole narration's length, when the package says (`media:duration`). */
        val duration: Double?,
    )

    internal fun parsePackage(opf: String, base: String): Package {
        val reader = xmlStreaming.newReader(opf)
        class Item(val href: String, val overlay: String?)
        val items = mutableMapOf<String, Item>()
        val spineIds = mutableListOf<String>()
        var duration: Double? = null
        var inDurationMeta = false
        val text = StringBuilder()
        while (reader.hasNext()) {
            when (reader.next()) {
                EventType.START_ELEMENT -> when (reader.localName) {
                    "item" -> {
                        val id = attr(reader, "id")
                        val href = attr(reader, "href")
                        if (id != null && href != null) items[id] = Item(resolve(base, href), attr(reader, "media-overlay"))
                    }
                    "itemref" -> attr(reader, "idref")?.let(spineIds::add)
                    // The book's total; a `refines` one is a single document's.
                    "meta" -> if (attr(reader, "property") == "media:duration" && attr(reader, "refines") == null) {
                        inDurationMeta = true
                        text.clear()
                    }
                }
                EventType.TEXT, EventType.CDSECT -> if (inDurationMeta) text.append(reader.text)
                EventType.END_ELEMENT -> if (inDurationMeta && reader.localName == "meta") {
                    inDurationMeta = false
                    duration = clockValue(text.toString())
                }
                else -> Unit
            }
        }
        val spine = spineIds.mapNotNull { items[it]?.href }
        val overlays = spineIds.mapNotNull { id ->
            val item = items[id] ?: return@mapNotNull null
            val smil = item.overlay?.let { items[it]?.href } ?: return@mapNotNull null
            item.href to smil
        }.toMap()
        return Package(spine, overlays, duration?.takeIf { it > 0.0 })
    }

    internal data class Par(
        val textHref: String,
        val fragment: String?,
        val audioHref: String,
        val begin: Double,
        val end: Double?,
    )

    /** Every `par` with both a text and an audio part, in document order (nested `seq`s flattened). */
    internal fun parseSmil(smil: String, base: String): List<Par> {
        val reader = xmlStreaming.newReader(smil)
        // The same few files, named again for every sentence (or word): each is worked out once,
        // and the clips share its name.
        val paths = HashMap<String, String>()
        fun path(src: String) = paths.getOrPut(src) { resolve(base, src) }
        val pars = mutableListOf<Par>()
        var inPar = false
        var textSrc: String? = null
        var audioSrc: String? = null
        var begin: String? = null
        var end: String? = null
        while (reader.hasNext()) {
            when (reader.next()) {
                EventType.START_ELEMENT -> when (reader.localName) {
                    "par" -> {
                        inPar = true
                        textSrc = null
                        audioSrc = null
                        begin = null
                        end = null
                    }
                    "text" -> if (inPar) textSrc = attr(reader, "src")
                    "audio" -> if (inPar) {
                        audioSrc = attr(reader, "src")
                        begin = attr(reader, "clipBegin")
                        end = attr(reader, "clipEnd")
                    }
                }
                EventType.END_ELEMENT -> if (reader.localName == "par" && inPar) {
                    inPar = false
                    val t = textSrc
                    val a = audioSrc
                    if (t != null && a != null) {
                        pars += Par(
                            textHref = path(t.substringBefore('#')),
                            fragment = t.substringAfter('#', "").takeIf { it.isNotEmpty() }?.let(::decode),
                            audioHref = path(a),
                            begin = begin?.let(::clockValue) ?: 0.0,
                            end = end?.let(::clockValue),
                        )
                    }
                }
                else -> Unit
            }
        }
        return pars
    }

    /**
     * A SMIL clock value in seconds: `1:02:03.5`, `02:03.5`, `3.5s`, `1500ms`, `2min`, `1h`, or a
     * bare number of seconds. Null when it isn't one.
     */
    fun clockValue(value: String): Double? {
        val v = value.trim()
        if (v.isEmpty()) return null
        if (':' in v) {
            val parts = v.split(':')
            if (parts.size > 3) return null
            var total = 0.0
            for (part in parts) total = total * 60 + (part.toDoubleOrNull() ?: return null)
            return total
        }
        val unit = UNITS.firstOrNull { (suffix, _) -> v.endsWith(suffix) }
        return if (unit != null) {
            v.removeSuffix(unit.first).trim().toDoubleOrNull()?.times(unit.second)
        } else {
            v.toDoubleOrNull()
        }
    }

    // Longest suffixes first: "ms" and "min" before "s"… and "h".
    private val UNITS = listOf("min" to 60.0, "ms" to 0.001, "h" to 3600.0, "s" to 1.0)

    private const val TAG = "MediaOverlays"
    private const val CONTAINER = "META-INF/container.xml"

    private fun attr(reader: nl.adaptivity.xmlutil.XmlReader, name: String): String? =
        (0 until reader.attributeCount).firstOrNull { reader.getAttributeLocalName(it) == name }
            ?.let { reader.getAttributeValue(it) }

    internal fun directoryOf(path: String): String = path.substringBeforeLast('/', "")

    /** [href] (relative to the directory [base], or from the root with a leading `/`) as a path
     *  from the root, `.` and `..` worked out and escapes decoded. */
    internal fun resolve(base: String, href: String): String {
        val raw = href.substringBefore('#').substringBefore('?')
        val start = if (raw.startsWith("/")) emptyList() else base.split('/').filter { it.isNotEmpty() }
        val parts = ArrayDeque(start)
        for (segment in raw.split('/')) {
            when (segment) {
                "", "." -> Unit
                ".." -> parts.removeLastOrNull()
                else -> parts.addLast(segment)
            }
        }
        return decode(parts.joinToString("/"))
    }

    private fun decode(value: String): String = NarrationPlaylist.normalizeHref(value)
}

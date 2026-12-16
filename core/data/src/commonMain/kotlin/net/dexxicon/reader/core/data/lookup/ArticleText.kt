package net.dexxicon.reader.core.data.lookup

/** issue #768 — what an article says, laid out for the look-up sheet. */
data class ArticleParts(
    val pronunciation: String?,
    val entries: List<WordEntry>,
    val history: List<String>,
)

/**
 * issue #768 — StarDict articles turned into the sheet's entries. reader.dict writes every
 * article from one template: how it's said, then for each part of speech a "<p><b>noun</b></p>"
 * and an "<ol>" of meanings (with "<ol>"s of narrower ones), then the word's history in "<p>"s.
 * Other dictionaries can be laid out any way, so their text is kept as it reads, a paragraph a line.
 */
object ArticleText {
    fun readerDict(headword: String, html: String): ArticleParts {
        val nodes = Html.parse(html)
        val leading = nodes.takeWhile { it is Html.Text }.joinToString("") { (it as Html.Text).text }
        val pronunciation = clean(leading).takeIf { it.isNotEmpty() }
        val entries = mutableListOf<WordEntry>()
        val history = mutableListOf<String>()
        val elements = nodes.dropWhile { it is Html.Text }.filterNot { it is Html.Text && it.text.isBlank() }
        var i = 0
        while (i < elements.size) {
            val node = elements[i]
            val next = elements.getOrNull(i + 1)
            when {
                node is Html.Element && node.name == "p" && next is Html.Element && next.name == "ol" -> {
                    val bold = node.children.firstOrNull { it is Html.Element && it.name == "b" }?.let(::textOf)?.let(::clean)
                    val italic = node.children.firstOrNull { it is Html.Element && it.name == "i" }?.let(::textOf)?.let(::clean)
                    val partOfSpeech = listOfNotNull(bold ?: clean(textOf(node)), italic).filter { it.isNotEmpty() }.joinToString(" ")
                    val meanings = meanings(next)
                    if (meanings.isNotEmpty()) entries += WordEntry(headword, partOfSpeech, meanings)
                    i += 2
                    continue
                }
                node is Html.Element && node.name == "ol" -> history += node.children.filter { it is Html.Element && it.name == "li" }.map { clean(textOf(it)) }
                else -> history += clean(textOf(node))
            }
            i++
        }
        return ArticleParts(pronunciation, entries, history.filter { it.isNotEmpty() })
    }

    /** Any other StarDict article, from its parts: "t" is how it's said, "m" plain text, "h" HTML, "g" and "x" marked up. */
    fun anyDictionary(headword: String, fields: List<StarDictField>): ArticleParts {
        var pronunciation: String? = null
        val lines = mutableListOf<String>()
        fields.forEach { field ->
            when (field.type) {
                't' -> pronunciation = pronunciation ?: clean(field.text).takeIf { it.isNotEmpty() }
                'm', 'l', 'y' -> lines += field.text.lines().map(::clean)
                'x' -> {
                    val nodes = Html.parse(field.text)
                    pronunciation = pronunciation ?: Html.find(nodes, "tr")?.let { clean(textOf(it)) }?.takeIf { it.isNotEmpty() }
                    lines += Html.lines(nodes, leaveOut = setOf("k", "tr"))
                }
                else -> lines += Html.lines(Html.parse(field.text), leaveOut = emptySet())
            }
        }
        val meanings = lines.filter { it.isNotEmpty() }
            // Many articles start by saying the word again.
            .dropWhile { it.equals(headword, ignoreCase = true) }
            .map { WordMeaning(it) }
        val entries = if (meanings.isEmpty()) emptyList() else listOf(WordEntry(headword, "", meanings, numbered = false))
        return ArticleParts(pronunciation, entries, emptyList())
    }

    private fun meanings(list: Html.Element): List<WordMeaning> {
        val meanings = mutableListOf<WordMeaning>()
        list.children.forEach { child ->
            if (child !is Html.Element) return@forEach
            when (child.name) {
                "li" -> {
                    val own = child.children.filterNot { it is Html.Element && (it.name == "ol" || it.name == "ul") }
                    val nested = child.children.filterIsInstance<Html.Element>().filter { it.name == "ol" || it.name == "ul" }
                    val text = clean(own.joinToString("") { textOf(it) })
                    if (text.isNotEmpty()) meanings += WordMeaning(text, sub = nested.flatMap(::narrower))
                }
                // The template puts narrower meanings beside the one they belong to.
                "ol", "ul" -> {
                    val sub = narrower(child)
                    if (meanings.isEmpty()) {
                        meanings += sub.map { WordMeaning(it) }
                    } else {
                        meanings[meanings.lastIndex] = meanings.last().let { it.copy(sub = it.sub + sub) }
                    }
                }
            }
        }
        return meanings
    }

    /** A list's items, and any lists under them, flattened in order. */
    private fun narrower(list: Html.Element): List<String> = list.children.filterIsInstance<Html.Element>().flatMap { child ->
        when (child.name) {
            "li" -> {
                val own = clean(child.children.filterNot { it is Html.Element && (it.name == "ol" || it.name == "ul") }.joinToString("") { textOf(it) })
                listOf(own).filter { it.isNotEmpty() } +
                    child.children.filterIsInstance<Html.Element>().filter { it.name == "ol" || it.name == "ul" }.flatMap(::narrower)
            }
            "ol", "ul" -> narrower(child)
            else -> emptyList()
        }
    }

    private fun textOf(node: Html.Node): String = when (node) {
        is Html.Text -> node.text
        is Html.Element -> when (node.name) {
            in Html.HIDDEN -> ""
            "br" -> " "
            else -> node.children.joinToString("") { textOf(it) }
        }
    }

    /** One line, spaces evened out; reader.dict starts the pronunciations with a space and splits them with " · ". */
    private fun clean(text: String): String = text.replace(SPACES, " ").trim()

    private val SPACES = Regex("\\s+")
}

/** issue #768 — just enough of HTML to read dictionary articles: elements, text, and the common entities. */
internal object Html {
    sealed interface Node

    data class Text(val text: String) : Node

    data class Element(val name: String, val children: MutableList<Node> = mutableListOf()) : Node

    /** Never shown as text. */
    val HIDDEN = setOf("script", "style", "svg", "math", "head", "title")
    private val EMPTY = setOf("br", "hr", "img", "meta", "link", "input", "wbr", "col", "source")
    private val BLOCKS = setOf(
        "p", "div", "br", "hr", "li", "ol", "ul", "dl", "dt", "dd", "tr", "table", "blockquote",
        "h1", "h2", "h3", "h4", "h5", "h6", "section", "article", "header", "footer", "pre",
    )
    private val TAG = Regex("<(/?)([A-Za-z][A-Za-z0-9:-]*)[^>]*?(/?)>|<!--.*?-->|<![^>]*>", RegexOption.DOT_MATCHES_ALL)
    private val ENTITY = Regex("&(#[0-9]+|#[xX][0-9A-Fa-f]+|[A-Za-z]+);")
    private val NAMED = mapOf(
        "amp" to "&", "lt" to "<", "gt" to ">", "quot" to "\"", "apos" to "'", "nbsp" to " ",
        "ndash" to "–", "mdash" to "—", "hellip" to "…", "lsquo" to "‘", "rsquo" to "’", "ldquo" to "“",
        "rdquo" to "”", "middot" to "·", "laquo" to "«", "raquo" to "»", "deg" to "°", "times" to "×",
    )

    fun parse(html: String): List<Node> {
        val root = Element("")
        val open = ArrayDeque<Element>().apply { addLast(root) }
        var at = 0
        TAG.findAll(html).forEach { match ->
            if (match.range.first > at) text(open.last(), html.substring(at, match.range.first))
            at = match.range.last + 1
            val name = match.groupValues[2].lowercase()
            if (name.isEmpty()) return@forEach
            when {
                match.groupValues[1] == "/" -> {
                    // A closing tag with nothing open to close is left out.
                    if (open.drop(1).any { it.name == name }) {
                        while (open.last().name != name) open.removeLast()
                        open.removeLast()
                    }
                }
                else -> {
                    // A new item closes the one before it, as browsers do.
                    if ((name == "li" || name == "p") && open.last().name == name) open.removeLast()
                    val element = Element(name)
                    open.last().children += element
                    if (name !in EMPTY && match.groupValues[3] != "/") open.addLast(element)
                }
            }
        }
        if (at < html.length) text(open.last(), html.substring(at))
        return root.children
    }

    private fun text(parent: Element, raw: String) {
        if (raw.isEmpty()) return
        parent.children += Text(decode(raw))
    }

    fun decode(text: String): String = ENTITY.replace(text) { match ->
        val name = match.groupValues[1]
        when {
            name.startsWith("#x") || name.startsWith("#X") -> name.substring(2).toIntOrNull(16)?.let(::character)
            name.startsWith("#") -> name.substring(1).toIntOrNull()?.let(::character)
            else -> NAMED[name]
        } ?: match.value
    }

    private fun character(code: Int): String? = when {
        code in 0..0xFFFF -> code.toChar().toString()
        code in 0x10000..0x10FFFF -> {
            val c = code - 0x10000
            charArrayOf((0xD800 + (c shr 10)).toChar(), (0xDC00 + (c and 0x3FF)).toChar()).concatToString()
        }
        else -> null
    }

    fun find(nodes: List<Node>, name: String): Element? {
        nodes.forEach { node ->
            if (node is Element) {
                if (node.name == name) return node
                find(node.children, name)?.let { return it }
            }
        }
        return null
    }

    /** The text as it reads, a line for each paragraph or item, leaving out [leaveOut]'s elements. */
    fun lines(nodes: List<Node>, leaveOut: Set<String>): List<String> {
        val lines = mutableListOf<String>()
        val line = StringBuilder()
        fun end() {
            val text = line.toString().replace(Regex("\\s+"), " ").trim()
            if (text.isNotEmpty()) lines += text
            line.clear()
        }
        fun walk(node: Node) {
            when (node) {
                is Text -> line.append(node.text.replace('\n', ' '))
                is Element -> {
                    if (node.name in HIDDEN || node.name in leaveOut) return
                    val block = node.name in BLOCKS
                    if (block) end()
                    node.children.forEach(::walk)
                    if (block) end()
                }
            }
        }
        nodes.forEach(::walk)
        end()
        return lines
    }
}

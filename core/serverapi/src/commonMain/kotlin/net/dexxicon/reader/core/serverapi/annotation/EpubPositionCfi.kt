package net.dexxicon.reader.core.serverapi.annotation

import net.dexxicon.reader.core.common.ebook.ChapterRepair
import nl.adaptivity.xmlutil.EventType
import nl.adaptivity.xmlutil.XmlException
import nl.adaptivity.xmlutil.xmlStreaming

/** A text quote anchored to the beginning of a point or range CFI. */
data class EpubPositionAnchor(val text: String, val before: String?, val after: String?)

/** A canonical start point for comparing the supported point and range CFI forms. */
fun epubCfiStartKey(cfi: String): String? {
    val match = CFI.matchEntire(cfi) ?: return null
    val spine = match.groupValues[1].toIntOrNull()?.takeIf { it >= 2 && it % 2 == 0 } ?: return null
    val path = match.groupValues[2] + match.groupValues[3]
    val steps = STEP.findAll(path).toList()
    if (steps.isEmpty() || steps.joinToString("") { it.value } != path) return null
    val normalized = steps.mapIndexed { index, step ->
        val number = step.groupValues[1].toIntOrNull()?.takeIf { it > 0 } ?: return null
        val offsetText = step.groupValues[3]
        val offset = if (offsetText.isEmpty()) null else offsetText.toIntOrNull() ?: return null
        if (number % 2 == 0 && offset != null) return null
        if (number % 2 != 0 && index != steps.lastIndex) return null
        "/$number" + if (number % 2 != 0) ":${offset ?: 0}" else ""
    }
    return "$spine!" + normalized.joinToString("")
}

/**
 * Resolves the supported EPUB CFI point and range forms against the original XHTML. Unsupported
 * assertions and malformed or ambiguous paths are rejected rather than guessing a position, and so
 * is a chapter that had to be repaired (issue #889), whose elements aren't the file's own.
 */
fun epubPositionAnchor(cfi: String, chapterXml: String): EpubPositionAnchor? {
    if (ChapterRepair.isRepaired(chapterXml)) return null
    val match = CFI.matchEntire(cfi) ?: return null
    val spineStep = match.groupValues[1].toIntOrNull() ?: return null
    if (spineStep < 2 || spineStep % 2 != 0) return null
    val common = match.groupValues[2]
    val rangeStart = match.groupValues[3]
    val path = common + rangeStart
    val steps = STEP.findAll(path).toList()
    if (steps.isEmpty() || steps.joinToString("") { it.value } != path) return null
    val root = try {
        parseChapter(chapterXml)
    } catch (error: XmlException) {
        return null
    } ?: return null
    val body = root.children.filterIsInstance<Element>().singleOrNull { it.name == "body" } ?: return null
    var current = root
    var inBody = false
    var target: Int? = null
    for ((index, step) in steps.withIndex()) {
        val number = step.groupValues[1].toIntOrNull() ?: return null
        val id = step.groupValues[2].takeIf { it.isNotEmpty() }
        val offsetText = step.groupValues[3]
        val offset = if (offsetText.isEmpty()) null else offsetText.toIntOrNull() ?: return null
        if (number <= 0) return null
        if (number % 2 == 0) {
            if (offset != null) return null
            current = current.children.filterIsInstance<Element>().getOrNull(number / 2 - 1) ?: return null
            if (current === body) inBody = true
            if (id != null && id != current.id) return null
            if (index == steps.lastIndex) target = current.start
        } else {
            if (index != steps.lastIndex || id != null) return null
            val textNodes = mutableListOf<Text>()
            var elements = 0
            for (child in current.children) {
                when (child) {
                    is Element -> elements++
                    is Text -> if (elements * 2 + 1 == number) textNodes += child
                }
            }
            val first = textNodes.firstOrNull() ?: return null
            val length = textNodes.sumOf { it.value.length }
            val character = offset ?: 0
            if (character > length) return null
            target = first.start + character
        }
    }
    val position = target ?: return null
    if (!inBody) return null
    if (position !in body.start..body.end || position == body.end) return null
    val content = root.text.toString()
    var start = position
    while (start < body.end && content[start].isWhitespace()) start++
    if (start >= body.end) return null
    if (content[start].isLowSurrogate()) return null
    var end = (start + 64).coerceAtMost(body.end)
    if (end < body.end && content[end].isLowSurrogate()) end++
    var beforeStart = (start - 32).coerceAtLeast(body.start)
    if (beforeStart > body.start && content[beforeStart].isLowSurrogate()) beforeStart--
    var afterEnd = (end + 32).coerceAtMost(body.end)
    if (afterEnd < body.end && content[afterEnd].isLowSurrogate()) afterEnd++
    val text = content.substring(start, end)
    val before = content.substring(beforeStart, start).takeIf { it.isNotEmpty() }
    val after = content.substring(end, afterEnd).takeIf { it.isNotEmpty() }
    val context = content.substring(beforeStart, afterEnd)
    if (content.indexOf(context, body.start) != beforeStart ||
        content.indexOf(context, beforeStart + 1).let { it >= 0 && it < body.end }) return null
    return EpubPositionAnchor(text, before, after)
}

private val CFI = Regex("""epubcfi\(/6/(\d+)(?:\[[^\]^]*])?!([^,()]+)(?:,([^,()]+),[^,()]+)?\)""")
private val STEP = Regex("""/(\d+)(?:\[([^\]^]+)])?(?::(\d+))?""")

private sealed interface Child
private class Element(val name: String, val id: String?, val start: Int) : Child {
    val children = mutableListOf<Child>()
    val text = StringBuilder()
    var end: Int = start
}
private class Text(val value: String, val start: Int) : Child

private fun parseChapter(xml: String): Element? {
    val reader = xmlStreaming.newReader(xml)
    val stack = ArrayDeque<Element>()
    val text = StringBuilder()
    var root: Element? = null
    while (reader.hasNext()) {
        when (reader.next()) {
            EventType.START_ELEMENT -> {
                val id = (0 until reader.attributeCount)
                    .firstOrNull { reader.getAttributeLocalName(it) == "id" }
                    ?.let(reader::getAttributeValue)
                val element = Element(reader.localName, id, text.length)
                if (stack.isEmpty()) {
                    if (root != null) return null
                    root = element
                } else stack.last().children += element
                stack.addLast(element)
            }
            EventType.END_ELEMENT -> {
                val element = stack.removeLastOrNull() ?: return null
                element.end = text.length
            }
            EventType.TEXT, EventType.CDSECT, EventType.ENTITY_REF, EventType.IGNORABLE_WHITESPACE -> {
                val value = reader.text
                stack.lastOrNull()?.children?.add(Text(value, text.length))
                text.append(value)
            }
            else -> Unit
        }
    }
    if (stack.isNotEmpty()) return null
    return root?.also { it.text.append(text) }
}

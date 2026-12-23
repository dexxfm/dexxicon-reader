package net.dexxicon.reader.shared.reader.xray

import net.dexxicon.reader.core.common.alphabeticalOrder

/**
 * issue #811 — what the card, the list of mentions, All names and the underlines show, from what
 * X-Ray has found. Everything about a name is only from the pages up to the reader's
 * ([XRaySpoilers.limit]), so nothing ahead is given away; the underlines are of the file on screen.
 */
class XRayIndex(val saved: XRaySaved, val book: XRayBook) {
    /** Each name's mentions, in book order. */
    private val byName: List<List<XRayMention>> = run {
        val lists = List(saved.names.size) { mutableListOf<XRayMention>() }
        saved.mentions.sortedWith(compareBy({ it.chapter }, { it.offset })).forEach { m -> lists.getOrNull(m.name)?.add(m) }
        lists
    }

    /** Each file's mentions, by offset. */
    private val byFile: Map<Int, List<XRayMention>> = saved.mentions.groupBy { it.chapter }.mapValues { (_, list) -> list.sortedBy { it.offset } }

    val isEmpty: Boolean get() = saved.names.isEmpty()

    /** The name a selection is, if X-Ray knows it: as written, in any case, or without a final "'s". */
    fun nameOf(text: String): Int? {
        val t = text.trim().trim('“', '”', '"', '‘', '’', '\'', ',', '.', ';', ':', '!', '?')
        if (t.isEmpty()) return null
        val names = saved.names
        names.indexOfFirst { it.name == t }.takeIf { it >= 0 }?.let { return it }
        names.indexOfFirst { it.name.equals(t, ignoreCase = true) }.takeIf { it >= 0 }?.let { return it }
        val bare = t.removeSuffix("'s").removeSuffix("’s").removeSuffix("'").removeSuffix("’")
        if (bare != t) return nameOf(bare)
        return null
    }

    fun name(index: Int): XRayName? = saved.names.getOrNull(index)

    /** The mentions of [name] up to [page] ([XRaySpoilers.limit]), in book order. */
    fun mentionsUpTo(name: Int, page: Int): List<XRayMention> =
        byName.getOrNull(name).orEmpty().filter { it.page <= XRaySpoilers.limit(page, book.exactPages) }

    /** The card for [name] at the reader's [page]. [summary] is the brain's, when there is one. */
    fun card(name: Int, page: Int, summary: String? = null): XRayCard? {
        val n = saved.names.getOrNull(name) ?: return null
        val mentions = mentionsUpTo(name, page)
        val first = mentions.firstOrNull()
        val entry = XRayCastList.entryFor(n.name, saved.fromBook)
        return XRayCard(
            index = name,
            name = n.name,
            kind = n.kind,
            fromBook = entry?.let {
                XRayFromBook(it.text, XRayText.fromBookSource(it.section, it.page), entryLocator(it))
            },
            firstSeen = first?.let { XRaySeen(XRayText.place(book.chapterNumber(it.chapter), it.page, book.chapterTitle(it.chapter)), it.sentence) },
            mentions = mentions.size,
            oftenWith = oftenWith(name, page),
            yourNote = saved.yourNotes[n.name],
            summary = summary,
        )
    }

    /** [name]'s mentions up to [page], newest first, by chapter. */
    fun mentionGroups(name: Int, page: Int): List<XRayMentionGroup> {
        val mentions = mentionsUpTo(name, page).asReversed()
        val groups = mutableListOf<XRayMentionGroup>()
        for (m in mentions) {
            val last = groups.lastOrNull()
            val row = XRayMentionRow(m.sentence, m.text ?: saved.names[m.name].name, m.page, locatorOf(m))
            // One group per chapter: a chapter in two files (or a PDF chapter read in parts) is one.
            val heading = if (last != null && last.chapter == m.chapter) last.heading else book.heading(m.chapter)
            if (last != null && last.heading == heading) {
                groups[groups.lastIndex] = last.copy(rows = last.rows + row)
            } else {
                groups += XRayMentionGroup(m.chapter, heading, listOf(row))
            }
        }
        return groups
    }

    /** The names other than [name] most often near it (in the same passage), up to [page]: three at most. */
    fun oftenWith(name: Int, page: Int, most: Int = 3): List<String> {
        val limit = XRaySpoilers.limit(page, book.exactPages)
        val counts = mutableMapOf<Int, Int>()
        val firstSeen = mutableMapOf<Int, Int>()
        var order = 0
        for (m in byName.getOrNull(name).orEmpty()) {
            if (m.page > limit) break
            val nearby = byFile[m.chapter].orEmpty()
            val near = mutableSetOf<Int>()
            for (other in nearby) {
                if (other.offset < m.offset - NEAR) continue
                if (other.offset > m.offset + NEAR) break
                if (other.name != name && other.page <= limit) near += other.name
            }
            for (other in near) {
                counts[other] = (counts[other] ?: 0) + 1
                if (other !in firstSeen) firstSeen[other] = order++
            }
        }
        return counts.entries
            .sortedWith(compareByDescending<Map.Entry<Int, Int>> { it.value }.thenBy { firstSeen[it.key] ?: 0 })
            .take(most)
            .map { saved.names[it.key].name }
    }

    /** The names up to [page] by kind, most mentioned first; kinds with none left out. */
    fun allNames(page: Int): List<XRayNameGroup> {
        val rows = saved.names.indices.mapNotNull { i ->
            val mentions = mentionsUpTo(i, page)
            if (mentions.isEmpty()) return@mapNotNull null
            val n = saved.names[i]
            val entry = XRayCastList.entryFor(n.name, saved.fromBook)
            val first = mentions.first()
            XRayNameRow(i, n.name, n.kind, mentions.size, entry?.text ?: XRayText.firstSeen(book.chapterNumber(first.chapter), first.page, book.chapterTitle(first.chapter)))
        }
        return XRayKind.entries.mapNotNull { kind ->
            val ofKind = rows.filter { it.kind == kind }.sortedWith(compareByDescending<XRayNameRow> { it.mentions }.thenBy(alphabeticalOrder()) { it.name })
            if (ofKind.isEmpty()) null else XRayNameGroup(kind, ofKind)
        }
    }

    /** How many names come up up to [page], for the menu. */
    fun count(page: Int): Int = saved.names.indices.count { mentionsUpTo(it, page).isNotEmpty() }

    /** The underlines for file [file]: each mention in it, at most [most]. */
    fun marks(file: Int, most: Int = MAX_MARKS): List<XRayMark> =
        byFile[file].orEmpty().take(most).mapNotNull { m ->
            locatorOf(m)?.let { XRayMark(markId(m), it) }
        }

    fun locatorOf(m: XRayMention): String? = book.locatorJson(
        m.chapter, m.offset, saved.lengths[m.chapter] ?: 0, m.text ?: saved.names.getOrNull(m.name)?.name ?: return null,
        m.before, m.after, m.page,
    )

    private fun entryLocator(entry: XRayBookEntry): String? =
        book.locatorJson(entry.chapter, entry.offset, saved.lengths[entry.chapter] ?: 0, entry.name, entry.before, entry.after, entry.page)

    companion object {
        /** How far apart two names may be and still count as together, in characters. */
        const val NEAR = 400
        const val MAX_MARKS = 600

        fun markId(m: XRayMention): String = "xr${m.name}.${m.chapter}.${m.offset}"

        /** The name an underline is of, from its id. */
        fun nameOfMark(id: String): Int? = id.removePrefix("xr").substringBefore('.').toIntOrNull()
    }
}

/** issue #811 — no spoilers: what X-Ray tells is only from the pages up to the reader's. */
object XRaySpoilers {
    /**
     * The last page counted as read at [page]: that one and the next, since a screen can show two
     * of Readium's positions, and a mention's page is worked out from where it is in its file.
     * With [exact] pages (a PDF's), only [page] itself.
     */
    fun limit(page: Int, exact: Boolean = false): Int = if (page <= 0) 0 else if (exact) page else page + 1

    /** The notes on [name] a summary may be written from at [page]. */
    fun notesBefore(notes: List<XRayNote>, name: Int, page: Int, exact: Boolean = false): List<XRayNote> =
        notes.filter { it.name == name && it.page <= limit(page, exact) }.sortedBy { it.page }
}

data class XRayCard(
    val index: Int,
    val name: String,
    val kind: XRayKind,
    val fromBook: XRayFromBook?,
    val firstSeen: XRaySeen?,
    val mentions: Int,
    val oftenWith: List<String>,
    val yourNote: String?,
    val summary: String?,
    /** The phone's AI is writing [summary]. */
    val summaryPending: Boolean = false,
    /** issue #852 — why there's no [summary], when the card would have one. */
    val summaryProblem: XRaySummaryProblem? = null,
) {
    /** This card with [result] in its "Summary so far". */
    fun with(result: XRaySummary): XRayCard = when (result) {
        is XRaySummary.Text -> copy(summary = result.text, summaryProblem = null)
        is XRaySummary.Failed -> copy(summary = null, summaryProblem = result.problem)
    }
}

/** The book's own cast list or glossary entry: what it says, "Cast of characters, page 4", and where it is. */
data class XRayFromBook(val text: String, val source: String, val locatorJson: String?)

data class XRaySeen(val place: String, val sentence: String)

data class XRayMentionGroup(val chapter: Int, val heading: String, val rows: List<XRayMentionRow>)

/** A mention in the list: its sentence, with [name] in bold, its page, and where to go. */
data class XRayMentionRow(val sentence: String, val name: String, val page: Int, val locatorJson: String?)

data class XRayNameGroup(val kind: XRayKind, val rows: List<XRayNameRow>)

data class XRayNameRow(val index: Int, val name: String, val kind: XRayKind, val mentions: Int, val line: String)

/** An underline: its decoration id and the Readium locator it goes on. */
data class XRayMark(val id: String, val locatorJson: String)

/**
 * issue #811 — the underline under a name, in the reading theme's accent: the app's teal on a light
 * page, a lighter teal on a dark one.
 */
object XRayUnderline {
    const val GROUP = "xray"
    private const val LIGHT = 0xFF006B5C
    private const val DARK = 0xFF8CCFBB

    fun argb(darkPage: Boolean): Int = (if (darkPage) DARK else LIGHT).toInt()
}

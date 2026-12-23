package net.dexxicon.reader.shared.reader.xray

import net.dexxicon.reader.core.data.lookup.SelectedText

/** issue #811 — what a chunk's reading adds to what's known: names, and their notes. */
object XRayLearning {
    /** How often a word must come up before it counts as a name (unless a brain is sure). */
    const val TIMES = 2

    /** [saved] with what [read] found in a chunk on [firstPage] to [lastPage]. */
    fun learn(saved: XRaySaved, read: XRayRead, firstPage: Int, lastPage: Int): XRaySaved {
        val names = saved.names.toMutableList()
        val evidence = saved.evidence.toMutableMap()
        for (found in read.found) {
            val name = found.name.trim()
            if (name.isEmpty()) continue
            val known = names.indexOfFirst { it.name == name }
            if (known >= 0) {
                // A brain that knows what a name is tells a plain guess apart.
                if (names[known].kind == XRayKind.NAME && found.kind != XRayKind.NAME && found.sure) {
                    names[known] = names[known].copy(kind = found.kind)
                }
                continue
            }
            val seen = evidence[name] ?: XRayEvidence()
            val now = XRayEvidence(
                times = seen.times + found.times,
                midSentence = seen.midSentence + found.midSentence,
                person = seen.person + found.personHints,
                place = seen.place + found.placeHints,
                noun = seen.noun + found.nounHints,
            )
            if (found.sure || isName(now, found.needs)) {
                evidence.remove(name)
                names += XRayName(name, if (found.sure) found.kind else kindOf(now))
            } else {
                evidence[name] = now
            }
        }
        val notes = read.notes.mapNotNull { note ->
            val index = names.indexOfFirst { it.name == note.name.trim() }
            if (index < 0 || note.text.isBlank()) null
            else XRayNote(index, note.page.coerceIn(firstPage, maxOf(firstPage, lastPage)), note.text.trim())
        }
        return saved.copy(names = names, evidence = evidence, notes = saved.notes + notes)
    }

    /** Whether a word has come up often enough to be a name, and isn't an everyday (German) noun. */
    private fun isName(seen: XRayEvidence, needs: Int): Boolean {
        val times = if (seen.person > 0) TIMES else needs
        // "die Mara" is said too, so a person may have an article now and then.
        val nouns = if (seen.person > 0) seen.noun * 2 > seen.times else seen.noun * 5 >= seen.times && seen.noun > 0
        return seen.times >= times && seen.midSentence >= 1 && !nouns
    }

    /** A person when something said so; a place when it's mostly met "in" or "at"; otherwise not known. */
    fun kindOf(evidence: XRayEvidence): XRayKind = when {
        evidence.person >= 1 && evidence.person >= evidence.place -> XRayKind.PERSON
        evidence.place >= 2 && evidence.person == 0 -> XRayKind.PLACE
        else -> XRayKind.NAME
    }
}

/** issue #811 — where the known names come up in a chunk: the longest name first, each place once. */
object XRayMentions {
    /**
     * How much text either side of a mention is kept, to find it on the page. Readium finds a quote
     * by how well the text either side matches, with no hint of where it is, and takes the first of
     * equals: with 32 characters, a name in a phrase the book repeats was underlined at the first
     * copy only. 64 tells all but word-for-word repeated passages apart.
     */
    const val CONTEXT = 64

    /**
     * The mentions of [names] in [range] of [text], file [file] of [book], chunk [chunk]. A longer name
     * wins over a shorter one at the same place ("Captain Orrin" over "Orrin"); a name is a whole word.
     */
    fun find(text: String, range: IntRange, names: List<XRayName>, book: XRayBook, file: Int, chunk: Int): List<XRayMention> {
        if (names.isEmpty() || range.isEmpty()) return emptyList()
        val taken = BooleanArray(range.last - range.first + 1)
        val found = mutableListOf<XRayMention>()
        val order = names.indices.sortedByDescending { names[it].name.length }
        for (index in order) {
            val name = names[index]
            val pattern = patternOf(name) ?: continue
            for (match in pattern.findAll(text, range.first)) {
                val start = match.range.first
                val end = match.range.last + 1
                if (end > range.last + 1) break
                if (!XRayScripts.wholeWord(text, start, end)) continue
                val from = start - range.first
                val to = end - range.first
                if ((from until to).any { taken[it] }) continue
                for (i in from until to) taken[i] = true
                val written = match.value
                found += XRayMention(
                    name = index,
                    chapter = file,
                    chunk = chunk,
                    offset = start,
                    page = book.pageAt(file, start, text.length),
                    text = written.takeIf { it != name.name },
                    before = text.substring(maxOf(0, start - CONTEXT), start),
                    after = text.substring(end, minOf(text.length, end + CONTEXT)),
                    sentence = sentenceAt(text, start, end),
                )
            }
        }
        return found.sortedBy { it.offset }
    }

    /** The sentence a mention is in, on one line, with "…" where it's cut. */
    fun sentenceAt(text: String, start: Int, end: Int): String =
        SelectedText.sentence(
            before = text.substring(maxOf(0, start - SENTENCE_REACH), start),
            selected = SelectedText.oneLine(text.substring(start, end)),
            after = text.substring(end, minOf(text.length, end + SENTENCE_REACH)),
            maxEachSide = 110,
        )

    private fun patternOf(name: XRayName): Regex? {
        val words = name.name.split(' ').filter { it.isNotEmpty() }
        if (words.isEmpty()) return null
        return Regex(words.joinToString("\\s+") { Regex.escape(it) }, if (name.caseless) setOf(RegexOption.IGNORE_CASE) else emptySet())
    }

    private const val SENTENCE_REACH = 240
}

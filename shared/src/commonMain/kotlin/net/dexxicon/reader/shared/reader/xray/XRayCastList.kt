package net.dexxicon.reader.shared.reader.xray

/**
 * issue #811 — the book's own cast list or glossary (RobinD42's idea on #811): found by its title in
 * the contents, read entry by entry, and shown on a name's card under "From the book".
 */
object XRayCastList {
    /** What a contents title says the section is: a cast list (its names are people), a glossary, or neither (null). */
    fun sectionKind(title: String): XRayKind? {
        val t = title.lowercase().map { if (it.isLetter() || it == '\'') it else ' ' }.joinToString("").split(' ').filter { it.isNotEmpty() }.joinToString(" ")
        // issue #897 — Chinese and Japanese titles have no spaces: the word anywhere in a short one.
        if (t.any(XRayScripts::isUnspaced)) {
            return when {
                t.length > MAX_UNSPACED -> null
                UNSPACED_CAST.any { it in t } -> XRayKind.PERSON
                UNSPACED_GLOSSARY.any { it in t } -> XRayKind.NAME
                else -> null
            }
        }
        // A long title only mentions the word ("The Characters of the Road Ahead and Their Troubles").
        if (t.split(' ').size > MAX_TITLE_WORDS) return null
        return when {
            CAST.any { t == it || t.startsWith("$it ") || t.endsWith(" $it") } -> XRayKind.PERSON
            GLOSSARY.any { t == it || t.startsWith("$it ") || t.endsWith(" $it") } -> XRayKind.NAME
            else -> null
        }
    }

    /**
     * The entries in a section's blocks: "Name — what the book says", "Name: …", "Name, …" or
     * "Name. …", where the name is short and starts with a capital (a glossary's may not).
     */
    fun entries(blocks: List<XRayBlock>, kind: XRayKind): List<Pair<XRayBlock, Pair<String, String>>> =
        blocks.mapNotNull { block -> parse(block.text, kind)?.let { block to it } }

    /** A block's name and text, or null when it isn't an entry. */
    fun parse(line: String, kind: XRayKind): Pair<String, String>? {
        // "Mr. Smith" keeps its dot: it isn't where the name ends.
        val kept = XRayNameFinder.TITLES.fold(line) { acc, title -> acc.replace("$title. ", "$title.\u0000") }
        // The first separator after the name, found by hand so it's the same on every platform
        // (on the iPhone a regex split "Captain Orrin — leads" after "Captain").
        val cut = SEPARATORS.mapNotNull { sep -> kept.indexOf(sep, 1).takeIf { it in 1..MAX_NAME }?.let { it to sep } }
            .minWithOrNull(compareBy<Pair<Int, String>> { it.first }.thenByDescending { it.second.length }) ?: return null
        val name = kept.substring(0, cut.first).trim().trim('*', '•', '·', '-', ' ').replace('\u0000', ' ')
        val text = kept.substring(cut.first + cut.second.length).trim().replace('\u0000', ' ')
        if (name.isEmpty() || text.length < 3 || name.length > MAX_NAME) return null
        if (name.split(' ').size > XRayNameFinder.MAX_WORDS + 1) return null
        // A cast list's names start with a capital; a glossary may list lower-case terms.
        if (kind == XRayKind.PERSON && name.first().isLowerCase()) return null
        if (XRayScripts.isUnspaced(name.first()) && name.length > MAX_UNSPACED) return null
        if (!name.first().isLetter()) return null
        return name to text
    }

    /** The entry for [name]: its own, else one whose name has it as a whole word ("Mara" in "Mara Venn"). */
    fun entryFor(name: String, entries: List<XRayBookEntry>): XRayBookEntry? =
        entries.firstOrNull { it.name == name }
            ?: entries.firstOrNull { it.name.equals(name, ignoreCase = true) }
            ?: entries.firstOrNull { entry -> entry.name.split(' ', '-').any { it == name } }
            ?: entries.firstOrNull { entry -> name.contains(' ') && entry.name.contains(name) }

    private const val MAX_TITLE_WORDS = 5

    private val CAST = listOf(
        "cast of characters", "cast", "characters", "list of characters", "dramatis personae", "principal characters",
        "main characters", "the characters", "who's who", "whos who", "people", "persons of the story", "the cast",
        "character list", "list of persons", "personae",
        // issue #897 — German, French, Spanish, Italian, Portuguese, Dutch and Russian.
        "personen", "personenverzeichnis", "figuren", "figurenverzeichnis", "die personen", "personnages", "liste des personnages",
        "les personnages", "personajes", "lista de personajes", "personaggi", "elenco dei personaggi", "personagens", "personages",
        "действующие лица", "персонажи",
    )
    private val UNSPACED_CAST = listOf("人物表", "人物介绍", "人物介紹", "人物紹介", "主要人物", "出场人物", "出場人物", "登場人物", "登场人物")
    private val UNSPACED_GLOSSARY = listOf("词汇表", "詞彙表", "术语表", "術語表", "名词解释", "名詞解釋", "用語集", "用語解説")

    /** The longest title, or name, in a script without spaces. */
    private const val MAX_UNSPACED = 12
    private val GLOSSARY = listOf(
        "glossary", "glossary of terms", "terms", "a glossary", "gazetteer", "lexicon", "places", "guide to names",
        "glossar", "glossaire", "glosario", "glossario", "glossário", "woordenlijst", "глоссарий", "словарь",
    )

    private const val MAX_NAME = 60

    /** What comes between a name and what the book says about it: "Name — text", "Name: text", "Name, text", "Name. Text". */
    private val SEPARATORS = listOf(" — ", " – ", " - ", "——", "—", "–", ": ", ":", ", ", ". ", "：", "，")
}

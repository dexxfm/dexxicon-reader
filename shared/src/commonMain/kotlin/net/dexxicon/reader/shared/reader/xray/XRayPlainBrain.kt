package net.dexxicon.reader.shared.reader.xray

/**
 * issue #811, part 1 — X-Ray without AI: a name is a capitalised word or phrase that comes up more
 * than once, at least once in the middle of a sentence (so "Ahead" opening a sentence isn't one),
 * minus common words. Someone with "Mr", "Captain" or the like before them, or who "said" something,
 * is a person; a name mostly met after "in", "at" or "from" is a place. Everything else is a
 * "Name in this book". No notes and no summary: the card is the simpler one.
 *
 * issue #897 — so it finds nothing in a language without capitals, and the list of names says so
 * ([XRaySaved.noCapitals]). In German, where every noun has a capital, a word met after "der" or
 * "eine" is a noun, and one without a hint that it's a person has to come up more often.
 */
class XRayPlainBrain : XRayBrain {
    override val id: String = "plain-2"
    override val chunkChars: Int = 12_000
    override val summaries: Boolean = false

    override suspend fun read(chunk: XRayChunk, known: List<XRayKnown>): XRayRead =
        XRayRead(XRayNameFinder.find(chunk.text))

    override suspend fun summary(name: String, kind: XRayKind, notes: List<XRayNote>): XRaySummary? = null
}

/** The plain brain's name finder: pure, so it's tested on its own. */
object XRayNameFinder {
    /** Every capitalised word or phrase in [text] that could be a name, with how it was seen. */
    fun find(text: String): List<XRayFound> {
        val words = XRayWords.of(text)
        val german = XRayScripts.isGerman(words)
        val seen = linkedMapOf<String, MutableFound>()
        var i = 0
        while (i < words.size) {
            val word = words[i]
            if (!word.capitalised) {
                i++
                continue
            }
            // The longest run of capitalised words, joined by "of", "de" and the like.
            var end = i
            var j = i + 1
            while (j < words.size && j - i < MAX_WORDS + 2) {
                val w = words[j]
                if (!XRayWords.joined(text, words[j - 1], w)) break
                if (w.capitalised) {
                    end = j
                } else if (w.text !in CONNECTORS) {
                    break
                }
                j++
            }
            val run = words.subList(i, end + 1)
            i = end + 1
            val atStart = XRayWords.startsSentence(text, word.start)
            // An opening common word ("The", "But", "Old") isn't part of the name, nor is a title alone.
            var from = 0
            while (from < run.size) {
                val w = run[from].text
                if (w in COMMON || w in SOFT_TITLES || (w in TITLES && from == run.size - 1)) from++ else break
            }
            if (from >= run.size) continue
            val name = run.subList(from, run.size)
            if (name.size > MAX_WORDS) continue
            if (name.all { it.text in TITLES || it.text in COMMON || it.allCaps }) continue
            if (name.size == 1 && name[0].text.length < 2) continue
            val phrase = text.substring(name.first().start, name.last().end).replace(SPACES, " ")
            val found = seen.getOrPut(phrase) { MutableFound() }
            found.times++
            // With its first word dropped ("Then Mara"), what's left is mid-sentence.
            if (!atStart || from > 0) found.midSentence++
            if (run.any { it.text in TITLES || it.text in SOFT_TITLES }) found.person++
            if (saysNear(text, words, name.first().index, name.last().index)) found.person++
            if (german && name.size == 1 && run.size == 1) {
                val word = words.getOrNull(run.first().index - 1)
                if (word != null && word.text.lowercase() in XRayScripts.GERMAN_DETERMINERS && XRayWords.joined(text, word, run.first())) found.noun++
            }
            var before = words.getOrNull(run.first().index - 1)
            if (before != null && before.text == "the") before = words.getOrNull(before.index - 1)
            if (from == 0 && before != null && before.text in PLACE_WORDS && !possessive(text, name.last().end)) found.place++
        }
        return seen.map { (name, f) ->
            XRayFound(
                name, times = f.times, midSentence = f.midSentence, personHints = f.person, placeHints = f.place,
                nounHints = f.noun, needs = if (german && ' ' !in name) GERMAN_TIMES else XRayLearning.TIMES,
            )
        }
    }

    private class MutableFound(var times: Int = 0, var midSentence: Int = 0, var person: Int = 0, var place: Int = 0, var noun: Int = 0)

    /** "said Tobin", "Tobin said", "Tobin, who asked". */
    private fun saysNear(text: String, words: List<XRayWord>, first: Int, last: Int): Boolean {
        val before = words.getOrNull(first - 1)
        val after = words.getOrNull(last + 1)
        return (before != null && before.text.lowercase() in SPEECH && XRayWords.closeTo(text, before, words[first])) ||
            (after != null && after.text.lowercase() in SPEECH && XRayWords.closeTo(text, words[last], after))
    }

    private fun possessive(text: String, end: Int): Boolean =
        end + 1 < text.length && (text[end] == '\'' || text[end] == '’') && text[end + 1] == 's'

    /** How often a word in German must come up, without a hint that it's a person. */
    private const val GERMAN_TIMES = 4

    /** The longest name looked for, in words. */
    const val MAX_WORDS = 4
    private val SPACES = Regex("\\s+")

    private val CONNECTORS = setOf("of", "de", "du", "da", "del", "della", "van", "von", "der", "den", "la", "le", "al", "bin", "ibn", "y")

    /** Titles: part of a name ("Captain Orrin"), never one alone. */
    val TITLES = setOf(
        "Mr", "Mrs", "Ms", "Miss", "Mx", "Dr", "Sir", "Dame", "Lady", "Lord", "Captain", "Capt", "Colonel", "General",
        "Major", "Lieutenant", "Sergeant", "Commander", "Admiral", "Professor", "Prof", "Father", "Mother", "Sister",
        "Brother", "Aunt", "Uncle", "King", "Queen", "Prince", "Princess", "Duke", "Duchess", "Count", "Countess",
        "Baron", "Baroness", "Emperor", "Empress", "Saint", "St", "Master", "Mistress", "Madam", "Madame", "Monsieur",
        "Señor", "Señora", "Herr", "Frau", "Doctor", "Inspector", "Detective", "Officer", "Judge", "Senator", "President",
        "Reverend", "Bishop", "Abbot",
    )

    /** Said of a person, but left out of the name: "Old Hessa" is Hessa. */
    val SOFT_TITLES = setOf("Old", "Young", "Little", "Big")

    private val SPEECH = setOf(
        "said", "says", "asked", "asks", "replied", "shouted", "whispered", "told", "cried", "answered", "called",
        "laughed", "muttered", "snapped", "added", "began", "continued", "nodded", "smiled", "sighed",
        // issue #897 — German, French, Spanish, Italian, Portuguese and Dutch.
        "sagte", "fragte", "rief", "antwortete", "meinte", "flüsterte", "erwiderte", "lachte", "nickte",
        "dit", "demanda", "répondit", "murmura", "cria", "dijo", "preguntó", "respondió", "contestó",
        "disse", "chiese", "rispose", "perguntou", "respondeu", "zei", "vroeg", "antwoordde",
    )

    private val PLACE_WORDS = setOf("in", "at", "from", "across", "towards", "toward", "near", "into", "through", "reached", "beyond")

    /** Capitalised for being first in a sentence, or always, but not names. */
    val COMMON = setOf(
        "I", "A", "An", "The", "This", "That", "These", "Those", "Some", "Any", "Every", "Each", "All", "Both", "No",
        "Not", "None", "Nothing", "Nobody", "Someone", "Something", "Everyone", "Everything", "Anyone", "Anything",
        "He", "She", "It", "We", "They", "You", "Me", "Him", "Her", "Us", "Them", "His", "Hers", "Its", "Our", "Ours",
        "Their", "Theirs", "My", "Mine", "Your", "Yours", "Myself", "Himself", "Herself", "Itself", "Ourselves",
        "Themselves", "Yourself", "One", "Two", "Three", "Four", "Five", "Six", "Seven", "Eight", "Nine", "Ten",
        "First", "Second", "Third", "Last", "Next", "Other", "Another", "Such", "Same", "Many", "Much", "More", "Most",
        "Few", "Several", "Own", "And", "But", "Or", "Nor", "So", "Yet", "For", "If", "When", "While", "Where", "What",
        "Who", "Whom", "Whose", "Which", "Why", "How", "Then", "Than", "Though", "Although", "Because", "Since",
        "Until", "Till", "Unless", "Whether", "After", "Before", "As", "At", "By", "In", "Into", "On", "Onto", "Of",
        "Off", "Out", "Over", "Under", "Up", "Down", "To", "From", "With", "Without", "Within", "About", "Above",
        "Below", "Between", "Through", "Throughout", "Across", "Along", "Around", "Among", "Against", "Ahead",
        "Behind", "Beside", "Besides", "Beyond", "Near", "Toward", "Towards", "Upon", "Inside", "Outside", "During",
        "Despite", "Except", "Like", "Unlike", "Yes", "Oh", "Ah", "Well", "Now", "Here", "There", "Still", "Just",
        "Only", "Even", "Perhaps", "Maybe", "Once", "Twice", "Again", "Later", "Soon", "Never", "Always", "Sometimes",
        "Often", "Already", "Also", "Too", "Very", "Really", "Quite", "Almost", "Enough", "Instead", "Otherwise",
        "Meanwhile", "However", "Therefore", "Thus", "Indeed", "Besides", "Anyway", "Somehow", "Suddenly", "Finally",
        "Together", "Away", "Back", "Is", "Was", "Are", "Were", "Be", "Been", "Being", "Am", "Do", "Did", "Does",
        "Done", "Have", "Has", "Had", "Can", "Could", "Will", "Would", "Shall", "Should", "May", "Might", "Must",
        "Let", "Okay", "Ok", "Please", "Thank", "Thanks", "Sorry", "Hello", "Hi", "Goodbye", "Good", "Bad", "Dear",
        "Chapter", "Part", "Book", "Prologue", "Epilogue", "Contents", "Introduction", "Afterword", "Foreword",
        "Acknowledgments", "Acknowledgements", "Notes", "Index", "Appendix", "Glossary", "Copyright", "Dedication",
        "Monday", "Tuesday", "Wednesday", "Thursday", "Friday", "Saturday", "Sunday", "January", "February",
        "March", "April", "June", "July", "August", "September", "October", "November", "December",
        "Don", "Didn", "Doesn", "Isn", "Wasn", "Aren", "Weren", "Can't", "Won", "Wouldn", "Couldn", "Shouldn",
        "Hadn", "Hasn", "Haven", "Ain", "Let's", "Mom", "Mum", "Dad", "Ma", "Pa", "Sir", "Madam", "Ma'am",
        "Every", "Whatever", "Whoever", "Wherever", "Whenever", "However", "Nobody", "Somebody", "Everybody", "Ever",
        "Look", "See", "Come", "Go", "Get", "Wait", "Stop", "Listen", "Watch", "Run", "Tell", "Take", "Give", "Keep",
        "Make", "Know", "Think", "Hear", "Remember", "Forget", "Help", "Leave", "Try", "Why", "Fine", "Right", "Sure",
        // issue #897 — the German polite "you", always with a capital.
        "Sie", "Ihr", "Ihnen", "Ihre", "Ihrem", "Ihren", "Ihrer", "Ihres",
        "True", "No-one", "Hmm", "Huh", "Uh", "Um", "Hey", "Wow", "Alas", "Aye", "Nay",
    )
}

/** A word of [XRayWords.of]: where it is in the text, and its place in the list. */
data class XRayWord(val text: String, val start: Int, val end: Int, val index: Int) {
    /** Starts with a capital and isn't only a letter or two of capitals. */
    val capitalised: Boolean get() = text.first().isUpperCase()
    val allCaps: Boolean get() = text.length > 1 && text.none { it.isLowerCase() }
}

/** issue #811 — words and sentences, as the name finder and the mention search see them. */
object XRayWords {
    /**
     * The words of [text]: letters and digits, with a hyphen inside ("Anne-Marie") or an
     * apostrophe before a capital ("O'Brien") kept; any other apostrophe ends the word ("Mara's"
     * is "Mara", then "s").
     */
    fun of(text: String): List<XRayWord> {
        val words = mutableListOf<XRayWord>()
        var i = 0
        while (i < text.length) {
            if (!text[i].isLetterOrDigit()) {
                i++
                continue
            }
            val start = i
            while (i < text.length) {
                val c = text[i]
                if (c.isLetterOrDigit()) {
                    i++
                } else if ((c == '-' || c == '‐') && i + 1 < text.length && text[i + 1].isLetter() && i > start) {
                    i++
                } else if ((c == '\'' || c == '’') && i + 1 < text.length && text[i + 1].isUpperCase() && i > start) {
                    i++
                } else {
                    break
                }
            }
            words += XRayWord(text.substring(start, i), start, i, words.size)
        }
        return words
    }

    /** Whether the word at [at] opens a sentence: nothing before it, or an end of sentence, a line break or an opening quote. */
    fun startsSentence(text: String, at: Int): Boolean {
        var i = at - 1
        while (i >= 0) {
            val c = text[i]
            when {
                c == '\n' || c == '\r' -> return true
                c.isWhitespace() || c in OPENERS -> i--
                c in ENDS -> return !abbreviation(text, i)
                c == ':' || c == '—' || c == '–' -> return true
                else -> return false
            }
        }
        return true
    }

    /** "Mr." or "St." before a name doesn't end the sentence. */
    private fun abbreviation(text: String, dot: Int): Boolean {
        if (text[dot] != '.') return false
        var s = dot
        while (s > 0 && text[s - 1].isLetter()) s--
        return text.substring(s, dot) in XRayNameFinder.TITLES
    }

    /** Whether [b] follows [a] with only spaces (or a title's dot) between: one phrase. */
    fun joined(text: String, a: XRayWord, b: XRayWord): Boolean {
        val gap = text.substring(a.end, b.start)
        if (gap.isEmpty() || gap.length > 3) return false
        if (gap.all { it == ' ' || it == ' ' }) return true
        return gap.startsWith('.') && gap.drop(1).all { it == ' ' } && a.text in XRayNameFinder.TITLES
    }

    /** Whether [a] and [b] are a word apart at most, with a comma or quote between ("Tobin," said). */
    fun closeTo(text: String, a: XRayWord, b: XRayWord): Boolean =
        b.start - a.end <= 4 && text.substring(a.end, b.start).none { it == '.' || it == '\n' }

    private const val OPENERS = "\"“‘'([«¿¡"
    private const val ENDS = ".!?…"
}

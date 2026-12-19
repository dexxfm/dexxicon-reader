package net.dexxicon.reader.shared.reader.xray

/** issue #811 — X-Ray's wording, as on the mockups. */
object XRayText {
    const val TITLE = "X-Ray"
    const val UNDERLINE = "Underline names"
    const val UNDERLINE_NOTE = "Until you close the book"
    const val ALL_NAMES = "All names"
    const val MENTIONS = "Mentions"
    const val SUMMARY = "Summary so far"
    const val SUMMARY_NOTE = "Written by this phone's AI from the pages you've read. It can get things wrong."
    const val SUMMARY_PENDING = "Writing a summary from the pages you've read…"
    const val FROM_BOOK = "From the book"
    const val OPEN_PAGE = "Open that page"
    const val FIRST_SEEN = "First seen"
    const val MENTIONED = "Mentioned"
    const val OFTEN_WITH = "Often with"
    const val YOUR_NOTE = "Your note"
    const val ADD_NOTE = "Add a note"
    const val NO_SPOILERS = "Only from the pages before yours, so nothing ahead is given away."
    const val NO_SUMMARY = "This phone can't write summaries for X-Ray, so there's no summary. X-Ray still shows where a name comes up, and the book's own cast list or glossary."
    const val NOTHING_YET = "X-Ray hasn't found this name before your page yet."
    const val READING_SUB = "Your page is ready. It reads while the book is open."
    const val READING_PAGE_SUB = "It reads while the book is open."
    const val HIDE_BAR = "Hide. X-Ray keeps reading"
    const val NO_NAMES = "No names found before your page yet."

    // The first-time sheet.
    const val INTRO_TITLE = "Turn on X-Ray?"
    const val TURN_ON = "Turn on"
    const val NOT_NOW = "Not now"
    /** The sheet's opening line: with [ai], what the phone's AI does (board 1); without, the plain reading. */
    fun introText(book: String, ai: Boolean = false): String = when {
        ai && book.isBlank() -> "X-Ray uses the AI built into this phone to read this book and explain the people, places and terms in it."
        ai -> "X-Ray uses the AI built into this phone to read $book and explain the people, places and terms in it."
        book.isBlank() -> "X-Ray reads this book on this phone and finds the people, places and terms in it."
        else -> "X-Ray reads $book on this phone and finds the people, places and terms in it."
    }
    val INTRO_POINTS = listOf(
        "Stays on your phone." to "The book is never sent anywhere. No account or subscription.",
        "Your page is ready at once." to "The rest of the book is read while it's open. You can keep reading.",
        "Done once per book." to "It's kept, so it's instant after that.",
        "No spoilers." to "It only tells you what the pages before yours say.",
    )

    /** The points with the phone's AI, as board 1 has them. */
    val INTRO_POINTS_AI = listOf(
        "Stays on your phone." to "The book is never sent anywhere. No account or subscription.",
        "Your page is ready at once." to "The whole book takes about 15 minutes, while the book is open. You can keep reading.",
        "Uses more battery while it reads." to "It's done once per book and kept, so it's instant after that.",
        "No spoilers." to "It only tells you what the pages before yours say.",
    )

    /** "Chapter 3 · The Second Well"; the title alone when it already says which chapter. */
    fun chapterHeading(number: Int?, title: String?): String {
        val t = title?.trim()?.takeIf { it.isNotEmpty() }
        return when {
            number == null -> t ?: "Before the first chapter"
            t == null -> "Chapter $number"
            t.startsWith("chapter", ignoreCase = true) || t.first().isDigit() -> t
            else -> "Chapter $number · $t"
        }
    }

    /**
     * "The Harbour, page 3": the chapter's own title, as the page and the contents show it, else
     * "Chapter 1, page 3". The number counts the contents' entries, so a cast list or a foreword
     * before chapter one moves it: the title is what the reader can match.
     */
    fun place(chapter: Int?, page: Int, title: String? = null): String {
        val t = title?.trim()?.takeIf { it.isNotEmpty() }
        return when {
            t != null -> "$t, page $page"
            chapter != null -> "Chapter $chapter, page $page"
            else -> "Page $page"
        }
    }

    fun firstSeen(chapter: Int?, page: Int, title: String? = null): String = "First seen ${place(chapter, page, title)}"

    /** "Back to Chapter 3, page 112". */
    fun backTo(chapter: Int?, page: Int?, title: String? = null): String = when {
        page == null -> "Back to your page"
        else -> "Back to ${place(chapter, page, title)}"
    }

    /** "48 times", "once". */
    fun times(count: Int): String = when (count) {
        1 -> "once"
        2 -> "twice"
        else -> "$count times"
    }

    fun mentionsTitle(name: String): String = "Mentions of $name"

    /** "48 before your page · newest first". */
    fun mentionsSubtitle(count: Int): String = "$count before your page · newest first"

    /** "Cast of characters, page 4". */
    fun fromBookSource(section: String, page: Int): String = if (page > 0) "$section, page $page" else section

    /** "People (9)": a count in parentheses, as the #828 tabs show. */
    fun tab(kind: XRayKind, count: Int): String = "${kind.group} ($count)"

    fun allNamesSubtitle(book: String): String = if (book.isBlank()) "Names before your page" else "$book · names before your page"

    fun allNamesFooter(sortedByAi: Boolean): String =
        if (sortedByAi) "Sorted by this phone's AI. Most mentioned first." else "Most mentioned first."

    fun mentionCount(count: Int): String = if (count == 1) "mention" else "mentions"

    /** The progress bar's line. */
    fun reading(pageReady: Boolean, percent: Int): String =
        if (pageReady) "X-Ray is reading the book · $percent%" else "X-Ray is reading your page"

    fun readingSub(pageReady: Boolean): String = if (pageReady) READING_SUB else READING_PAGE_SUB

    /** What the small ring says to a screen reader. */
    fun ring(percent: Int): String = "X-Ray is reading the book, $percent%. Show progress"

    /** The top bar button's name: what it does now. */
    fun button(on: Boolean): String = if (on) "X-Ray menu" else "Turn on X-Ray"
}

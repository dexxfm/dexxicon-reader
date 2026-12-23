package net.dexxicon.reader.shared.reader.xray

/** issue #811 — X-Ray's wording, as on the mockups. */
object XRayText {
    const val TITLE = "X-Ray"
    const val UNDERLINE = "Underline names"
    const val UNDERLINE_NOTE = "Until you close the book"

    /** Part 4: the menu's switch in a PDF, where names aren't underlined. */
    const val ON = "X-Ray on"
    const val ALL_NAMES = "All names"
    const val MENTIONS = "Mentions"
    const val SUMMARY = "Summary so far"
    const val SUMMARY_NOTE = "Written by this phone's AI from the pages you've read. It can get things wrong."
    const val SUMMARY_PENDING = "Writing a summary from the pages you've read…"

    /** issue #852 — the card's line in place of the summary: why there isn't one, and what happens next. */
    fun summaryProblem(problem: XRaySummaryProblem): String = when (problem) {
        XRaySummaryProblem.NOT_ENOUGH -> "There isn't enough about this name before your page to write a summary yet."
        XRaySummaryProblem.MODEL_NOT_READY -> "X-Ray's AI isn't ready yet. Summaries start once it has downloaded."
        XRaySummaryProblem.WAITING_FOR_AI -> "Apple Intelligence isn't ready yet. Summaries start once it is."
        XRaySummaryProblem.BUSY -> "This phone's AI is busy with something else. Try again in a moment."
        XRaySummaryProblem.DAILY_LIMIT -> "This phone's AI has reached its limit for today. Try again tomorrow."
        XRaySummaryProblem.BACKGROUND -> "The phone paused its AI because the app wasn't in front. Try again."
        XRaySummaryProblem.UNAVAILABLE -> "This phone's AI isn't available right now. Try again later."
        XRaySummaryProblem.TOO_MUCH -> "There's too much about this name for this phone's AI to sum up."
        XRaySummaryProblem.REFUSED -> "This phone's AI declined to write about this name."
        XRaySummaryProblem.FAILED -> "The summary couldn't be written this time. Try again."
    }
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

    /** issue #897 — without AI, in Chinese, Arabic and the like. */
    const val NO_CAPITALS = "X-Ray can't find names in this book. Without AI it looks for capital letters, and this book's language doesn't have them."

    // The first-time sheet.
    const val INTRO_TITLE = "Turn on X-Ray?"
    const val TURN_ON = "Turn on"
    const val NOT_NOW = "Not now"
    /**
     * The sheet's opening line: with [ai], what the phone's AI does (board 1); without, the plain
     * reading. [downloaded]: the AI is the model X-Ray downloads, not one built into the phone.
     */
    fun introText(book: String, ai: Boolean = false, downloaded: Boolean = false): String = when {
        ai && downloaded -> "X-Ray uses an AI model on this phone to read ${book.ifBlank { "this book" }} and explain the people, places and terms in it."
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
        "Your page is ready at once." to "The whole book will take a while. It reads while the book is open, and you can keep reading.",
        "Uses more battery while it reads." to "It's done once per book and kept, so it's instant after that.",
        "No spoilers." to "It only tells you what the pages before yours say.",
    )

    /**
     * The points with the downloaded model: the same, but slower than built-in AI. No set time: it
     * depends on too many things (phone, book length, what else is running), so it says "will take longer".
     */
    val INTRO_POINTS_DOWNLOADED = listOf(
        INTRO_POINTS_AI[0],
        "Your page is ready at once." to "The whole book will take longer. It reads while the book is open, and you can keep reading.",
        INTRO_POINTS_AI[2],
        INTRO_POINTS_AI[3],
    )

    // Part 3: the downloaded model (boards 1b and 1c).
    const val NO_MEMORY = "This phone doesn't have enough memory to run X-Ray's AI, so there's no summary. X-Ray still shows where a name comes up, and the book's own cast list or glossary."
    const val DOWNLOAD_TITLE = "Download the AI model?"
    const val DOWNLOAD_TEXT = "This phone doesn't have AI built in, so X-Ray needs a small AI model that runs on the phone. It's downloaded once and used for every book."
    const val DOWNLOAD = "Download"
    const val TRY_AGAIN = "Try again"
    const val MODEL_NAME = "X-Ray AI model"
    const val REMOVE = "Remove"

    /** Board 1b's points, with the model's size. */
    fun downloadPoints(bytes: Long): List<Pair<String, String>> = listOf(
        "A ${size(bytes)} download." to "Best on Wi-Fi. You can keep reading while it downloads.",
        "Takes ${size(bytes)} of space." to "You can remove it later in Settings.",
        "Still stays on your phone." to "The model runs here. The book is never sent anywhere.",
        "Slower than built-in AI." to "Reading a whole book will take longer.",
    )

    /** The line the sheet adds on mobile data. */
    fun onMobileData(bytes: Long): String = "You're on mobile data. The download uses ${size(bytes)} of it."

    /** "Downloading X-Ray's AI model · 40%". */
    fun downloading(percent: Int): String = "Downloading X-Ray's AI model · $percent%"

    /** "600 MB of 1.3 GB. You can keep reading."; without the sizes while they aren't known (the phone's own download, #844). */
    fun downloadingSub(done: Long, total: Long): String =
        if (total <= 0) "You can keep reading." else "${size(done)} of ${size(total)}. You can keep reading."

    const val CHECKING = "Checking X-Ray's AI model"
    const val CHECKING_SUB = "Almost ready. You can keep reading."
    const val DOWNLOAD_STOPPED = "X-Ray's AI model didn't finish downloading"

    fun downloadStopped(problem: XRayDownloadProblem?, done: Long, total: Long): String = when (problem) {
        XRayDownloadProblem.SPACE -> if (total <= 0) "There isn't enough free space." else "There isn't enough free space. It needs ${size(total)}."
        XRayDownloadProblem.DAMAGED -> "The file came down damaged. Try again to download it again."
        XRayDownloadProblem.SERVER -> "The download site didn't answer. Try again later."
        XRayDownloadProblem.NETWORK -> if (done > 0) "The connection dropped. Try again to carry on from ${size(done)}." else "The connection dropped. Try again."
        null -> "Try again to download it."
    }

    /** What the small ring says while the model downloads. */
    fun downloadRing(percent: Int): String = "Downloading X-Ray's AI model, $percent%. Show progress"

    /** issue #848 — the download pill on an iPhone waiting for Apple Intelligence (only iPhones wait). */
    const val WAITING = "Waiting for Apple Intelligence"

    fun waitingSub(reason: XRayWaitReason): String = when (reason) {
        XRayWaitReason.GETTING_READY -> "It's still getting ready. You can keep reading."
        XRayWaitReason.TURNED_OFF -> "Turn it on in Settings › Apple Intelligence & Siri."
    }

    const val WAITING_RING = "Waiting for Apple Intelligence. Show details"

    /** Settings' line for the model. */
    fun modelSettings(bytes: Long): String = "Qwen3.5 2B · ${size(bytes)}. X-Ray uses it to read books on phones without built-in AI."

    fun modelDownloadingSettings(percent: Int): String = "Downloading · $percent%"

    /** "1.3 GB", "600 MB": sizes as the mockups write them. */
    fun size(bytes: Long): String {
        val mb = bytes / 1_000_000.0
        if (mb < 1000) return "${mb.toLong()} MB"
        val tenths = (bytes / 100_000_000.0 + 0.5).toLong()
        return "${tenths / 10}.${tenths % 10} GB"
    }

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

    fun firstSeen(chapter: Int?, page: Int, title: String? = null): String =
        if (chapter == null && title.isNullOrBlank()) "First seen on page $page" else "First seen ${place(chapter, page, title)}"

    /** "Back to Chapter 3, page 112". */
    fun backTo(chapter: Int?, page: Int?, title: String? = null): String = when {
        page == null -> "Back to your page"
        chapter == null && title.isNullOrBlank() -> "Back to page $page"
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

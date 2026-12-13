package net.dexxicon.reader.core.common.trace

/**
 * issue #707 — marks opening a book in the performance trace: [TOTAL] from the tap until the
 * first page is on screen (or an audiobook starts to play), and each step in between. Called on
 * the main thread; a step may finish on another.
 */
object OpenBookTrace {
    /** From the tap to the first page. */
    const val TOTAL = "OpenBook"

    /** Asking the server about the book. */
    const val DETAIL = "OpenBook.detail"

    /** Opening the book's file, from storage or the server. */
    const val FILE = "OpenBook.file"

    /** Working out where to open it, the server's saved place included. */
    const val POSITION = "OpenBook.position"

    /** From the opened file to its first page on screen. */
    const val PAGE = "OpenBook.page"

    @PublishedApi
    internal var cookie = 0
        private set
    private var opening = false
    private var pageWaiting = false

    /** A book was tapped: starts the total, dropping one that never reached its first page. */
    fun tapped() {
        stop()
        cookie++
        opening = true
        PlatformTrace.begin(TOTAL, cookie)
    }

    /** As [tapped], unless the tap was already marked. */
    fun opening() {
        if (!opening) tapped()
    }

    /** The file is open and its place known; the reader draws its first page next. */
    fun fileReady() {
        if (!opening || pageWaiting) return
        pageWaiting = true
        PlatformTrace.begin(PAGE, cookie)
    }

    /** The first page is on screen. Later pages call this too, and change nothing. */
    fun firstPage() = stop()

    /** The book couldn't be opened. */
    fun failed() = stop()

    private fun stop() {
        if (pageWaiting) PlatformTrace.end(PAGE, cookie)
        if (opening) PlatformTrace.end(TOTAL, cookie)
        pageWaiting = false
        opening = false
    }

    /** For a step that isn't one block: starts [name], and gives what [endStep] needs. */
    fun cookieForStep(name: String): Int = cookie.also { PlatformTrace.begin(name, it) }

    fun endStep(name: String, cookie: Int) = PlatformTrace.end(name, cookie)

    /** Marks [block] as step [name]. */
    inline fun <T> step(name: String, block: () -> T): T {
        val id = cookie
        PlatformTrace.begin(name, id)
        return try {
            block()
        } finally {
            PlatformTrace.end(name, id)
        }
    }
}

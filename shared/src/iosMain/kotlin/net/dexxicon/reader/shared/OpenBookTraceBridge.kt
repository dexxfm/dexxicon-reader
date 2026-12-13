package net.dexxicon.reader.shared

import net.dexxicon.reader.core.common.trace.OpenBookTrace
import net.dexxicon.reader.core.common.trace.PlatformTrace
import net.dexxicon.reader.core.data.PendingReadAlong

/** issue #707 — Swift's side of [OpenBookTrace]: where the marks go, and the ones only it can make. */
fun setOpenBookTraceSink(sink: (name: String, cookie: Int, begins: Boolean) -> Unit) {
    PlatformTrace.sink = sink
}

/** The book's file is open and its place known. */
fun openBookFileReady() = OpenBookTrace.fileReady()

/** The book's first page is on screen, or an audiobook has started to play. */
fun openBookFirstPage() = OpenBookTrace.firstPage()

/** The book couldn't be opened. */
fun openBookFailed() = OpenBookTrace.failed()

/** Whether "Read along" was tapped for this book: its narration then has to be there as it opens. */
fun readAlongRequested(serverId: String, bookId: String): Boolean = PendingReadAlong.isSet(serverId, bookId)

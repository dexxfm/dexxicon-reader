package net.dexxicon.reader.core.data.readwise

import net.dexxicon.reader.core.data.backup.BackupText

/** issue #796 — the words on the Readwise screens, from the mockups. */
object ReadwiseTexts {
    const val INTRO = "Readwise gathers highlights from all your reading and brings them back in a daily review. " +
        "Dexxicon Reader sends it each book's highlights and your notes."
    const val TOKEN_TEXT = "Readwise lets apps in with a token. Tap Get your token, sign in on readwise.io, copy the token " +
        "and paste it here. It stays on this device."
    const val ACCEPTED = "Readwise accepted the token."
    const val KEEP_UP_TITLE = "Keep Readwise up to date"
    const val KEEP_UP_TEXT = "When you close a book with new or changed highlights, Readwise gets them."
    const val EDITS_TITLE = "Send edits and deletions"
    const val EDITS_TEXT = "Change or delete a highlight here, and it changes in Readwise too."
    const val LATER = "You can change these later in Settings › Readwise."
    const val REMOVE_NOTE = "Removing the token stops sending. What's already in Readwise stays."

    private fun count(n: Int, one: String, many: String = one + "s") = if (n == 1) "1 $one" else "$n $many"

    /** The Export sheet's line under its title: "12 highlights and 4 notes from The Salt Road". */
    fun sheetSubtitle(highlights: Int, notes: Int, title: String): String =
        if (notes == 0) "${count(highlights, "highlight")} from $title"
        else "${count(highlights, "highlight")} and ${count(notes, "note")} from $title"

    /** The Readwise row in the Export sheet. */
    fun sheetRow(status: ReadwiseStatus): String = when {
        !status.connected -> "Not connected. Add your token once; after that, one tap sends this book's highlights."
        status.rejectedAt != null -> "Readwise turned the token down. Tap to paste a new one."
        else -> "Sends this book's highlights and notes."
    }

    /** "Send my other books too", from a book; from Settings there's no "other". */
    fun othersTitle(fromBook: Boolean) = if (fromBook) "Send my other books too" else "Send my books now"

    /** "13 more books have highlights: 150 in all." */
    fun othersText(books: Int, highlights: Int, fromBook: Boolean): String = when {
        books == 0 && fromBook -> "No other books have highlights yet."
        books == 0 -> "No books have highlights yet."
        !fromBook -> if (books == 1) "1 book has highlights: ${count(highlights, "highlight")}." else "$books books have highlights: $highlights in all."
        books == 1 -> "1 more book has highlights: ${count(highlights, "highlight")}."
        else -> "$books more books have highlights: $highlights in all."
    }

    /** The connect screen's button: "Send 14 books to Readwise"; "Done" when nothing would go. */
    fun sendLabel(accepted: Boolean, books: Int): String = when {
        !accepted -> "Send to Readwise"
        books == 0 -> "Done"
        books == 1 -> "Send 1 book to Readwise"
        else -> "Send $books books to Readwise"
    }

    /** Settings' Readwise row. */
    fun settingsRow(status: ReadwiseStatus, now: Long): String = when {
        !status.connected -> "Not connected. Sends each book's highlights and notes to Readwise."
        status.rejectedAt != null -> "Readwise turned the token down. Paste a new one."
        else -> sentLine(status, now)
    }

    /** "14 books, 162 highlights sent. Last sent today at 09:12." */
    fun sentLine(status: ReadwiseStatus, now: Long): String {
        if (status.books == 0) return "Nothing sent yet."
        val what = "${count(status.books, "book")}, ${count(status.highlights, "highlight")} sent."
        return status.lastSentAt?.let { "$what Last sent ${BackupText.whenDone(it, now)}." } ?: what
    }

    /** The line above Send all books now, on Settings › Readwise. */
    fun lastLine(status: ReadwiseStatus, now: Long): String {
        val failedAt = status.rejectedAt ?: status.failedAt
        val line = when {
            status.sending -> "Sending now…"
            failedAt != null && status.books > 0 ->
                "${count(status.books, "book")} sent before. The last send didn't work: ${BackupText.whenDone(failedAt, now)}."
            failedAt != null -> "The last send didn't work: ${BackupText.whenDone(failedAt, now)}."
            else -> sentLine(status, now)
        }
        return if (status.rejectedAt == null && status.failedAt != null && !status.sending) "$line It tries again by itself." else line
    }

    fun tokenTitle(status: ReadwiseStatus) = if (status.rejectedAt != null) "Token not accepted" else "Token added"

    /** "Ends in 3f9a · stays on this device". */
    fun tokenText(status: ReadwiseStatus, now: Long): String {
        val ends = status.tokenHint?.let { "Ends in $it" } ?: "Token"
        return status.rejectedAt?.let { "$ends · turned down ${BackupText.whenDone(it, now)}" } ?: "$ends · stays on this device"
    }

    const val REJECTED_TITLE = "Readwise turned the token down"

    /** The warning card when Readwise turned the token down. */
    fun rejectedText(waiting: Int): String {
        val base = "The token was changed or removed on readwise.io. Paste a new one. Nothing already sent is lost"
        return when (waiting) {
            0 -> "$base."
            1 -> "$base, and 1 book is waiting to go."
            else -> "$base, and $waiting books are waiting to go."
        }
    }
}

package net.dexxicon.reader.core.model

/**
 * issue #619 — a word the reader kept while looking it up, with its meaning and the sentence it
 * was in, listed beside the book's highlights. Kept on the device and in backups; no server has
 * a place for it.
 */
data class SavedWord(
    val serverId: String,
    val bookId: String,
    /** As it was in the book. */
    val word: String,
    /** The language it was looked up in ("en"), or empty when the book didn't say. */
    val language: String = "",
    val meaning: String = "",
    val sentence: String = "",
    val bookTitle: String = "",
    val createdAt: Long = 0L,
)

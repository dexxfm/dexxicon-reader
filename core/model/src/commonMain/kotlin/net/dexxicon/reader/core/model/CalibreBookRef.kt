package net.dexxicon.reader.core.model

/**
 * issue #329 — a Calibre book is a number within one of the server's libraries, so the app's book
 * id carries both: `12~Fiction`.
 */
data class CalibreBookRef(val id: Int, val libraryId: String) {
    val bookId: String get() = "$id$SEPARATOR$libraryId"

    companion object {
        private const val SEPARATOR = '~'

        fun parse(bookId: String): CalibreBookRef? {
            val id = bookId.substringBefore(SEPARATOR).toIntOrNull() ?: return null
            val library = bookId.substringAfter(SEPARATOR, "").takeIf { it.isNotBlank() } ?: return null
            return CalibreBookRef(id, library)
        }
    }
}

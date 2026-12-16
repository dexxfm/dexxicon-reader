package net.dexxicon.reader.core.model

/** The chips above a book list. Each maps to the content formats it keeps; null = keep all. */
enum class ContentFilter(val label: String, val formats: Set<ContentFormat>?) {
    ALL("All", null),
    // issue #620 — MOBI, AZW3 and FB2 books open (converted to an EPUB), so they're books too.
    BOOKS("Books", setOf(ContentFormat.EPUB, ContentFormat.MOBI, ContentFormat.AZW3, ContentFormat.FB2)),
    COMICS("Comics", setOf(ContentFormat.COMIC)),
    AUDIOBOOKS("Audiobooks", setOf(ContentFormat.AUDIOBOOK)),
    PDFS("PDFs", setOf(ContentFormat.PDF)),
    OTHER("Other", setOf(ContentFormat.UNKNOWN)),
}

/** How a book list renders. */
enum class BookViewMode { LIST, GRID }

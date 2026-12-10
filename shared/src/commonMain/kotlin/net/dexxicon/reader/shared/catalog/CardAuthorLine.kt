package net.dexxicon.reader.shared.catalog

/** issue #616 — where a book card's author goes while a WebDAV book's details aren't read yet. */
internal const val DETAILS_NOT_LOADED = "Details not loaded"

/**
 * issue #616 — the line under a card's title: the authors, or "Details not loaded" for a book
 * whose details are still to be read from its file (as in the WebDAV mockup). Only for cards:
 * search, sharing and file names keep using the real author line.
 */
internal fun cardAuthorLine(authorLine: String, detailsPending: Boolean): String =
    authorLine.ifBlank { if (detailsPending) DETAILS_NOT_LOADED else "" }

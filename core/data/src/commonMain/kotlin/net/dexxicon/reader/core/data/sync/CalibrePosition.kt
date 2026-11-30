package net.dexxicon.reader.core.data.sync

import net.dexxicon.reader.core.model.ContentFormat

/**
 * issue #329 — Calibre places a position by a fraction of the book, plus an EPUB CFI its web
 * reader jumps to (a position saved without one is dropped). These write and read the CFIs.
 */
internal object CalibrePosition {

    /**
     * The CFI to save for a position [percent] through a book. An EPUB points at the start of
     * the chapter it falls in, going by [chapterLengths] (the server's own measure). A comic is
     * one file of images, so it points at its [page]. A PDF is shown by the web reader as one
     * long file with no pages, so its page rides along as a label that reader passes over.
     */
    fun cfi(format: ContentFormat, percent: Double, page: Int?, chapterLengths: List<Long> = emptyList()): String =
        when (format) {
            ContentFormat.COMIC -> "epubcfi(/2/4/${2 * (page ?: 1).coerceAtLeast(1)})"
            ContentFormat.PDF -> if (page == null) "epubcfi(/2/4)" else "epubcfi(/2/4[$PAGE_LABEL$page])"
            // In a CFI the chapters are numbered 2, 4, 6…, and /4 is the chapter's body.
            else -> "epubcfi(/${2 * (chapterAt(percent, chapterLengths) + 1)}/4)"
        }

    /** The 1-based page [cfi] names, for a comic or a PDF; null when it doesn't say. */
    fun page(format: ContentFormat, cfi: String?): Int? {
        if (cfi == null) return null
        return when (format) {
            ContentFormat.COMIC -> COMIC_PAGE.find(cfi)?.groupValues?.get(1)?.toIntOrNull()
                ?.takeIf { it >= 2 }?.let { it / 2 }
            ContentFormat.PDF -> PDF_PAGE.find(cfi)?.groupValues?.get(1)?.toIntOrNull()
            else -> null
        }
    }

    /** The index of the chapter holding the point [percent] of the way through. */
    fun chapterAt(percent: Double, lengths: List<Long>): Int {
        val target = percent.coerceIn(0.0, 1.0) * lengths.sum()
        var end = 0L
        lengths.forEachIndexed { index, length ->
            end += length
            if (target < end) return index
        }
        return (lengths.size - 1).coerceAtLeast(0)
    }

    private const val PAGE_LABEL = "page-"
    private val COMIC_PAGE = Regex("""^epubcfi\(/2/4/(\d+)""")
    private val PDF_PAGE = Regex("""\[$PAGE_LABEL(\d+)]""")
}

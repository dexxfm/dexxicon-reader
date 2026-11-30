package net.dexxicon.reader.core.data.sync

import net.dexxicon.reader.core.model.ContentFormat

/**
 * issue #329 — Calibre places a position by a fraction of the book, plus an EPUB CFI its web
 * reader jumps to (a position saved without one is dropped). These write and read the CFIs.
 */
internal object CalibrePosition {

    /**
     * The CFI to save for a position [percent] through a book. An EPUB points at the start of
     * the chapter it falls in, going by [chapterLengths] (the server's own measure). A comic and
     * a PDF are each one file in the web reader, where every page begins with an element named
     * `page_N`: a comic's pages are its images, in order; a PDF's page is found by that name,
     * whatever the path before it says.
     */
    fun cfi(format: ContentFormat, percent: Double, page: Int?, chapterLengths: List<Long> = emptyList()): String =
        when (format) {
            ContentFormat.COMIC -> (page ?: 1).coerceAtLeast(1).let { "epubcfi($BODY/${2 * it}[$PAGE_ID$it])" }
            ContentFormat.PDF -> if (page == null) "epubcfi($BODY)" else "epubcfi($BODY/2[$PAGE_ID$page])"
            // In a CFI the chapters are numbered 2, 4, 6…; /2/4 is the chapter's body.
            else -> "epubcfi(/${2 * (chapterAt(percent, chapterLengths) + 1)}/2/4)"
        }

    /** The 1-based page [cfi] names, for a comic or a PDF; null when it doesn't say. */
    fun page(format: ContentFormat, cfi: String?): Int? {
        if (cfi == null || (format != ContentFormat.COMIC && format != ContentFormat.PDF)) return null
        PAGE_LABEL.find(cfi)?.let { return it.groupValues[1].toIntOrNull() }
        // A comic's path counts its images: /2, /4, /6… are pages 1, 2, 3.
        if (format != ContentFormat.COMIC) return null
        return COMIC_PATH.find(cfi)?.groupValues?.get(1)?.toIntOrNull()?.takeIf { it >= 2 }?.let { it / 2 }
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

    /** The body of the one file a comic or PDF becomes: first chapter, `html`, `body`. */
    private const val BODY = "/2/2/4"
    private const val PAGE_ID = "page_"
    private val PAGE_LABEL = Regex("""\[$PAGE_ID(\d+)]""")
    private val COMIC_PATH = Regex("""^epubcfi\($BODY/(\d+)""")
}

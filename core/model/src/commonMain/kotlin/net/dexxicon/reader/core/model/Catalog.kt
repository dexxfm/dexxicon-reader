package net.dexxicon.reader.core.model

data class Acquisition(
    val href: String,
    val mediaType: String,
    val format: ContentFormat,
    val relation: AcquisitionRelation,
    val sizeBytes: Long? = null,
)

enum class AcquisitionRelation { ACQUIRE, OPEN_ACCESS, BORROW, SAMPLE, SUBSCRIBE }

/**
 * A comic read page by page from the server rather than as one file: OPDS's Page Streaming
 * Extension, or (issue #349) a Kavita chapter made of several files. [hrefTemplate] holds
 * [PAGE_NUMBER], counted from [firstPage]: 0 for those, 1 for Stump's (issue #353).
 */
data class PageStreamInfo(
    val hrefTemplate: String,
    val count: Int,
    val mediaType: String,
    val lastRead: Int? = null,
    val firstPage: Int = 0,
) {
    /** Page [index]'s image (0-based, whatever the server counts from). */
    fun pageUrl(index: Int): String = hrefTemplate.replace(PAGE_NUMBER, (index + firstPage).toString())

    companion object {
        const val PAGE_NUMBER = "{pageNumber}"
    }
}

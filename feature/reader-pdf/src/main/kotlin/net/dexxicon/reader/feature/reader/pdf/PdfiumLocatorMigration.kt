package net.dexxicon.reader.feature.reader.pdf

import net.dexxicon.reader.core.data.BookmarkRepository
import net.dexxicon.reader.core.data.PDFIUM_FIXED_STAMP
import net.dexxicon.reader.core.data.ReadingProgressRepository
import net.dexxicon.reader.core.data.correctedBookmarkTitle
import net.dexxicon.reader.core.data.correctedRowPercent
import net.dexxicon.reader.core.data.isLegacyPdfiumLocator
import org.json.JSONObject
import org.readium.adapter.pdfium.navigator.migrateLegacyPdfiumLocator
import org.readium.r2.shared.DelicateReadiumApi
import org.readium.r2.shared.publication.Locator
import org.readium.r2.shared.publication.Publication

/** issue #502 — marks [this] as saved by Readium 3.4.0's PDFium navigator (see [PDFIUM_FIXED_STAMP]). */
internal fun Locator.stampedFixedPdfium(): Locator =
    copy(locations = locations.copy(otherLocations = locations.otherLocations + (PDFIUM_FIXED_STAMP to true)))

/**
 * issue #502 — corrects the reading position and bookmarks of [bookId] that the PDFium navigator
 * saved one page too high before Readium 3.4.0, with Readium's own helper against the open
 * [publication], and saves them back stamped. Neither counts as reading: the position keeps its
 * time and sync state, and bookmarks change on this device only.
 */
@OptIn(DelicateReadiumApi::class)
internal suspend fun migrateLegacyPdfiumLocators(
    publication: Publication,
    serverId: String,
    bookId: String,
    progressRepository: ReadingProgressRepository,
    bookmarkRepository: BookmarkRepository,
) {
    progressRepository.get(serverId, bookId)?.let { row ->
        val old = row.locator?.takeIf(::isLegacyPdfiumLocator)?.let(::parse) ?: return@let
        val fixed = publication.migrateLegacyPdfiumLocator(old).stampedFixedPdfium()
        progressRepository.correctLocator(
            serverId = serverId,
            bookId = bookId,
            locator = fixed.toJSON().toString(),
            percent = correctedRowPercent(row.percent, old.locations.totalProgression, fixed.locations.totalProgression),
        )
    }
    bookmarkRepository.forBook(serverId, bookId)
        .filter { !it.isForeign && isLegacyPdfiumLocator(it.locatorJson) }
        .forEach { bookmark ->
            val old = parse(bookmark.locatorJson) ?: return@forEach
            val fixed = publication.migrateLegacyPdfiumLocator(old).stampedFixedPdfium()
            bookmarkRepository.correctLocator(
                id = bookmark.id,
                locatorJson = fixed.toJSON().toString(),
                progression = fixed.locations.totalProgression ?: bookmark.progression,
                title = correctedBookmarkTitle(bookmark.title, old.locations.position, fixed.locations.position),
            )
        }
}

private fun parse(json: String): Locator? = runCatching { Locator.fromJSON(JSONObject(json)) }.getOrNull()

package net.dexxicon.reader.core.data

import kotlin.math.abs
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * issue #502 — Readium Kotlin's PDFium navigator reported every PDF page one too high before
 * 3.4.0 (page 1 as position 2, and so on), and Android saved those locators as reading positions
 * and bookmarks. Readium 3.4.0 reports the right page, so a locator saved before it reopens a
 * page too far on.
 *
 * Android's PDF reader now stamps the locators it saves with this key in `locations`, which
 * Readium keeps as one of its `otherLocations`. A PDF locator without it, made by a reader (not
 * one the app built from a server's page, whose href is "sync"), is an old one; it's corrected
 * once when its book opens, and saved back stamped. iOS reads PDFs with Readium Swift, which
 * never had the bug, and never corrects anything.
 */
const val PDFIUM_FIXED_STAMP = "dexxiconPdfiumFixed"

/** True when [locatorJson] is a PDF locator saved by the PDFium navigator before Readium 3.4.0. */
fun isLegacyPdfiumLocator(locatorJson: String): Boolean = runCatching {
    val locator = Json.parseToJsonElement(locatorJson).jsonObject
    val locations = locator["locations"] as? JsonObject ?: return false
    locator["type"]?.jsonPrimitive?.contentOrNull == PDF_TYPE &&
        locator["href"]?.jsonPrimitive?.contentOrNull != SERVER_PAGE_HREF &&
        PDFIUM_FIXED_STAMP !in locations &&
        // Position 1 was only ever the reader's starting value, and was right.
        (locations["position"]?.jsonPrimitive?.intOrNull ?: 0) > 1
}.getOrDefault(false)

/**
 * A progress row's percent once its locator has been corrected from [oldProgression] to
 * [newProgression]: the locator's, while the row agreed with the old one; otherwise the row's own,
 * which changed without the reader (marked unread, say) and is newer.
 */
fun correctedRowPercent(rowPercent: Double?, oldProgression: Double?, newProgression: Double?): Double? = when {
    rowPercent == null || oldProgression == null -> newProgression ?: rowPercent
    abs(rowPercent - oldProgression) <= ROW_AGREEMENT -> newProgression ?: rowPercent
    else -> rowPercent
}

/** A bookmark's title once its page moved from [oldPage] to [newPage]: "Page n" follows the page. */
fun correctedBookmarkTitle(title: String, oldPage: Int?, newPage: Int?): String =
    if (oldPage != null && newPage != null && title == "Page $oldPage") "Page $newPage" else title

private const val PDF_TYPE = "application/pdf"

/** The href of a locator the app builds from a server's page (see `locatorAtPage`). */
private const val SERVER_PAGE_HREF = "sync"

/** Same threshold [resumeStart] uses. */
private const val ROW_AGREEMENT = 0.005

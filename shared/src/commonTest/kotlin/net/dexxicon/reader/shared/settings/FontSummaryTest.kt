package net.dexxicon.reader.shared.settings

import net.dexxicon.reader.core.data.font.BookOrbitFont
import net.dexxicon.reader.core.data.font.DownloadedFontFamily
import net.dexxicon.reader.core.data.font.FontScope
import kotlin.test.Test
import kotlin.test.assertEquals

/** PR #374 — the Fonts screen's row details. */
class FontSummaryTest {
    private fun face(id: Long, size: Long, min: Int? = null, max: Int? = null) =
        BookOrbitFont(id, "Family", "ttf", 400, "normal", min, max, size)

    @Test
    fun staticFacesCountStyles() {
        assertEquals("1 style · 266 KB", fontFamilySummary(listOf(face(1, 272_612))))
        assertEquals("2 styles · 516 KB", fontFamilySummary(listOf(face(1, 272_612), face(2, 255_972))))
    }

    @Test
    fun weightRangesReadAsVariable() {
        assertEquals("Variable, 2 files · 1.2 MB", fontFamilySummary(listOf(face(1, 600_000, 100, 900), face(2, 650_000, 100, 900))))
    }

    @Test
    fun sizesRoundSensibly() {
        assertEquals("1 KB", fontBytesLabel(10))
        assertEquals("1023 KB", fontBytesLabel(1023L * 1024))
        assertEquals("1.0 MB", fontBytesLabel(1024L * 1024))
        assertEquals("2.1 MB", fontBytesLabel(2_200_000))
    }

    @Test
    fun downloadedRowNamesServerAndCollection() {
        val family = DownloadedFontFamily("ab", "s", "Home library", FontScope.USER, "Literata", true, emptyList())
        assertEquals("Home library · Personal", downloadedFontDetail(family))
        assertEquals("Home library · Server", downloadedFontDetail(family.copy(scope = FontScope.SERVER)))
    }
}

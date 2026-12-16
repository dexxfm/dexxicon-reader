package net.dexxicon.reader.core.serverapi.browse

import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** issue #620 — a MOBI, AZW3 or FB2 book that has an EPUB too is read as that EPUB. */
class ReaderFileChoiceTest {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true; explicitNulls = false }

    private fun orbit(vararg files: Pair<String, String>) = json.decodeFromString(
        BookOrbitBook.serializer(),
        """{"id":1,"files":[${files.mapIndexed { i, (format, role) -> """{"id":${i + 1},"format":"$format","role":"$role"}""" }.joinToString(",")}]}""",
    )

    @Test
    fun bookOrbitReadsTheEpubOverAConvertedFormat() {
        assertEquals(2L, orbit("mobi" to "primary", "epub" to "alternate").readerFile?.id)
        assertEquals(2L, orbit("FB2" to "primary", "kepub" to "alternate").readerFile?.id)
        assertEquals(1L, orbit("azw3" to "primary").readerFile?.id)
        assertEquals(1L, orbit("pdf" to "primary", "epub" to "alternate").readerFile?.id)
        assertEquals(1L, orbit("epub" to "primary", "mobi" to "alternate").readerFile?.id)
    }

    private fun grimmory(primary: String, vararg others: String) = json.decodeFromString(
        GrimmoryBook.serializer(),
        """{"id":1,"primaryFile":{"id":10,"bookType":"$primary"},
           "alternativeFormats":[${others.mapIndexed { i, t -> """{"id":${11 + i},"bookType":"$t"}""" }.joinToString(",")}]}""",
    )

    @Test
    fun grimmoryReadsTheEpubOverAConvertedFormat() {
        assertEquals(11L, grimmory("MOBI", "EPUB").epubInsteadOfPrimary?.id)
        assertEquals(12L, grimmory("FB2", "PDF", "EPUB").epubInsteadOfPrimary?.id)
        assertNull(grimmory("AZW3").epubInsteadOfPrimary)
        assertNull(grimmory("EPUB", "MOBI").epubInsteadOfPrimary)
        assertNull(grimmory("PDF", "EPUB").epubInsteadOfPrimary)
    }
}

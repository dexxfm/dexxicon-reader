package net.dexxicon.reader.core.data

import com.google.common.truth.Truth.assertThat
import net.dexxicon.reader.core.data.sync.NativeProgress
import net.dexxicon.reader.core.database.entity.ReadingProgressEntity
import net.dexxicon.reader.core.model.ContentFormat
import org.junit.Test

/**
 * Issue #411 — a sync took the server's percentage for an audiobook but kept the old time, so the
 * player (and an offline open) still resumed there.
 */
class AdoptedProgressRowTest {

    private fun row(
        percent: Double? = 0.46,
        locator: String? = """{"position":27803}""",
    ) = ReadingProgressEntity(
        key = "s::b",
        serverId = "s",
        bookId = "b",
        percent = percent,
        locator = locator,
        updatedAt = 1_000L,
    )

    private fun adopted(row: ReadingProgressEntity, native: NativeProgress) =
        adoptedRow(row, ContentFormat.AUDIOBOOK, native)

    @Test
    fun `an audiobook takes the server's time with its percentage`() {
        val taken = adopted(row(), NativeProgress(0.75, positionMs = 45_000, updatedAtMillis = 2_000))!!

        assertThat(taken.percent).isEqualTo(0.75)
        assertThat(taken.locator).isEqualTo("""{"position":45000}""")
        assertThat(taken.updatedAt).isEqualTo(2_000)
        assertThat(taken.dirty).isFalse()
    }

    @Test
    fun `a time that moved counts even when the percentage hardly did`() {
        val taken = adopted(row(), NativeProgress(0.462, positionMs = 120_000))!!

        assertThat(taken.locator).isEqualTo("""{"position":120000}""")
    }

    @Test
    fun `a row that knows no time yet gets the server's`() {
        val taken = adopted(row(locator = null), NativeProgress(0.46, positionMs = 27_000))!!

        assertThat(taken.locator).isEqualTo("""{"position":27000}""")
    }

    @Test
    fun `a book put back to its start goes back to its start`() {
        val taken = adopted(row(), NativeProgress(0.0, positionMs = 0))!!

        assertThat(taken.locator).isEqualTo("""{"position":0}""")
    }

    @Test
    fun `the same spot, give or take rounding, changes nothing`() {
        assertThat(adopted(row(), NativeProgress(0.461, positionMs = 28_000))).isNull()
    }

    @Test
    fun `without a server time the saved one stays`() {
        val taken = adopted(row(), NativeProgress(0.75))!!

        assertThat(taken.percent).isEqualTo(0.75)
        assertThat(taken.locator).isEqualTo("""{"position":27803}""")
        assertThat(adopted(row(), NativeProgress(0.461))).isNull()
    }

    @Test
    fun `a PDF moves to the server's page, and an EPUB keeps its locator`() {
        val pdf = adoptedRow(row(locator = null), ContentFormat.PDF, NativeProgress(0.75, page = 9))!!
        assertThat(pdf.locator).contains(""""position":9""")

        val epub = adoptedRow(row(locator = "x"), ContentFormat.EPUB, NativeProgress(0.75, positionMs = 5))!!
        assertThat(epub.locator).isEqualTo("x")
    }

    @Test
    fun `a changed EPUB CFI is adopted even when the percentage barely moved`() {
        val local = row(percent = 0.46, locator = "old").copy(epubCfi = "epubcfi(/6/2!/4/2)")
        val taken = adoptedRow(local, ContentFormat.EPUB, NativeProgress(
            0.461, epubCfi = "epubcfi(/6/4!/4/2)",
        ))!!
        assertThat(taken.locator).isNull()
        assertThat(taken.epubCfi).isEqualTo("epubcfi(/6/4!/4/2)")
        assertThat(taken.syncFromPercent).isEqualTo(0.46)
        assertThat(taken.toDomain().resumeStart().epubCfi).isEqualTo(taken.epubCfi)
    }

    @Test
    fun `the same EPUB CFI does not jump because servers compute different percentages`() {
        val local = row(percent = 0.46, locator = "old").copy(epubCfi = "epubcfi(/6/2!/4/2/1:0)")
        assertThat(adoptedRow(local, ContentFormat.EPUB, NativeProgress(0.55, epubCfi = local.epubCfi))).isNull()
        assertThat(adoptedRow(local, ContentFormat.EPUB, NativeProgress(
            0.55, epubCfi = "epubcfi(/6/2!/4/2,/1:0,/1:10)",
        ))).isNull()
    }

    @Test
    fun `percent fallback does not keep a stale EPUB CFI`() {
        val local = row(percent = 0.46, locator = "old").copy(epubCfi = "epubcfi(/6/2!/4/2)")
        val taken = adoptedRow(local, ContentFormat.EPUB, NativeProgress(0.75))!!
        assertThat(taken.epubCfi).isNull()
        assertThat(taken.syncFromPercent).isEqualTo(0.46)
    }

    @Test
    fun `opening adopts a changed BookOrbit CFI even when the percentage moved backwards`() {
        val source = "https://orbit.test/api/v1/books/files/7/serve"
        val local = row(percent = 0.46, locator = "old").copy(
            digestUrl = source,
            epubCfi = "epubcfi(/6/4!/4/2/1:5)",
        )
        val taken = adoptedEpubOnOpen(
            local, local, source, true, NativeProgress(0.459, epubCfi = "epubcfi(/6/2!/4/2/1:0)"),
        )!!
        assertThat(taken.locator).isNull()
        assertThat(taken.epubCfi).isEqualTo("epubcfi(/6/2!/4/2/1:0)")
        assertThat(taken.syncFromPercent).isEqualTo(0.46)
        assertThat(taken.toDomain().resumeStart().epubCfi).isEqualTo(taken.epubCfi)
    }

    @Test
    fun `opening associates a seeded position with the requested file`() {
        val local = row(percent = 0.2, locator = null)
        val source = "https://orbit.test/api/v1/books/files/7/serve"
        val taken = adoptedEpubOnOpen(
            local, local, source, true, NativeProgress(0.2, epubCfi = "epubcfi(/6/2!/4/2/1:0)"),
        )!!
        assertThat(taken.digestUrl).isEqualTo(source)
        assertThat(taken.epubCfi).isNotNull()
    }

    @Test
    fun `opening does not overwrite unsynced or concurrently changed positions or another file`() {
        val source = "https://orbit.test/api/v1/books/files/7/serve"
        val local = row(percent = 0.46, locator = "old").copy(digestUrl = source)
        val remote = NativeProgress(0.7, epubCfi = "epubcfi(/6/2!/4/2/1:0)")
        assertThat(adoptedEpubOnOpen(local.copy(dirty = true), local, source, true, remote)).isNull()
        assertThat(adoptedEpubOnOpen(local, local.copy(dirty = true), source, true, remote)).isNull()
        assertThat(adoptedEpubOnOpen(local, local.copy(locator = "new"), source, true, remote)).isNull()
        assertThat(adoptedEpubOnOpen(local, local, "$source-other", true, remote)).isNull()
    }

    @Test
    fun `other servers take the position on opening whatever file the row last named`() {
        val local = row(percent = 0.2, locator = "old").copy(digestUrl = "https://grimmory.test/a.epub")
        val taken = adoptedEpubOnOpen(local, local, "https://grimmory.test/b.epub", false, NativeProgress(0.6))!!
        assertThat(taken.percent).isEqualTo(0.6)
        assertThat(taken.syncFromPercent).isEqualTo(0.2)
        assertThat(taken.digestUrl).isEqualTo(local.digestUrl)
        // Unsynced progress here still wins: that's the "Continue from" offer's case.
        assertThat(adoptedEpubOnOpen(local.copy(dirty = true), local.copy(dirty = true), null, false, NativeProgress(0.6))).isNull()
    }

    @Test
    fun `KOReader sync takes only a newer position further on`() {
        val local = row(percent = 0.3, locator = "old")
        val taken = adoptedKoSyncRow(local, ContentFormat.EPUB, 0.5, remoteMillis = 2_000L)!!
        assertThat(taken.percent).isEqualTo(0.5)
        assertThat(taken.updatedAt).isEqualTo(2_000L)
        assertThat(taken.syncFromPercent).isEqualTo(0.3)

        assertThat(adoptedKoSyncRow(local, ContentFormat.EPUB, 0.5, remoteMillis = 500L)).isNull()
        assertThat(adoptedKoSyncRow(local, ContentFormat.EPUB, 0.2, remoteMillis = 2_000L)).isNull()
        assertThat(adoptedKoSyncRow(local, ContentFormat.PDF, 0.5, remoteMillis = 2_000L)!!.syncFromPercent).isNull()
    }

    @Test
    fun `the open-time answer is offered only when it's further on than where the book opened`() {
        val opening = EpubOpenSync(null, NativeProgress(0.5, epubCfi = "epubcfi(/6/4!/4/2)"))
        assertThat(opening.resumeOffer(0.3)?.epubCfi).isEqualTo("epubcfi(/6/4!/4/2)")
        assertThat(opening.resumeOffer(null)?.percent).isEqualTo(0.5)
        assertThat(opening.resumeOffer(0.495)).isNull()
        assertThat(opening.resumeOffer(0.7)).isNull()
        assertThat(EpubOpenSync(null, null).resumeOffer(0.1)).isNull()
    }
    /** issue #354 — Storyteller keeps the reader's own Readium locator: the book opens at that spot. */
    @Test
    fun `an EPUB takes the server's locator when it keeps one`() {
        val server = """{"href":"OEBPS/ch3.xhtml","type":"application/xhtml+xml","locations":{"progression":0.5,"totalProgression":0.6}}"""
        val local = row(percent = 0.2, locator = """{"href":"OEBPS/ch1.xhtml","locations":{"totalProgression":0.2}}""")

        val taken = adoptedRow(local, ContentFormat.EPUB, NativeProgress(0.6, locator = server))!!

        assertThat(taken.percent).isEqualTo(0.6)
        assertThat(taken.locator).isEqualTo(server)
        assertThat(taken.toDomain().resumeStart().locatorJson).isEqualTo(server)
        // Without one, the percentage alone moves, and the reader opens by it.
        val byPercent = adoptedRow(local, ContentFormat.EPUB, NativeProgress(0.6))!!
        assertThat(byPercent.toDomain().resumeStart().locatorJson).isNull()
        assertThat(byPercent.toDomain().resumeStart().progression).isEqualTo(0.6)
    }

    @Test
    fun `a converted MOBI takes the server's percentage, never an EPUB CFI, and says it moved`() {
        val local = row(percent = 0.2, locator = "old").copy(epubCfi = "epubcfi(/6/2!/4/2)")
        val taken = adoptedEpubOnOpen(
            local, local, null, false, NativeProgress(0.6, epubCfi = "epubcfi(/6/8!/4/2/1:0)"), ContentFormat.MOBI,
        )!!
        assertThat(taken.percent).isEqualTo(0.6)
        assertThat(taken.epubCfi).isEqualTo(local.epubCfi)
        assertThat(taken.syncFromPercent).isEqualTo(0.2)
        assertThat(adoptedKoSyncRow(local.copy(updatedAt = 1), ContentFormat.FB2, 0.5, 2)!!.syncFromPercent).isEqualTo(0.2)
    }
}

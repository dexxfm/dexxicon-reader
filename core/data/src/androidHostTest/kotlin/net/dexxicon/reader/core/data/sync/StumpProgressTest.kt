package net.dexxicon.reader.core.data.sync

import com.google.common.truth.Truth.assertThat
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import net.dexxicon.reader.core.data.catalog.StumpCatalogSource.Companion.percentRead
import net.dexxicon.reader.core.model.ContentFormat
import net.dexxicon.reader.core.serverapi.browse.StumpLocations
import net.dexxicon.reader.core.serverapi.browse.StumpLocator
import net.dexxicon.reader.core.serverapi.browse.StumpMedia
import net.dexxicon.reader.core.serverapi.browse.StumpReadProgress
import net.dexxicon.reader.core.serverapi.browse.StumpReadthrough
import org.junit.Test

/** issue #353 — what's read from and written to a Stump book's reading progress. */
class StumpProgressTest {

    private val comic = StumpMedia(id = "m2", extension = "cbz", pages = 24)
    private val epub = StumpMedia(id = "m1", extension = "epub", pages = 569)

    @Test
    fun aComicOrPdfResumesAtItsPage() {
        val reading = comic.copy(readProgress = StumpReadProgress(page = 6, updatedAt = "2026-12-04T10:00:00.123456789+00:00"))

        val progress = reading.toNativeProgress(ContentFormat.COMIC)!!

        // issue #656 — at the start of page 6, as the app saves it: 5/24.
        assertThat(progress.percent).isEqualTo(5.0 / 24)
        assertThat(progress.page).isEqualTo(6)
        assertThat(progress.updatedAtMillis).isEqualTo(1_796_378_400_123L)
        assertThat(reading.percentRead()).isEqualTo(5.0 / 24)
    }

    @Test
    fun anEpubResumesAtItsLocatorsProgression() {
        val reading = epub.copy(
            readProgress = StumpReadProgress(
                percentageCompleted = 0.4,
                locator = StumpLocator(StumpLocations(totalProgression = 0.42)),
            ),
        )

        val progress = reading.toNativeProgress(ContentFormat.EPUB)!!

        assertThat(progress.percent).isEqualTo(0.42)
        assertThat(progress.page).isNull()
        assertThat(reading.percentRead()).isEqualTo(0.42)
        // Without a locator, the saved percentage.
        val plain = epub.copy(readProgress = StumpReadProgress(percentageCompleted = 0.4))
        assertThat(plain.toNativeProgress(ContentFormat.EPUB)!!.percent).isEqualTo(0.4)
    }

    @Test
    fun aFinishedBookIsWholeAndOneGivenUpSaysNothing() {
        val finished = comic.copy(readHistory = listOf(StumpReadthrough(completedAt = "2026-12-01T00:00:00Z")))
        val givenUp = comic.copy(readHistory = listOf(StumpReadthrough(completedAt = "2026-12-01T00:00:00Z", dnf = true)))

        assertThat(finished.toNativeProgress(ContentFormat.COMIC)!!.percent).isEqualTo(1.0)
        assertThat(givenUp.toNativeProgress(ContentFormat.COMIC)).isNull()
        assertThat(comic.toNativeProgress(ContentFormat.COMIC)).isNull()
    }

    @Test
    fun anEpubIsSavedAsTheNearestStumpPosition() {
        val position = Json.parseToJsonElement(
            """{"href":"http://stump.test/api/v2/epub/m1/resource/OPS/ch1.xhtml","type":"application/xhtml+xml",
                "title":null,"locations":{"position":2,"progression":0.5,"totalProgression":0.0017,"other":"x"}}""",
        ).jsonObject

        val input = stumpEpubProgress(position, 0.002)

        assertThat(input.toString()).isEqualTo(
            """{"epub":{"locator":{"chapterTitle":"","href":"http://stump.test/api/v2/epub/m1/resource/OPS/ch1.xhtml",""" +
                """"type":"application/xhtml+xml","locations":{"position":2,"progression":0.5,"totalProgression":0.0017}},""" +
                """"percentage":0.002}}""",
        )
    }

    @Test
    fun finishingOpensAReadThroughOnlyWhenStumpWouldIgnoreIt() {
        val read = StumpReadthrough(completedAt = "2026-12-01T00:00:00Z")
        val givenUp = StumpReadthrough(completedAt = "2026-12-02T00:00:00Z", dnf = true)

        // Something open, or no history at all: Stump finishes as asked.
        assertThat(comic.stumpFinishPlan(dnf = false)).isEqualTo(StumpFinish.FINISH)
        assertThat(comic.copy(readProgress = StumpReadProgress(page = 3), readHistory = listOf(read)).stumpFinishPlan(dnf = true))
            .isEqualTo(StumpFinish.FINISH)
        // Finished already, the same way: nothing to do.
        assertThat(comic.copy(readHistory = listOf(read)).stumpFinishPlan(dnf = false)).isEqualTo(StumpFinish.ALREADY)
        // Finished the other way: Stump ignores a bare finish, so one is opened first.
        assertThat(comic.copy(readHistory = listOf(read)).stumpFinishPlan(dnf = true)).isEqualTo(StumpFinish.REOPEN_THEN_FINISH)
        assertThat(comic.copy(readHistory = listOf(read, givenUp)).stumpFinishPlan(dnf = false))
            .isEqualTo(StumpFinish.REOPEN_THEN_FINISH)
    }

    @Test
    fun aPageIsSavedFromOne() {
        assertThat(stumpPagedProgress(12).toString()).isEqualTo("""{"paged":{"page":12}}""")
        assertThat(stumpPagedProgress(0).toString()).isEqualTo("""{"paged":{"page":1}}""")
    }

    @Test
    fun aTitledPositionNamesItsChapter() {
        val position = Json.parseToJsonElement("""{"href":"c.xhtml","title":"Book One","locations":{}}""").jsonObject

        val locator = stumpEpubProgress(position, 1.5)["epub"]!!.jsonObject

        assertThat(locator["locator"]!!.jsonObject["chapterTitle"].toString()).isEqualTo("\"Book One\"")
        assertThat(locator["locator"]!!.jsonObject["type"].toString()).isEqualTo("\"application/xhtml+xml\"")
        assertThat(locator["percentage"].toString()).isEqualTo("1.0")
    }
}

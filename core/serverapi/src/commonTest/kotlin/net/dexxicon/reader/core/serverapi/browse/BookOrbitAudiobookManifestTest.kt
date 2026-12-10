package net.dexxicon.reader.core.serverapi.browse

import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** issue #640 — places in a BookOrbit audiobook made of several files. */
class BookOrbitAudiobookManifestTest {

    private val json = Json { ignoreUnknownKeys = true; isLenient = true; explicitNulls = false }

    // Listed out of order on purpose: play order is `sequence`.
    private val threeFiles = BookOrbitAudiobookManifest(
        revision = "r1",
        assets = listOf(
            BookOrbitAudiobookAsset("aud_b", sequence = 1, durationMs = 20_000),
            BookOrbitAudiobookAsset("aud_a", sequence = 0, durationMs = 10_000),
            BookOrbitAudiobookAsset("aud_c", sequence = 2, durationMs = 30_000),
        ),
    )

    @Test
    fun aPlaceInAFileBecomesAPlaceInTheWholeBook() {
        assertEquals(5_000, threeFiles.bookPositionMs("aud_a", 5_000))
        assertEquals(15_000, threeFiles.bookPositionMs("aud_b", 5_000))
        assertEquals(31_000, threeFiles.bookPositionMs("aud_c", 1_000))
        // An asset the manifest doesn't know is read as the first file.
        assertEquals(4_000, threeFiles.bookPositionMs("aud_gone", 4_000))
        assertEquals(4_000, threeFiles.bookPositionMs(null, 4_000))
    }

    @Test
    fun aPlaceInTheWholeBookIsWrittenAsTheFileThatHoldsIt() {
        assertEquals("aud_a" to 0L, threeFiles.assetPositionAt(0))
        assertEquals("aud_a" to 9_999L, threeFiles.assetPositionAt(9_999))
        assertEquals("aud_b" to 0L, threeFiles.assetPositionAt(10_000))
        assertEquals("aud_c" to 5_000L, threeFiles.assetPositionAt(35_000))
        // Past the end stays at the end of the last file.
        assertEquals("aud_c" to 30_000L, threeFiles.assetPositionAt(90_000))
        assertEquals("aud_a" to 0L, threeFiles.assetPositionAt(-5))
    }

    @Test
    fun theTwoDirectionsAgree() {
        for (ms in listOf(0L, 1L, 9_999L, 10_000L, 29_999L, 30_000L, 59_000L)) {
            val (asset, offset) = threeFiles.assetPositionAt(ms)!!
            assertEquals(ms, threeFiles.bookPositionMs(asset, offset))
        }
    }

    @Test
    fun aSingleFileBookIsUnchanged() {
        val one = BookOrbitAudiobookManifest("r", listOf(BookOrbitAudiobookAsset("aud_1", durationMs = null)))
        assertEquals("aud_1" to 123_456L, one.assetPositionAt(123_456))
        assertEquals(123_456, one.bookPositionMs("aud_1", 123_456))
        assertNull(BookOrbitAudiobookManifest("r").assetPositionAt(5))
    }

    @Test
    fun withAnUnmeasuredFileEverythingStaysInTheFirstFile() {
        val unmeasured = BookOrbitAudiobookManifest(
            "r",
            listOf(BookOrbitAudiobookAsset("aud_a", 0, durationMs = null), BookOrbitAudiobookAsset("aud_b", 1, durationMs = 5_000)),
        )
        assertEquals("aud_a" to 50_000L, unmeasured.assetPositionAt(50_000))
        assertEquals(2_000, unmeasured.bookPositionMs("aud_b", 2_000))
    }

    @Test
    fun theServersManifestDecodes() {
        val manifest = json.decodeFromString<BookOrbitAudiobookManifest>(
            """
            {"schema":"bookorbit.audiobook-manifest","schemaVersion":2,"revision":"rv",
             "book":{"id":7,"title":"T","authors":[],"narrators":[],"hasCover":false},
             "assets":[{"assetId":"aud_x","fileId":31,"sequence":0,"format":"mp3","durationMs":61000,"sizeBytes":900,"etag":"e"}],
             "chapters":[{"id":"ch_1","title":"One","assetId":"aud_x","sequence":0,"startMs":0,"endMs":61000,"assetOffsetMs":0}],
             "totalDurationMs":61000}
            """.trimIndent(),
        )
        assertEquals(31L, manifest.assets.single().fileId)
        assertEquals(61_000L, manifest.assets.single().durationMs)
        assertEquals("mp3", manifest.assets.single().format)
        assertEquals("One", manifest.chapters.single().title)
        assertEquals(61_000L, manifest.totalDurationMs)
    }
}

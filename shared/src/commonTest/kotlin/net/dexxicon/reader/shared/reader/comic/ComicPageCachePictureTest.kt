package net.dexxicon.reader.shared.reader.comic

import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.ImageBitmapConfig
import androidx.compose.ui.graphics.colorspace.ColorSpace
import androidx.compose.ui.graphics.colorspace.ColorSpaces
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import net.dexxicon.reader.core.datastore.ComicPicture
import net.dexxicon.reader.core.datastore.ComicPictureLevel

/** issue #622 — pages are shown through the picture filters, kept filtered, and compared. */
@OptIn(ExperimentalCoroutinesApi::class)
class ComicPageCachePictureTest {
    /** A stand-in page image: [name] says what it is ("p3", or "p3+trim" once filtered). */
    private class FakeImage(val name: String, override val width: Int = 100, override val height: Int = 150) : ImageBitmap {
        override val colorSpace: ColorSpace get() = ColorSpaces.Srgb
        override val hasAlpha: Boolean get() = false
        override val config: ImageBitmapConfig get() = ImageBitmapConfig.Argb8888
        override fun readPixels(buffer: IntArray, startX: Int, startY: Int, width: Int, height: Int, bufferOffset: Int, stride: Int) = Unit
        override fun prepareToDraw() = Unit
    }

    private val trim = ComicPicture(trimBorders = true)
    private val sharp = ComicPicture(sharpen = ComicPictureLevel.HIGH)
    private val reads = mutableListOf<Int>()
    private val renders = mutableListOf<String>()

    private fun TestScope.cache(picture: ComicPicture?) = ComicPageCache(
        scope = backgroundScope,
        loadBytes = { page ->
            reads += page
            byteArrayOf(page.toByte())
        },
        decode = { bytes -> FakeImage("p${bytes[0]}") },
        // Trimming makes the page shorter, so its shape changes.
        render = { image, filters ->
            val name = "${(image as FakeImage).name}+${filters.encode()}"
            renders += name
            FakeImage(name, height = if (filters.trimBorders) 120 else image.height)
        },
        picture = picture,
        work = StandardTestDispatcher(testScheduler),
    )

    private fun ComicPageCache.name(page: Int) = (image(page) as FakeImage?)?.name

    private fun TestScope.settle() {
        Snapshot.sendApplyNotifications()
        runCurrent()
    }

    @Test
    fun pagesWaitForThePictureSettingsBeforeShowing() = runTest {
        val cache = cache(picture = null)
        cache.request(onScreen = listOf(1), nearby = emptyList())
        settle()
        assertNull(cache.image(1))

        cache.updatePicture(trim)
        settle()
        assertEquals("p1+trim", cache.name(1))
        assertEquals(listOf("p1+trim"), renders)
    }

    @Test
    fun theOriginalIsShownAsItIsAndFilteredPagesAreKept() = runTest {
        val cache = cache(picture = ComicPicture.ORIGINAL)
        cache.request(onScreen = listOf(1), nearby = listOf(2))
        settle()
        assertEquals("p1", cache.name(1))
        assertEquals(emptyList<String>(), renders)

        val turned = cache(picture = trim)
        turned.request(onScreen = listOf(1), nearby = listOf(2))
        settle()
        turned.request(onScreen = listOf(2), nearby = listOf(3, 1))
        settle()
        // Page 2 was filtered once, while it was nearby; turning to it doesn't do it again.
        assertEquals(listOf("p1+trim", "p2+trim", "p3+trim"), renders)
        assertEquals("p2+trim", turned.name(2))
    }

    @Test
    fun aNewPictureFiltersTheKeptPagesAgainWithoutReadingThem() = runTest {
        val cache = cache(picture = trim)
        cache.request(onScreen = listOf(1), nearby = listOf(2))
        settle()
        val versionBefore = cache.version
        reads.clear()

        cache.updatePicture(sharp)
        settle()
        assertEquals("p1+sharpen=HIGH", cache.name(1))
        assertEquals("p2+sharpen=HIGH", cache.name(2))
        assertEquals(emptyList<Int>(), reads)
        assertEquals(versionBefore + 2, cache.version)
        // Not trimmed any more: the page has its own shape again.
        assertEquals(100f / 150f, cache.aspect(1))
    }

    @Test
    fun holdToCompareShowsTheOriginalWithItsShapeWhileEditing() = runTest {
        val cache = cache(picture = trim)
        cache.request(onScreen = listOf(1), nearby = listOf(2))
        settle()
        assertEquals(100f / 120f, cache.aspect(1))

        cache.updateEditing(true)
        settle()
        cache.comparing = true
        assertEquals("p1", cache.name(1))
        assertEquals(100f / 150f, cache.aspect(1))
        // Only the pages on screen keep their originals.
        assertEquals("p2+trim", cache.name(2))

        cache.updateEditing(false)
        assertEquals(false, cache.comparing)
        assertEquals("p1+trim", cache.name(1))
    }

    @Test
    fun turningBackToTheOriginalShowsTheUnfilteredPages() = runTest {
        val cache = cache(picture = trim)
        cache.request(onScreen = listOf(1), nearby = emptyList())
        settle()
        cache.updatePicture(ComicPicture.ORIGINAL)
        settle()
        assertEquals("p1", cache.name(1))
    }

    @Test
    fun pagesShownAsTheOriginalKeepNoBytes() = runTest {
        // issue #771 — with picture settings off, no page keeps its encoded bytes in memory.
        val cache = cache(picture = ComicPicture.ORIGINAL)
        cache.request(onScreen = listOf(1), nearby = listOf(2, 3))
        settle()
        assertEquals("p2", cache.name(2))
        assertEquals(emptySet(), cache.pagesWithBytes)
    }

    @Test
    fun filteredPagesKeepTheirBytesUntilTheOriginalIsBack() = runTest {
        val cache = cache(picture = trim)
        cache.request(onScreen = listOf(1), nearby = listOf(2))
        settle()
        assertEquals(setOf(1, 2), cache.pagesWithBytes)

        cache.updatePicture(ComicPicture.ORIGINAL)
        settle()
        assertEquals("p1", cache.name(1))
        assertEquals(emptySet(), cache.pagesWithBytes)
    }

    @Test
    fun fromTheOriginalThroughTwoPicturesShowsTheLatest() = runTest {
        val cache = cache(picture = ComicPicture.ORIGINAL)
        cache.request(onScreen = listOf(1), nearby = listOf(2))
        settle()
        cache.updatePicture(trim)
        settle()
        assertEquals("p1+trim", cache.name(1))

        // The original's bytes weren't kept, so the page is read again for the next picture.
        cache.updatePicture(sharp)
        settle()
        assertEquals("p1+sharpen=HIGH", cache.name(1))
    }
}

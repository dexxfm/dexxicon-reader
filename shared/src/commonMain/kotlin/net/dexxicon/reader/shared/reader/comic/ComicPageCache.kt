package net.dexxicon.reader.shared.reader.comic

import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.graphics.ImageBitmap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import net.dexxicon.reader.core.common.comic.PanelRect

/** The longest side a decoded comic page may have, in pixels. */
const val MAX_PAGE_SIDE = 8192

/** The most pixels a decoded comic page may have (about 64 MB at 4 bytes a pixel). */
const val MAX_PAGE_PIXELS = 16_000_000L

/**
 * Decodes a page image (JPEG, PNG, WebP, GIF…), scaled down when it's larger than
 * [MAX_PAGE_SIDE] or [MAX_PAGE_PIXELS]. Null when the bytes aren't a readable image.
 * Pixels must be readable with `ImageBitmap.readPixels` (not a GPU-only bitmap): guided view's
 * panel finder reads them.
 */
expect fun decodeComicPage(bytes: ByteArray): ImageBitmap?

/**
 * Decoded pages for the comic reader (issue #464), kept for the pages around the reader:
 * [request] loads what's missing and drops the least recently wanted pages beyond [capacity].
 * Each page's shape ([aspect]) is remembered even after its image is dropped, since it decides
 * which pages stand alone in Two-page layout ([widePages]).
 *
 * Everything here is touched on the main thread; [loadBytes] (the platform's own source — a
 * Readium publication, a ZIP entry, a server URL) and decoding run off it.
 */
@Stable
class ComicPageCache(
    private val scope: CoroutineScope,
    private val loadBytes: suspend (page: Int) -> ByteArray?,
    private val capacity: Int = 6,
    private val decode: (ByteArray) -> ImageBitmap? = ::decodeComicPage,
) {
    private val images = mutableStateMapOf<Int, ImageBitmap>()
    private val aspects = mutableStateMapOf<Int, Float>()
    private val failed = mutableStateMapOf<Int, Unit>()
    private val jobs = HashMap<Int, Job>()
    private val panelCache = HashMap<Pair<Int, Boolean>, List<PanelRect>>()

    /** Pages most recently asked for, newest last — what [request] evicts by. */
    private val recency = ArrayList<Int>()

    /** Pages known to be double-page images, which show on their own. */
    val widePages: Set<Int> by derivedStateOf {
        aspects.filterValues { it > WIDE_PAGE_ASPECT }.keys.toSet()
    }

    fun image(page: Int): ImageBitmap? = images[page]

    fun aspect(page: Int): Float = aspects[page] ?: DEFAULT_PAGE_ASPECT

    fun hasFailed(page: Int): Boolean = page in failed

    /**
     * Makes sure [pages] are loaded (or loading), first ones first, and keeps them; anything
     * else past [capacity] is let go, least recently wanted first.
     */
    fun request(pages: List<Int>) {
        pages.forEach { page ->
            recency.remove(page)
            recency += page
            if (page !in images && page !in failed && jobs[page]?.isActive != true) load(page)
        }
        val keep = pages.toSet()
        val iterator = recency.iterator()
        while (images.size > capacity && iterator.hasNext()) {
            val page = iterator.next()
            if (page in keep) continue
            images.remove(page)
            iterator.remove()
        }
    }

    /** Tries a page that failed to load again. */
    fun retry(page: Int) {
        failed.remove(page)
        if (jobs[page]?.isActive != true) load(page)
    }

    private fun load(page: Int) {
        jobs[page] = scope.launch {
            val image = runCatching {
                val bytes = loadBytes(page) ?: return@runCatching null
                withContext(Dispatchers.Default) { decode(bytes) }
            }.getOrNull()
            if (image == null) {
                failed[page] = Unit
            } else {
                images[page] = image
                if (image.height > 0) aspects[page] = image.width.toFloat() / image.height
            }
        }
    }

    /** Waits for [page] to load (or fail) and returns its image, or null if it failed. */
    suspend fun awaitImage(page: Int): ImageBitmap? {
        if (page !in images && page !in failed && jobs[page]?.isActive != true) load(page)
        return snapshotFlow { images[page] to (page in failed) }
            .first { (image, hasFailed) -> image != null || hasFailed }
            .first
    }

    /** Guided view's panels on [page] (fractions of the page, in reading order), worked out
     * once per page and reading direction. Empty when it doesn't split into panels. */
    suspend fun panels(page: Int, rightToLeft: Boolean): List<PanelRect> {
        panelCache[page to rightToLeft]?.let { return it }
        val image = awaitImage(page) ?: return emptyList()
        val found = withContext(Dispatchers.Default) {
            runCatching { detectPagePanels(image, rightToLeft) }.getOrDefault(emptyList())
        }
        panelCache[page to rightToLeft] = found
        return found
    }
}

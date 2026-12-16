package net.dexxicon.reader.shared.reader.comic

import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.graphics.ImageBitmap
import kotlin.time.TimeSource
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import net.dexxicon.reader.core.common.Logger
import net.dexxicon.reader.core.common.comic.PanelRect
import net.dexxicon.reader.core.datastore.ComicPicture

/** The longest side a decoded comic page may have, in pixels. */
const val MAX_PAGE_SIDE = 8192

/** The most pixels a decoded comic page may have (about 64 MB at 4 bytes a pixel). */
const val MAX_PAGE_PIXELS = 16_000_000L

/**
 * Decodes a page image (JPEG, PNG, WebP, GIF…), scaled down when it's larger than
 * [MAX_PAGE_SIDE] or [MAX_PAGE_PIXELS]. Null when the bytes aren't a readable image.
 * Pixels must be readable with `ImageBitmap.readPixels` (not a GPU-only bitmap): guided view's
 * panel finder and the picture filters read them.
 */
expect fun decodeComicPage(bytes: ByteArray): ImageBitmap?

/** issue #622 — a bitmap of filtered pixels, readable like [decodeComicPage]'s. */
expect fun imageBitmapOf(page: PagePixels): ImageBitmap

/**
 * issue #622 — [image] with [picture]'s filters ([applyComicPicture]), or [image] itself when
 * they're all off. Logs how long each filter took, so their speed can be checked on a device.
 */
fun renderComicPicture(image: ImageBitmap, picture: ComicPicture): ImageBitmap {
    if (picture.isOriginal) return image
    val start = TimeSource.Monotonic.markNow()
    val pixels = IntArray(image.width * image.height)
    image.readPixels(pixels)
    val read = start.elapsedNow()
    val steps = StringBuilder()
    val filtered = applyComicPicture(PagePixels(image.width, image.height, pixels), picture) { step, took ->
        steps.append(", ").append(step.name.lowercase()).append(' ').append(took.inWholeMilliseconds).append(" ms")
    }
    val made = start.elapsedNow()
    val result = if (filtered.argb === pixels) image else imageBitmapOf(filtered)
    Logger.i(
        "ComicPicture",
        "${image.width}x${image.height}: read ${read.inWholeMilliseconds} ms$steps, " +
            "bitmap ${(start.elapsedNow() - made).inWholeMilliseconds} ms, total ${start.elapsedNow().inWholeMilliseconds} ms",
    )
    return result
}

/**
 * Decoded pages for the comic reader (issue #464), kept for the pages around the reader:
 * [request] loads what's missing and drops the least recently wanted pages beyond [capacity].
 * Each page's shape ([aspect]) is remembered even after its image is dropped, since it decides
 * which pages stand alone in Two-page layout ([widePages]).
 *
 * issue #622 — each page is shown through the [picture] filters ([render]), done off the main
 * thread once per page, and kept: turning pages doesn't filter again. A new [picture] filters
 * the pages kept again, those on screen first; until a page is done, it shows as before. Only
 * the encoded bytes are kept beside a filtered page, so that costs no second bitmap, except
 * while the Picture settings are open ([editing]): then the pages on screen keep their original
 * too, for Hold to compare ([comparing]) and quick changes.
 *
 * Everything here is touched on the main thread; [loadBytes] (the platform's own source — a
 * Readium publication, a ZIP entry, a server URL), decoding and filtering run off it.
 */
@Stable
class ComicPageCache(
    private val scope: CoroutineScope,
    private val loadBytes: suspend (page: Int) -> ByteArray?,
    private val capacity: Int = 6,
    private val decode: (ByteArray) -> ImageBitmap? = ::decodeComicPage,
    private val render: (ImageBitmap, ComicPicture) -> ImageBitmap = ::renderComicPicture,
    picture: ComicPicture? = ComicPicture.ORIGINAL,
    /** Where decoding and filtering run (a test's own dispatcher in tests). */
    private val work: CoroutineDispatcher = Dispatchers.Default,
) {
    private val images = mutableStateMapOf<Int, ImageBitmap>()
    private val aspects = mutableStateMapOf<Int, Float>()
    private val failed = mutableStateMapOf<Int, Unit>()

    /** issue #622 — the pages' shapes before trimming, and the originals kept for comparing. */
    private val originalAspects = mutableStateMapOf<Int, Float>()
    private val originals = mutableStateMapOf<Int, ImageBitmap>()

    /**
     * issue #622 — each kept filtered page's encoded bytes, to filter it again without reading it.
     * issue #771 — only filtered pages keep them: a page shown as the original already is its
     * original, and keeping bytes for every page cost about 47 MB with picture settings off.
     */
    private val encoded = HashMap<Int, ByteArray>()

    /** issue #771 — the pages whose encoded bytes are kept, for tests. */
    internal val pagesWithBytes: Set<Int> get() = encoded.keys.toSet()

    /** issue #622 — the picture each shown page was filtered with. */
    private val shownWith = HashMap<Int, ComicPicture>()

    /** Pages being read or decoded, and those of them whose bytes haven't arrived yet. */
    private val loading = HashSet<Int>()
    private val reading = HashSet<Int>()

    /** Pages to load once the ones on screen have been read, soonest wanted first. */
    private var waiting: List<Int> = emptyList()
    private var onScreen: List<Int> = emptyList()

    private val panelCache = HashMap<Pair<Int, Boolean>, List<PanelRect>>()

    /** Pages most recently asked for, newest last — what [request] evicts by. */
    private val recency = ArrayList<Int>()

    /** issue #622 — the filters in use; null until they're known, and pages wait for them. */
    var picture: ComicPicture? by mutableStateOf(picture)
        private set

    /** issue #622 — Hold to compare: the original pages show while it's true. */
    var comparing: Boolean by mutableStateOf(false)

    /** issue #622 — whether the Picture settings are open (the originals on screen are kept). */
    var editing: Boolean = false
        private set

    /** issue #622 — goes up each time a shown page is filtered again (its panels may move). */
    var version: Int by mutableIntStateOf(0)
        private set

    private var refilter: Job? = null

    /** Pages known to be double-page images, which show on their own — by their shape before
     * trimming, so changing the picture doesn't rearrange the spreads. */
    val widePages: Set<Int> by derivedStateOf {
        originalAspects.filterValues { it > WIDE_PAGE_ASPECT }.keys.toSet()
    }

    fun image(page: Int): ImageBitmap? =
        (if (comparing) originals[page] else null) ?: images[page]

    fun aspect(page: Int): Float =
        (if (comparing && page in originals) originalAspects[page] else null)
            ?: aspects[page] ?: DEFAULT_PAGE_ASPECT

    fun hasFailed(page: Int): Boolean = page in failed

    /**
     * Makes sure these pages are loaded (or will be) and keeps them; anything else past
     * [capacity] is let go, least recently wanted first. The pages [onScreen] are read at once.
     * Those [nearby] follow one at a time, so they never hold up the page being looked at
     * (issue #723); ones no longer nearby by then aren't read at all.
     */
    fun request(onScreen: List<Int>, nearby: List<Int>) {
        this.onScreen = onScreen
        val pages = onScreen + nearby
        pages.forEach { page ->
            recency.remove(page)
            recency += page
        }
        onScreen.filter(::isMissing).forEach(::load)
        waiting = nearby
        loadNearby()
        val keep = pages.toSet()
        val iterator = recency.iterator()
        while (images.size > capacity && iterator.hasNext()) {
            val page = iterator.next()
            if (page in keep) continue
            images.remove(page)
            encoded.remove(page)
            shownWith.remove(page)
            originals.remove(page)
            iterator.remove()
        }
        if (editing) keepOriginalsOnScreen()
    }

    /** Tries a page that failed to load again. */
    fun retry(page: Int) {
        failed.remove(page)
        if (isMissing(page)) load(page)
    }

    /** issue #622 — shows the pages with [next]'s filters: the pages kept are filtered again. */
    fun updatePicture(next: ComicPicture) {
        val before = picture
        if (next == before) return
        picture = next
        if (before == null) return
        refilter?.cancel()
        val pages = images.keys.sortedBy { if (it in onScreen) 0 else 1 }
        refilter = scope.launch {
            for (page in pages) {
                if (page !in images || shownWith[page] == picture) continue
                val source = originalOf(page)
                if (source == null) {
                    // Nothing left to filter from: read it again.
                    images.remove(page)
                    shownWith.remove(page)
                    if (isMissing(page)) load(page)
                    continue
                }
                show(page, source, replacing = true)
            }
        }
    }

    /** issue #622 — the Picture settings opened or closed. */
    fun updateEditing(open: Boolean) {
        if (open == editing) return
        editing = open
        if (open) {
            keepOriginalsOnScreen()
        } else {
            comparing = false
            originals.clear()
        }
    }

    private fun isMissing(page: Int) = page !in images && page !in failed && page !in loading

    private fun loadNearby() {
        if (reading.isEmpty()) waiting.firstOrNull(::isMissing)?.let(::load)
    }

    private fun load(page: Int) {
        loading += page
        reading += page
        scope.launch {
            val bytes = runCatching { loadBytes(page) }.getOrNull()
            reading -= page
            loadNearby()
            val image = bytes?.let {
                runCatching { withContext(work) { decode(it) } }.getOrNull()
            }
            if (image == null) {
                loading -= page
                failed[page] = Unit
            } else {
                encoded[page] = bytes
                if (image.height > 0) originalAspects[page] = image.width.toFloat() / image.height
                show(page, image, replacing = false)
                loading -= page
            }
        }
    }

    /**
     * Filters [original] with the picture in use (waiting until it's known, and again if it
     * changes meanwhile) and shows it. [replacing] a page already shown: only while it's still
     * kept.
     */
    private suspend fun show(page: Int, original: ImageBitmap, replacing: Boolean) {
        var wanted = snapshotFlow { picture }.filterNotNull().first()
        var shown: ImageBitmap
        while (true) {
            shown = if (wanted.isOriginal) {
                original
            } else {
                val filters = wanted
                withContext(work) { runCatching { render(original, filters) }.getOrDefault(original) }
            }
            val now = picture ?: break
            if (now == wanted) break
            wanted = now
        }
        if (replacing && page !in images) return
        images[page] = shown
        shownWith[page] = wanted
        // issue #771 — the original needs no bytes beside it; a filtered page keeps them.
        if (wanted.isOriginal) encoded.remove(page)
        if (shown.height > 0) aspects[page] = shown.width.toFloat() / shown.height
        if (shown !== original && editing && page in onScreen) originals[page] = original else originals.remove(page)
        panelCache.keys.removeAll { it.first == page }
        if (replacing) version++
    }

    /** The page before filtering: the shown page itself, a kept original, or decoded again. */
    private suspend fun originalOf(page: Int): ImageBitmap? {
        if (shownWith[page]?.isOriginal == true) return images[page]
        originals[page]?.let { return it }
        val bytes = encoded[page] ?: return null
        return withContext(work) { runCatching { decode(bytes) }.getOrNull() }
    }

    /** While editing, the filtered pages on screen keep their originals; no others do. */
    private fun keepOriginalsOnScreen() {
        originals.keys.filter { it !in onScreen }.forEach { originals.remove(it) }
        for (page in onScreen) {
            if (page in originals || page !in images || shownWith[page]?.isOriginal != false) continue
            val bytes = encoded[page] ?: continue
            scope.launch {
                val original = withContext(work) { runCatching { decode(bytes) }.getOrNull() }
                if (original != null && editing && page in onScreen && shownWith[page]?.isOriginal == false) {
                    originals[page] = original
                }
            }
        }
    }

    /** Waits for [page] to load (or fail) and returns its image, or null if it failed. */
    suspend fun awaitImage(page: Int): ImageBitmap? {
        if (isMissing(page)) load(page)
        return snapshotFlow { images[page] to (page in failed) }
            .first { (image, hasFailed) -> image != null || hasFailed }
            .first
    }

    /** Guided view's panels on [page] (fractions of the page, in reading order), worked out
     * once per page and reading direction. Empty when it doesn't split into panels. */
    suspend fun panels(page: Int, rightToLeft: Boolean): List<PanelRect> {
        panelCache[page to rightToLeft]?.let { return it }
        val image = awaitImage(page) ?: return emptyList()
        val found = withContext(work) {
            runCatching { detectPagePanels(image, rightToLeft) }.getOrDefault(emptyList())
        }
        // issue #622 — not kept if the page was filtered again meanwhile.
        if (images[page] === image) panelCache[page to rightToLeft] = found
        return found
    }
}

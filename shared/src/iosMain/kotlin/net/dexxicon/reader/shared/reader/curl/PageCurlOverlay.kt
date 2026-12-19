package net.dexxicon.reader.shared.reader.curl

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asComposeImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.usePinned
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import net.dexxicon.reader.core.designsystem.component.PageCurlState
import net.dexxicon.reader.core.designsystem.component.curlMaxRadius
import net.dexxicon.reader.core.designsystem.component.drawPageCurl
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.ImageInfo
import platform.Foundation.NSData
import platform.posix.memcpy

/** issue #805 — a still of a native page view, taken by Swift (`PageCurlTurner`), for a curl. */
class PageCurlStill internal constructor(internal val image: ImageBitmap)

/**
 * issue #805 — a still from the pixels Swift drew a page view into: [width] x [height], [bytesPerRow]
 * a row, premultiplied BGRA (Core Graphics' little-endian `premultipliedFirst`, which is Skia's
 * BGRA_8888). The pixels are copied, so the caller may free them as soon as this returns.
 */
@OptIn(ExperimentalForeignApi::class)
fun pageCurlStill(pixels: NSData, width: Int, height: Int, bytesPerRow: Int): PageCurlStill? {
    if (width <= 0 || height <= 0 || bytesPerRow < width * 4) return null
    val length = bytesPerRow.toLong() * height
    if (pixels.length.toLong() < length || length > Int.MAX_VALUE) return null
    val bytes = ByteArray(length.toInt())
    bytes.usePinned { memcpy(it.addressOf(0), pixels.bytes, length.toULong()) }
    val bitmap = Bitmap()
    if (!bitmap.installPixels(ImageInfo(width, height, ColorType.BGRA_8888, ColorAlphaType.PREMUL), bytes, bytesPerRow)) return null
    bitmap.setImmutable()
    return PageCurlStill(bitmap.asComposeImageBitmap())
}

/**
 * issue #805 — one curl at a time over a native page view, driven by Swift's `PageCurlTurner` and
 * drawn by [PageCurlOverlay] with the shared renderer and physics ([PageCurlState], [drawPageCurl]):
 *
 * 1. [cover] lays a still of the page as it is over the page view, so the view can move underneath.
 * 2. [beginDrag] (a finger) or [beginPlayed] (a tap, Read aloud) says which way it turns.
 * 3. [setOther] gives the still of the page the view moved to, once it has drawn it.
 * 4. [drag] follows the finger; [release], [play] or [layBack] finish, each calling back when done.
 * 5. [end] takes the overlay away, once the page view shows where the turn ended.
 *
 * Distances are in points, as UIKit measures them. Everything runs on the main thread.
 */
class PageCurlController {
    internal val curl = PageCurlState()

    /** The still laid over the page view: the page as it was when the turn started. */
    internal var current by mutableStateOf<PageCurlStill?>(null)
        private set

    /** The still of the page the view moved to; null until it has been taken. */
    internal var other by mutableStateOf<PageCurlStill?>(null)
        private set

    internal var turn by mutableStateOf<StillCurlTurn?>(null)
        private set

    /** The page view's size in pixels, the margins round it (pixels: left, top, right, bottom), and pixels a point. */
    internal var size = IntSize.Zero
    internal var margins = Rect.Zero
    internal var density = 1f

    /** The page area: the page view and its margins, in pixels from the page view's top left. */
    internal val sheet: Rect
        get() = Rect(-margins.left, -margins.top, size.width + margins.right, size.height + margins.bottom)

    /**
     * Whether a finger at ([x], [y]), in points from the page view's top left, is in the page area:
     * the page view or its margins. Off the page view, it takes hold of the page only if the
     * margins have the finger ([marginHeld], issue #856).
     */
    fun onSheet(x: Double, y: Double): Boolean =
        ready && sheet.contains(Offset(x.toFloat() * density, y.toFloat() * density))

    private val marginHold = CurlMarginHold()

    /**
     * issue #856 — a finger is down on the page's margins (their tap and swipe areas), not on a
     * control drawn over them: the reader's own hit test sent it there, with its controls showing
     * or hidden.
     */
    val marginHeld: Boolean get() = marginHold.held

    /** issue #856 — the margins' tap areas: a finger came down on them ([down]), or lifted. */
    fun holdMargin(down: Boolean) = marginHold.update(down)

    private var scope: CoroutineScope? = null
    private var job: Job? = null

    /** A turn is under way: its overlay is up. */
    val busy: Boolean get() = current != null

    /** Whether there's an overlay to draw a curl in: [PageCurlOverlay] is on screen and laid out. */
    val ready: Boolean get() = scope != null && size.width > 0 && size.height > 0

    /** issue #813 — the page's own rectangle in the page view, and the spine of a spread, in pixels; null for the whole view. */
    private var pageRect: Rect? = null
    private var pageSpine: Float? = null

    /**
     * issue #861 — the curl draws only on the page area ([sheet]): set while the reader's controls
     * show, so a corner lifted past the page's edge never draws in the status-bar strip above the
     * toolbar. With the controls hidden the curl draws anywhere, as before.
     */
    var keepOnSheet = false

    /**
     * issue #813 — the page the view shows, from ([left], [top]) to ([right], [bottom]) in points
     * from the page view's top left, and the spine between two pages ([spine], NaN for one page).
     * The curl turns that page, not the whole view round it. Given after [cover], for that turn.
     */
    fun usePage(left: Double, top: Double, right: Double, bottom: Double, spine: Double) {
        if (!busy) return
        pageRect = Rect(left.toFloat() * density, top.toFloat() * density, right.toFloat() * density, bottom.toFloat() * density)
        pageSpine = if (spine.isNaN()) null else spine.toFloat() * density
    }

    /** Lays [still] over the page view. False when a turn is already under way, or there's no overlay. */
    fun cover(still: PageCurlStill): Boolean {
        if (busy || !ready) return false
        current = still
        return true
    }

    /**
     * The finger came down at [grabY] (from the page view's top) and is moving the page towards
     * [readingForward]; [rtl] books turn from the left, [spread] two pages side by side.
     */
    fun beginDrag(readingForward: Boolean, rtl: Boolean, spread: Boolean, grabY: Double): Boolean =
        begin(readingForward, rtl, spread, grabY.toFloat() * density)

    /** A turn not made by dragging, played with a short curl from the bottom corner ([play]). */
    fun beginPlayed(readingForward: Boolean, rtl: Boolean, spread: Boolean): Boolean =
        begin(readingForward, rtl, spread, null)

    private fun begin(readingForward: Boolean, rtl: Boolean, spread: Boolean, grabY: Float?): Boolean {
        if (current == null || turn != null) return false
        val layout = stillCurlLayout(stillCurlSheet(sheet, pageRect), stillCurlSpine(pageSpine, size.width.toFloat()), spread, rtl)
        turn = StillCurlTurn(readingForward, layout)
        curl.begin(
            layout.page,
            layout.freeEdgeRight,
            backward = !readingForward,
            grabY = grabY,
            turnedInView = layout.spread,
        )
        return true
    }

    /** The still of the page the view moved to; null if it couldn't be taken (blank paper stands in). */
    fun setOther(still: PageCurlStill?) {
        if (busy) other = still
    }

    /** The finger has moved ([dx], [dy]) since it came down. Ignored once the page is let go of. */
    fun drag(dx: Double, dy: Double) {
        if (turn != null && job == null) curl.drag(dx.toFloat() * density, dy.toFloat() * density)
    }

    /** The finger let go moving at [velocityX] points a second: [completion] says whether the page turned. */
    fun release(velocityX: Double, completion: (Boolean) -> Unit) {
        val scope = scope
        if (turn == null || scope == null) {
            completion(false)
            return
        }
        job?.cancel()
        job = scope.launch {
            var turned = false
            try {
                turned = curl.release(
                    velocityX = velocityX.toFloat() * density,
                    flickVelocity = PAGE_CURL_FLICK_POINTS * density,
                    minFlickTravel = PAGE_CURL_FLICK_MIN_POINTS * density / curl.page.width.coerceAtLeast(1f),
                )
            } finally {
                completion(turned)
            }
        }
    }

    /** Plays the whole turn on its own; [completion] once it has landed. */
    fun play(completion: () -> Unit) = animate(completion) { curl.play() }

    /** Lays the page back where it started, whatever the finger is doing: there was no page to turn to. */
    fun layBack(completion: () -> Unit) = animate(completion) { curl.layBack() }

    private fun animate(completion: () -> Unit, block: suspend () -> Unit) {
        val scope = scope
        if (turn == null || scope == null) {
            completion()
            return
        }
        job?.cancel()
        job = scope.launch {
            try {
                block()
            } finally {
                completion()
            }
        }
    }

    /** The turn is over and the page view shows where it ended: the overlay goes. */
    fun end() {
        val running = job
        job = null
        running?.cancel()
        curl.end()
        turn = null
        other = null
        current = null
        pageRect = null
        pageSpine = null
    }

    internal fun attach(scope: CoroutineScope) {
        this.scope = scope
    }

    internal fun detach(scope: CoroutineScope) {
        if (this.scope !== scope) return
        end()
        this.scope = null
    }
}

/** issue #805 — one turn: which way, and what turns. */
internal class StillCurlTurn(val readingForward: Boolean, val layout: StillCurlLayout)

/**
 * issue #805 — draws [controller]'s curl over the native page view it's placed on top of (put it
 * after the view, in the same box). The page area reaches [marginLeft] .. [marginBottom] (dp) past
 * the box, for a reader that lays margins round its page view: the curl turns those too.
 * [backdrop] is drawn wherever the page view's still has nothing (and stands in for a still not
 * taken yet); [paper] is the paper the page is printed on, which shows on its back.
 */
@Composable
fun PageCurlOverlay(
    controller: PageCurlController,
    backdrop: Color,
    paper: Color,
    marginLeft: Float = 0f,
    marginTop: Float = 0f,
    marginRight: Float = 0f,
    marginBottom: Float = 0f,
) {
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    DisposableEffect(controller, scope) {
        controller.attach(scope)
        onDispose { controller.detach(scope) }
    }
    SideEffect {
        val px = density.density
        controller.density = px
        controller.margins = Rect(marginLeft * px, marginTop * px, marginRight * px, marginBottom * px)
    }
    Spacer(
        Modifier.fillMaxSize()
            .onSizeChanged { controller.size = it }
            .drawBehind { drawStillCurl(controller, backdrop, paper) },
    )
}

private fun DrawScope.drawStillCurl(controller: PageCurlController, backdrop: Color, paper: Color) {
    val current = controller.current ?: return
    val sheet = controller.sheet
    val box = IntSize(size.width.toInt(), size.height.toInt())

    fun DrawScope.still(still: PageCurlStill?) {
        drawRect(backdrop, Offset(sheet.left, sheet.top), sheet.size)
        if (still != null) drawImage(still.image, dstOffset = IntOffset.Zero, dstSize = box)
    }

    val turn = controller.turn
    if (turn == null || !controller.curl.active) {
        still(current)
        return
    }
    val other = controller.other
    val earlier = if (turn.readingForward) current else other
    val later = if (turn.readingForward) other else current
    val staying = turn.layout.staying
    // Two pages: the next spread's facing page is printed on the back of the one turning.
    val printedBack: (DrawScope.() -> Unit)? = if (turn.layout.spread) fun DrawScope.() { still(later) } else null
    val turnPage: DrawScope.() -> Unit = {
        drawPageCurl(
            state = controller.curl,
            maxRadius = curlMaxRadius(turn.layout.page.width),
            paper = paper,
            under = {
                still(later)
                if (staying != null) clipRect(staying.left, staying.top, staying.right, staying.bottom) { still(earlier) }
            },
            front = { still(earlier) },
            back = printedBack,
        )
    }
    // issue #861 — while the controls show, the curl stays on the page area.
    if (controller.keepOnSheet) clipRect(sheet.left, sheet.top, sheet.right, sheet.bottom) { turnPage() } else turnPage()
}

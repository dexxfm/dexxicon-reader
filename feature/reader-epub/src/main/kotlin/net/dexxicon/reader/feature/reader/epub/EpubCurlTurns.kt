package net.dexxicon.reader.feature.reader.epub

import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.PixelCopy
import android.view.View
import android.view.Window
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.layer.CompositingStrategy
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import net.dexxicon.reader.core.designsystem.component.PageCurlState
import net.dexxicon.reader.core.designsystem.component.curlMaxRadius
import net.dexxicon.reader.core.designsystem.component.drawPageCurl
import org.readium.r2.navigator.epub.EpubNavigatorFragment
import org.readium.r2.shared.publication.Locator
import kotlin.math.roundToInt

/**
 * A still of the page as it was on screen: [image] lies at [rect] in the reader's box. A curl from
 * it draws only inside [clip] (in the reader's box too), or anywhere when it's null ([curlClip]).
 */
internal class PageStill(val image: ImageBitmap, val rect: Rect, val takenAt: Long, val clip: Rect? = null)

/**
 * issue #805 — curl page turns for the EPUB reader on Android.
 *
 * Readium draws the page in a WebView, which can't be recorded as a still the way the PDF
 * reader's page is (#739): a WebView draws through its own renderer, so a recording would show
 * whatever page it shows by the time it's drawn. So the still is copied from the screen with
 * [PixelCopy], which runs off the main thread, as each finger comes down on the page: by the time
 * a drag is clear enough to turn the page the still is (nearly always) there. Then Readium moves
 * to the next page without its slide, underneath, and the shared renderer ([drawPageCurl]) curls
 * the still away over it; going back, the page before (Readium, already moved) curls back in
 * over the still.
 *
 * The screen sets the fields below on every composition; [epubCurl] draws and takes the drags.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@Stable
internal class EpubCurlTurns(private val scope: CoroutineScope) {
    val curl = PageCurlState()

    /** What the turn under way draws; null when no curl is drawn. */
    internal var plan by mutableStateOf<CurlPlan?>(null)
        private set

    var window: Window? = null
    var navigator: EpubNavigatorFragment? = null

    /** The view Readium's page is drawn in (scaled and moved while the controls show, #699). */
    var pageView: View? = null
    var curls: () -> Boolean = { false }
    var rightToLeft: () -> Boolean = { false }
    var spread: () -> Boolean = { false }
    var paper: Color = Color.White
    var atStart: () -> Boolean = { false }
    var atEnd: () -> Boolean = { false }

    /** Whether the page is in the book's last file (or its first, going back), where there may be no page to turn to. */
    var inEdgeFile: (forward: Boolean) -> Boolean = { false }
    var textSelected: () -> Boolean = { false }

    /** Whether the page is drawn smaller under the controls: then only the page view turns. */
    var zoomed: () -> Boolean = { true }

    internal var box: LayoutCoordinates? = null

    /** Where drags are taken: the reader's box and its margins round it. */
    internal var dragBox: LayoutCoordinates? = null

    /** [point] in [dragBox] as a point in the reader's [box], where the curl is drawn. */
    internal fun inReader(point: Offset): Offset {
        val reader = box?.takeIf { it.isAttached } ?: return point
        val drags = dragBox?.takeIf { it.isAttached } ?: return point
        return reader.localPositionOf(drags, point)
    }
    internal var live: GraphicsLayer? = null

    /** A turn is under way, from the drag (or tap) that started it until the curl has gone. */
    private var busy = false
    private var lastChange = 0L
    private var pending: CompletableDeferred<PageStill?>? = null
    private val buffers = arrayOfNulls<Bitmap>(2)
    private var nextBuffer = 0
    private val main = Handler(Looper.getMainLooper())

    // The drag being followed.
    private var dragMode = DragMode.NONE
    private var dragForward = true
    private var dragGrabY = 0f
    private var dragX = 0f
    private var dragY = 0f
    private var before: Locator? = null
    private var turnForward = true
    // issue #809 — the layout changed under the turn: it stops, and nothing is undone.
    private var cancelled = false

    /** The reader showed something else: stills taken before now no longer stand for the page. */
    fun readerChanged() {
        lastChange = SystemClock.uptimeMillis()
    }

    /** Lets go of the stills' memory when the reader closes. */
    fun release() {
        buffers.fill(null)
        pending = null
    }

    /**
     * Starts copying the page off the screen, unless a turn is under way (the screen shows the
     * curl then). Returns the copy to come; it completes with null if it can't be taken.
     */
    fun takeStill(): CompletableDeferred<PageStill?> {
        val result = CompletableDeferred<PageStill?>()
        val view = pageView
        val window = window
        val box = box?.takeIf { it.isAttached }
        if (plan != null || view == null || window == null || box == null || !view.isAttachedToWindow) {
            result.complete(null)
            return result
        }
        val at = IntArray(2).also(view::getLocationInWindow)
        val viewRect = Rect(
            Offset(at[0].toFloat(), at[1].toFloat()),
            androidx.compose.ui.geometry.Size(view.width * view.scaleX, view.height * view.scaleY),
        )
        val decor = window.decorView
        val zoomedNow = zoomed()
        val paperRect = curlPaperRect(viewRect, zoomedNow, decor.width.toFloat(), decor.height.toFloat())
        val left = paperRect.left.roundToInt()
        val top = paperRect.top.roundToInt()
        val width = paperRect.right.roundToInt() - left
        val height = paperRect.bottom.roundToInt() - top
        if (width <= 0 || height <= 0) {
            result.complete(null)
            return result
        }
        val source = android.graphics.Rect(left, top, left + width, top + height)
        val boxAt = box.positionInWindow()
        val rect = Rect(Offset(left - boxAt.x, top - boxAt.y), androidx.compose.ui.geometry.Size(width.toFloat(), height.toFloat()))
        // issue #861 — while the controls show, the curl stays on the page.
        val clip = curlClip(rect, zoomedNow)
        val index = nextBuffer
        nextBuffer = 1 - nextBuffer
        val bitmap = buffers[index]?.takeIf { it.width == width && it.height == height }
            ?: Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).also { buffers[index] = it }
        val started = SystemClock.elapsedRealtimeNanos()
        try {
            PixelCopy.request(window, source, bitmap, { code ->
                val took = (SystemClock.elapsedRealtimeNanos() - started) / 1_000_000.0
                // issue #739 — how long the still takes: adb shell setprop log.tag.EpubCurl DEBUG
                if (Log.isLoggable(TAG, Log.DEBUG)) Log.d(TAG, "still ${width}x$height took ${"%.1f".format(took)} ms (result $code)")
                result.complete(
                    if (code == PixelCopy.SUCCESS) PageStill(bitmap.asImageBitmap(), rect, SystemClock.uptimeMillis(), clip) else null,
                )
            }, main)
        } catch (e: IllegalArgumentException) {
            result.complete(null)
        }
        pending = result
        return result
    }

    /** The still taken as the finger came down, if it's there and still stands for the page. */
    private fun readyStill(): PageStill? {
        val still = pending?.takeIf { it.isCompleted }?.getCompleted() ?: return null
        val now = SystemClock.uptimeMillis()
        val changed = if (lastChange == 0L) null else now - lastChange
        return still.takeIf { stillUsable(now - it.takenAt, changed) }
    }

    /** A still for a turn not made by dragging: the one just taken, or a new one. */
    private suspend fun stillForTurn(): PageStill? =
        readyStill() ?: withTimeoutOrNull(STILL_WAIT_MILLIS) { takeStill().await() }

    /**
     * Lays the curl over the page, flat, covering it, and (with [move]) moves Readium to the page
     * the turn goes to, underneath, without its slide.
     */
    private fun begin(forward: Boolean, still: PageStill, grabY: Float?, move: Boolean) {
        val nav = navigator ?: return
        val layer = live ?: return
        val sheet = epubCurlSheet(forward, rightToLeft(), still.rect, spread())
        plan = CurlPlan(sheet, still, layer)
        cancelled = false
        curl.begin(sheet.page, sheet.freeEdgeRight, backward = !forward, grabY = grabY, turnedInView = sheet.turnedInView)
        turnForward = forward
        before = nav.currentLocator.value
        if (move) {
            if (forward) nav.goForward(false) else nav.goBackward(false)
        }
    }

    /**
     * issue #809 — the layout changes (the device turned, a window resized): a curl under way stops
     * where it is, and the page stays wherever Readium has it, for the new layout to place.
     */
    fun cancel() {
        if (plan == null) return
        cancelled = true
        curl.end()
        plan = null
    }

    private fun end() {
        curl.end()
        plan = null
        busy = false
        dragMode = DragMode.NONE
    }

    /** Waits until Readium shows another page than [from], for at most [millis]; null if it didn't. */
    private suspend fun awaitMoved(from: Locator?, millis: Long): Locator? {
        val nav = navigator ?: return null
        return withTimeoutOrNull(millis) {
            while (true) {
                val now = nav.currentLocator.value
                if (from == null || !samePlace(now, from)) return@withTimeoutOrNull now
                withFrameNanos { }
            }
            @Suppress("UNREACHABLE_CODE")
            null
        }
    }

    private suspend fun frames(count: Int) {
        repeat(count) { withFrameNanos { } }
    }

    /**
     * A tap at the page's edge, or a turn from the reader's margins: a short curl. Returns false
     * when it isn't one to curl (Curl isn't in use, the first or last page), for the caller to
     * turn the page as before; true when the curl took it, or ignored it while one still plays.
     */
    fun tap(forward: Boolean): Boolean {
        if (!curls()) return false
        if (busy || plan != null) return true
        if (if (forward) atEnd() else atStart()) return false
        val nav = navigator ?: return false
        busy = true
        scope.launch {
            val still = stillForTurn()
            if (still == null || live == null) {
                // No still in time: this turn slides.
                busy = false
                if (forward) nav.goForward(true) else nav.goBackward(true)
                return@launch
            }
            try {
                begin(forward, still, grabY = null, move = true)
                // Keep the page covered until Readium has the new one (a chapter may still be loading).
                awaitMoved(before, MOVE_WAIT_MILLIS)
                frames(2)
                curl.play()
            } finally {
                end()
            }
        }
        return true
    }

    /**
     * issue #805 — a page change made without a finger (read aloud, read along) by [move]: a short
     * curl once the page has changed, or nothing drawn when it didn't.
     */
    suspend fun follow(move: () -> Unit) {
        val nav = navigator
        if (!curls() || busy || plan != null || nav == null || live == null) {
            move()
            return
        }
        busy = true
        try {
            val still = withTimeoutOrNull(STILL_WAIT_MILLIS) { takeStill().await() }
            if (still == null) {
                move()
                return
            }
            begin(forward = true, still = still, grabY = null, move = false)
            val from = before
            move()
            val after = awaitMoved(from, FOLLOW_WAIT_MILLIS) ?: return
            if (!followedForward(from?.locations?.totalProgression, after.locations.totalProgression)) {
                // It went back: the page before comes back in over the still instead.
                begin(forward = false, still = still, grabY = null, move = false)
            }
            frames(2)
            curl.play()
        } finally {
            end()
        }
    }

    /**
     * A clear sideways drag has begun, towards [forward]. Returns whether the curl takes it:
     * false leaves it to Readium (the first or last page, or no still could be taken, so it
     * slides as before).
     */
    fun startDrag(forward: Boolean, grabY: Float, totalX: Float, totalY: Float): Boolean {
        dragX = totalX
        dragY = totalY
        if (busy || plan != null) {
            // A curl still finishing: the drag is swallowed, so the page can't slide under it.
            dragMode = DragMode.SWALLOW
            return true
        }
        if (if (forward) atEnd() else atStart()) return false
        if (navigator == null || live == null) return false
        dragForward = forward
        dragGrabY = grabY
        val still = readyStill()
        if (still != null) {
            busy = true
            dragMode = DragMode.CURLING
            begin(forward, still, grabY, move = true)
            curl.drag(totalX, totalY)
            return true
        }
        // The still is on its way (or the one taken no longer stands for the page: take another),
        // so hold the drag until it's there.
        val coming = pending?.takeIf { !it.isCompleted } ?: takeStill()
        if (coming.isCompleted && coming.getCompleted() == null) return false
        busy = true
        dragMode = DragMode.WAITING
        return true
    }

    /** The finger has moved ([totalX], [totalY]) since it came down. */
    fun drag(totalX: Float, totalY: Float) {
        dragX = totalX
        dragY = totalY
        when (dragMode) {
            DragMode.CURLING -> curl.drag(totalX, totalY)
            DragMode.WAITING -> {
                val coming = pending ?: return
                if (!coming.isCompleted) return
                val still = coming.getCompleted()
                if (still == null) {
                    dragMode = DragMode.SLIDE
                } else {
                    dragMode = DragMode.CURLING
                    begin(dragForward, still, dragGrabY, move = true)
                    curl.drag(totalX, totalY)
                }
            }
            else -> Unit
        }
    }

    /** The finger let go moving at [velocityX] pixels a second. */
    fun release(velocityX: Float, flickVelocity: Float, flickDistance: Float, width: Float) {
        val mode = dragMode
        if (mode == DragMode.NONE) return
        if (mode == DragMode.SWALLOW) {
            dragMode = DragMode.NONE
            return
        }
        val x = dragX
        val y = dragY
        scope.launch {
            try {
                if (mode == DragMode.WAITING) {
                    val still = withTimeoutOrNull(STILL_WAIT_MILLIS) { pending?.await() }
                    if (still == null) {
                        slide(velocityX, flickVelocity, flickDistance, width, x)
                        return@launch
                    }
                    begin(dragForward, still, dragGrabY, move = true)
                    curl.drag(x, y)
                } else if (mode == DragMode.SLIDE) {
                    slide(velocityX, flickVelocity, flickDistance, width, x)
                    return@launch
                }
                val page = plan?.sheet?.page?.width ?: width
                val turned = curl.release(velocityX, flickVelocity, flickDistance / page.coerceAtLeast(1f))
                if (!turned && !cancelled) {
                    // Laid back: undo the move behind the still, and keep it until the page is back.
                    val nav = navigator
                    val from = before
                    // issue #904 — with no page that way nothing moved, and undoing it would go
                    // back a page. Only the first and last files can have none; in any other the
                    // move may just be waiting for its chapter to load, so it's always undone.
                    val moved = !inEdgeFile(turnForward) || awaitMoved(from, MOVE_WAIT_MILLIS) != null
                    if (nav != null && moved) {
                        if (turnForward) nav.goBackward(false) else nav.goForward(false)
                        if (from != null) withTimeoutOrNull(MOVE_WAIT_MILLIS) {
                            while (!samePlace(nav.currentLocator.value, from)) withFrameNanos { }
                        }
                    }
                    frames(2)
                }
            } finally {
                end()
            }
        }
    }

    /** No still came in time: the drag turns the page with Readium's slide, if it would have turned. */
    private fun slide(velocityX: Float, flickVelocity: Float, flickDistance: Float, width: Float, x: Float) {
        val toward = if (dragForward != rightToLeft()) -velocityX else velocityX
        val travel = if (dragForward != rightToLeft()) -x else x
        val turns = net.dexxicon.reader.core.designsystem.component.curlCompletes(
            travel / width.coerceAtLeast(1f), toward, flickVelocity, flickDistance / width.coerceAtLeast(1f),
        )
        val nav = navigator
        if (turns && nav != null) {
            if (dragForward) nav.goForward(true) else nav.goBackward(true)
        }
    }

    private enum class DragMode { NONE, CURLING, WAITING, SLIDE, SWALLOW }

    private companion object {
        const val TAG = "EpubCurl"

        /** The longest a turn waits for its still before it slides instead. */
        const val STILL_WAIT_MILLIS = 150L

        /** The longest the page stays covered while Readium moves to the next. */
        const val MOVE_WAIT_MILLIS = 400L

        /** How long a page change from read aloud or read along may take to show. */
        const val FOLLOW_WAIT_MILLIS = 600L
    }
}

/** The same page: the same file, at the same place in it. */
private fun samePlace(a: Locator, b: Locator): Boolean =
    a.href == b.href && a.locations.progression == b.locations.progression &&
        a.locations.position == b.locations.position

/**
 * issue #805 — a turn's drawing, built once when it starts: the still (the page as it was) and
 * the reader (the page it goes to, recorded into [live] each frame) placed as [sheet] says.
 */
internal class CurlPlan(val sheet: EpubCurlSheet, still: PageStill, live: GraphicsLayer) {
    /** issue #861 — where the curl may draw, or null for anywhere. */
    val clip: Rect? = still.clip

    /** Whether the reader is drawn on the turning page (cut into the curl's bands). */
    val liveInBands = sheet.front == CurlSource.LIVE || sheet.back?.source == CurlSource.LIVE

    private val drawStill: DrawScope.() -> Unit = { drawImage(still.image, still.rect.topLeft) }
    private val drawLive: DrawScope.() -> Unit = { drawLayer(live) }
    private fun DrawScope.drawPiece(piece: CurlPiece) = clipRect(piece.rect.left, piece.rect.top, piece.rect.right, piece.rect.bottom) {
        if (piece.source == CurlSource.STILL) drawStill() else drawLive()
    }

    val under: DrawScope.() -> Unit = {
        drawLive()
        for (i in sheet.under.indices) drawPiece(sheet.under[i])
    }
    val front: DrawScope.() -> Unit = if (sheet.front == CurlSource.STILL) drawStill else drawLive
    val back: (DrawScope.() -> Unit)? = sheet.back?.let { piece -> { drawPiece(piece) } }
}

/** issue #805 — a curl turns on a flick this fast (a second), once the finger has come this far (as in comics and PDFs). */
private val CURL_FLICK_VELOCITY = 450.dp
private val CURL_FLICK_DISTANCE = 16.dp

/**
 * issue #805 — takes clear sideways drags, anywhere on the page or its margins, from Readium and
 * the margins' own swipes, to curl the page with them. Everything else (taps, long presses, text
 * selection, scrolling, two fingers) goes on to the page untouched. Set on the box round the
 * reader and its margins; [epubCurl] draws.
 */
internal fun Modifier.epubCurlDrags(turns: EpubCurlTurns): Modifier =
    onPlaced { turns.dragBox = it }.pointerInput(turns) { curlDrags(turns) }

/** issue #805 — draws [turns]' curl over the reader while a page turns. */
internal fun Modifier.epubCurl(turns: EpubCurlTurns): Modifier = composed {
    val live = rememberGraphicsLayer()
    turns.live = live
    this
        .onPlaced { turns.box = it }
        .drawWithContent {
            val plan = turns.plan
            if (plan == null || !turns.curl.active) {
                drawContent()
                return@drawWithContent
            }
            // The WebView draws through its own renderer, which can't be cut to the curl's slanted
            // bands (it draws past them): when the reader is drawn in the bands, it's drawn into a
            // layer of its own first, and the bands cut a picture of that. Lying flat under the
            // curl it needs no layer, which saves drawing the whole page twice.
            live.compositingStrategy = if (plan.liveInBands) CompositingStrategy.Offscreen else CompositingStrategy.Auto
            // The reader, already on the page the turn goes to.
            live.record { this@drawWithContent.drawContent() }
            val clip = plan.clip
            if (clip == null) {
                drawPageCurl(turns.curl, curlMaxRadius(plan.sheet.page.width), turns.paper, plan.under, plan.front, plan.back)
            } else {
                // issue #861 — the controls show: the page is drawn smaller between the bars, and
                // the curl stays on it rather than lifting into the status-bar strip.
                clipRect(clip.left, clip.top, clip.right, clip.bottom) {
                    drawPageCurl(turns.curl, curlMaxRadius(plan.sheet.page.width), turns.paper, plan.under, plan.front, plan.back)
                }
            }
        }
}

private suspend fun PointerInputScope.curlDrags(turns: EpubCurlTurns) {
    val flickVelocity = CURL_FLICK_VELOCITY.toPx()
    val flickDistance = CURL_FLICK_DISTANCE.toPx()
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
        if (!turns.curls()) return@awaitEachGesture
        // The still is taken now, off the main thread, so it's ready if this turns into a drag.
        turns.takeStill()
        val slop = viewConfiguration.touchSlop
        val longPress = viewConfiguration.longPressTimeoutMillis
        var totalX = 0f
        var totalY = 0f
        var claimed = false
        val tracker = VelocityTracker()
        tracker.addPosition(down.uptimeMillis, down.position)
        while (true) {
            val event = awaitPointerEvent(PointerEventPass.Initial)
            val change = event.changes.firstOrNull { it.id == down.id } ?: break
            // A quick flick can come as a down and an up with most of its travel in the up.
            val stillDown = change.pressed
            if (!claimed && event.changes.count { it.pressed } > 1) break
            tracker.addPosition(change.uptimeMillis, change.position)
            val d = change.positionChange()
            totalX += d.x
            totalY += d.y
            if (!claimed) {
                when (curlDrag(totalX, totalY, slop, change.uptimeMillis - down.uptimeMillis, longPress, turns.textSelected())) {
                    CurlDrag.UNDECIDED -> {
                        if (!stillDown) break
                        continue
                    }
                    CurlDrag.LEAVE -> break
                    CurlDrag.CLAIM -> {
                        val grabY = turns.inReader(down.position).y
                        if (!turns.startDrag(curlForward(totalX, turns.rightToLeft()), grabY, totalX, totalY)) break
                        claimed = true
                    }
                }
            } else {
                turns.drag(totalX, totalY)
            }
            change.consume()
            if (!stillDown) break
        }
        if (claimed) turns.release(tracker.calculateVelocity().x, flickVelocity, flickDistance, size.width.toFloat())
    }
}

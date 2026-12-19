package net.dexxicon.reader.core.designsystem.component

import android.view.View
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import kotlin.math.abs

/**
 * State for [pageTurnGesture]. Opaque to callers — [pageTurnGesture] does the drawing itself.
 */
@Stable
class PageTurnState {
    internal val anim = Animatable(0f)
    /** The still of the page being turned away, while a turn is in flight. */
    internal var outgoing by mutableStateOf<GraphicsLayer?>(null)
    internal var generation = 0

    /** issue #805 — the curl, when page turns curl. */
    internal val curl = PageCurlState()

    /** Horizontal travel of the page being turned away, in pixels. */
    val offsetX: Float get() = anim.value
}

@Composable
fun rememberPageTurnState(): PageTurnState = remember { PageTurnState() }

/**
 * Where a view's still goes inside the gesture's own box, from both their places in the window:
 * the view's bounds, shifted by how far the view sits from the box's top-left corner.
 */
internal fun stillBounds(viewInWindow: Offset, viewSize: IntSize, boxInWindow: Offset): Rect =
    Rect(viewInWindow - boxInWindow, Size(viewSize.width.toFloat(), viewSize.height.toFloat()))

/**
 * issue #813 — the sheet the curl turns in a box of [size]: the page ([page], in the box) when
 * the view draws it smaller than itself, so its own corner lifts and the grey round it stays
 * still; the whole box when there's no page, or it's empty. The page is kept inside the box.
 */
internal fun curlSheet(size: IntSize, page: Rect?): Rect {
    val box = Rect(0f, 0f, size.width.toFloat(), size.height.toFloat())
    val inside = page?.intersect(box) ?: return box
    return if (inside.width < 1f || inside.height < 1f) box else inside
}

/**
 * issue #739 — records [view]'s current look into this layer as drawing commands, clipped to
 * [bounds]. Nothing is drawn into pixels here: the commands point at the bitmaps the view
 * already drew its page from, and keep them alive, so this takes well under a millisecond
 * where drawing the page into a new bitmap took 40-50 ms on the main thread, at the start
 * of every turn. The still stays as it was while the view moves on to the next page, as long
 * as [view] draws its page itself: a child view would be recorded as a reference to the
 * child's own, live, drawing.
 */
private fun GraphicsLayer.recordStill(
    view: View,
    bounds: Rect,
    size: IntSize,
    density: Density,
    layoutDirection: LayoutDirection,
) = record(density, layoutDirection, size) {
    clipRect(bounds.left, bounds.top, bounds.right, bounds.bottom) {
        translate(bounds.left, bounds.top) { drawIntoCanvas { view.draw(it.nativeCanvas) } }
    }
}

/**
 * A drag-to-turn-page gesture for a reader whose view can't paginate itself when embedded in
 * an `AndroidView`: Android's PDF reader. (Comics, which it was also written for, moved to the
 * shared Compose pager in #464.)
 *
 * issue #805 — with [curl] the page curls back under the finger ([drawPageCurl]) instead of
 * sliding: going forward the still curls away over the next page, already showing beneath it;
 * going back the page before (the navigator, already moved) curls back in over the still. A
 * quick flick turns the page even from a short drag, the faster the flick the faster it
 * finishes, and a slow release turns it past the middle of the page, or lays it back before.
 *
 * It watches pointer events on the **Initial** pass and, the moment a drag reads as clearly
 * horizontal and single-finger, claims it — consuming the events so the embedded pdfium view
 * or image pager never sees them and can't fight the turn. It grabs a still of the current
 * page via [snapshot], paints that on top, and **immediately** moves the navigator, so the
 * page revealed under the lifting still is the real next page from the very start of the drag
 * — not a duplicate of the page you're on. Release past [commitFraction] of the width (or a
 * quick flick) and the turn stands; a shorter drag springs the still back and the move is
 * quietly undone.
 *
 * A second finger (pinch) or a mostly-vertical drag is never claimed, so zoom and scrolling
 * still work. If [snapshot] returns null the turn still happens, just without the lift.
 *
 * @param snapshot the view that draws the current page, or null if there is none yet. The still
 *   is recorded from it as drawing commands, not pixels (#739), so it has to draw the page
 *   itself, not through a child view.
 * @param onTurn called with `forward = true` for a left swipe; **returns whether the navigator
 *   actually moved** (false at the first / last page). The caller moves the navigator with no
 *   animation of its own — this gesture owns the settle.
 * @param canTurn checked once, right before a drag would otherwise be claimed, with the
 *   direction and the point the gesture started at. Return false to leave every event for
 *   this gesture unconsumed instead — e.g. a pinch-zoomed page that still has room to pan
 *   further in that direction should keep panning, not turn. Defaults to always allowing
 *   the turn (the behaviour before this parameter existed).
 * @param atBoundary checked alongside [canTurn] at the same claim point: true means this
 *   direction is already known to be a no-op (the first page going backward, the last page
 *   going forward). The drag is still claimed — so it doesn't leak into the page view as a
 *   scroll/pan — but renders as a rubber-band pull on the live page itself (no snapshot, no
 *   navigator call at all) rather than the normal lift-and-reveal-the-next-page turn, and
 *   always springs back regardless of distance or flick speed. Defaults to never at a
 *   boundary (the behaviour before this parameter existed).
 */
fun Modifier.pageTurnGesture(
    state: PageTurnState,
    enabled: Boolean,
    commitFraction: Float,
    snapshot: () -> View?,
    onTurn: (forward: Boolean) -> Boolean,
    canTurn: (forward: Boolean, touchX: Float, touchY: Float) -> Boolean = { _, _, _ -> true },
    atBoundary: (forward: Boolean) -> Boolean = { false },
    curl: Boolean = false,
    pageBounds: (View) -> Rect? = { null },
): Modifier = composed {
    if (!enabled) return@composed this
    val scope = rememberCoroutineScope()
    val still = rememberGraphicsLayer()
    val incoming = rememberGraphicsLayer()
    val curls by rememberUpdatedState(curl)
    val layoutDirection = LocalLayoutDirection.current
    // Where this box is, to place the still of a view that may sit anywhere inside it. Read
    // only at the start of a turn, so a plain holder rather than state.
    val placed = remember { arrayOfNulls<LayoutCoordinates>(1) }
    val turn by rememberUpdatedState(onTurn)
    val grab by rememberUpdatedState(snapshot)
    val commit by rememberUpdatedState(commitFraction)
    val allowTurn by rememberUpdatedState(canTurn)
    val boundary by rememberUpdatedState(atBoundary)
    val pageIn by rememberUpdatedState(pageBounds)
    val density = LocalDensity.current
    val flickVelocityPxPerSec = with(density) { 450.dp.toPx() }
    val shadowPx = with(density) { 20.dp.toPx() }
    // How far the rubber-band pull can stretch, in the classic UIScrollView sense: the
    // offset asymptotically approaches this as the raw drag distance grows, never reaching
    // it outright — a light drag stretches almost linearly, a hard one visibly resists.
    val elasticMaxPx = with(density) { 72.dp.toPx() }

    this
        .onPlaced { placed[0] = it }
        .drawWithContent {
            val page = state.outgoing
            if (page != null && state.curl.active) {
                val maxRadius = curlMaxRadius(size.width)
                if (!state.curl.backward) {
                    // Forward: the still curls away; the navigator already shows the next page.
                    drawPageCurl(state.curl, maxRadius, PrintedPaper, under = { this@drawWithContent.drawContent() }, front = { drawLayer(page) }, back = null)
                } else {
                    // Back: the page before, live, curls back in over the still. It's drawn
                    // once per band of the curl, so record it once a frame.
                    incoming.record { this@drawWithContent.drawContent() }
                    drawPageCurl(state.curl, maxRadius, PrintedPaper, under = { drawLayer(page) }, front = { drawLayer(incoming) }, back = null)
                }
                return@drawWithContent
            }
            if (page == null) {
                // Idle (offset 0) or an elastic boundary pull in progress (offset != 0) —
                // either way, no snapshot to lift: just translate the live page itself.
                translate(left = state.offsetX) { this@drawWithContent.drawContent() }
                return@drawWithContent
            }
            drawContent()
            val offset = state.offsetX
            // Shadow the lifting page casts onto the page revealed beneath it.
            if (offset < 0f) {
                val edge = size.width + offset
                drawRect(
                    brush = Brush.horizontalGradient(
                        0f to Color.Black.copy(alpha = 0.30f),
                        1f to Color.Transparent,
                        startX = edge,
                        endX = edge + shadowPx,
                    ),
                    topLeft = Offset(edge, 0f),
                    size = Size((size.width - edge).coerceIn(0f, shadowPx), size.height),
                )
            } else if (offset > 0f) {
                drawRect(
                    brush = Brush.horizontalGradient(
                        0f to Color.Transparent,
                        1f to Color.Black.copy(alpha = 0.30f),
                        startX = offset - shadowPx,
                        endX = offset,
                    ),
                    topLeft = Offset((offset - shadowPx).coerceAtLeast(0f), 0f),
                    size = Size(offset.coerceAtMost(shadowPx), size.height),
                )
            }
            translate(left = offset) { drawLayer(page) }
        }
        .pointerInput(Unit) {
            val width = size.width.toFloat().coerceAtLeast(1f)
            val slop = viewConfiguration.touchSlop
            val flickDistancePx = with(density) { 16.dp.toPx() }
            // issue #813 — where the page lies in this box when the view draws it smaller than
            // itself (a PDF page letterboxed in grey), from the last still: the curl turns that.
            var stillPage: Rect? = null
            // The still of the page as it is now, or null (no lift) if there's nothing laid out.
            fun grabStill(): GraphicsLayer? {
                stillPage = null
                val view = grab() ?: return null
                val box = placed[0]?.takeIf { it.isAttached } ?: return null
                if (view.width <= 0 || view.height <= 0) return null
                val at = IntArray(2).also(view::getLocationInWindow)
                val bounds = stillBounds(
                    viewInWindow = Offset(at[0].toFloat(), at[1].toFloat()),
                    viewSize = IntSize(view.width, view.height),
                    boxInWindow = box.positionInWindow(),
                )
                stillPage = pageIn(view)?.translate(bounds.topLeft)
                return runCatching { still.recordStill(view, bounds, size, density, layoutDirection) }
                    .map { still }
                    .getOrNull()
            }
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                var totalX = 0f
                var totalY = 0f
                var claimed = false
                // Direction the navigator was actually moved on claim (null at a book edge,
                // where the turn was a no-op — then the still just springs back, nothing to undo).
                var turnedForward: Boolean? = null
                var gen = 0
                var lastX = down.position.x
                // Recency-weighted, not a flat average over the whole drag — a real flick
                // (drag a little, then whip the finger away) needs the *release* speed, and
                // an average from claim to release dilutes that whip with the slower lead-in.
                val velocityTracker = VelocityTracker()
                velocityTracker.addPosition(down.uptimeMillis, down.position)

                // The still's travel, tracked synchronously — state.anim.value can't be read
                // for this: snapTo() only takes effect once its launched coroutine actually
                // runs, which (for an ordinary multi-event drag) happens naturally between
                // iterations of this loop, at the next suspending await. A flick that claims
                // and releases within a single event never reaches another suspension point
                // before the block below reads it, so it would always see a stale 0 — this
                // local mirror is what claim-seeding and the commit/flick check below use
                // instead, kept exactly in step with every snapTo() call.
                var offsetPx = 0f
                // Set once, at claim, when this drag's direction is already known to be a
                // no-op (the book's first/last page). Rendered as a damped rubber-band pull
                // on the live page rather than a real turn — see [atBoundary].
                var elastic = false
                // Raw (undamped) cumulative delta since claim — rubberBand() is reapplied to
                // this each time, rather than compounding damping onto an already-damped
                // offsetPx, which would stretch far more slowly than intended.
                var elasticRaw = 0f
                // issue #805 — this drag curls the page; or it came while the last curl was
                // still finishing, and is swallowed (claimed, so the page view can't scroll).
                var curling = false
                var swallowed = false
                while (true) {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    val change = event.changes.firstOrNull { it.id == down.id } ?: break
                    // A genuinely rapid flick can arrive as just down-then-up with barely any —
                    // or zero — move events in between; most (or all) of the travel and speed
                    // show up only in this final, "already released" sample. Read it before
                    // checking `pressed`, or a real fast flick can silently fail to claim at all
                    // (and even once it does claim, register with ~zero travel to show for it).
                    val stillDown = change.pressed
                    if (!claimed && event.changes.count { it.pressed } > 1) break // let pinch through

                    velocityTracker.addPosition(change.uptimeMillis, change.position)
                    val d = change.positionChange()
                    totalX += d.x
                    totalY += d.y

                    if (!claimed) {
                        // issue #854 — a curl takes a slanting drag too (a corner pulled up or
                        // down), up to 60° from level; a slide still wants a clearly sideways one.
                        val drag = if (curls) pageDrag(totalX, totalY, slop) else slideDrag(totalX, totalY, slop)
                        if (drag == PageDrag.TURN) {
                            val forward = totalX < 0
                            if (!allowTurn(forward, down.position.x, down.position.y)) {
                                break // e.g. a zoomed page with room to pan this way — let it
                            }
                            claimed = true
                            lastX = change.position.x
                            if (curls && state.curl.active) {
                                swallowed = true
                                change.consume()
                                if (!stillDown) break
                                continue
                            }
                            gen = ++state.generation
                            elastic = boundary(forward)
                            if (elastic) {
                                // Already known to be a no-op — no snapshot, no navigator
                                // call, just a damped pull on the live page.
                                elasticRaw = totalX
                                offsetPx = rubberBand(elasticRaw, elasticMaxPx)
                                scope.launch { state.anim.snapTo(offsetPx) }
                            } else {
                                state.outgoing = grabStill()
                                curling = curls && state.outgoing != null
                                if (curling) {
                                    state.curl.begin(
                                        page = curlSheet(size, stillPage),
                                        freeEdgeRight = true,
                                        backward = !forward,
                                        grabY = down.position.y,
                                    )
                                    state.curl.drag(totalX, totalY)
                                }
                                // Seeded from the actual distance covered so far (usually just
                                // past slop for an ordinary gradual drag) rather than always 0
                                // — so a flick that claims and releases within this same
                                // sample still has real travel to show for it, instead of
                                // resetting to a flush 0 that no subsequent event is left to
                                // move away from.
                                if (!curling) {
                                    offsetPx = totalX.coerceIn(-width, width)
                                    scope.launch { state.anim.snapTo(offsetPx) }
                                }
                                // Move the navigator now, hidden under the still, so the drag
                                // reveals the real next page instead of a copy of this one.
                                if (turn(forward)) turnedForward = forward
                            }
                            change.consume()
                        } else if (drag == PageDrag.OTHER) {
                            break // vertical — hand it to the page (scroll / vertical pan)
                        }
                        if (!stillDown) break
                        continue
                    }

                    if (stillDown) change.consume()
                    if (swallowed || curling) {
                        if (curling) state.curl.drag(totalX, totalY)
                        if (!stillDown) break
                        continue
                    }
                    if (elastic) {
                        elasticRaw += change.position.x - lastX
                        offsetPx = rubberBand(elasticRaw, elasticMaxPx)
                    } else {
                        offsetPx = (offsetPx + (change.position.x - lastX)).coerceIn(-width, width)
                    }
                    lastX = change.position.x
                    scope.launch { state.anim.snapTo(offsetPx) }
                    if (!stillDown) break
                }

                if (claimed && curling) {
                    val velocityX = velocityTracker.calculateVelocity().x
                    val tf = turnedForward
                    scope.launch {
                        val turned = if (tf == null) {
                            state.curl.layBack()
                            false
                        } else {
                            state.curl.release(velocityX, flickVelocityPxPerSec, flickDistancePx / width)
                        }
                        // Laid back: undo the move behind it.
                        if (tf != null && !turned) turn(!tf)
                        if (state.generation == gen) {
                            state.outgoing = null
                            state.curl.end()
                            still.record(density, layoutDirection, still.size) {}
                            incoming.record(density, layoutDirection, incoming.size) {}
                        }
                    }
                } else if (claimed && !swallowed) {
                    val offset = offsetPx
                    val velocityX = velocityTracker.calculateVelocity().x
                    val flick = abs(velocityX) >= flickVelocityPxPerSec && abs(offset) >= flickDistancePx
                    val tf = turnedForward
                    val stands = when (tf) {
                        true -> offset <= -width * commit || (flick && offset < 0f)
                        false -> offset >= width * commit || (flick && offset > 0f)
                        null -> false
                    }
                    scope.launch {
                        settle(state, gen, tf, stands, offset, width, turn) {
                            // Lets go of the page's bitmaps the still was holding on to.
                            still.record(density, layoutDirection, still.size) {}
                        }
                    }
                }
            }
        }
}

/**
 * A slide's drag, as before #854: a turn once it has come past [slop] sideways and clearly more
 * sideways than up or down (1.4 times), something for the page once it has come past [slop] up
 * or down without that.
 */
internal fun slideDrag(dx: Float, dy: Float, slop: Float): PageDrag = when {
    abs(dx) > slop && abs(dx) > abs(dy) * 1.4f -> PageDrag.TURN
    abs(dy) > slop -> PageDrag.OTHER
    else -> PageDrag.UNDECIDED
}

/**
 * The classic UIScrollView rubber-band curve: [rawDelta] asymptotically maps onto
 * (-[max], [max]) — a light pull tracks the finger almost linearly, a hard one visibly
 * resists, and it can never actually reach [max] no matter how far the raw drag goes.
 */
private fun rubberBand(rawDelta: Float, max: Float, resistance: Float = 0.55f): Float {
    val x = abs(rawDelta)
    val damped = (x * max * resistance) / (max + resistance * x)
    return if (rawDelta < 0f) -damped else damped
}

/**
 * Finish the gesture: if the turn stands, slide the still off to reveal the page already
 * shown underneath; otherwise spring the still back over the screen and quietly undo the move.
 */
private suspend fun settle(
    state: PageTurnState,
    gen: Int,
    turnedForward: Boolean?,
    stands: Boolean,
    offset: Float,
    width: Float,
    turn: (Boolean) -> Boolean,
    letGo: () -> Unit,
) {
    // The gesture's own snapTo() calls race this coroutine's dispatch (the last one may not
    // have run yet, especially for a flick claimed and released within a single event) — snap
    // to the authoritative offset here rather than trust whatever state.anim already holds.
    state.anim.snapTo(offset)
    if (turnedForward != null && stands) {
        state.anim.animateTo(
            targetValue = if (turnedForward) -width else width,
            animationSpec = tween(durationMillis = 200),
        )
    } else {
        // Cover the screen with the still, then undo the move behind it.
        state.anim.animateTo(0f)
        if (turnedForward != null) turn(!turnedForward)
    }
    if (state.generation == gen) {
        state.outgoing = null
        state.anim.snapTo(0f)
        letGo()
    }
}

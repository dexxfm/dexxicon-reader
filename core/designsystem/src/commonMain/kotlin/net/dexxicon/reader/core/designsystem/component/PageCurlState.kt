package net.dexxicon.reader.core.designsystem.component

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Rect
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.sin

/**
 * issue #805 — one curl page turn, shared by every reader that draws one ([drawPageCurl]).
 *
 * The page turning is the *front*: the page being read when going forward, or the page before
 * it when going back (that page lies turned over at the start and is laid back down). Its free
 * edge is the one the finger lifts: the right edge for left-to-right books, the left for manga.
 * [progress] runs from 0 (the front lies flat) to 1 (turned right over onto the other side of
 * its spine).
 *
 * Going forward the grabbed corner follows the finger. Going back a page that lies turned over
 * in view (the left page of a two-page spread) its edge follows the finger the same way; a page
 * turned over out of view comes back with the fold under the finger, so it comes in from the
 * edge rather than jumping in halfway. Grabbed near the
 * top or bottom the page curls from that corner, and the corner can follow the finger up and
 * down; grabbed in between the fold stays upright.
 */
@Stable
class PageCurlState {
    /** Whether a turn is under way, so the reader draws the curl over its page. */
    var active by mutableStateOf(false)
        private set

    /** 0 when the front lies flat, 1 when it's turned right over. */
    var progress by mutableFloatStateOf(0f)
        private set

    /** How far the grabbed corner is held above or below where it started, in pixels. */
    private var lift by mutableFloatStateOf(0f)

    /** The front's place on screen. */
    var page: Rect = Rect.Zero
        private set

    /** The free edge is on the right (left-to-right books); false for manga. */
    var freeEdgeRight: Boolean = true
        private set

    /** The front is the page before, being laid back down. */
    var backward: Boolean = false
        private set

    private var restY = 0f
    private var cornerGrab = false
    /** How much further the grabbed corner moves than the finger: twice when the fold follows the finger. */
    private var reach = 1f
    private var played = false
    private var travel = 0f
    private val fold = CurlFold()

    /** The edge the front turns about. */
    val spineX: Float get() = if (freeEdgeRight) page.left else page.right

    /**
     * Starts a turn of the front at [page]. [grabY] is where the finger came down, or null for
     * a turn played without one ([play]), which curls from the bottom corner. [turnedInView]: the
     * page lies in view once turned right over, on the other side of its spine (two-page spreads).
     */
    fun begin(page: Rect, freeEdgeRight: Boolean, backward: Boolean, grabY: Float?, turnedInView: Boolean = false) {
        this.page = page
        this.freeEdgeRight = freeEdgeRight
        this.backward = backward
        reach = if (backward && !turnedInView) 2f else 1f
        played = grabY == null
        val at = if (grabY == null) 1f else ((grabY - page.top) / page.height.coerceAtLeast(1f))
        cornerGrab = at <= CORNER_ZONE || at >= 1f - CORNER_ZONE
        restY = when {
            at <= CORNER_ZONE -> page.top
            at >= 1f - CORNER_ZONE -> page.bottom
            else -> grabY ?: page.bottom
        }
        travel = 0f
        lift = 0f
        progress = if (backward) 1f else 0f
        active = true
    }

    /** The finger has moved ([dx], [dy]) since it came down. */
    fun drag(dx: Float, dy: Float) {
        val width = page.width.coerceAtLeast(1f)
        // Positive towards the turn: leftwards for a page turning forward from the right edge.
        val along = (if (freeEdgeRight) -dx else dx) * (if (backward) -1f else 1f)
        travel = along / width
        // A whole turn takes the corner twice the page's width.
        val turned = travel * reach / 2f
        progress = if (backward) 1f - turned else turned
        progress = progress.coerceIn(0f, 1f)
        lift = if (cornerGrab) dy else 0f
    }

    /**
     * The finger let go moving at [velocityX] pixels a second. Finishes the turn, or lays the
     * page back where it was, and returns whether the page turned ([curlCompletes]).
     */
    suspend fun release(velocityX: Float, flickVelocity: Float, minFlickTravel: Float): Boolean {
        val toward = (if (freeEdgeRight) -velocityX else velocityX) * (if (backward) -1f else 1f)
        val turns = curlCompletes(travel, toward, flickVelocity, minFlickTravel)
        val target = if (turns != backward) 1f else 0f
        val start = progress
        // A whole turn takes the corner twice the page's width.
        val speed = (if (turns) toward else -toward).coerceAtLeast(0f) * reach / (2f * page.width.coerceAtLeast(1f))
        val millis = curlFinishMillis(abs(target - start), speed)
        val startLift = lift
        if (millis > 0 && start != target) {
            animate(start, target, animationSpec = tween(millis, easing = LinearOutSlowInEasing)) { value, _ ->
                progress = value
                lift = startLift * (target - value) / (target - start)
            }
        }
        progress = target
        lift = 0f
        return turns
    }

    /** Plays a whole turn on its own: a tap, or any turn not made by dragging. */
    suspend fun play() {
        val target = if (backward) 0f else 1f
        animate(progress, target, animationSpec = tween(CURL_TAP_MILLIS, easing = FastOutSlowInEasing)) { value, _ ->
            progress = value
        }
        progress = target
    }

    /** Lays the front back where it started, whatever the finger did: there was no page to turn to. */
    suspend fun layBack() {
        val target = if (backward) 1f else 0f
        val start = progress
        val startLift = lift
        if (start != target) {
            animate(start, target, animationSpec = tween(curlFinishMillis(abs(target - start), 0f), easing = FastOutSlowInEasing)) { value, _ ->
                progress = value
                lift = startLift * (target - value) / (target - start)
            }
        }
        progress = target
        lift = 0f
    }

    /** The turn is over: stop drawing it. */
    fun end() {
        active = false
        lift = 0f
    }

    /** Where the front folds now, for pages whose tube is at most [maxRadius] thick. Reused. */
    fun fold(maxRadius: Float): CurlFold {
        val left = page.left
        val right = page.right
        val width = page.width
        // Worked out as if the free edge were on the right, then mirrored for manga.
        val currentLift = if (played) -PLAYED_LIFT * page.height * sin(PI.toFloat() * progress) else lift
        var cornerX = right - progress * 2f * width
        // issue #807 — a corner only just lifted follows the finger up and down by less: the
        // fold runs the page's whole height, so tilting it swings its far end by the page's
        // height over how far the corner has come, many times what the finger moved; on a
        // tall page a few pixels' wobble made the far end of the fold flicker to and fro. Full
        // follow once the corner has come a quarter of the page's height.
        val follow = if (played) 1f else min(1f, (right - cornerX) * TILT_FOLLOW / page.height.coerceAtLeast(1f))
        var cornerY = restY + currentLift * follow
        if (cornerGrab) {
            val farY = if (restY == page.top) page.bottom else page.top
            val held = constrainCorner(cornerX, cornerY, left, restY, farY, width, page.height)
            cornerX = held.x
            cornerY = held.y
        }
        computeCurlFold(fold, right, restY, cornerX, cornerY, 2f * left - right, restY, maxRadius)
        fold.keepSpineFlat(left, page.top, page.bottom)
        if (!freeEdgeRight && fold.curling) fold.mirrorAbout((left + right) / 2f)
        return fold
    }
}

/** The top and bottom share of the edge that grabs a corner rather than the edge. */
private const val CORNER_ZONE = 0.25f

/** issue #807 — a corner follows the finger up and down fully once it has come 1/[TILT_FOLLOW] of the page's height. */
private const val TILT_FOLLOW = 4f

/** How far a played curl lifts its bottom corner halfway through, as a share of the page's height. */
private const val PLAYED_LIFT = 0.06f

package net.dexxicon.reader.core.designsystem.component

import androidx.compose.ui.geometry.Offset
import kotlin.math.PI
import kotlin.math.hypot
import kotlin.math.min

/**
 * issue #805 — where a curling page folds: the page rolls over a tube of [radius] lying on it,
 * whose axis runs through ([axisX], [axisY]) at right angles to ([dirX], [dirY]), the unit
 * direction from the fold towards the edge being lifted. Past the top of the tube the page lies
 * flat again, back side up. [curling] is false while the page lies flat (nothing lifted yet).
 *
 * Mutable so one instance is reused for every frame of a turn.
 */
class CurlFold {
    var curling: Boolean = false
        internal set
    var axisX: Float = 0f
        internal set
    var axisY: Float = 0f
        internal set
    var dirX: Float = 1f
        internal set
    var dirY: Float = 0f
        internal set
    var radius: Float = 0f
        internal set

    /** How strong the shadows are, 0 to 1: the tube is thin just after the page lifts and just before it lands. */
    var strength: Float = 0f
        internal set

    /** Mirrors the fold left to right about the vertical line at [x] (pages turning the other way). */
    internal fun mirrorAbout(x: Float) {
        axisX = 2f * x - axisX
        dirX = -dirX
    }
}

/**
 * issue #805 — the fold for a page whose free-edge point at rest ([restX], [restY]: the grabbed
 * corner, or a point on the edge) now lies at ([cornerX], [cornerY]), the corner landing where
 * the finger is. It lands fully turned at ([endX], [endY]).
 *
 * The fold is halfway between the rest point and where it is now, less a quarter of the tube's
 * circumference, so the lifted point lands exactly on the finger. The tube is never thicker
 * than a third of the way the point has come, or still has to go, so the page lifts from flat
 * and lands flat with no jump; otherwise it's [maxRadius].
 */
fun computeCurlFold(
    out: CurlFold,
    restX: Float,
    restY: Float,
    cornerX: Float,
    cornerY: Float,
    endX: Float,
    endY: Float,
    maxRadius: Float,
): CurlFold {
    val dx = restX - cornerX
    val dy = restY - cornerY
    val length = hypot(dx, dy)
    if (length < MIN_LIFT_PX) {
        out.curling = false
        out.radius = 0f
        out.strength = 0f
        return out
    }
    val ux = dx / length
    val uy = dy / length
    val toEnd = hypot(cornerX - endX, cornerY - endY)
    val radius = min(maxRadius, min(length, toEnd) / PI.toFloat()).coerceAtLeast(0f)
    val back = PI.toFloat() * radius / 2f
    out.curling = true
    out.dirX = ux
    out.dirY = uy
    out.radius = radius
    out.axisX = (restX + cornerX) / 2f - back * ux
    out.axisY = (restY + cornerY) / 2f - back * uy
    out.strength = if (maxRadius > 0f) (radius / maxRadius).coerceIn(0f, 1f) else 0f
    return out
}

/**
 * issue #805 — keeps a grabbed corner where a page held at its spine could really put it, so
 * the page never tears off: no further from the spine's corner on the same side ([spineX],
 * [nearY]) than the page is wide, nor from the spine's other corner ([spineX], [farY]) than
 * the page's diagonal.
 */
fun constrainCorner(x: Float, y: Float, spineX: Float, nearY: Float, farY: Float, width: Float, height: Float): Offset {
    var cx = x
    var cy = y
    fun pullInside(centreX: Float, centreY: Float, limit: Float) {
        val dx = cx - centreX
        val dy = cy - centreY
        val d = hypot(dx, dy)
        if (d > limit && d > 0f) {
            cx = centreX + dx / d * limit
            cy = centreY + dy / d * limit
        }
    }
    pullInside(spineX, nearY, width)
    pullInside(spineX, farY, hypot(width, height))
    return Offset(cx, cy)
}

/**
 * issue #805 — whether a curl the finger let go of goes on to turn the page. [travel] is how far
 * the finger came in the direction of the turn, in page widths; [velocity] its speed that way
 * when it let go (negative: moving back). A quick flick turns the page even from a short drag,
 * a flick back cancels it, and otherwise the page turns once the finger is past the middle.
 */
fun curlCompletes(travel: Float, velocity: Float, flickVelocity: Float, minFlickTravel: Float): Boolean = when {
    velocity >= flickVelocity && travel >= minFlickTravel -> true
    velocity <= -flickVelocity -> false
    else -> travel >= 0.5f
}

/**
 * issue #805 — how long a curl takes to finish once let go: [remaining] is the share of the
 * whole turn left to go (0 to 1), [speed] how fast the page was already moving towards where
 * it's going, in whole turns a second. A faster flick finishes faster.
 */
fun curlFinishMillis(remaining: Float, speed: Float): Int {
    val r = remaining.coerceIn(0f, 1f)
    val s = speed.coerceAtLeast(0f)
    return (r * (CURL_FAST_MILLIS + (CURL_SLOW_MILLIS - CURL_FAST_MILLIS) / (1f + s * CURL_SPEED_WEIGHT))).toInt()
}

/** issue #805 — how long a curl played for a tap (or any turn not made by dragging) takes. */
const val CURL_TAP_MILLIS = 360

/** A whole turn's time at the fastest flicks, and from a standstill. */
private const val CURL_FAST_MILLIS = 110f
private const val CURL_SLOW_MILLIS = 440f
private const val CURL_SPEED_WEIGHT = 1.5f
private const val MIN_LIFT_PX = 0.5f

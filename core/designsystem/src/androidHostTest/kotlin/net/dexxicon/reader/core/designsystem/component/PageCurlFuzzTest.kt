package net.dexxicon.reader.core.designsystem.component

import androidx.compose.ui.geometry.Rect
import com.google.common.truth.Truth.assertWithMessage
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.sin
import org.junit.Test

/**
 * issue #807 — sweeps the finger over and beyond the page for every way a curl can be grabbed
 * and checks the page never jumps, tears or flies off: the flicker at the page edge came from
 * finger positions a hand-picked test never tried.
 *
 * The drag is memoryless ([PageCurlState.drag] takes the finger's travel since it came down), so
 * checking neighbouring finger positions over the whole plane covers every path through it:
 * going back past the start, reversing, leaving the page, steep and diagonal drags.
 */
class PageCurlFuzzTest {
    private class Case(val name: String, val page: Rect, val freeEdgeRight: Boolean, val backward: Boolean, val turnedInView: Boolean, val grabAt: Float?)

    private val pages = listOf(
        "phone" to Rect(0f, 0f, 1080f, 2340f),
        "fold cover" to Rect(0f, 0f, 904f, 2316f),
        "spread right page" to Rect(1280f, 120f, 2400f, 1480f),
        "landscape pdf" to Rect(0f, 0f, 2560f, 1600f),
    )
    private val grabs = listOf(0.01f, 0.12f, 0.24f, 0.26f, 0.5f, 0.74f, 0.76f, 0.88f, 0.995f, null)

    private val cases: List<Case> = buildList {
        for ((pageName, page) in pages) for (grab in grabs) for (right in listOf(true, false)) {
            add(Case("$pageName grab=$grab ltr=$right forward", page, right, backward = false, turnedInView = false, grabAt = grab))
            add(Case("$pageName grab=$grab ltr=$right back", page, right, backward = true, turnedInView = false, grabAt = grab))
            add(Case("$pageName grab=$grab ltr=$right back in view", page, right, backward = true, turnedInView = true, grabAt = grab))
        }
    }

    /** Where the flat page point ([x], [y]) is drawn for [fold]: flat, round the tube, or turned over. */
    private fun landed(fold: CurlFold, x: Float, y: Float, out: FloatArray) {
        if (!fold.curling) {
            out[0] = x; out[1] = y; return
        }
        val s = (x - fold.axisX) * fold.dirX + (y - fold.axisY) * fold.dirY
        val r = fold.radius
        val d = when {
            s <= 0f -> s
            s <= PI.toFloat() * r -> r * sin(s / r)
            else -> PI.toFloat() * r - s
        }
        out[0] = x + (d - s) * fold.dirX
        out[1] = y + (d - s) * fold.dirY
    }

    private fun samples(page: Rect): List<Pair<Float, Float>> = buildList {
        for (i in 0..8) for (j in 0..10) add(page.left + page.width * i / 8f to page.top + page.height * j / 10f)
    }

    private fun foldAt(case: Case, dx: Float, dy: Float): CurlFold {
        val curl = PageCurlState()
        val grabY = case.grabAt?.let { case.page.top + case.page.height * it }
        curl.begin(case.page, case.freeEdgeRight, case.backward, grabY, case.turnedInView)
        curl.drag(dx, dy)
        return curl.fold(maxRadius = 48f)
    }

    @Test
    fun theFoldIsNeverNaNAndNeverTearsThePageOffItsSpine() {
        for (case in cases) {
            val page = case.page
            val spine = if (case.freeEdgeRight) page.left else page.right
            forEachFinger(page) { dx, dy ->
                val fold = foldAt(case, dx, dy)
                val values = floatArrayOf(fold.axisX, fold.axisY, fold.dirX, fold.dirY, fold.radius, fold.strength)
                assertWithMessage("${case.name} at ($dx, $dy): ${values.toList()}").that(values.all { it.isFinite() }).isTrue()
                if (fold.curling) {
                    assertWithMessage("${case.name} at ($dx, $dy): direction").that(hypot(fold.dirX, fold.dirY)).isWithin(1e-3f).of(1f)
                    for (y in floatArrayOf(page.top, (page.top + page.bottom) / 2f, page.bottom)) {
                        val s = (spine - fold.axisX) * fold.dirX + (y - fold.axisY) * fold.dirY
                        assertWithMessage("${case.name} at ($dx, $dy): the spine at y=$y lifts by $s").that(s).isAtMost(0.5f)
                    }
                }
            }
        }
    }

    @Test
    fun aSmallMoveOfTheFingerNeverMakesThePageJump() {
        val a = FloatArray(2)
        val b = FloatArray(2)
        for (case in cases) {
            val page = case.page
            val step = page.width / 100f
            val points = samples(page)
            // The furthest a page point may move for one step of the finger. A tilting fold is a
            // lever, so the far end of the page moves further than the finger, but by a bounded
            // few steps, never by a fair part of the page.
            val limit = step * 12f
            var worst = 0f
            var where = ""
            forEachFinger(page) { dx, dy ->
                val here = foldAt(case, dx, dy).copyOf()
                for ((nx, ny) in arrayOf(dx + step to dy, dx to dy + step, dx + step to dy + step)) {
                    val next = foldAt(case, nx, ny)
                    for ((x, y) in points) {
                        landed(here, x, y, a)
                        landed(next, x, y, b)
                        val moved = hypot(a[0] - b[0], a[1] - b[1])
                        if (moved > worst) {
                            worst = moved
                            where = "finger ($dx, $dy) -> ($nx, $ny), page point ($x, $y)"
                        }
                    }
                }
            }
            println("JUMP ${case.name}: ${worst / step} steps at $where")
            assertWithMessage("${case.name}: $where moves $worst px").that(worst).isAtMost(limit)
        }
    }

    @Test
    fun theTurnedPageStaysNearThePageAndWhereItLands() {
        val at = FloatArray(2)
        for (case in cases) {
            val page = case.page
            val spine = if (case.freeEdgeRight) page.left else page.right
            // The page and where it lands turned right over, across its spine.
            val bounds = Rect(spine - page.width, page.top, spine + page.width, page.bottom)
            // A page swung round a spine corner can stand proud of the page by as much as its
            // diagonal is longer than its side, as paper does; never by the page's whole height.
            val diagonal = hypot(page.width, page.height)
            val slackX = diagonal - page.width + 1f
            val slackY = diagonal - page.height + 1f
            val points = samples(page)
            forEachFinger(page) { dx, dy ->
                val fold = foldAt(case, dx, dy)
                for ((x, y) in points) {
                    landed(fold, x, y, at)
                    val message = "${case.name} at ($dx, $dy): page point ($x, $y) lands at (${at[0]}, ${at[1]})"
                    assertWithMessage(message).that(max(bounds.left - at[0], at[0] - bounds.right)).isAtMost(slackX)
                    assertWithMessage(message).that(max(bounds.top - at[1], at[1] - bounds.bottom)).isAtMost(slackY)
                }
            }
        }
    }

    /** Every finger travel on a grid over and well beyond the page, both ways. */
    private inline fun forEachFinger(page: Rect, block: (Float, Float) -> Unit) {
        val n = 24
        for (i in -n..n) for (j in -n..n) {
            block(2.2f * page.width * i / n, 1.4f * page.height * j / n)
        }
        // And rays from where the finger came down, finely near it: short drags and every angle.
        for (k in 0 until 72) {
            val angle = 2.0 * PI * k / 72
            for (step in 1..40) {
                val d = step * step * 0.5f
                block((d * cos(angle)).toFloat(), (d * sin(angle)).toFloat())
            }
        }
    }

    private fun CurlFold.copyOf(): CurlFold {
        val copy = CurlFold()
        copy.curling = curling
        copy.axisX = axisX
        copy.axisY = axisY
        copy.dirX = dirX
        copy.dirY = dirY
        copy.radius = radius
        copy.strength = strength
        return copy
    }
}

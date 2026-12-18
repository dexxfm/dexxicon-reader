package net.dexxicon.reader.core.designsystem.component

import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin

/**
 * issue #805 — the colour round the pages in a reader, from its theme: what a curl draws where
 * no page lies. The comic reader provides it around its pages.
 */
val LocalReaderBackdrop = staticCompositionLocalOf { Color.Black }

/**
 * issue #805 — the paper a printed page (a comic, a PDF) curls on, whatever the reader's theme:
 * they're printed on white, and only the colour round the pages follows the theme.
 */
val PrintedPaper = Color(0xFFF7F5F0)

/** issue #805 — the thickest a curl's tube gets: a tenth of the page's width, at most 48 dp. */
fun Density.curlMaxRadius(pageWidth: Float): Float = min(pageWidth * 0.1f, 48.dp.toPx())

/**
 * issue #805 — draws a curl page turn: the 3D page rolling over a soft tube along its fold.
 *
 * - [under] draws whatever the turning page uncovers, over the whole box: the next page going
 *   forward, the page being read going back.
 * - [front] draws the turning page in its place ([PageCurlState.page]); it's laid on [paper].
 * - [back] draws what's printed on the page's back, where it lands once the page has turned
 *   right over (the next left page of a two-page spread). Null for a page with nothing on its
 *   back: then it's paper with the front showing through, mirrored, at about 30%.
 *
 * The page is cut into thin bands parallel to the fold, each drawn from [front] (or [back]) with
 * its own stretch onto the tube: a mesh of quads, as a triangle mesh would be, but drawing the
 * page's own drawing commands rather than a copy of its pixels, so a page that is a recording
 * (Android PDF, #739) needs no bitmap. The tube is shaded as it turns from the light, with a
 * highlight near its top, and casts a shadow on the page under it; the page lying turned over
 * casts one too. Nothing is allocated per frame beyond what drawing itself needs.
 */
fun DrawScope.drawPageCurl(
    state: PageCurlState,
    maxRadius: Float,
    paper: Color,
    under: DrawScope.() -> Unit,
    front: DrawScope.() -> Unit,
    back: (DrawScope.() -> Unit)?,
) {
    val page = state.page
    val fold = state.fold(maxRadius)
    under()
    if (!fold.curling) {
        clipRect(page.left, page.top, page.right, page.bottom) {
            drawRect(paper, page.topLeft, page.size)
            front()
        }
        return
    }
    val r = fold.radius
    val degrees = (atan2(fold.dirY, fold.dirX) * 180.0 / PI).toFloat()
    val far = (size.width + size.height + page.width + page.height) * 2f
    val spine = state.spineX
    val backPaper = backPaperOf(paper)
    val curl = Curl(fold, degrees, far, page, spine, paper, backPaper, front, back)

    // The part of the page still lying flat.
    band(curl, 0f, 1f, -far, 0f, side = FRONT, shade = false)

    // The tube's shadow on the page under it, alongside the fold.
    val shadowBounds = shadowBounds(page, spine, overSpine = back != null)
    clipRect(shadowBounds.left, shadowBounds.top, shadowBounds.right, shadowBounds.bottom) {
        withTransform({
            translate(fold.axisX, fold.axisY)
            rotate(degrees, Offset.Zero)
            translate(r, 0f)
            scale(max(r, 1f) * SHADOW_WIDTH_RADII + SHADOW_MIN_PX, 1f, Offset.Zero)
        }) {
            drawRect(TUBE_SHADOW, Offset(0f, -far), Size(1f, 2f * far), alpha = fold.strength)
        }
    }

    if (r > 0.5f) {
        // The near half of the tube, front side out, turning away from the light...
        for (i in 0 until STRIPS) {
            val t0 = HALF_PI * i / STRIPS
            val t1 = HALF_PI * (i + 1) / STRIPS
            tubeBand(curl, r, t0, t1, side = FRONT)
        }
        // ...and the far half, back side out, nearer the eye so drawn over it.
        for (i in 0 until STRIPS) {
            val t0 = HALF_PI + HALF_PI * i / STRIPS
            val t1 = HALF_PI + HALF_PI * (i + 1) / STRIPS
            tubeBand(curl, r, t0, t1, side = BACK)
        }
    }

    // The page lying turned over past the tube: first its shadow, then the page, back side up.
    // issue #807 — the shadow falls only on paper: it stuck out past the page's top and bottom
    // edges as dark tabs either side of the fold.
    clipRect(shadowBounds.left, shadowBounds.top, shadowBounds.right, shadowBounds.bottom) {
        flatBackShadow(curl, r)
    }
    band(curl, PI.toFloat() * r, -1f, -far, 0f, side = BACK, shade = true)
}

/** Everything one frame's bands share. */
private class Curl(
    val fold: CurlFold,
    val degrees: Float,
    val far: Float,
    val page: Rect,
    val spine: Float,
    val paper: Color,
    val backPaper: Color,
    val front: DrawScope.() -> Unit,
    val back: (DrawScope.() -> Unit)?,
)

private const val FRONT = 0
private const val BACK = 1

/**
 * One band of the tube: the page between [t0] and [t1] round it (radians from where it leaves
 * the flat), which lies between `r sin t0` and `r sin t1` from the fold.
 */
private fun DrawScope.tubeBand(c: Curl, r: Float, t0: Float, t1: Float, side: Int) {
    val s0 = r * t0
    val s1 = r * t1
    val d0 = r * sin(t0)
    val d1 = r * sin(t1)
    val stretch = (d1 - d0) / (s1 - s0)
    band(c, d0 - stretch * s0, stretch, min(d0, d1), max(d0, d1), side, shade = true)
}

/**
 * Draws the page's points between [from] and [to] from the fold (on screen) where a point a point
 * `s` from the fold on the flat page lands at `offset + stretch * s`: that's a straight stretch along
 * the fold's direction, exact for the flat parts and a close fit for a thin band of the tube.
 */
private fun DrawScope.band(c: Curl, offset: Float, stretch: Float, from: Float, to: Float, side: Int, shade: Boolean) = with(c) {
    withTransform({
        translate(fold.axisX, fold.axisY)
        rotate(degrees, Offset.Zero)
        // Each band overlaps the next by a pixel, so no seam shows between them.
        clipRect(from - SEAM_PX, -far, to + SEAM_PX, far)
        translate(offset, 0f)
        scale(stretch, 1f, Offset.Zero)
        rotate(-degrees, Offset.Zero)
        translate(-fold.axisX, -fold.axisY)
        clipRect(page.left, page.top, page.right, page.bottom)
    }) {
        if (side == FRONT) {
            drawRect(paper, page.topLeft, page.size)
            front()
        } else {
            val printed = back
            if (printed != null) {
                drawRect(backPaper, page.topLeft, page.size)
                // Printed where it lands once the page has turned right over: mirrored about the spine.
                withTransform({
                    translate(2f * spine, 0f)
                    scale(-1f, 1f, Offset.Zero)
                }) { printed() }
            } else {
                drawRect(paper, page.topLeft, page.size)
                front()
                drawRect(backPaper, page.topLeft, page.size, alpha = 1f - SHOW_THROUGH)
            }
        }
        if (shade && fold.radius > 0.5f) {
            withTransform({
                translate(fold.axisX, fold.axisY)
                rotate(degrees, Offset.Zero)
                scale(fold.radius * SHADE_SPAN_RADII, 1f, Offset.Zero)
            }) {
                drawRect(TUBE_SHADE, Offset(-1f, -far), Size(3f, 2f * far))
            }
        }
    }
}

/** The page lying turned over casts a soft shadow round its edges onto what's below it. */
private fun DrawScope.flatBackShadow(c: Curl, r: Float) = with(c) {
    val soft = max(r * 0.8f, page.width * 0.02f)
    withTransform({
        translate(fold.axisX, fold.axisY)
        rotate(degrees, Offset.Zero)
        clipRect(-far, -far, 0f, far)
        translate(PI.toFloat() * r, 0f)
        scale(-1f, 1f, Offset.Zero)
        rotate(-degrees, Offset.Zero)
        translate(-fold.axisX, -fold.axisY)
    }) {
        // A soft fade out from each of its edges, drawn where the page lies turned over. issue
        // #807 — as strong as the tube is thick, so it comes and goes with the lift: it had a
        // floor, so the whole lifted edge darkened at once the moment the page lifted (and
        // went again when the finger came back to the start).
        val alpha = fold.strength
        withTransform({ translate(page.right, page.top); scale(soft, 1f, Offset.Zero) }) {
            drawRect(EDGE_FADE_X, Offset.Zero, Size(1f, page.height), alpha = alpha)
        }
        withTransform({ translate(page.left, page.top); scale(-soft, 1f, Offset.Zero) }) {
            drawRect(EDGE_FADE_X, Offset.Zero, Size(1f, page.height), alpha = alpha)
        }
        withTransform({ translate(page.left, page.bottom); scale(1f, soft, Offset.Zero) }) {
            drawRect(EDGE_FADE_Y, Offset.Zero, Size(page.width, 1f), alpha = alpha)
        }
        withTransform({ translate(page.left, page.top); scale(1f, -soft, Offset.Zero) }) {
            drawRect(EDGE_FADE_Y, Offset.Zero, Size(page.width, 1f), alpha = alpha)
        }
    }
}

/**
 * Where the curl's shadows can fall: on paper, so the page and, when it turns over onto the
 * facing page of a spread ([overSpine]), where it lands past its spine. issue #807 — a page on
 * its own has only the backdrop past its spine, and nothing above or below it.
 */
internal fun shadowBounds(page: Rect, spine: Float, overSpine: Boolean): Rect {
    if (!overSpine) return page
    val mirrorLeft = 2f * spine - page.right
    val mirrorRight = 2f * spine - page.left
    return Rect(min(page.left, mirrorLeft), page.top, max(page.right, mirrorRight), page.bottom)
}

/** On a dark page the back of the paper catches a little more light than the page under it. */
private fun backPaperOf(paper: Color): Color =
    if (paper.luminance() < 0.4f) {
        Color(
            red = (paper.red + 0.08f).coerceAtMost(1f),
            green = (paper.green + 0.08f).coerceAtMost(1f),
            blue = (paper.blue + 0.08f).coerceAtMost(1f),
            alpha = paper.alpha,
        )
    } else {
        paper
    }

/**
 * issue #805 — how much darker the page looks at [sOverR] tube radii from the fold, measured
 * along the flat page (0 to 1, 0 = as bright as the flat page). The near half of the tube turns
 * away from the light; the far half, back side out, turns back towards it with a soft highlight
 * past its top; the page lying turned over beyond it is a shade darker near the tube.
 */
internal fun curlShade(sOverR: Float): Float {
    val halfPi = HALF_PI
    val light = when {
        sOverR <= 0f -> 1f
        sOverR <= halfPi -> 1f - 0.40f * sin(sOverR).pow(1.6f)
        sOverR <= 2f * halfPi -> {
            val phi = sOverR - halfPi
            0.58f + 0.36f * sin(phi) + 0.10f * exp(-((phi - 1f) / 0.28f).let { it * it })
        }
        else -> {
            val d = 2f * halfPi - sOverR
            0.94f + 0.06f * (1f - exp(d / 1.2f))
        }
    }
    return (1f - light).coerceIn(0f, 1f)
}

private const val HALF_PI = (PI / 2).toFloat()

/** Bands per half of the tube. */
private const val STRIPS = 14
private const val SEAM_PX = 0.75f

/** The front showing through the back of the paper. */
private const val SHOW_THROUGH = 0.30f

/** The shading runs this many tube radii along the page from the fold (the tube, then the page turned over). */
private const val SHADE_SPAN_RADII = (PI + 4.0).toFloat()

private val TUBE_SHADE: Brush = run {
    val n = 72
    val stops = Array(n + 1) { i ->
        val at = i.toFloat() / n
        at to Color.Black.copy(alpha = curlShade(at * SHADE_SPAN_RADII))
    }
    Brush.horizontalGradient(*stops, startX = 0f, endX = 1f)
}

private const val SHADOW_WIDTH_RADII = 0.9f
private const val SHADOW_MIN_PX = 6f
private val TUBE_SHADOW: Brush = Brush.horizontalGradient(
    0f to Color.Black.copy(alpha = 0.34f),
    0.25f to Color.Black.copy(alpha = 0.20f),
    0.6f to Color.Black.copy(alpha = 0.07f),
    1f to Color.Transparent,
    startX = 0f,
    endX = 1f,
)

/** A shadow fading out from an edge at 0 to nothing at 1, across and down. */
private val EDGE_FADE_STOPS = arrayOf(
    0f to Color.Black.copy(alpha = 0.22f),
    0.3f to Color.Black.copy(alpha = 0.10f),
    0.65f to Color.Black.copy(alpha = 0.03f),
    1f to Color.Transparent,
)
private val EDGE_FADE_X: Brush = Brush.horizontalGradient(*EDGE_FADE_STOPS, startX = 0f, endX = 1f)
private val EDGE_FADE_Y: Brush = Brush.verticalGradient(*EDGE_FADE_STOPS, startY = 0f, endY = 1f)

package net.dexxicon.reader.shared.reader.comic

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.time.Duration
import kotlin.time.TimeSource
import net.dexxicon.reader.core.datastore.ComicPicture
import net.dexxicon.reader.core.datastore.ComicPictureLevel

/**
 * issue #622 — a decoded page's pixels for the picture filters: [argb] holds `0xAARRGGBB` colours
 * row by row ([width] of them a row). Every filter returns a new one and leaves its input alone.
 */
class PagePixels(val width: Int, val height: Int, val argb: IntArray) {
    init {
        require(width > 0 && height > 0 && argb.size == width * height)
    }
}

/** A box of a page in pixels: [right] and [bottom] are just past it. */
data class PixelBox(val left: Int, val top: Int, val right: Int, val bottom: Int)

/** The filter steps, in the order [applyComicPicture] runs them. */
enum class ComicPictureStep { TRIM, NOISE, COLOURS, SHARPEN }

/**
 * issue #622 — [picture]'s filters on one page, in this order: borders, noise, colours, sharpen
 * (sharpening before the noise is reduced makes the grain worse). [onStep] hears how long each
 * filter took. The page itself comes back when every filter is off.
 */
fun applyComicPicture(
    page: PagePixels,
    picture: ComicPicture,
    onStep: (ComicPictureStep, Duration) -> Unit = { _, _ -> },
): PagePixels {
    var result = page
    fun step(which: ComicPictureStep, run: Boolean, filter: (PagePixels) -> PagePixels) {
        if (!run) return
        val start = TimeSource.Monotonic.markNow()
        result = filter(result)
        onStep(which, start.elapsedNow())
    }
    step(ComicPictureStep.TRIM, picture.trimBorders, ::trimBorders)
    step(ComicPictureStep.NOISE, picture.reduceNoise != ComicPictureLevel.OFF) { reduceNoise(it, picture.reduceNoise) }
    step(ComicPictureStep.COLOURS, picture.restoreFaded, ::restoreFaded)
    step(ComicPictureStep.SHARPEN, picture.sharpen != ComicPictureLevel.OFF) { sharpen(it, picture.sharpen) }
    return result
}

/// ---- Trim borders -------------------------------------------------------------------------

/** How far from each edge trimming may reach, as a share of the page. */
private const val TRIM_LIMIT = 0.25f

/** How far a block's brightness may be from its line's average for the line to count as even. */
private const val TRIM_DIFFERENCE = 48

/** Below this average brightness, an even run at the very edge may be a scanner's black edge. */
private const val TRIM_DARK_EDGE = 80

/**
 * The page's content without its empty border. From each edge, rows and columns are cut while
 * they're evenly one colour and that colour stays the same (paper, allowing a shadow that fades
 * slowly), up to a quarter of the page a side. A dark run at the very edge (a scanner's black
 * edge) may give way once to lighter paper; a dark line after the paper is a panel's frame and
 * stays. Rows are looked at only between the columns still kept and columns between the rows
 * kept, in turns until nothing more goes, so a black edge along the bottom doesn't hold up the
 * sides. Worked out on a small copy (blocks of a few pixels averaged, which also hides grain
 * and specks); a little margin is left round what's found.
 */
fun findContentBox(page: PagePixels): PixelBox {
    val whole = PixelBox(0, 0, page.width, page.height)
    val block = max(1, (max(page.width, page.height) + 599) / 600)
    val w = page.width / block
    val h = page.height / block
    if (w < 8 || h < 8) return whole
    val small = IntArray(w * h)
    val area = block * block
    for (y in 0 until h) {
        for (x in 0 until w) {
            var sum = 0
            for (j in 0 until block) {
                var i = (y * block + j) * page.width + x * block
                repeat(block) {
                    sum += luma(page.argb[i])
                    i++
                }
            }
            small[y * w + x] = sum / area
        }
    }

    /** One side's cut so far: where it is, and the colour of the border it's been cutting. */
    class Side(var at: Int, val inward: Int, val limit: Int) {
        var colour = -1
        /** Still in a dark edge (or its blurred rim), where lines may get lighter in steps. */
        var inEdge = false
        var stepped = false
        var steady = 0
    }

    /** The line's average when it's evenly one colour, else -1. */
    fun evenColour(count: Int, at: (Int) -> Int): Int {
        var sum = 0
        for (i in 0 until count) sum += at(i)
        val mean = sum / count
        val allowed = max(3, count / 200)
        var off = 0
        for (i in 0 until count) if (abs(at(i) - mean) > TRIM_DIFFERENCE && ++off >= allowed) return -1
        return mean
    }

    /** Whether the line at [side]'s place is border, given its [colour] (-1 for uneven). */
    fun isBorder(side: Side, colour: Int): Boolean {
        if (colour < 0) return false
        if (side.colour < 0) {
            side.inEdge = colour < TRIM_DARK_EDGE
        } else if (abs(colour - side.colour) > TRIM_DIFFERENCE / 2) {
            // The colour changed: only a dark edge giving way to lighter paper (through its
            // blurred rim, so maybe in a few steps).
            if (!side.inEdge || colour <= side.colour) return false
            side.stepped = true
            side.steady = 0
        } else if (side.stepped && ++side.steady >= 3) {
            // Settled on the paper: from here on, any change is the page.
            side.inEdge = false
        }
        side.colour = colour
        return true
    }

    val left = Side(0, 1, (w * TRIM_LIMIT).toInt())
    val right = Side(w - 1, -1, w - 1 - (w * TRIM_LIMIT).toInt())
    val top = Side(0, 1, (h * TRIM_LIMIT).toInt())
    val bottom = Side(h - 1, -1, h - 1 - (h * TRIM_LIMIT).toInt())
    fun column(x: Int) = evenColour(bottom.at - top.at + 1) { small[(top.at + it) * w + x] }
    fun row(y: Int) = evenColour(right.at - left.at + 1) { small[y * w + left.at + it] }
    fun cut(side: Side, line: (Int) -> Int): Boolean {
        var moved = false
        while (side.at != side.limit && isBorder(side, line(side.at))) {
            side.at += side.inward
            moved = true
        }
        return moved
    }
    var rounds = 0
    while (rounds++ < 4) {
        val moved = cut(left, ::column) or cut(right, ::column) or cut(top, ::row) or cut(bottom, ::row)
        if (!moved) break
    }

    val margin = max(2, min(page.width, page.height) / 200)
    val box = PixelBox(
        left = (left.at * block - margin).coerceAtLeast(0),
        top = (top.at * block - margin).coerceAtLeast(0),
        right = if (right.at == w - 1) page.width else ((right.at + 1) * block + margin).coerceAtMost(page.width),
        bottom = if (bottom.at == h - 1) page.height else ((bottom.at + 1) * block + margin).coerceAtMost(page.height),
    )
    // Hardly anything to cut: keep the page as it is.
    val cut = (page.width - (box.right - box.left)) + (page.height - (box.bottom - box.top))
    return if (cut <= (page.width + page.height) / 100) whole else box
}

/** The page cut down to [findContentBox]. */
fun trimBorders(page: PagePixels): PagePixels {
    val box = findContentBox(page)
    if (box == PixelBox(0, 0, page.width, page.height)) return page
    val width = box.right - box.left
    val height = box.bottom - box.top
    val out = IntArray(width * height)
    for (y in 0 until height) {
        page.argb.copyInto(out, y * width, (box.top + y) * page.width + box.left, (box.top + y) * page.width + box.right)
    }
    return PagePixels(width, height, out)
}

// ---- Reduce noise --------------------------------------------------------------------------

/**
 * Smooths grain while keeping lines sharp (a local-statistics, or Lee, filter): round each pixel
 * (a box of 3×3 at Low, 5×5 at High) the brightness varies little where there's only grain and a
 * lot across a line or an edge. Each pixel is moved towards the box's average colour as far as
 * that variation is small compared with the grain allowed for, so flat areas (specks included)
 * are evened out and lines are kept. The averages come from running sums, so the cost doesn't
 * grow with the box.
 */
fun reduceNoise(page: PagePixels, level: ComicPictureLevel): PagePixels = when (level) {
    ComicPictureLevel.OFF -> page
    ComicPictureLevel.LOW -> smoothGrain(page, radius = 1, grain = 22)
    ComicPictureLevel.HIGH -> smoothGrain(page, radius = 2, grain = 40)
}

private fun smoothGrain(page: PagePixels, radius: Int, grain: Int): PagePixels {
    val w = page.width
    val h = page.height
    val n = (2 * radius + 1) * (2 * radius + 1)
    val average = boxBlurColours(page, radius)
    val brightness = IntArray(page.argb.size) { luma(page.argb[it]) }
    val sums = boxSumPlane(brightness, w, h, radius)
    for (i in brightness.indices) brightness[i] *= brightness[i]
    val squares = boxSumPlane(brightness, w, h, radius)
    // Variances times n², so everything stays in whole numbers.
    val allowed = (grain * grain * n * n).toFloat()
    val out = IntArray(page.argb.size)
    for (i in out.indices) {
        val s = sums[i]
        val variance = (n * squares[i] - s * s).coerceAtLeast(0).toFloat()
        val keep = variance / (variance + allowed)
        val c = page.argb[i]
        val m = average[i]
        out[i] = (c and ALPHA) or
            (towards(c shr 16 and 0xFF, m shr 16 and 0xFF, keep) shl 16) or
            (towards(c shr 8 and 0xFF, m shr 8 and 0xFF, keep) shl 8) or
            towards(c and 0xFF, m and 0xFF, keep)
    }
    return PagePixels(w, h, out)
}

private fun towards(value: Int, average: Int, keep: Float): Int =
    (average + (value - average) * keep + 0.5f).toInt().coerceIn(0, 255)

/** Each value's (2·[radius]+1)² box summed (edges repeated), as two passes of running sums. */
internal fun boxSumPlane(plane: IntArray, w: Int, h: Int, radius: Int): IntArray {
    val across = IntArray(w * h)
    for (y in 0 until h) {
        val row = y * w
        var s = 0
        for (k in -radius..radius) s += plane[row + k.coerceIn(0, w - 1)]
        for (x in 0 until w) {
            across[row + x] = s
            s += plane[row + min(w - 1, x + radius + 1)] - plane[row + max(0, x - radius)]
        }
    }
    val out = IntArray(w * h)
    val sums = IntArray(w)
    for (k in -radius..radius) {
        val row = k.coerceIn(0, h - 1) * w
        for (x in 0 until w) sums[x] += across[row + x]
    }
    for (y in 0 until h) {
        val row = y * w
        val gone = max(0, y - radius) * w
        val next = min(h - 1, y + radius + 1) * w
        for (x in 0 until w) {
            out[row + x] = sums[x]
            sums[x] += across[next + x] - across[gone + x]
        }
    }
    return out
}

// ---- Restore faded pages ------------------------------------------------------------------

/**
 * Makes yellowed paper white and faded ink dark: the paper's colour (the brightest twentieth of
 * the page, averaged) becomes white and the ink's (the darkest hundredth) black, each colour
 * channel stretched between them. A page whose brightest part is strongly coloured (a blue sky,
 * not paper) is only stretched in brightness, so its colours don't shift. Measured on a sample
 * of the pixels, applied through one lookup table per channel.
 */
fun restoreFaded(page: PagePixels): PagePixels {
    val stride = max(1, page.argb.size / 200_000)
    val histogram = IntArray(256)
    var samples = 0
    for (i in page.argb.indices step stride) {
        histogram[luma(page.argb[i])]++
        samples++
    }
    val paperFrom = lumaAtShare(histogram, samples, 0.95f)
    val inkTo = lumaAtShare(histogram, samples, 0.01f)
    val paper = LongArray(3)
    val ink = LongArray(3)
    var paperCount = 0
    var inkCount = 0
    for (i in page.argb.indices step stride) {
        val c = page.argb[i]
        val l = luma(c)
        if (l >= paperFrom) {
            paper[0] += (c shr 16 and 0xFF).toLong(); paper[1] += (c shr 8 and 0xFF).toLong(); paper[2] += (c and 0xFF).toLong()
            paperCount++
        }
        if (l <= inkTo) {
            ink[0] += (c shr 16 and 0xFF).toLong(); ink[1] += (c shr 8 and 0xFF).toLong(); ink[2] += (c and 0xFF).toLong()
            inkCount++
        }
    }
    if (paperCount == 0 || inkCount == 0) return page
    var white = IntArray(3) { (paper[it] / paperCount).toInt() }
    var black = IntArray(3) { (ink[it] / inkCount).toInt() }
    val brightest = white.max()
    if (brightest < 96 || (brightest - white.min()) * 100 > brightest * 35) {
        // Not paper-coloured: stretch brightness only.
        val level = (white[0] * 299 + white[1] * 587 + white[2] * 114) / 1000
        white = IntArray(3) { max(level, 96) }
        val dark = (black[0] * 299 + black[1] * 587 + black[2] * 114) / 1000
        black = IntArray(3) { dark }
    }
    val tables = Array(3) { channel ->
        val hi = white[channel].coerceIn(64, 255)
        val lo = black[channel].coerceIn(0, hi - 48)
        IntArray(256) { v -> ((v - lo) * 255f / (hi - lo)).roundToInt().coerceIn(0, 255) }
    }
    val red = tables[0]
    val green = tables[1]
    val blue = tables[2]
    val out = IntArray(page.argb.size)
    for (i in out.indices) {
        val c = page.argb[i]
        out[i] = (c and ALPHA) or (red[c shr 16 and 0xFF] shl 16) or (green[c shr 8 and 0xFF] shl 8) or blue[c and 0xFF]
    }
    return PagePixels(page.width, page.height, out)
}

/** The brightness below which [share] of the samples fall. */
private fun lumaAtShare(histogram: IntArray, samples: Int, share: Float): Int {
    val target = (samples * share).toInt()
    var seen = 0
    for (v in 0..255) {
        seen += histogram[v]
        if (seen > target) return v
    }
    return 255
}

// ---- Sharpen --------------------------------------------------------------------------------

/**
 * An unsharp mask on brightness only (so colours don't fringe): each pixel moves away from the
 * average brightness round it — a 3×3 box and a gentle push at Low, 5×5 and a stronger one at
 * High. Differences of a few steps are left alone, so flat paper doesn't get grainy.
 */
fun sharpen(page: PagePixels, level: ComicPictureLevel): PagePixels {
    val (radius, amount) = when (level) {
        ComicPictureLevel.OFF -> return page
        ComicPictureLevel.LOW -> 1 to 0.8f
        ComicPictureLevel.HIGH -> 2 to 1.4f
    }
    val brightness = IntArray(page.argb.size) { luma(page.argb[it]) }
    val blurred = boxBlurPlane(brightness, page.width, page.height, radius)
    val push = (amount * 256).toInt()
    val out = IntArray(page.argb.size)
    for (i in out.indices) {
        val c = page.argb[i]
        val d = brightness[i] - blurred[i]
        if (abs(d) <= SHARPEN_IGNORE) {
            out[i] = c
            continue
        }
        val shift = d * push / 256
        out[i] = (c and ALPHA) or
            (((c shr 16 and 0xFF) + shift).coerceIn(0, 255) shl 16) or
            (((c shr 8 and 0xFF) + shift).coerceIn(0, 255) shl 8) or
            ((c and 0xFF) + shift).coerceIn(0, 255)
    }
    return PagePixels(page.width, page.height, out)
}

/** Brightness differences this small are grain, not detail: sharpening them makes paper speckled. */
private const val SHARPEN_IGNORE = 4

// ---- Shared pieces ----------------------------------------------------------------------------

private const val ALPHA = -0x1000000 // 0xFF000000

/** Brightness 0–255 (Rec. 601 weights, in integers). */
internal fun luma(argb: Int): Int =
    ((argb shr 16 and 0xFF) * 77 + (argb shr 8 and 0xFF) * 150 + (argb and 0xFF) * 29) shr 8

/**
 * Each pixel's colour averaged over the (2·[radius]+1)² box round it (edges repeated), as two
 * passes of running sums: along the rows, then down the columns a row at a time.
 */
internal fun boxBlurColours(page: PagePixels, radius: Int): IntArray {
    val w = page.width
    val h = page.height
    val n = 2 * radius + 1
    val scale = ((1 shl 16) + n - 1) / n
    val across = IntArray(w * h)
    for (y in 0 until h) {
        val row = y * w
        var r = 0
        var g = 0
        var b = 0
        for (k in -radius..radius) {
            val c = page.argb[row + k.coerceIn(0, w - 1)]
            r += c shr 16 and 0xFF; g += c shr 8 and 0xFF; b += c and 0xFF
        }
        for (x in 0 until w) {
            across[row + x] = ((r * scale) shr 16 shl 16) or ((g * scale) shr 16 shl 8) or ((b * scale) shr 16)
            val gone = page.argb[row + max(0, x - radius)]
            val next = page.argb[row + min(w - 1, x + radius + 1)]
            r += (next shr 16 and 0xFF) - (gone shr 16 and 0xFF)
            g += (next shr 8 and 0xFF) - (gone shr 8 and 0xFF)
            b += (next and 0xFF) - (gone and 0xFF)
        }
    }
    val out = IntArray(w * h)
    val r = IntArray(w)
    val g = IntArray(w)
    val b = IntArray(w)
    for (k in -radius..radius) {
        val row = k.coerceIn(0, h - 1) * w
        for (x in 0 until w) {
            val c = across[row + x]
            r[x] += c shr 16 and 0xFF; g[x] += c shr 8 and 0xFF; b[x] += c and 0xFF
        }
    }
    for (y in 0 until h) {
        val row = y * w
        val gone = max(0, y - radius) * w
        val next = min(h - 1, y + radius + 1) * w
        for (x in 0 until w) {
            out[row + x] = ((r[x] * scale) shr 16 shl 16) or ((g[x] * scale) shr 16 shl 8) or ((b[x] * scale) shr 16)
            val o = across[gone + x]
            val c = across[next + x]
            r[x] += (c shr 16 and 0xFF) - (o shr 16 and 0xFF)
            g[x] += (c shr 8 and 0xFF) - (o shr 8 and 0xFF)
            b[x] += (c and 0xFF) - (o and 0xFF)
        }
    }
    return out
}

/** [boxBlurColours] for one channel of values 0–255. */
internal fun boxBlurPlane(plane: IntArray, w: Int, h: Int, radius: Int): IntArray {
    val n = 2 * radius + 1
    val scale = ((1 shl 16) + n - 1) / n
    val across = IntArray(w * h)
    for (y in 0 until h) {
        val row = y * w
        var s = 0
        for (k in -radius..radius) s += plane[row + k.coerceIn(0, w - 1)]
        for (x in 0 until w) {
            across[row + x] = (s * scale) shr 16
            s += plane[row + min(w - 1, x + radius + 1)] - plane[row + max(0, x - radius)]
        }
    }
    val out = IntArray(w * h)
    val sums = IntArray(w)
    for (k in -radius..radius) {
        val row = k.coerceIn(0, h - 1) * w
        for (x in 0 until w) sums[x] += across[row + x]
    }
    for (y in 0 until h) {
        val row = y * w
        val gone = max(0, y - radius) * w
        val next = min(h - 1, y + radius + 1) * w
        for (x in 0 until w) {
            out[row + x] = (sums[x] * scale) shr 16
            sums[x] += across[next + x] - across[gone + x]
        }
    }
    return out
}

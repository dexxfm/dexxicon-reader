package net.dexxicon.reader.shared.reader.comic

import kotlin.math.abs
import kotlin.math.sqrt
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame
import kotlin.test.assertTrue
import net.dexxicon.reader.core.datastore.ComicPicture
import net.dexxicon.reader.core.datastore.ComicPictureLevel

/** issue #622 — the picture filters on small made-up pages. */
class ComicPictureFiltersTest {
    private fun rgb(r: Int, g: Int, b: Int) = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
    private fun grey(v: Int) = rgb(v, v, v)
    private fun red(c: Int) = c shr 16 and 0xFF
    private fun green(c: Int) = c shr 8 and 0xFF
    private fun blue(c: Int) = c and 0xFF

    private fun page(width: Int, height: Int, colour: (x: Int, y: Int) -> Int) =
        PagePixels(width, height, IntArray(width * height) { colour(it % width, it / width) })

    /** Yellowed paper with a dark box (the "art") from 60,80 to 340,520 of a 400×600 page. */
    private fun scan(paper: Int = rgb(226, 210, 176), ink: Int = rgb(70, 64, 58)) = page(400, 600) { x, y ->
        val inArt = x in 60 until 340 && y in 80 until 520
        val outline = inArt && (x < 64 || x >= 336 || y < 84 || y >= 516)
        when {
            outline -> ink
            inArt -> if ((x / 20 + y / 20) % 2 == 0) rgb(200, 120, 80) else paper
            else -> paper
        }
    }

    @Test
    fun trimFindsTheArtAndLeavesALittleMargin() {
        val box = findContentBox(scan())
        // Margin of 2 px (the page's shorter side / 200); the art itself must be inside.
        assertTrue(box.left in 50..60, "left ${box.left}")
        assertTrue(box.top in 70..80, "top ${box.top}")
        assertTrue(box.right in 340..350, "right ${box.right}")
        assertTrue(box.bottom in 520..530, "bottom ${box.bottom}")

        val trimmed = trimBorders(scan())
        assertEquals(box.right - box.left, trimmed.width)
        assertEquals(box.bottom - box.top, trimmed.height)
    }

    @Test
    fun trimCutsAScannersBlackEdgeToo() {
        // A black edge down the left and along the bottom, a soft rim, paper, then solid art.
        val page = page(300, 400) { x, y ->
            when {
                x < 20 || y > 380 -> grey(10)
                // The scan's soft rim between the black and the paper.
                x < 22 || y > 378 -> grey(120)
                x in 50..250 && y in 60..340 -> grey(40)
                else -> grey(235)
            }
        }
        assertEquals(PixelBox(48, 58, 253, 343), findContentBox(page))
    }

    @Test
    fun trimKeepsAPanelsFrame() {
        // Paper, then a whole-page panel with a dark frame and lighter art inside.
        val page = page(300, 400) { x, y ->
            when {
                x !in 30..269 || y !in 40..359 -> grey(230)
                x < 34 || x > 265 || y < 44 || y > 355 -> grey(20)
                else -> grey(150 + (x * 7 + y * 3) % 60)
            }
        }
        assertEquals(PixelBox(28, 38, 272, 362), findContentBox(page))
    }

    @Test
    fun trimLeavesAPageWithoutBordersAlone() {
        val full = page(200, 300) { x, y -> if ((x / 10 + y / 10) % 2 == 0) grey(20) else grey(230) }
        assertSame(full, trimBorders(full))
    }

    @Test
    fun trimNeverCutsMoreThanAQuarterASide() {
        val blank = page(200, 200) { _, _ -> grey(240) }
        val box = findContentBox(blank)
        assertTrue(box.left <= 50 && box.top <= 50 && box.right >= 150 && box.bottom >= 150, "$box")
    }

    @Test
    fun restoreMakesThePaperWhiteAndTheInkBlack() {
        val restored = restoreFaded(scan())
        val paper = restored.argb[10 * 400 + 10]
        assertTrue(red(paper) >= 250 && green(paper) >= 250 && blue(paper) >= 250, "paper ${paper.toUInt().toString(16)}")
        val ink = restored.argb[300 * 400 + 61]
        assertTrue(red(ink) <= 5 && green(ink) <= 5 && blue(ink) <= 5, "ink ${ink.toUInt().toString(16)}")
        // The art's colour is stretched, not lost: still clearly orange.
        val art = restored.argb[85 * 400 + 85]
        assertTrue(red(art) > green(art) + 40 && green(art) > blue(art), "art ${art.toUInt().toString(16)}")
    }

    @Test
    fun restoreDoesNotTintAPageWhoseBrightestPartIsColoured() {
        // A night sky with a blue glow: stretching each channel to white would turn it grey.
        val sky = page(100, 100) { x, _ -> if (x < 50) rgb(40, 60, 200) else rgb(10, 12, 40) }
        val restored = restoreFaded(sky)
        val glow = restored.argb[10]
        assertTrue(blue(glow) > red(glow) + 100, "glow ${glow.toUInt().toString(16)}")
    }

    @Test
    fun restoreLeavesAGoodPageAsItIs() {
        val clean = page(100, 100) { x, _ -> if (x < 10) grey(0) else grey(255) }
        val restored = restoreFaded(clean)
        assertEquals(clean.argb.toList(), restored.argb.toList())
    }

    private fun noisyFlat(seed: Int = 1): PagePixels {
        val random = Random(seed)
        return page(120, 120) { _, _ -> grey((180 + random.nextInt(-14, 15)).coerceIn(0, 255)) }
    }

    private fun spread(page: PagePixels): Double {
        val values = page.argb.map { green(it).toDouble() }
        val mean = values.average()
        return sqrt(values.sumOf { (it - mean) * (it - mean) } / values.size)
    }

    @Test
    fun noiseReductionSmoothsGrainMoreAtHigh() {
        val noisy = noisyFlat()
        val low = reduceNoise(noisy, ComicPictureLevel.LOW)
        val high = reduceNoise(noisy, ComicPictureLevel.HIGH)
        assertTrue(spread(low) < spread(noisy) * 0.75, "low ${spread(low)} vs ${spread(noisy)}")
        assertTrue(spread(high) < spread(low), "high ${spread(high)} vs low ${spread(low)}")
        assertSame(noisy, reduceNoise(noisy, ComicPictureLevel.OFF))
    }

    @Test
    fun noiseReductionKeepsLinesSharp() {
        val lines = page(60, 60) { x, _ -> if (x in 30..31) grey(20) else grey(230) }
        val out = reduceNoise(lines, ComicPictureLevel.HIGH)
        // The line stays dark and the paper beside it light (a little softening is allowed).
        assertTrue(green(out.argb[10 * 60 + 30]) < 50, "line ${green(out.argb[10 * 60 + 30])}")
        assertTrue(green(out.argb[10 * 60 + 28]) > 210, "beside ${green(out.argb[10 * 60 + 28])}")
        assertEquals(230, green(out.argb[10 * 60 + 10]))

        // A lone speck on flat paper is evened out.
        val speck = page(30, 30) { x, y -> if (x == 15 && y == 15) grey(150) else grey(200) }
        assertTrue(green(reduceNoise(speck, ComicPictureLevel.HIGH).argb[15 * 30 + 15]) > 185)
    }

    @Test
    fun sharpenRaisesTheContrastOfAnEdgeAndLeavesFlatAreasAlone() {
        // A soft edge: 100 → 160 over a few pixels.
        val soft = page(40, 10) { x, _ -> grey((100 + (x - 18).coerceIn(0, 4) * 15)) }
        val low = sharpen(soft, ComicPictureLevel.LOW)
        val high = sharpen(soft, ComicPictureLevel.HIGH)
        val dark = green(soft.argb[18])
        assertTrue(green(low.argb[18]) < dark, "low dark side ${green(low.argb[18])}")
        assertTrue(green(high.argb[18]) <= green(low.argb[18]))
        val light = green(soft.argb[22])
        assertTrue(green(high.argb[22]) > light, "high light side ${green(high.argb[22])}")
        assertEquals(green(soft.argb[2]), green(high.argb[2]))
        assertSame(soft, sharpen(soft, ComicPictureLevel.OFF))
    }

    @Test
    fun filtersRunInOrderBordersNoiseColoursSharpen() {
        val steps = mutableListOf<ComicPictureStep>()
        val picture = ComicPicture(
            trimBorders = true,
            restoreFaded = true,
            sharpen = ComicPictureLevel.LOW,
            reduceNoise = ComicPictureLevel.LOW,
        )
        val out = applyComicPicture(scan(), picture) { step, _ -> steps += step }
        assertEquals(
            listOf(ComicPictureStep.TRIM, ComicPictureStep.NOISE, ComicPictureStep.COLOURS, ComicPictureStep.SHARPEN),
            steps,
        )
        assertTrue(out.width < 400 && out.height < 600)
    }

    @Test
    fun noFiltersGiveThePageBack() {
        val page = scan()
        assertSame(page, applyComicPicture(page, ComicPicture.ORIGINAL))
    }

    @Test
    fun boxBlurAveragesAndKeepsFlatValues() {
        val flat = page(9, 7) { _, _ -> rgb(255, 128, 0) }
        assertEquals(flat.argb.map { it and 0xFFFFFF }, boxBlurColours(flat, 2).map { it and 0xFFFFFF })
        assertEquals(listOf(0, 90, 90, 90, 0), boxSumPlane(IntArray(5) { if (it == 2) 90 else 0 }, 5, 1, 1).map { it / 3 })
        val plane = IntArray(5) { if (it == 2) 90 else 0 }
        val blurred = boxBlurPlane(plane, 5, 1, 1)
        assertEquals(listOf(0, 30, 30, 30, 0), blurred.toList())
        assertTrue(abs(luma(grey(200)) - 200) <= 1)
    }
}

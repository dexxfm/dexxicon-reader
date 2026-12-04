package net.dexxicon.reader.feature.reader.epub

import android.graphics.Rect
import android.view.View
import android.view.ViewGroup
import android.webkit.WebView

/**
 * issue #479 — a fixed-layout EPUB page shown whole on Android.
 *
 * Readium Android lays each fixed-layout page out in a WebView as wide as its slot (half the
 * screen in a spread) and as tall as the page then is at that width, centred in the slot. A page
 * taller than its slot — a portrait page on a landscape tablet, or either half of a spread — runs
 * off the top and bottom and is cut off. Readium won't change that navigator
 * (readium/kotlin-toolkit #666, "not planned"); iOS already shows these pages whole.
 *
 * So each page's WebView is drawn scaled down until the whole page fits the slot's height: centred
 * on its own, or against the middle of the screen in a spread so the two pages still meet. Only the
 * drawing is scaled (taps are mapped through it), so Readium's layout is untouched and this runs
 * safely on every layout pass, following rotation and a change between one page and two. A page
 * that already fits is drawn as Readium lays it out.
 */
internal fun fitFixedLayoutPages(root: View) {
    root.forEachDescendant { layout ->
        if (layout !is ViewGroup || layout.javaClass.name != FXL_LAYOUT) return@forEachDescendant
        if (layout.width == 0 || layout.height == 0) return@forEachDescendant
        val pages = buildList { layout.forEachDescendant { if (it is WebView) add(it) } }
        for (page in pages) {
            if (page.width == 0 || page.height == 0) continue
            val box = Rect(0, 0, page.width, page.height)
            layout.offsetDescendantRectToMyCoords(page, box)
            val side = when {
                pages.size < 2 -> PageSide.ALONE
                box.centerX() < layout.width / 2 -> PageSide.LEFT
                else -> PageSide.RIGHT
            }
            val fit = fixedPageFit(layout.width, layout.height, box.left, box.top, box.width(), box.height(), side)
            if (page.scaleX != fit.scale || page.pivotX != fit.pivotX || page.pivotY != fit.pivotY) {
                page.pivotX = fit.pivotX
                page.pivotY = fit.pivotY
                page.scaleX = fit.scale
                page.scaleY = fit.scale
            }
        }
    }
}

internal enum class PageSide { ALONE, LEFT, RIGHT }

/** How a page's WebView is drawn: [scale] about ([pivotX], [pivotY]), in the WebView's own pixels. */
internal data class PageFit(val scale: Float, val pivotX: Float, val pivotY: Float)

/**
 * The scale that fits a page of [width] × [height], laid out at ([left], [top]) in a slot of
 * [slotWidth] × [slotHeight], into the slot's height — never larger than it is — and the pivot
 * that puts it where it belongs once scaled: centred top to bottom; centred across the slot on its
 * own, or, in a spread, with its inner edge (the left page's right, the right page's left) kept
 * where it is, in the middle.
 */
internal fun fixedPageFit(
    slotWidth: Int,
    slotHeight: Int,
    left: Int,
    top: Int,
    width: Int,
    height: Int,
    side: PageSide,
): PageFit {
    val scale = if (height > slotHeight && slotHeight > 0) slotHeight.toFloat() / height else 1f
    if (scale >= 1f) return PageFit(1f, width / 2f, height / 2f)
    val shrink = 1f - scale
    // Scaled about a pivot p, an edge at e moves to e + p·(1 − scale); solve for the p that lands it.
    val pivotY = ((slotHeight - height * scale) / 2f - top) / shrink
    val pivotX = when (side) {
        PageSide.ALONE -> ((slotWidth - width * scale) / 2f - left) / shrink
        PageSide.LEFT -> width.toFloat()
        PageSide.RIGHT -> 0f
    }
    return PageFit(scale, pivotX, pivotY)
}

/**
 * Readium's zoomable holder of a fixed-layout page or spread. It is internal to Readium, so it is
 * matched by name; R8 keeps the name, as it does for every custom view inflated from layout XML.
 */
private const val FXL_LAYOUT = "org.readium.r2.navigator.epub.fxl.R2FXLLayout"

private fun View.forEachDescendant(action: (View) -> Unit) {
    action(this)
    if (this is ViewGroup) {
        for (i in 0 until childCount) getChildAt(i).forEachDescendant(action)
    }
}

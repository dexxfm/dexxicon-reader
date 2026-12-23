package net.dexxicon.reader.shared.reader.epub

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt
import net.dexxicon.reader.core.designsystem.theme.Pill
import net.dexxicon.reader.core.designsystem.theme.einkBorder
import net.dexxicon.reader.core.designsystem.theme.einkShadow
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * issue #615 — where a contents entry starts, as a Readium position (1-based). [sharedFile] is
 * true when more contents entries start in the same file (`file.xhtml#fragment`), so a page in it
 * may belong to a later one than [title].
 */
data class EpubChapterMark(val title: String, val position: Int, val depth: Int = 0, val sharedFile: Boolean = false)

/**
 * issue #615 — the EPUB reader's scrub bar: a slider, as at the bottom of the PDF and comic
 * readers, with a mark where each top-level chapter starts. Pages are Readium positions, the same
 * "Page" the bookmarks list shows. issue #687 — the page and chapter text above the slider went
 * (the footer bar shows them); [label] is what screen readers hear.
 */
object EpubScrub {
    /** Whether there is anything to scrub through. */
    fun shown(position: Int?, count: Int): Boolean = position != null && count > 1

    fun label(position: Int, count: Int): String = "Page ${position.coerceIn(1, count)} of $count"

    /** The page a slider value lands on. */
    fun positionAt(value: Float, count: Int): Int = value.roundToInt().coerceIn(1, maxOf(count, 1))

    /** Where [position] sits along the track, 0 at the first page and 1 at the last. */
    fun fraction(position: Int, count: Int): Float =
        if (count <= 1) 0f else ((position.coerceIn(1, count) - 1).toFloat() / (count - 1))

    /**
     * Each contents entry's start: the first position in its file (an anchor inside a file can't
     * be placed more finely without laying the file out). [tocHrefs] runs alongside [toc];
     * [positionHrefs] is each position's file, in reading order. When entries share a start, the
     * first one (the parent, in contents order) names it.
     */
    fun chapterMarks(toc: List<TocEntry>, tocHrefs: List<String>, positionHrefs: List<String>): List<EpubChapterMark> {
        val firstPosition = HashMap<String, Int>()
        positionHrefs.forEachIndexed { i, href -> firstPosition.getOrPut(href.substringBefore('#')) { i + 1 } }
        return toc.zip(tocHrefs)
            .mapNotNull { (entry, href) ->
                firstPosition[href.substringBefore('#')]?.let { EpubChapterMark(entry.title, it, entry.depth) }
            }
            .groupBy { it.position }
            .map { (_, sameStart) -> sameStart.first().copy(sharedFile = sameStart.size > 1) }
            .sortedBy { it.position }
    }

    /** The chapter [position] is in: the last one starting at or before it. */
    fun chapterAt(marks: List<EpubChapterMark>, position: Int): EpubChapterMark? = marks.lastOrNull { it.position <= position }

    /**
     * issue #692 — the chapter name shown over the slider while it's dragged: the chapter the
     * [dragged] page is in, on one line. Null when nothing is being dragged, the page comes before
     * the first contents entry, or that chapter has no title. Null too when that chapter's file
     * holds several contents entries: the page can't be placed among them, and naming the first
     * would often be wrong.
     */
    fun dragLabel(marks: List<EpubChapterMark>, dragged: Int?): String? =
        dragged?.let { chapterAt(marks, it) }
            ?.takeUnless { it.sharedFile }
            ?.title?.replace(WHITESPACE, " ")?.trim()?.takeIf { it.isNotEmpty() }

    private val WHITESPACE = Regex("\\s+")

    /** Where the track's chapter marks go: top-level chapters, not the very start of the book. */
    fun tickFractions(marks: List<EpubChapterMark>, count: Int): List<Float> =
        marks.filter { it.depth == 0 && it.position > 1 }.map { fraction(it.position, count) }

    /** Readium's 1-based `locations.position` from a serialised locator, if it has one. */
    fun positionOf(locatorJson: String?): Int? = locatorJson?.let { json ->
        runCatching {
            Json.parseToJsonElement(json).jsonObject["locations"]?.jsonObject?.get("position")?.jsonPrimitive?.intOrNull
        }.getOrNull()
    }
}

/**
 * Dragging only moves the thumb (and names the chapter it's over); the book jumps when the thumb
 * is let go, since every jump can load another chapter. The thumb stays where it was dropped until
 * the reader reports the new page. [onDraggingChange] hears when a drag starts and ends.
 */
@Composable
internal fun EpubScrubBar(
    position: Int,
    count: Int,
    chapters: List<EpubChapterMark>,
    onGoToPosition: (Int) -> Unit,
    modifier: Modifier = Modifier,
    onDraggingChange: (Boolean) -> Unit = {},
) {
    var dragged by remember { mutableStateOf<Int?>(null) }
    var sent by remember { mutableStateOf<Int?>(null) }
    LaunchedEffect(position) { sent = null }
    val dragging = dragged != null
    LaunchedEffect(dragging) { onDraggingChange(dragging) }
    // A bar put away mid-drag (the controls hidden) doesn't leave the drag on.
    DisposableEffect(Unit) { onDispose { onDraggingChange(false) } }
    val shownPosition = dragged ?: sent ?: position
    val pageLabel = EpubScrub.label(shownPosition, count)
    val chapter = EpubScrub.chapterAt(chapters, shownPosition)?.title?.takeIf { it.isNotBlank() }
    val dragLabel = EpubScrub.dragLabel(chapters, dragged)
    val ticks = remember(chapters, count) { EpubScrub.tickFractions(chapters, count) }
    val activeDot = MaterialTheme.colorScheme.onPrimary
    val inactiveDot = MaterialTheme.colorScheme.onSurfaceVariant
    // issue #306 — clear of the navigation bar and, in landscape, the camera cutout.
    Column(
        modifier
            .fillMaxWidth()
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom))
            .padding(horizontal = 16.dp, vertical = 8.dp),
    ) {
        // issue #687 — no "Page X of Y" row above the slider: the footer bar shows the page and
        // chapter. Screen readers still hear both from the slider.
        // issue #692 — while the thumb is dragged, the chapter it would land in, in a pill over the
        // page just above the slider. It takes no height of its own, so the bar (and the page laid
        // out above it) doesn't change size. It comes and goes without animating, as on e-ink.
        if (dragLabel != null) {
            Box(
                Modifier.fillMaxWidth().height(0.dp).wrapContentHeight(Alignment.Bottom, unbounded = true),
                contentAlignment = Alignment.BottomCenter,
            ) {
                Surface(
                    shape = Pill,
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                    shadowElevation = einkShadow(6.dp),
                    border = einkBorder(),
                    // The slider already tells screen readers the chapter.
                    modifier = Modifier.widthIn(max = 480.dp).clearAndSetSemantics {},
                ) {
                    Text(
                        dragLabel,
                        style = MaterialTheme.typography.bodyMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(horizontal = 18.dp, vertical = 10.dp),
                    )
                }
            }
        }
        // The plain Slider, as the PDF and comic readers use: shared compiles against Compose
        // Multiplatform's Material3, Android runs the BOM's newer one, and the custom-track overload
        // isn't the same method in both (NoSuchMethodError). The marks are drawn over it instead.
        Box {
            Slider(
                value = shownPosition.coerceIn(1, count).toFloat(),
                onValueChange = { v -> dragged = EpubScrub.positionAt(v, count) },
                onValueChangeFinished = {
                    dragged?.let { target ->
                        if (target != position) {
                            sent = target
                            onGoToPosition(target)
                        }
                    }
                    dragged = null
                },
                valueRange = 1f..count.toFloat(),
                modifier = Modifier.fillMaxWidth().semantics {
                    contentDescription = "Page slider"
                    stateDescription = if (chapter != null) "$pageLabel, $chapter" else pageLabel
                },
            )
            if (ticks.isNotEmpty()) {
                val reached = EpubScrub.fraction(shownPosition, count)
                Canvas(Modifier.matchParentSize()) {
                    // The thumb travels between half its width (4dp) in from each end.
                    val inset = TRACK_INSET.toPx()
                    val travel = size.width - 2 * inset
                    val thumbX = inset + reached * travel
                    val r = 2.dp.toPx()
                    ticks.forEach { f ->
                        val x = inset + f * travel
                        if (kotlin.math.abs(x - thumbX) > THUMB_CLEAR.toPx()) {
                            // issue #896 — on a phone in Arabic or Hebrew the slider starts on the right.
                            val at = if (layoutDirection == LayoutDirection.Rtl) size.width - x else x
                            drawCircle(if (f <= reached) activeDot else inactiveDot, r, Offset(at, size.height / 2))
                        }
                    }
                }
            }
        }
    }
}

private val TRACK_INSET = 2.dp
private val THUMB_CLEAR = 8.dp

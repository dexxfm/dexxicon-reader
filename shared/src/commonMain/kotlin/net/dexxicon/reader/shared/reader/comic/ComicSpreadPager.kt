package net.dexxicon.reader.shared.reader.comic

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerDefaults
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toSize
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import net.dexxicon.reader.core.datastore.ReaderDisplayPreferences
import net.dexxicon.reader.core.datastore.ReaderFitMode

/** Share of the width, at each side, where a tap turns the page. */
private const val EDGE_TAP_FRACTION = 0.28f

/** A Smart zoom swipe steps to the next panel past this distance, or a quick flick. */
private val PANEL_SWIPE_DISTANCE = 48.dp
private const val PANEL_SWIPE_VELOCITY = 450f

/**
 * The comic reader's pages (issue #464), shared by Android and iOS: a pager of spreads — one
 * page, or two side by side in Two-page layout — where each spread is a single zoomable
 * surface. Pinch, pan and double-tap move both pages of a spread together; a swipe turns the
 * page once the spread isn't zoomed in, or is panned to that edge already. Zoom resets on every
 * page turn.
 *
 * With Smart zoom on (issue #465), the panels of both pages are framed one at a time in
 * reading order; a swipe steps to the next panel, and past the last one turns the page (arriving
 * on the previous spread's last panel when going back). Double-tapping a panel frames it, and
 * stepping carries on from there; double-tapping the framed panel (or a gutter) shows the whole
 * spread again. A pinch leaves the panel view for free zoom until the next page or the next
 * double-tap on a panel.
 *
 * [onSpreadChanged] reports the spread showing whenever it changes (its leading page is the
 * reading position). [jumpRequest] moves straight to a page (the page slider).
 */
@Composable
fun ComicSpreadPager(
    pageCount: Int,
    cache: ComicPageCache,
    initialPage: Int,
    twoPage: Boolean,
    preferences: ReaderDisplayPreferences,
    jumpRequest: Int?,
    onJumpHandled: () -> Unit,
    onSpreadChanged: (ComicSpread) -> Unit,
    onToggleChrome: () -> Unit,
    modifier: Modifier = Modifier,
    /** issue #583 — set when the end of the book is offered: a page after the last one goes on to it. */
    onEnd: (() -> Unit)? = null,
) {
    val scope = rememberCoroutineScope()
    val hasEnd by rememberUpdatedState(onEnd != null)
    val end by rememberUpdatedState(onEnd)
    val rightToLeft = preferences.comicRightToLeft
    val fitWidth = !twoPage && preferences.comicFitMode == ReaderFitMode.PAGE_WIDTH
    val smartZoom = preferences.comicSmartZoom
    val tapNavigation = preferences.tapNavigation
    val widePages = cache.widePages
    val spreads = remember(pageCount, twoPage, widePages) { comicSpreads(pageCount, twoPage, widePages) }
    val currentSpreads by rememberUpdatedState(spreads)

    // The page being read — what a layout change (single/two-page, a wide page found) keeps
    // showing, since spread indexes shift under it.
    var anchorPage by remember { mutableIntStateOf(initialPage.coerceIn(1, maxOf(pageCount, 1))) }
    var reportedSpread by remember { mutableStateOf<ComicSpread?>(null) }
    val pagerState = rememberPagerState(initialPage = spreads.indexOfPage(anchorPage)) { currentSpreads.size + if (hasEnd) 1 else 0 }
    var viewport by remember { mutableStateOf(Size.Zero) }
    val zoom = remember { SpreadZoom(scope) }
    var arrivedForward by remember { mutableStateOf(true) }
    var panels by remember { mutableStateOf<List<Rect>>(emptyList()) }
    var panelIndex by remember { mutableIntStateOf(-1) }
    val framed = smartZoom && panelIndex >= 0

    fun visualPages(spread: ComicSpread) = if (rightToLeft) spread.pages.asReversed() else spread.pages
    fun baseOf(spread: ComicSpread) = spreadBaseRect(viewport, visualPages(spread).map(cache::aspect), fitWidth)
    fun report(spread: ComicSpread) {
        if (spread == reportedSpread) return
        reportedSpread = spread
        anchorPage = spread.first
        onSpreadChanged(spread)
    }

    // A new spread settled: reset zoom and report it.
    LaunchedEffect(pagerState) {
        var previous = pagerState.settledPage
        snapshotFlow { pagerState.settledPage }.collect { index ->
            if (hasEnd && index == currentSpreads.size) {
                end?.invoke()
                return@collect
            }
            val spread = currentSpreads.getOrNull(index) ?: return@collect
            arrivedForward = index >= previous
            previous = index
            zoom.reset()
            panelIndex = -1
            panels = emptyList()
            report(spread)
        }
    }

    // The spread list changed (layout switch, or a wide page found): keep showing the same page.
    LaunchedEffect(spreads) {
        val settled = spreads.getOrNull(pagerState.settledPage)
        if (settled != null && anchorPage in settled) {
            report(settled)
        } else if (spreads.isNotEmpty()) {
            pagerState.scrollToPage(spreads.indexOfPage(anchorPage))
        }
    }

    LaunchedEffect(jumpRequest) {
        val target = jumpRequest ?: return@LaunchedEffect
        anchorPage = target.coerceIn(1, maxOf(pageCount, 1))
        pagerState.scrollToPage(currentSpreads.indexOfPage(anchorPage))
        onJumpHandled()
    }

    // Keep the pages around the reader decoded: this spread, the next, the previous.
    val centre = pagerState.currentPage
    LaunchedEffect(centre, spreads) {
        val offsets = if (twoPage) listOf(0, 1, -1) else listOf(0, 1, -1, 2)
        cache.request(offsets.mapNotNull { spreads.getOrNull(centre + it) }.flatMap { it.pages })
    }

    // Smart zoom: find the settled spread's panels and frame the first (or, arriving backwards,
    // the last).
    val settledSpread = spreads.getOrNull(pagerState.settledPage)
    LaunchedEffect(settledSpread, smartZoom, rightToLeft) {
        if (!smartZoom || settledSpread == null) {
            if (panelIndex >= 0) {
                panelIndex = -1
                settledSpread?.let { zoom.animateTo(null, baseOf(it), viewport) }
            }
            panels = emptyList()
            return@LaunchedEffect
        }
        val byPage = settledSpread.pages.associateWith { cache.panels(it, rightToLeft) }
        val found = spreadPanels(settledSpread.pages, cache::aspect, { byPage[it].orEmpty() }, rightToLeft)
        panels = found
        panelIndex = when {
            found.isEmpty() -> -1
            arrivedForward -> 0
            else -> found.lastIndex
        }
    }
    LaunchedEffect(panelIndex, panels, viewport) {
        val spread = settledSpread ?: return@LaunchedEffect
        val target = panels.getOrNull(panelIndex) ?: return@LaunchedEffect
        val base = baseOf(spread)
        zoom.animateTo(frameTransform(target, base, viewport), base, viewport)
    }

    fun turn(forward: Boolean) {
        val target = pagerState.settledPage + if (forward) 1 else -1
        val last = spreads.lastIndex + if (hasEnd) 1 else 0
        if (target !in 0..last) return
        // issue #613 — "Instant": the next page appears without the slide.
        scope.launch {
            if (preferences.turnsInstantly) pagerState.scrollToPage(target) else pagerState.animateScrollToPage(target)
        }
    }

    HorizontalPager(
        state = pagerState,
        modifier = modifier.fillMaxSize().onSizeChanged { viewport = it.toSize() },
        reverseLayout = rightToLeft,
        beyondViewportPageCount = 1,
        userScrollEnabled = !framed,
        flingBehavior = PagerDefaults.flingBehavior(
            state = pagerState,
            snapPositionalThreshold = preferences.swipeSensitivity.commitFraction.coerceIn(0.05f, 0.95f),
        ),
        key = { index -> currentSpreads.getOrNull(index)?.first ?: -index },
    ) { index ->
        val spread = currentSpreads.getOrNull(index)
        if (spread == null) {
            if (index == currentSpreads.size) EndOfComicPage()
            return@HorizontalPager
        }
        val visual = visualPages(spread)
        val aspects = visual.map(cache::aspect)
        val base = spreadBaseRect(viewport, aspects, fitWidth)
        val active = index == pagerState.settledPage && !pagerState.isScrollInProgress
        val transform = if (index == pagerState.settledPage) {
            zoom.current(base, viewport)
        } else {
            identityTransform(base).clamped(base, viewport)
        }
        SpreadSurface(
            pages = visual,
            aspects = aspects,
            drawn = transform.drawnRect(base),
            cache = cache,
            gestures = SpreadGestures(
                isActive = { active },
                isFramed = { framed },
                canPan = { delta ->
                    val t = zoom.current(base, viewport)
                    if (abs(delta.x) >= abs(delta.y)) {
                        t.canPanHorizontally(delta.x, base, viewport)
                    } else {
                        t.overflowsVertically(base, viewport)
                    }
                },
                onPan = { delta -> zoom.snapTo(zoom.current(base, viewport).pannedBy(delta.x, delta.y, base, viewport)) },
                onPinch = { factor, centroid, pan ->
                    if (panelIndex >= 0) panelIndex = -1
                    zoom.snapTo(
                        zoom.current(base, viewport)
                            .zoomedAbout(factor, centroid, base, viewport)
                            .pannedBy(pan.x, pan.y, base, viewport),
                    )
                },
                onPanelSwipe = { physicallyForward ->
                    val forward = physicallyForward != rightToLeft
                    val next = panelIndex + if (forward) 1 else -1
                    if (next in panels.indices) panelIndex = next else turn(forward)
                },
                onTap = { position ->
                    val width = viewport.width
                    val zoomed = zoom.current(base, viewport).isZoomed
                    when {
                        smartZoom || !tapNavigation || zoomed || width <= 0f -> onToggleChrome()
                        position.x < width * EDGE_TAP_FRACTION -> turn(forward = false != rightToLeft)
                        position.x > width * (1 - EDGE_TAP_FRACTION) -> turn(forward = true != rightToLeft)
                        else -> onToggleChrome()
                    }
                },
                onDoubleTap = { position ->
                    val now = zoom.current(base, viewport)
                    val hit = if (smartZoom) panelAt(position, panels, now.drawnRect(base)) else -1
                    when {
                        // Smart zoom: frame the panel under the finger; stepping carries on from it.
                        hit >= 0 && hit != panelIndex -> panelIndex = hit
                        // The framed panel again, or a gutter while framed: back to the whole spread.
                        framed -> {
                            panelIndex = -1
                            zoom.animateTo(null, base, viewport)
                        }
                        else -> {
                            val target = now.doubleTapped(position, base, viewport)
                            zoom.animateTo(target.takeIf { it.isZoomed }, base, viewport)
                        }
                    }
                },
            ),
        )
    }
}

/** issue #583 — the page after the last one, shown for the moment before the end of the book opens. */
@Composable
private fun EndOfComicPage() {
    Column(
        Modifier.fillMaxSize().padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Text("The end", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.ExtraBold, color = MaterialTheme.colorScheme.onSurface)
        Text(
            "Review & what's next",
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 8.dp),
        )
    }
}

/** What a spread's gestures do — read at the moment of each gesture, so they always act on
 * the current zoom and layout. */
private class SpreadGestures(
    val isActive: () -> Boolean,
    val isFramed: () -> Boolean,
    val canPan: (Offset) -> Boolean,
    val onPan: (Offset) -> Unit,
    val onPinch: (factor: Float, centroid: Offset, pan: Offset) -> Unit,
    val onPanelSwipe: (physicallyForward: Boolean) -> Unit,
    val onTap: (Offset) -> Unit,
    val onDoubleTap: (Offset) -> Unit,
)

private enum class DragMode { PAN, PANEL_SWIPE }

@Composable
private fun SpreadSurface(
    pages: List<Int>,
    aspects: List<Float>,
    drawn: Rect,
    cache: ComicPageCache,
    gestures: SpreadGestures,
) {
    val current by rememberUpdatedState(gestures)
    val density = LocalDensity.current
    val pageRects = spreadPageRects(drawn, aspects)
    Box(
        Modifier
            .fillMaxSize()
            .clipToBounds()
            .semantics { contentDescription = pages.joinToString(prefix = "Page ", separator = " and ") }
            .pointerInput(Unit) {
                detectTapGestures(
                    onTap = { if (current.isActive()) current.onTap(it) },
                    onDoubleTap = { if (current.isActive()) current.onDoubleTap(it) },
                )
            }
            .pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    if (!current.isActive()) return@awaitEachGesture
                    val velocity = VelocityTracker().apply { addPosition(down.uptimeMillis, down.position) }
                    var mode: DragMode? = null
                    var pinched = false
                    var travel = Offset.Zero
                    var swipeDx = 0f
                    while (true) {
                        val event = awaitPointerEvent()
                        val pressed = event.changes.filter { it.pressed }
                        if (pressed.isEmpty()) break
                        if (pressed.size >= 2) {
                            pinched = true
                            current.onPinch(event.calculateZoom(), event.calculateCentroid(useCurrent = true), event.calculatePan())
                            event.changes.forEach { it.consume() }
                            continue
                        }
                        val change = pressed.first()
                        val delta = change.positionChange()
                        if (pinched) {
                            // One finger left after a pinch: keep panning the zoomed spread.
                            current.onPan(delta)
                            change.consume()
                            continue
                        }
                        velocity.addPosition(change.uptimeMillis, change.position)
                        if (mode == null) {
                            if (change.isConsumed) break // the pager took this drag
                            travel += delta
                            if (travel.getDistance() < viewConfiguration.touchSlop) continue
                            mode = when {
                                current.isFramed() -> DragMode.PANEL_SWIPE
                                current.canPan(travel) -> DragMode.PAN
                                else -> null
                            }
                            // Nothing to pan that way: leave the drag to the pager (a page turn).
                            if (mode == null) break
                            if (mode == DragMode.PAN) current.onPan(travel) else swipeDx += travel.x
                            change.consume()
                            continue
                        }
                        when (mode) {
                            DragMode.PAN -> current.onPan(delta)
                            DragMode.PANEL_SWIPE -> swipeDx += delta.x
                        }
                        change.consume()
                    }
                    if (mode == DragMode.PANEL_SWIPE) {
                        val vx = velocity.calculateVelocity().x
                        if (abs(swipeDx) >= PANEL_SWIPE_DISTANCE.toPx() || abs(vx) >= PANEL_SWIPE_VELOCITY) {
                            current.onPanelSwipe(if (abs(swipeDx) >= 1f) swipeDx < 0 else vx < 0)
                        }
                    }
                }
            },
    ) {
        Canvas(Modifier.fillMaxSize()) {
            pages.forEachIndexed { i, page ->
                val image = cache.image(page) ?: return@forEachIndexed
                val rect = pageRects.getOrNull(i) ?: return@forEachIndexed
                val left = rect.left.roundToInt()
                val top = rect.top.roundToInt()
                drawImage(
                    image = image,
                    srcOffset = IntOffset.Zero,
                    srcSize = IntSize(image.width, image.height),
                    dstOffset = IntOffset(left, top),
                    dstSize = IntSize(rect.right.roundToInt() - left, rect.bottom.roundToInt() - top),
                    filterQuality = FilterQuality.Medium,
                )
            }
        }
        pages.forEachIndexed { i, page ->
            if (cache.image(page) != null) return@forEachIndexed
            val rect = pageRects.getOrNull(i) ?: return@forEachIndexed
            Box(
                Modifier
                    .offset { IntOffset(rect.left.roundToInt(), rect.top.roundToInt()) }
                    .size(with(density) { rect.width.toDp() }, with(density) { rect.height.toDp() }),
                contentAlignment = Alignment.Center,
            ) {
                if (cache.hasFailed(page)) {
                    TextButton(onClick = { cache.retry(page) }) { Text("Couldn't load page $page. Retry") }
                } else {
                    CircularProgressIndicator()
                }
            }
        }
    }
}

/**
 * The settled spread's zoom. Null means "fitted" — the default after every page turn, and
 * what follows layout changes on its own. Gestures [snapTo]; double-tap and Smart zoom
 * [animateTo].
 */
@Stable
private class SpreadZoom(private val scope: CoroutineScope) {
    var transform by mutableStateOf<SpreadTransform?>(null)
        private set
    private var job: Job? = null

    fun current(base: Rect, viewport: Size): SpreadTransform =
        (transform ?: identityTransform(base)).clamped(base, viewport)

    fun reset() {
        job?.cancel()
        transform = null
    }

    fun snapTo(value: SpreadTransform) {
        job?.cancel()
        transform = value
    }

    fun animateTo(target: SpreadTransform?, base: Rect, viewport: Size) {
        job?.cancel()
        val start = current(base, viewport)
        val end = target ?: identityTransform(base).clamped(base, viewport)
        job = scope.launch {
            animate(0f, 1f, animationSpec = tween(280, easing = FastOutSlowInEasing)) { progress, _ ->
                transform = SpreadTransform(
                    scale = start.scale + (end.scale - start.scale) * progress,
                    left = start.left + (end.left - start.left) * progress,
                    top = start.top + (end.top - start.top) * progress,
                )
            }
            transform = target
        }
    }
}

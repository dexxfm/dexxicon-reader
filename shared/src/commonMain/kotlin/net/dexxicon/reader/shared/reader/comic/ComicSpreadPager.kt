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
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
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
import androidx.compose.ui.geometry.lerp
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toSize
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import net.dexxicon.reader.core.datastore.ReaderDisplayPreferences
import net.dexxicon.reader.core.datastore.ReaderFitMode
import net.dexxicon.reader.core.datastore.ReaderTapZone
import net.dexxicon.reader.core.designsystem.component.LocalReaderBackdrop
import net.dexxicon.reader.core.designsystem.component.PageCurlState
import net.dexxicon.reader.core.designsystem.component.PageDrag
import net.dexxicon.reader.core.designsystem.component.PrintedPaper
import net.dexxicon.reader.core.designsystem.component.curlMaxRadius
import net.dexxicon.reader.core.designsystem.component.detectStillTaps
import net.dexxicon.reader.core.designsystem.component.drawPageCurl
import net.dexxicon.reader.core.designsystem.component.pageDrag
import net.dexxicon.reader.core.designsystem.component.rememberReduceMotion
import net.dexxicon.reader.core.designsystem.theme.LocalEink
import net.dexxicon.reader.shared.reader.SpreadLayoutAnchor

/** A guided view swipe steps to the next panel past this distance, or a quick flick. */
private val PANEL_SWIPE_DISTANCE = 48.dp
private const val PANEL_SWIPE_VELOCITY = 450f

/** issue #805 — a curl turns on a flick this fast (a second), once the finger has come this far. */
private val CURL_FLICK_VELOCITY = 450.dp
private val CURL_FLICK_DISTANCE = 16.dp

/**
 * The comic reader's pages (issue #464), shared by Android and iOS: a pager of spreads — one
 * page, or two side by side in Two-page layout — where each spread is a single zoomable
 * surface. Pinch, pan and double-tap move both pages of a spread together; a swipe turns the
 * page once the spread isn't zoomed in, or is panned to that edge already. Zoom resets on every
 * page turn.
 *
 * In guided view (issue #621, Smart zoom before it) a spread shows whole first, then the panels
 * of both its pages are framed one at a time in reading order, with the rest dimmed. A swipe or a
 * tap at the side steps to the next panel, and past the last one turns the page ([GuidedPlace]).
 * A tap at the side steps as the finger lifts, like a swipe, so double-taps are for the middle of
 * the page (issue #924): double-tapping a panel there frames it, and stepping carries on from it;
 * double-tapping the framed panel (or a gutter) shows the whole spread again. A pinch leaves the
 * panel for free zoom, until it is zoomed back out, the page turns or a panel is double-tapped. A
 * spread whose panels can't be found shows whole ([onNoPanels]) and its pages turn as usual.
 *
 * [onSpreadChanged] reports the spread showing whenever it changes (its leading page is the
 * reading position), and whether a change of layout rather than a page turn brought it. [jumpRequest] moves straight to a page (the page slider).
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
    onSpreadChanged: (spread: ComicSpread, byLayout: Boolean) -> Unit,
    onToggleChrome: () -> Unit,
    modifier: Modifier = Modifier,
    /** issue #583 — set when the end of the book is offered: a page after the last one goes on to it. */
    onEnd: (() -> Unit)? = null,
    /** issue #621 — the panel guided view frames now (1-based, null for none) and how many there are. */
    onPanelChanged: (panel: Int?, panels: Int) -> Unit = { _, _ -> },
    /** issue #621 — guided view found no panels on the pages showing, so they show whole. */
    onNoPanels: () -> Unit = {},
) {
    val scope = rememberCoroutineScope()
    val hasEnd by rememberUpdatedState(onEnd != null)
    val end by rememberUpdatedState(onEnd)
    val rightToLeft = preferences.comicRightToLeft
    val guided = preferences.comicGuidedView
    // Guided view starts from the whole page, so it always fits the page in.
    val fitWidth = !twoPage && !guided && preferences.comicFitMode == ReaderFitMode.PAGE_WIDTH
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
    val dim = remember { PanelDim(scope) }
    val dimColor = if (LocalEink.current) Color.White else Color.Black
    // The spread being read. A new one for every page turn, even back to the same spread.
    var arrival by remember { mutableStateOf<Arrival?>(null) }
    // Set when the slider or a layout change moves the pager: that isn't going back a page.
    var jumped by remember { mutableStateOf(false) }
    // issue #809 — set when a layout change moves the pager, and which page that change keeps.
    var relaid by remember { mutableStateOf(false) }
    val layoutAnchor = remember { SpreadLayoutAnchor<Int>() }
    // The spreads the page on screen was placed in (a change of layout places it again).
    var laidOut by remember { mutableStateOf<List<ComicSpread>?>(null) }
    // The spread's panels, or null until they've been looked for.
    var panels by remember { mutableStateOf<List<Rect>?>(null) }
    var place by remember { mutableStateOf(GuidedPlace.Start) }
    // A step asked for before the panels were known.
    var pendingStep by remember { mutableStateOf<Boolean?>(null) }
    // Zoomed by hand (a pinch, or a double-tap off the panels) rather than by guided view.
    var zoomedByHand by remember { mutableStateOf(false) }
    val freeZoom by remember { derivedStateOf { zoomedByHand && zoom.transform?.isZoomed == true } }
    val instant = preferences.turnsInstantly
    // issue #805 — Curl: swipes and taps curl the page over, unless zoomed in or in guided view,
    // where swipes keep moving the page and the panels as before.
    val curlOn = preferences.curls(reduceMotion = rememberReduceMotion())
    val curl = remember { PageCurlState() }
    var curlPlan by remember { mutableStateOf<CurlPlan?>(null) }
    // issue #809 — a change of layout under a curl stops it; the page it was turning to is gone.
    var curlCancelled by remember { mutableStateOf(false) }
    val backdrop = LocalReaderBackdrop.current
    val density = LocalDensity.current
    val curlSwipes = curlOn && !guided && zoom.transform?.isZoomed != true

    fun visualPages(spread: ComicSpread) = if (rightToLeft) spread.pages.asReversed() else spread.pages
    fun baseOf(spread: ComicSpread) = spreadBaseRect(viewport, visualPages(spread).map(cache::aspect), fitWidth)
    fun report(spread: ComicSpread, byLayout: Boolean) {
        if (spread == reportedSpread) return
        reportedSpread = spread
        anchorPage = spread.first
        onSpreadChanged(spread, byLayout)
    }
    fun arrive(spread: ComicSpread, back: Boolean, byLayout: Boolean = false) {
        zoom.reset()
        dim.reset()
        zoomedByHand = false
        panels = null
        place = GuidedPlace.Start
        pendingStep = null
        arrival = Arrival(spread, back)
        layoutAnchor.arrived(spread.pages, byLayout)
        report(spread, byLayout)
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
            val back = index < previous && !jumped
            val byLayout = relaid
            previous = index
            // issue #809 — the pager followed its page's key into the new layout by itself: that's
            // no page turn. The layout effect below picks the page to show (and may have already).
            val relaidHere = currentSpreads !== laidOut || spread == arrival?.spread
            if (relaidHere && !relaid) return@collect
            laidOut = currentSpreads
            jumped = false
            relaid = false
            arrive(spread, back, byLayout)
        }
    }

    // issue #809 — turning the device (or any resize) mid-curl stops the curl where it is.
    LaunchedEffect(twoPage, viewport) {
        if (curl.active) {
            curlCancelled = true
            curl.end()
            curlPlan = null
        }
    }

    // The spread list changed (layout switch, or a wide page found): keep showing the same page.
    // issue #809 — going from two pages to one, that's the furthest page; see SpreadLayoutAnchor.
    LaunchedEffect(spreads) {
        laidOut = spreads
        val showing = arrival?.spread
        val keep = if (showing != null && anchorPage in showing) layoutAnchor.toKeep(showing.pages, twoPage) else anchorPage
        val settled = spreads.getOrNull(pagerState.settledPage)
        if (settled != null && keep in settled) {
            if (settled != showing) arrive(settled, back = false, byLayout = true)
        } else if (spreads.isNotEmpty()) {
            jumped = true
            relaid = true
            anchorPage = keep
            pagerState.scrollToPage(spreads.indexOfPage(keep))
        }
    }

    LaunchedEffect(jumpRequest) {
        val target = jumpRequest ?: return@LaunchedEffect
        anchorPage = target.coerceIn(1, maxOf(pageCount, 1))
        val index = currentSpreads.indexOfPage(anchorPage)
        jumped = index != pagerState.settledPage
        pagerState.scrollToPage(index)
        onJumpHandled()
    }

    // Keep the pages around the reader decoded: this spread, the next, the previous.
    val centre = pagerState.currentPage
    LaunchedEffect(centre, spreads) {
        fun pagesAt(offset: Int) = spreads.getOrNull(centre + offset)?.pages.orEmpty()
        val nearby = if (twoPage) listOf(1, -1) else listOf(1, -1, 2)
        cache.request(onScreen = pagesAt(0), nearby = nearby.flatMap(::pagesAt))
    }

    // Guided view: find the panels of the spread showing, and start from the whole spread (or,
    // going back, from its last panel).
    val arrived = arrival
    val someFailed = arrived != null && arrived.spread.pages.any(cache::hasFailed)
    // issue #622 — and again when the picture filters change the page (trimming moves its panels).
    LaunchedEffect(arrived, guided, rightToLeft, someFailed, cache.version) {
        if (arrived == null) return@LaunchedEffect
        val spread = arrived.spread
        if (!guided) {
            if (place.framed >= 0) zoom.animateTo(null, baseOf(spread), viewport, instant)
            arrived.back = false
            place = GuidedPlace.Start
            panels = null
            return@LaunchedEffect
        }
        panels = null
        val byPage = spread.pages.associateWith { cache.panels(it, rightToLeft) }
        val found = spreadPanels(spread.pages, cache::aspect, { byPage[it].orEmpty() }, rightToLeft)
        place = if (arrived.back) GuidedPlace.last(found.size) else GuidedPlace.Start
        arrived.back = false
        panels = found
        if (found.isEmpty() && spread.pages.none(cache::hasFailed)) onNoPanels()
        // The pages either side, so a step never waits for them.
        val index = pagerState.settledPage
        listOf(index + 1, index - 1).mapNotNull(currentSpreads::getOrNull).flatMap { it.pages }
            .forEach { cache.panels(it, rightToLeft) }
    }
    LaunchedEffect(place, panels, viewport) {
        val spread = arrival?.spread ?: return@LaunchedEffect
        val found = panels.orEmpty()
        val target = found.getOrNull(place.framed)
        onPanelChanged(target?.let { place.framed + 1 }, found.size)
        if (target == null) {
            dim.hide(instant)
            return@LaunchedEffect
        }
        val base = baseOf(spread)
        zoomedByHand = false
        zoom.animateTo(frameTransform(target, base, viewport), base, viewport, instant)
        dim.show(target, instant)
    }

    // issue #805 — what a curl to the spread before or after the one showing draws, or null when
    // it can't curl there: no such spread, the end of the book, or a page not decoded yet.
    fun planCurl(forward: Boolean): CurlPlan? {
        val from = pagerState.settledPage
        val to = from + if (forward) 1 else -1
        val fromSpread = currentSpreads.getOrNull(from) ?: return null
        val toSpread = currentSpreads.getOrNull(to) ?: return null
        if ((fromSpread.pages + toSpread.pages).any { cache.image(it) == null }) return null
        val fromBase = baseOf(fromSpread)
        val toBase = baseOf(toSpread)
        val fromVisual = visualPages(fromSpread)
        val toVisual = visualPages(toSpread)
        val fromRects = spreadPageRects(zoom.current(fromBase, viewport).drawnRect(fromBase), fromVisual.map(cache::aspect))
        val toRects = spreadPageRects(identityTransform(toBase).clamped(toBase, viewport).drawnRect(toBase), toVisual.map(cache::aspect))
        return comicCurlPlan(
            forward = forward,
            rightToLeft = rightToLeft,
            viewport = viewport,
            from = fromVisual.mapIndexed { i, page -> Placed(cache.image(page)!!, fromRects[i]) },
            to = toVisual.mapIndexed { i, page -> Placed(cache.image(page)!!, toRects[i]) },
            backdrop = backdrop,
        )
    }

    // issue #805 — the curl is over: the pager moves to where it went, under it, then it goes.
    suspend fun finishCurl(target: Int?) {
        if (target != null && !curlCancelled) pagerState.scrollToPage(target)
        curlCancelled = false
        curl.end()
        curlPlan = null
    }

    fun turn(forward: Boolean) {
        val target = pagerState.settledPage + if (forward) 1 else -1
        val last = spreads.lastIndex + if (hasEnd) 1 else 0
        if (target !in 0..last) return
        if (curl.active) return
        // issue #805 — a tap curls the page with a short curl of its own.
        val plan = if (curlOn && zoom.transform?.isZoomed != true) planCurl(forward) else null
        if (plan != null) {
            curlPlan = plan
            curlCancelled = false
            curl.begin(plan.page, plan.freeEdgeRight, backward = !forward, grabY = null, turnedInView = plan.back != null)
            scope.launch {
                curl.play()
                finishCurl(target)
            }
            return
        }
        // issue #613 — "Instant": the next page appears without the slide.
        scope.launch {
            if (preferences.turnsInstantly) pagerState.scrollToPage(target) else pagerState.animateScrollToPage(target)
        }
    }

    // issue #805 — a swipe curls the page. Returns false when it can't (the drag is then ignored);
    // the end of the book, or a page still loading, slides there instead.
    fun startCurl(down: Offset, physicallyForward: Boolean): Boolean {
        if (curl.active) return false
        val forward = physicallyForward != rightToLeft
        val plan = planCurl(forward)
        if (plan == null) {
            turn(forward)
            return false
        }
        curlPlan = plan
        curlCancelled = false
        curl.begin(plan.page, plan.freeEdgeRight, backward = !forward, grabY = down.y, turnedInView = plan.back != null)
        return true
    }

    fun showWhole(spread: ComicSpread) {
        zoomedByHand = false
        zoom.animateTo(null, baseOf(spread), viewport, instant)
    }

    // One step of guided view: the next panel (or the one before), then the page turns.
    fun step(forward: Boolean) {
        val spread = arrival?.spread ?: return
        val found = panels
        if (found == null) {
            // Still looking: step once they're found. A page that hasn't loaded turns as usual.
            if (spread.pages.all { cache.image(it) != null }) pendingStep = forward else turn(forward)
            return
        }
        val to = if (forward) place.next(found.size) else place.previous()
        if (to == null) return turn(forward)
        if (to.whole) showWhole(spread)
        place = to
    }
    LaunchedEffect(panels) {
        val forward = pendingStep
        if (panels != null && forward != null) {
            pendingStep = null
            step(forward)
        }
    }

    // Whether a swipe steps through the panels; otherwise it pans a zoomed spread or turns the page.
    val stepping = guided && !freeZoom && arrived != null &&
        (panels?.isNotEmpty() ?: arrived.spread.pages.all { cache.image(it) != null })

    // issue #896 — a phone in Arabic or Hebrew mirrors its screens, and would turn the pager round
    // with them. The comic alone says which way it reads ([rightToLeft]), as the taps, curls and
    // panels already have it.
    LeftToRightLayout {
        Box(modifier.fillMaxSize().onSizeChanged { viewport = it.toSize() }) {
            HorizontalPager(
                state = pagerState,
                modifier = Modifier.fillMaxSize(),
                reverseLayout = rightToLeft,
                beyondViewportPageCount = 1,
                // issue #805 — with Curl the spread's own gestures turn the page.
                userScrollEnabled = !stepping && !curlSwipes,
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
                fun tapZone(position: Offset): ReaderTapZone {
                    val width = viewport.width
                    val zoomed = if (guided) freeZoom else zoom.current(base, viewport).isZoomed
                    val turns = tapNavigation && !zoomed && width > 0f
                    return if (turns) ReaderTapZone.at(position.x / width) else ReaderTapZone.MIDDLE
                }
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
                    dim = dim.takeIf { index == pagerState.settledPage },
                    dimColor = dimColor,
                    panelLabel = if (index == pagerState.settledPage && place.framed >= 0) {
                        "panel ${place.framed + 1} of ${panels.orEmpty().size}"
                    } else {
                        null
                    },
                    gestures = SpreadGestures(
                        isActive = { active },
                        isStepping = { stepping },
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
                            place = place.zoomedOut()
                            zoomedByHand = true
                            zoom.snapTo(
                                zoom.current(base, viewport)
                                    .zoomedAbout(factor, centroid, base, viewport)
                                    .pannedBy(pan.x, pan.y, base, viewport),
                            )
                        },
                        onPanelSwipe = { physicallyForward -> step(forward = physicallyForward != rightToLeft) },
                        curlSwipes = { curlSwipes },
                        onCurlStart = ::startCurl,
                        onCurlDrag = { travel -> curl.drag(travel.x, travel.y) },
                        onCurlEnd = { velocityX ->
                            val flick = with(density) { CURL_FLICK_VELOCITY.toPx() }
                            val minTravel = with(density) { CURL_FLICK_DISTANCE.toPx() } / curl.page.width.coerceAtLeast(1f)
                            scope.launch {
                                val turned = curl.release(velocityX, flick, minTravel)
                                val target = pagerState.settledPage + when {
                                    !turned -> 0
                                    curl.backward -> -1
                                    else -> 1
                                }
                                finishCurl(target.takeIf { turned })
                            }
                        },
                        tapsAtOnce = { position -> guided && tapZone(position) != ReaderTapZone.MIDDLE },
                        onTap = { position ->
                            val move: (Boolean) -> Unit = { forward -> if (guided) step(forward) else turn(forward) }
                            when (tapZone(position)) {
                                ReaderTapZone.LEFT -> move(rightToLeft)
                                ReaderTapZone.RIGHT -> move(!rightToLeft)
                                ReaderTapZone.MIDDLE -> onToggleChrome()
                            }
                        },
                        onDoubleTap = { position ->
                            val now = zoom.current(base, viewport)
                            val hit = if (guided) panelAt(position, panels.orEmpty(), now.drawnRect(base)) else -1
                            when {
                                // Guided view: frame the panel under the finger; stepping carries on from it.
                                hit >= 0 && hit != place.framed -> place = GuidedPlace.at(hit)
                                // The framed panel again, or a gutter while framed: back to the whole spread.
                                place.framed >= 0 -> {
                                    showWhole(spread)
                                    place = place.zoomedOut()
                                }
                                else -> {
                                    val target = now.doubleTapped(position, base, viewport)
                                    zoomedByHand = target.isZoomed
                                    zoom.animateTo(target.takeIf { it.isZoomed }, base, viewport)
                                }
                            }
                        },
                    ),
                )
            }
            // issue #805 — the curl, drawn over the pager while a page turns.
            val plan = curlPlan
            if (curl.active && plan != null) {
                Canvas(Modifier.fillMaxSize()) {
                    drawPageCurl(curl, curlMaxRadius(plan.page.width), PrintedPaper, plan.under, plan.front, plan.back)
                }
            }
        }
    }
}

/** Lays [content] out left to right, whatever the phone's language. */
@Composable
private fun LeftToRightLayout(content: @Composable () -> Unit) =
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr, content = content)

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
    val isStepping: () -> Boolean,
    val canPan: (Offset) -> Boolean,
    val onPan: (Offset) -> Unit,
    val onPinch: (factor: Float, centroid: Offset, pan: Offset) -> Unit,
    val onPanelSwipe: (physicallyForward: Boolean) -> Unit,
    /** issue #924 — whether a tap here acts as the finger lifts, without waiting for a double-tap. */
    val tapsAtOnce: (Offset) -> Boolean,
    val onTap: (Offset) -> Unit,
    val onDoubleTap: (Offset) -> Unit,
    /** issue #805 — whether a swipe curls the page (Curl, not zoomed in, not in guided view). */
    val curlSwipes: () -> Boolean,
    /** Starts a curl from where the finger came down; false when there's nothing to curl to. */
    val onCurlStart: (down: Offset, physicallyForward: Boolean) -> Boolean,
    /** The finger has moved this far since it came down. */
    val onCurlDrag: (Offset) -> Unit,
    /** The finger let go, moving at this many pixels a second across the page. */
    val onCurlEnd: (velocityX: Float) -> Unit,
)

/** [CURL] curls the page; [IGNORE] swallows a swipe that can't (a curl still finishing). */
private enum class DragMode { PAN, PANEL_SWIPE, CURL, IGNORE }

@Composable
private fun SpreadSurface(
    pages: List<Int>,
    aspects: List<Float>,
    drawn: Rect,
    cache: ComicPageCache,
    /** issue #621 — what's around the framed panel is dimmed; null on the spreads either side. */
    dim: PanelDim?,
    dimColor: Color,
    panelLabel: String?,
    gestures: SpreadGestures,
) {
    val current by rememberUpdatedState(gestures)
    val density = LocalDensity.current
    val pageRects = spreadPageRects(drawn, aspects)
    Box(
        Modifier
            .fillMaxSize()
            .clipToBounds()
            .semantics {
                contentDescription = listOfNotNull(pages.joinToString(prefix = "Page ", separator = " and "), panelLabel).joinToString()
            }
            // issue #854 — a drag (past the touch slop) is never a tap, even one nothing took.
            .pointerInput(Unit) {
                detectStillTaps(
                    onTap = { if (current.isActive()) current.onTap(it) },
                    onDoubleTap = { if (current.isActive()) current.onDoubleTap(it) },
                    tapsAtOnce = { current.isActive() && current.tapsAtOnce(it) },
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
                    // issue #805 — a curl is always let go of, even when the gesture is cut short.
                    var curlEnded = false
                    try {
                        while (true) {
                            val event = awaitPointerEvent()
                            val pressed = event.changes.filter { it.pressed }
                            if (pressed.isEmpty()) break
                            if (pressed.size >= 2 && mode != DragMode.CURL && mode != DragMode.IGNORE) {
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
                                    current.isStepping() -> DragMode.PANEL_SWIPE
                                    current.canPan(travel) -> DragMode.PAN
                                    // issue #854 — a slanting drag curls too, up to 60° from level.
                                    current.curlSwipes() && pageDrag(travel.x, travel.y, 0f) == PageDrag.TURN ->
                                        if (current.onCurlStart(down.position, travel.x < 0)) DragMode.CURL else DragMode.IGNORE
                                    else -> null
                                }
                                // Nothing to pan that way: leave the drag to the pager (a page turn).
                                if (mode == null) break
                                when (mode) {
                                    DragMode.PAN -> current.onPan(travel)
                                    DragMode.PANEL_SWIPE -> swipeDx += travel.x
                                    DragMode.CURL -> current.onCurlDrag(travel)
                                    DragMode.IGNORE -> Unit
                                }
                                change.consume()
                                continue
                            }
                            travel += delta
                            when (mode) {
                                DragMode.PAN -> current.onPan(delta)
                                DragMode.PANEL_SWIPE -> swipeDx += delta.x
                                DragMode.CURL -> current.onCurlDrag(travel)
                                DragMode.IGNORE -> Unit
                            }
                            change.consume()
                        }
                        if (mode == DragMode.CURL) {
                            curlEnded = true
                            current.onCurlEnd(velocity.calculateVelocity().x)
                        }
                    } finally {
                        if (mode == DragMode.CURL && !curlEnded) current.onCurlEnd(0f)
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
            val panel = dim?.panel ?: return@Canvas
            clipRect(
                left = drawn.left + panel.left * drawn.width,
                top = drawn.top + panel.top * drawn.height,
                right = drawn.left + panel.right * drawn.width,
                bottom = drawn.top + panel.bottom * drawn.height,
                clipOp = ClipOp.Difference,
            ) { drawRect(dimColor, alpha = dim.alpha) }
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
 * what follows layout changes on its own. Gestures [snapTo]; double-tap and guided view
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

    fun animateTo(target: SpreadTransform?, base: Rect, viewport: Size, instant: Boolean = false) {
        job?.cancel()
        if (instant) {
            transform = target
            return
        }
        val start = current(base, viewport)
        val end = target ?: identityTransform(base).clamped(base, viewport)
        job = scope.launch {
            animate(0f, 1f, animationSpec = tween(FRAME_MILLIS, easing = FastOutSlowInEasing)) { progress, _ ->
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

/** A spread the reader came to; [back] when it was by going back a page. */
private class Arrival(val spread: ComicSpread, var back: Boolean)

/**
 * issue #621 — the dimming around the framed panel ([panel], as fractions of the spread). It moves
 * with the zoom: the clear area glides from panel to panel, and the dimming fades in from the
 * whole spread and out to it.
 */
@Stable
private class PanelDim(private val scope: CoroutineScope) {
    var panel by mutableStateOf<Rect?>(null)
        private set
    var alpha by mutableFloatStateOf(0f)
        private set
    private var job: Job? = null

    fun reset() {
        job?.cancel()
        panel = null
        alpha = 0f
    }

    fun show(target: Rect, instant: Boolean) = moveTo(panel ?: target, target, DIM_ALPHA, instant)

    fun hide(instant: Boolean) {
        val from = panel ?: return
        moveTo(from, from, 0f, instant)
    }

    private fun moveTo(from: Rect, to: Rect, endAlpha: Float, instant: Boolean) {
        job?.cancel()
        val startAlpha = alpha
        fun set(progress: Float) {
            panel = lerp(from, to, progress).takeIf { progress < 1f || endAlpha > 0f }
            alpha = startAlpha + (endAlpha - startAlpha) * progress
        }
        if (instant) return set(1f)
        job = scope.launch {
            animate(0f, 1f, animationSpec = tween(FRAME_MILLIS, easing = FastOutSlowInEasing)) { progress, _ -> set(progress) }
        }
    }
}

private const val FRAME_MILLIS = 280
private const val DIM_ALPHA = 0.62f

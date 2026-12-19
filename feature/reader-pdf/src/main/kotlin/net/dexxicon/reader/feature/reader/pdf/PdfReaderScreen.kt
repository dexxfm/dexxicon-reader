package net.dexxicon.reader.feature.reader.pdf

import net.dexxicon.reader.core.common.trace.OpenBookTrace
import androidx.compose.ui.geometry.Rect
import androidx.compose.runtime.withFrameNanos
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import androidx.fragment.app.FragmentActivity
import androidx.fragment.app.FragmentContainerView
import androidx.fragment.app.commit
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.github.barteksc.pdfviewer.PDFView
import net.dexxicon.reader.core.datastore.ReaderTapZone
import net.dexxicon.reader.core.designsystem.component.pageTurnGesture
import net.dexxicon.reader.core.designsystem.component.rememberPageTurnState
import net.dexxicon.reader.core.designsystem.component.rememberReduceMotion
import net.dexxicon.reader.core.designsystem.theme.ReaderSystemBars
import net.dexxicon.reader.shared.reader.epub.TocEntry
import net.dexxicon.reader.shared.reader.pdf.PdfReaderScreen as SharedPdfReaderScreen
import net.dexxicon.reader.shared.reader.pdf.PdfReaderUiState
import org.readium.adapter.pdfium.navigator.PdfiumDefaults
import org.readium.adapter.pdfium.navigator.PdfiumEngineProvider
import org.readium.adapter.pdfium.navigator.PdfiumPreferences
import org.readium.adapter.pdfium.navigator.PdfiumSettings
import org.readium.r2.navigator.input.InputListener
import org.readium.r2.navigator.input.TapEvent
import org.readium.r2.navigator.pdf.PdfNavigatorFactory
import org.readium.r2.navigator.pdf.PdfNavigatorFragment
import org.readium.r2.shared.publication.Link
import org.readium.r2.shared.publication.Locator
import net.dexxicon.reader.shared.reader.ReaderBarValues
import net.dexxicon.reader.shared.reader.ReaderChrome
import net.dexxicon.reader.shared.reader.ReaderPeek
import net.dexxicon.reader.shared.reader.withChapterPositions
import androidx.lifecycle.compose.LifecycleStartEffect
import net.dexxicon.reader.shared.reader.xray.XRayController
import net.dexxicon.reader.shared.reader.xray.XRayPage

private const val NAV_FRAGMENT_TAG = "dexxicon.pdf.navigator"

private typealias PdfNavigator = PdfNavigatorFragment<PdfiumSettings, PdfiumPreferences>

/**
 * The PDF reader's native embed point (Phase 3 of #183) — everything genuinely tied to
 * Readium's PDFium Android adapter (the navigator fragment itself, the pdfium-specific
 * page-turn drag gesture, and translating a portable [TocEntry]/
 * [net.dexxicon.reader.core.model.Bookmark] into a real [Locator]/[Link] jump) lives here; the
 * chrome itself (top bar, TOC/bookmarks/display-settings sheets, page slider) is the shared
 * `PdfReaderScreen` this composable wraps.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PdfReaderScreen(
    onBack: () -> Unit,
    /** issue #583 — on from the last page: the reader closes and the end of the book shows. */
    onFinished: (() -> Unit)? = null,
    viewModel: PdfReaderViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val preferences by viewModel.preferences.collectAsStateWithLifecycle()
    val bookmarks by viewModel.bookmarks.collectAsStateWithLifecycle()
    val xray by viewModel.xray.collectAsStateWithLifecycle()

    when (val s = state) {
        is PdfReaderState.Loading -> SharedPdfReaderScreen(PdfReaderUiState.Loading, onBack)
        is PdfReaderState.Error -> SharedPdfReaderScreen(PdfReaderUiState.Error(s.message), onBack)
        is PdfReaderState.Ready -> ReaderContent(
            // issue #307 — after an Activity recreation, start where the reader left off.
            state = remember(s) {
                val resume = viewModel.resumeLocator()
                s.copy(initialLocator = resume)
            },
            bookKey = viewModel.bookKey,
            preferences = preferences,
            bookmarks = bookmarks,
            onBack = onBack,
            onLocator = viewModel::onLocatorChanged,
            onUpdatePreferences = viewModel.updatePreferences,
            onAddBookmark = viewModel::addBookmark,
            onDeleteBookmark = viewModel::deleteBookmark,
            onFinished = onFinished,
            peek = viewModel.peek,
            xray = xray,
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ReaderContent(
    state: PdfReaderState.Ready,
    bookKey: String,
    preferences: net.dexxicon.reader.core.datastore.ReaderDisplayPreferences,
    bookmarks: List<net.dexxicon.reader.core.model.Bookmark>,
    onBack: () -> Unit,
    onLocator: (Locator) -> Unit,
    onUpdatePreferences: suspend ((net.dexxicon.reader.core.datastore.ReaderDisplayPreferences) -> net.dexxicon.reader.core.datastore.ReaderDisplayPreferences) -> Unit,
    onAddBookmark: (Locator) -> Unit,
    onDeleteBookmark: (String) -> Unit,
    onFinished: (() -> Unit)?,
    peek: ReaderPeek,
    xray: XRayController?,
) {
    val activity = LocalActivity.current as? FragmentActivity
    if (activity == null) {
        Surface(Modifier.fillMaxSize()) {
            Box(Modifier.fillMaxSize(), Alignment.Center) {
                Text("The reader needs a FragmentActivity host")
            }
        }
        return
    }

    val fragmentManager = activity.supportFragmentManager
    var navigator by remember { mutableStateOf<PdfNavigator?>(null) }
    var pageView by remember { mutableStateOf<View?>(null) }
    var currentLocator by remember { mutableStateOf<Locator?>(null) }
    var page by remember { mutableIntStateOf(1) }
    // issue #686 — a tap in the middle hides the controls, the status and navigation bars and
    // (unless always shown) the header and footer; kept across a rotation.
    var chromeVisible by rememberSaveable { mutableStateOf(true) }
    // issue #840 — the controls and bars step aside while the settings panel is open.
    var settingsShown by remember { mutableStateOf(false) }
    ReaderSystemBars(hidden = ReaderChrome.systemBarsHidden(chromeVisible && !settingsShown))

    val flatToc = remember(state.publication) { flatten(state.publication.tableOfContents) }
    val tocEntries = remember(flatToc) {
        flatToc.mapIndexed { index, (depth, link) -> TocEntry(depth, link.title ?: link.href.toString(), index.toString()) }
    }
    val currentTocRef = remember(flatToc, page) {
        flatToc.withIndex()
            .mapNotNull { (index, entry) ->
                pageFromTocHref(entry.second.href.toString())
                    ?.takeIf { it <= page }
                    ?.let { index to it }
            }
            .maxWithOrNull(compareBy<Pair<Int, Int>> { it.second }.thenBy { it.first })
            ?.first
            ?.toString()
    }
    val chapterIndex = currentTocRef?.toIntOrNull()
    val chapterStarts = remember(flatToc) { flatToc.map { pageFromTocHref(it.second.href.toString()) } }

    val initialPrefs = remember(state.publication) { preferences.toPdfiumPreferences() }
    DisposableEffect(state.publication) {
        val factory = PdfNavigatorFactory(state.publication, PdfiumEngineProvider(defaults = PdfiumDefaults(scroll = true)))
        fragmentManager.fragmentFactory = factory.createFragmentFactory(
            initialLocator = state.initialLocator,
            initialPreferences = initialPrefs,
            listener = null,
        )
        onDispose {
            if (!fragmentManager.isStateSaved) {
                fragmentManager.findFragmentByTag(NAV_FRAGMENT_TAG)?.let { frag ->
                    fragmentManager.commit(allowStateLoss = true) { remove(frag) }
                }
            }
            navigator = null
        }
    }

    LaunchedEffect(state.publication) {
        while (navigator == null) {
            @Suppress("UNCHECKED_CAST")
            navigator = fragmentManager.findFragmentByTag(NAV_FRAGMENT_TAG) as? PdfNavigator
            if (navigator == null) kotlinx.coroutines.delay(50)
        }
    }

    // issue #707 — the book counts as open once PDFium has laid it out and draws its page.
    LaunchedEffect(state.publication) {
        while ((findPdfView(pageView)?.pageCount ?: 0) == 0) withFrameNanos { }
        withFrameNanos { }
        OpenBookTrace.firstPage()
    }

    LaunchedEffect(navigator) {
        navigator?.currentLocator?.collect { locator ->
            onLocator(locator)
            currentLocator = locator
            page = locator.locations.position ?: 1
        }
    }

    DisposableEffect(navigator) {
        val nav = navigator
        val listener = object : InputListener {
            override fun onTap(event: TapEvent): Boolean {
                if (!isCenterTap(event.point.x, pageView?.width ?: 0)) return false
                chromeVisible = !chromeVisible
                return true
            }
        }
        nav?.addInputListener(listener)
        onDispose { nav?.removeInputListener(listener) }
    }

    LaunchedEffect(preferences, navigator) {
        navigator?.submitPreferences(preferences.toPdfiumPreferences())
    }

    // The bookmark for the page we're on (ours only — a foreign one from a web reader
    // carries no usable page number).
    val currentBookmark = remember(bookmarks, page) {
        bookmarks.firstOrNull { !it.isForeign && it.pageNumber() == page }
    }

    fun goToBookmark(b: net.dexxicon.reader.core.model.Bookmark) {
        val nav = navigator ?: return
        val target = b.pageNumber()?.let { pg ->
            state.publication.readingOrder.firstOrNull()
                ?.let(state.publication::locatorFromLink)
                ?.copyWithLocations(position = pg)
        } ?: runCatching { Locator.fromJSON(org.json.JSONObject(b.locatorJson)) }.getOrNull()
        target?.let { nav.go(it, false) }
    }

    fun goToPage(target: Int) {
        // Optimistic local update — same reason the original screen set `page = target`
        // before the navigator confirmed it: the slider should track the drag instantly,
        // not wait on the navigator's own (debounced-feeling) currentLocator flow.
        page = target
        val base = currentLocator
            ?: state.publication.readingOrder.firstOrNull()?.let(state.publication::locatorFromLink)
        base?.copyWithLocations(position = target)?.let { navigator?.go(it, false) }
    }

    // issue #811, part 4 — X-Ray: where the reader is, its jumps (to a page), and reading only on screen.
    if (xray != null) {
        LaunchedEffect(xray, currentLocator) {
            val here = currentLocator ?: return@LaunchedEffect
            here.locations.position?.let { xray.atPage(it, here.toJSON().toString()) }
        }
        DisposableEffect(xray) {
            xray.attachPage(XRayPage { json -> pageOfLocatorJson(json)?.let { goToPage(it.coerceIn(1, state.pageCount)) } })
            onDispose { xray.attachPage(null) }
        }
        LifecycleStartEffect(xray) {
            xray.foreground(true)
            onStopOrDispose { xray.foreground(false) }
        }
    }

    SharedPdfReaderScreen(
        state = PdfReaderUiState.Ready(
            title = state.title,
            toc = tocEntries,
            pageCount = state.pageCount,
            currentTocRef = currentTocRef,
        ),
        bookKey = bookKey,
        onBack = onBack,
        preferences = preferences,
        bookmarks = bookmarks,
        currentBookmark = currentBookmark,
        currentPage = page,
        barValues = ReaderBarValues(
            bookTitle = state.title,
            bookSeries = state.series,
            authors = state.authors,
            chapterTitle = chapterIndex?.let { tocEntries.getOrNull(it)?.title },
            chapterNumber = chapterIndex?.plus(1),
        ).withChapterPositions(chapterIndex, chapterStarts, page, state.pageCount),
        chromeVisible = chromeVisible && !settingsShown,
        onSettingsShown = { settingsShown = it },
        onAddBookmark = { currentLocator?.let(onAddBookmark) },
        onDeleteBookmark = onDeleteBookmark,
        onGoToBookmark = ::goToBookmark,
        onGoToToc = { entry -> flatToc.getOrNull(entry.ref.toIntOrNull() ?: -1)?.let { (_, link) -> navigator?.go(link, false) } },
        onGoToPage = ::goToPage,
        onUpdatePreferences = onUpdatePreferences,
        onEndOfBook = onFinished,
        peek = peek,
        lookUp = state.lookUp,
        xray = xray,
        readerContent = {
            val pageTurn = rememberPageTurnState()
            // issue #805 — Curl, unless the system asks for less motion (then it slides).
            val curl = preferences.curls(reduceMotion = rememberReduceMotion())
            Box(
                Modifier
                    .fillMaxSize()
                    // Drag the page with your finger; releasing past the sensitivity threshold
                    // turns it, a shorter drag slides back. The pdfium view can't paginate
                    // itself embedded in Compose, so the gesture drives the navigator directly.
                    .pageTurnGesture(
                        state = pageTurn,
                        enabled = !preferences.scroll,
                        commitFraction = preferences.swipeSensitivity.commitFraction,
                        // issue #739 — the PDFView itself, which draws the page from its own
                        // bitmaps, so the still is a recording of those rather than a copy.
                        snapshot = { findPdfView(pageView) },
                        onTurn = { forward ->
                            (if (forward) navigator?.goForward(false) else navigator?.goBackward(false)) == true
                        },
                        canTurn = { forward, _, _ ->
                            // A zoomed-in page still has room to pan this way — let the pan
                            // happen instead of turning; canScrollHorizontally is the same
                            // contract RecyclerView/ViewPager use to arbitrate exactly this.
                            findPdfView(pageView)?.canScrollHorizontally(if (forward) 1 else -1) ?: true
                        },
                        atBoundary = { forward ->
                            if (forward) page >= state.pageCount else page <= 1
                        },
                        curl = curl,
                        // issue #813 — the page turns from its own edges, not the grey round it.
                        pageBounds = { view -> (view as? PDFView)?.let(::shownPageBounds) },
                    ),
            ) {
                AndroidView(
                    factory = { ctx ->
                        val container = FragmentContainerView(ctx).apply {
                            id = View.generateViewId()
                            layoutParams = FrameLayout.LayoutParams(
                                FrameLayout.LayoutParams.MATCH_PARENT,
                                FrameLayout.LayoutParams.MATCH_PARENT,
                            )
                        }
                        if (fragmentManager.findFragmentByTag(NAV_FRAGMENT_TAG) == null &&
                            !fragmentManager.isStateSaved
                        ) {
                            fragmentManager.commit {
                                setReorderingAllowed(true)
                                add(container.id, PdfNavigatorFragment::class.java, null, NAV_FRAGMENT_TAG)
                            }
                        }
                        container.also { pageView = it }
                    },
                    modifier = Modifier.fillMaxSize(),
                )
            }
        },
    )
}

internal fun isCenterTap(x: Float, width: Int): Boolean =
    width > 0 && ReaderTapZone.at(x / width) == ReaderTapZone.MIDDLE

/** The page a bookmark points at, from its stored Readium locator. Null for foreign ones. */
private fun net.dexxicon.reader.core.model.Bookmark.pageNumber(): Int? = runCatching {
    org.json.JSONObject(locatorJson).optJSONObject("locations")?.optInt("position", -1)
        ?.takeIf { it > 0 }
}.getOrNull()

internal fun pageFromTocHref(href: String): Int? =
    href.substringAfter('#', "")
        .split('&')
        .firstOrNull { it.substringBefore('=') == "page" }
        ?.substringAfter('=', "")
        ?.toIntOrNull()

internal fun flatten(links: List<Link>, depth: Int = 0): List<Pair<Int, Link>> =
    links.flatMap { link -> listOf(depth to link) + flatten(link.children, depth + 1) }

/**
 * The pdfium navigator's single [PDFView] instance, wherever it sits under [root] — unlike
 * the comic reader's per-page pager, there's exactly one for the whole viewport, so no
 * hit-testing by touch point is needed to pick the right one.
 */
/**
 * issue #813 — where the page the PDF view shows lies in it, in pixels: the view fits the page
 * and centres it, letterboxing it in grey when its shape isn't the view's. Null when zoomed in
 * (the page then fills the view) or there's no page yet.
 */
private fun shownPageBounds(pdf: PDFView): Rect? {
    if (pdf.pageCount == 0 || pdf.zoom > pdf.minZoom * 1.01f) return null
    val size = runCatching { pdf.getPageSize(pdf.currentPage) }.getOrNull() ?: return null
    return centredPage(pdf.width.toFloat(), pdf.height.toFloat(), pdf.toCurrentScale(size.width), pdf.toCurrentScale(size.height))
}

/** issue #813 — a page [pageWidth] by [pageHeight] centred in a view [viewWidth] by [viewHeight]; null if either is empty. */
internal fun centredPage(viewWidth: Float, viewHeight: Float, pageWidth: Float, pageHeight: Float): Rect? {
    if (viewWidth <= 0f || viewHeight <= 0f || pageWidth <= 0f || pageHeight <= 0f) return null
    val left = (viewWidth - pageWidth) / 2f
    val top = (viewHeight - pageHeight) / 2f
    return Rect(left, top, left + pageWidth, top + pageHeight)
}

private fun findPdfView(root: View?): PDFView? {
    if (root == null) return null
    if (root is PDFView) return root
    if (root is ViewGroup) {
        for (i in 0 until root.childCount) {
            findPdfView(root.getChildAt(i))?.let { return it }
        }
    }
    return null
}

/** issue #811 — the page in a Readium locator's JSON (X-Ray's jumps carry it). */
private fun pageOfLocatorJson(json: String): Int? = runCatching {
    org.json.JSONObject(json).optJSONObject("locations")?.optInt("position", -1)?.takeIf { it > 0 }
}.getOrNull()

package net.dexxicon.reader.shared.catalog

import net.dexxicon.reader.core.designsystem.theme.einkSheetScrim
import net.dexxicon.reader.core.designsystem.theme.EinkAwareSheetHandle
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.statusBars
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.LocalDensity
import net.dexxicon.reader.core.designsystem.theme.CoverTheme
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.MenuBook
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.CollectionsBookmark
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Dns
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.FormatQuote
import androidx.compose.material.icons.filled.Headphones
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.StarBorder
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalUriHandler
import net.dexxicon.reader.core.data.hardcover.HardcoverBookPanel
import net.dexxicon.reader.core.data.hardcover.HardcoverLoad
import net.dexxicon.reader.core.designsystem.theme.passage
import net.dexxicon.reader.shared.hardcover.HardcoverBookArea
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import coil3.compose.AsyncImagePainter
import coil3.compose.LocalPlatformContext
import coil3.request.CachePolicy
import coil3.request.ImageRequest
import net.dexxicon.reader.core.designsystem.component.BackPill
import net.dexxicon.reader.core.designsystem.component.ChoiceRow
import net.dexxicon.reader.shared.reader.PeekMode
import net.dexxicon.reader.shared.reader.peekModeLabel
import net.dexxicon.reader.core.model.IssueText
import net.dexxicon.reader.shared.library.MagazineRef
import net.dexxicon.reader.shared.library.magazineRefOf
import net.dexxicon.reader.core.designsystem.nav.LocalFloatingBarsHeight
import net.dexxicon.reader.shared.share.ShareButton
import net.dexxicon.reader.shared.cawpile.CawpileArea
import net.dexxicon.reader.shared.cawpile.CawpileChip
import net.dexxicon.reader.shared.cawpile.CawpileUnderStars
import net.dexxicon.reader.core.designsystem.theme.CoverShapeMedium
import net.dexxicon.reader.core.designsystem.theme.Pill
import net.dexxicon.reader.core.model.BookCopy
import net.dexxicon.reader.core.model.BookDetail
import net.dexxicon.reader.core.model.BookReview
import net.dexxicon.reader.core.model.ContentFormat
import net.dexxicon.reader.core.model.Download
import net.dexxicon.reader.core.model.DownloadStatus
import net.dexxicon.reader.core.model.ReadingProgress
import net.dexxicon.reader.core.model.ReadingStatus
import net.dexxicon.reader.shared.OnOpenReader
import net.dexxicon.reader.shared.player.audiobookLength
import net.dexxicon.reader.shared.player.hoursMinutes
import net.dexxicon.reader.shared.collections.CollectionTexts
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import net.dexxicon.reader.core.designsystem.component.CoverAspects
import net.dexxicon.reader.core.designsystem.component.CoverImage
import net.dexxicon.reader.core.designsystem.component.LocalCoverBadges
import net.dexxicon.reader.core.model.AggregatedBook
import net.dexxicon.reader.core.model.stats.BookReading
import net.dexxicon.reader.core.model.seriesNumberLabel
import androidx.compose.material.icons.filled.Download
import androidx.compose.material3.OutlinedIconButton
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.IconButton
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.backhandler.BackHandler
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput

/**
 * Phase 4 restructure (issue #126) — the one Book Detail render, replacing both platforms'
 * previous copies. Ports native `feature/catalog/BookDetailScreen.kt`'s full design (two-pane
 * layout, progress row, download button, details card, multi-server picker) verbatim — the
 * richer of the two prior versions, since [BookDetailState] now backs every field it needs on
 * both platforms; `:shared`'s previous version was narrower only because
 * `ReadingProgressRepository`/`DownloadRepository` weren't commonMain yet, not by design.
 *
 * [onOpenReader] (issue #99) is the single hand-off point out of Compose into a genuinely
 * native reading screen on both platforms — see its own doc comment. [state] resolves the
 * acquisition's auth header, the manga-genre check, and (audiobooks) the launch metadata via
 * [net.dexxicon.reader.shared.openReader] (issue #130 — the same helper Home's "Continue
 * reading/listening" shelves use, rather than each resolving these independently), so neither
 * platform's thin wrapper needs its own path back into the catalog/auth layer just to open a
 * book; native's wrapper can ignore every field but `serverId`/`bookId`/`format` if its own
 * reader screens already resolve the rest themselves.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BookDetailContent(
    state: BookDetailState,
    onBack: () -> Unit,
    onOpenReader: OnOpenReader,
    modifier: Modifier = Modifier,
    onOpenSeries: (String) -> Unit = {},
    onOpenBook: (serverId: String, bookId: String) -> Unit = { _, _ -> },
    /** issue #266 — this book's Highlights list; takes the title to show there. */
    onOpenHighlights: (title: String) -> Unit = {},
    /** issue #535 — this book's Sessions list; takes the title to show there. */
    onOpenSessions: (title: String) -> Unit = {},
    /** issue #551 — your review of this book, on its own screen. */
    onOpenReview: () -> Unit = {},
    /** issue #551 — the review editor, for a book you haven't reviewed yet. */
    onWriteReview: () -> Unit = {},
    /** issue #639 — the series review of a Kavita book that is its series' only book, and its editor. */
    onOpenSeriesReview: (ReviewTarget.Series) -> Unit = {},
    onWriteSeriesReview: (ReviewTarget.Series) -> Unit = {},
    /** issue #567 — the share button beside Back; null hides it. */
    onShare: (() -> Unit)? = null,
    /** issues #585–#587 — MyAnimeList, Comic Vine and Metron, after Hardcover. */
    siteArea: (@Composable (BookDetail) -> Unit)? = null,
    /** issue #732 — the chip beside the reading status; null where the server's collections can't be changed. */
    collections: CollectionsSlot? = null,
    /** issue #783 — the CAWPILE editor for this book. */
    onOpenCawpile: () -> Unit = {},
    /** issue #784 — an issue's magazine, from its "More issues" shelf. */
    onOpenMagazine: (MagazineRef) -> Unit = {},
) {
    val download by state.download.collectAsState()
    val progress by state.progress.collectAsState()
    val peeking by state.peek.collectAsState()
    val formatProgress by state.formatProgress.collectAsState()

    // issue #259 — the "save a copy" button's result.
    val snackbarHostState = remember { SnackbarHostState() }
    state.message?.let { text ->
        LaunchedEffect(text) {
            snackbarHostState.showSnackbar(text, withDismissAction = true)
            state.messageShown()
        }
    }
    val saveDestination by state.saveCopyDestination.collectAsState()
    val saveCopy = SaveCopyAction(saving = state.savingCopy, destination = saveDestination, onClick = state::saveCopy)
        .takeIf { state.canSaveCopy }

    var showCover by remember { mutableStateOf(false) }
    // issue #395 — the whole page takes the cover's colour.
    CoverTheme(state.detail?.summary?.coverUrl) {
        Box(modifier) {
            Scaffold(
                modifier = Modifier.fillMaxSize().tintSystemBars(),
                // issue #641 — lifted clear of the mini player, which floats over this screen.
                snackbarHost = {
                    SnackbarHost(snackbarHostState, Modifier.padding(bottom = LocalFloatingBarsHeight.current))
                },
            ) { padding ->
                when {
                    state.loading -> Box(Modifier.fillMaxSize().padding(padding), Alignment.Center) {
                        CircularProgressIndicator()
                    }
                    // issue #301 — pull down to try again.
                    state.error != null -> PullToRefreshBox(
                        isRefreshing = state.retrying,
                        onRefresh = state::retry,
                        modifier = Modifier.fillMaxSize().padding(padding),
                    ) {
                        // Scrollable so the pull gesture has something to drag.
                        BoxWithConstraints(Modifier.fillMaxSize()) {
                            val viewport = maxHeight
                            Column(
                                Modifier
                                    .fillMaxSize()
                                    .verticalScroll(rememberScrollState())
                                    .heightIn(min = viewport)
                                    .padding(horizontal = 24.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.Center,
                            ) {
                                BackPill(onBack)
                                Spacer(Modifier.height(12.dp))
                                Text(state.error ?: "", color = MaterialTheme.colorScheme.error, textAlign = TextAlign.Center)
                                if (state.errorRetries) {
                                    Spacer(Modifier.height(8.dp))
                                    Text(
                                        "Pull down to try again",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                        }
                    }
                    state.detail != null -> {
                        val detail = state.detail!!
                        val copies = state.copies.ifEmpty {
                            listOf(BookCopy(detail.summary.serverId, "Library", detail.summary.id))
                        }
                        // issue #617 — its audiobook (or its book), from any server.
                        val pairing = rememberPairingSlot(state, detail, progress, onOpenReader)
                        DetailContent(
                            detail = detail,
                            copies = copies,
                            download = download,
                            progress = progress,
                            supportsDownloads = state.supportsDownloads,
                            onBack = onBack,
                            onOpen = { copy ->
                                state.resolveReaderLaunch(detail, copy.serverId, copy.bookId, onOpenReader)
                            },
                            onDownload = { state.pairing.download(state::onDownload) },
                            onRemoveDownload = state::onRemoveDownload,
                            pairing = pairing,
                            readAlong = ReadAlongActions(
                                audioBytes = state.narrationBytes,
                                onRead = { state.readAlong(detail, onOpenReader) },
                                onDownload = state::onDownloadReadAlong,
                                onLoadSizes = state::loadNarrationBytes,
                            ),
                            onSetStatus = state::setReadingStatus,
                            onSetRating = state::setRating,
                            seriesBooks = state.seriesBooks,
                            onOpenSeries = onOpenSeries,
                            onOpenBook = onOpenBook,
                            onOpenHighlights = { onOpenHighlights(detail.summary.title) },
                            reading = state.reading,
                            onOpenSessions = { onOpenSessions(detail.summary.title) },
                            review = seriesReviewSlot(state, onOpenSeriesReview, onWriteSeriesReview)
                                ?: state.reviewServerName?.let { name ->
                                    ReviewSlot(detail.review, name, onShow = onOpenReview, onWrite = onWriteReview)
                                },
                            saveCopy = saveCopy,
                            hardcover = state.hardcover,
                            onRetryHardcover = state::retryHardcover,
                            siteArea = siteArea?.let { area -> { area(detail) } },
                            onCoverClick = { if (detail.summary.coverUrl != null) showCover = true },
                            onShare = onShare,
                            collections = collections,
                            cawpile = state.cawpileServerName?.let { CawpileArea(detail.cawpile, it, onOpenCawpile) },
                            moreIssues = state.moreIssues,
                            onOpenMagazine = { magazineRefOf(detail.summary.serverId, detail.summary.issue)?.let(onOpenMagazine) },
                            peek = PeekSlot(peeking, state::setPeek),
                            formats = FormatSlot(formatOptions(detail, formatProgress), state::chooseFormat),
                            modifier = Modifier.padding(padding),
                        )
                    }
                }
            }
            val coverUrl = state.detail?.summary?.coverUrl
            if (showCover && coverUrl != null) {
                FullScreenCover(coverUrl = coverUrl, onClose = { showCover = false })
            }
        }
    }
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun FullScreenCover(coverUrl: String, onClose: () -> Unit) {
    BackHandler(onBack = onClose)
    var scale by remember { mutableStateOf(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }
    BoxWithConstraints(
        Modifier
            .fillMaxSize()
            .background(Color.Black)
            .pointerInput(Unit) {
                detectTransformGestures { centroid, pan, zoom, _ ->
                    val next = CoverTransform(scale, offset)
                        .transformedBy(centroid, pan, zoom, Size(size.width.toFloat(), size.height.toFloat()))
                    scale = next.scale
                    offset = next.offset
                }
            },
    ) {
        val context = LocalPlatformContext.current
        AsyncImage(
            model = remember(coverUrl) { ImageRequest.Builder(context).data(coverUrl).build() },
            contentDescription = "Book cover",
            contentScale = ContentScale.Fit,
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    scaleX = scale
                    scaleY = scale
                    translationX = offset.x
                    translationY = offset.y
                },
        )
        IconButton(
            onClick = onClose,
            modifier = Modifier.align(Alignment.TopEnd).statusBarsPadding().padding(8.dp),
        ) {
            Icon(Icons.Filled.Close, contentDescription = "Close", tint = Color.White)
        }
    }
}

/**
 * issue #395 — carries this page's colour behind the system bars above and below it. The app
 * shell has already taken that space out of the layout, so it is painted from here, beyond
 * this page's own edges.
 */
@Composable
private fun Modifier.tintSystemBars(): Modifier {
    val color = MaterialTheme.colorScheme.background
    val density = LocalDensity.current
    val above = WindowInsets.statusBars.getTop(density).toFloat()
    val below = WindowInsets.navigationBars.getBottom(density).toFloat()
    return drawBehind {
        drawRect(color, topLeft = Offset(0f, -above), size = Size(size.width, size.height + above + below))
    }
}

@Composable
private fun DetailContent(
    detail: BookDetail,
    copies: List<BookCopy>,
    download: Download?,
    progress: ReadingProgress?,
    supportsDownloads: Boolean,
    onBack: () -> Unit,
    onOpen: (BookCopy) -> Unit,
    onDownload: () -> Unit,
    onRemoveDownload: () -> Unit,
    pairing: PairingSlot?,
    readAlong: ReadAlongActions,
    onSetStatus: (ReadingStatus) -> Unit,
    onSetRating: (Int) -> Unit,
    seriesBooks: List<AggregatedBook>,
    onOpenSeries: (String) -> Unit,
    onOpenBook: (serverId: String, bookId: String) -> Unit,
    onOpenHighlights: () -> Unit,
    reading: BookReading?,
    onOpenSessions: () -> Unit,
    review: ReviewSlot?,
    saveCopy: SaveCopyAction?,
    hardcover: HardcoverLoad<HardcoverBookPanel?>,
    onRetryHardcover: () -> Unit,
    siteArea: (@Composable () -> Unit)?,
    onCoverClick: () -> Unit,
    onShare: (() -> Unit)?,
    collections: CollectionsSlot?,
    cawpile: CawpileArea?,
    moreIssues: MoreIssues?,
    onOpenMagazine: () -> Unit,
    peek: PeekSlot? = null,
    formats: FormatSlot? = null,
    modifier: Modifier = Modifier,
) {
    // issue #567 — Back on the left, Share on the right.
    val topBar: @Composable () -> Unit = {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            BackPill(onBack)
            Spacer(Modifier.weight(1f))
            onShare?.let { ShareButton(onClick = it) }
        }
    }
    // issue #551 — after About and Details, as in the mockup.
    val yourReview: @Composable () -> Unit = {
        review?.let {
            Spacer(Modifier.height(20.dp))
            YourReviewSection(it.review, it.serverName, onShow = it.onShow, onWrite = it.onWrite, series = it.series, shared = it.series)
        }
        // issue #568 — then the book on Hardcover, and its most-liked reviews there.
        if (hardcover !is HardcoverLoad.Ready || hardcover.value != null) {
            Spacer(Modifier.height(20.dp))
            HardcoverBookArea(hardcover, onRetry = onRetryHardcover)
        }
        siteArea?.let {
            Spacer(Modifier.height(20.dp))
            it()
        }
    }
    // issue #535 — placed after the actions and before About, as in the mockup.
    val yourReading: @Composable () -> Unit = {
        if (reading != null && reading.sittings > 0) {
            YourReadingSection(reading, onShowSessions = onOpenSessions)
            Spacer(Modifier.height(20.dp))
        }
    }
    val seriesShelf: @Composable () -> Unit = {
        // issue #784 — an issue's "More issues", with "All N" to its magazine.
        moreIssues?.let {
            Spacer(Modifier.height(20.dp))
            MoreIssuesShelf(it, onSeeAll = onOpenMagazine, onOpenBook = onOpenBook)
        }
        detail.summary.series?.takeIf { seriesBooks.isNotEmpty() }?.let { name ->
            Spacer(Modifier.height(20.dp))
            SeriesShelf(name, seriesBooks, onSeeAll = { onOpenSeries(name) }, onOpenBook = onOpenBook)
        }
    }
    BoxWithConstraints(modifier.fillMaxSize()) {
        // On a tablet / unfolded foldable, put the cover + actions in a fixed side column
        // and let the description + details fill the rest; otherwise stack in one column.
        val twoPane = maxWidth >= 720.dp

        if (twoPane) {
            Row(
                Modifier
                    .fillMaxSize()
                    .padding(24.dp),
                horizontalArrangement = Arrangement.spacedBy(32.dp),
            ) {
                Column(
                    Modifier
                        .width(300.dp)
                        .fillMaxHeight()
                        .verticalScroll(rememberScrollState()),
                ) {
                    topBar()
                    Spacer(Modifier.height(12.dp))
                    HeroBlock(detail, copies, onSetStatus, onSetRating, onOpenSeries, collections, stacked = true, onCoverClick = onCoverClick, cawpile = cawpile)
                    Spacer(Modifier.height(16.dp))
                    ActionButtons(
                        detail, copies, download, progress, supportsDownloads,
                        onOpen, onDownload, onRemoveDownload, onOpenHighlights, saveCopy, readAlong, pairing, peek, formats,
                    )
                }
                Column(
                    Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .verticalScroll(rememberScrollState()),
                ) {
                    yourReading()
                    AboutSection(detail)
                    Spacer(Modifier.height(20.dp))
                    DetailsSection(detail)
                    yourReview()
                    seriesShelf()
                }
            }
        } else {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
                Column(
                    Modifier
                        .widthIn(max = 720.dp)
                        .fillMaxHeight()
                        .verticalScroll(rememberScrollState())
                        .padding(20.dp),
                ) {
                    topBar()
                    Spacer(Modifier.height(12.dp))
                    HeroBlock(detail, copies, onSetStatus, onSetRating, onOpenSeries, collections, stacked = false, onCoverClick = onCoverClick, cawpile = cawpile)
                    Spacer(Modifier.height(20.dp))
                    ActionButtons(
                        detail, copies, download, progress, supportsDownloads,
                        onOpen, onDownload, onRemoveDownload, onOpenHighlights, saveCopy, readAlong, pairing, peek, formats,
                    )
                    Spacer(Modifier.height(20.dp))
                    yourReading()
                    AboutSection(detail)
                    Spacer(Modifier.height(20.dp))
                    DetailsSection(detail)
                    yourReview()
                    seriesShelf()
                }
            }
        }
    }
}

/** issue #932 — the Format list's lines, and picking one. */
internal class FormatSlot(val options: List<FormatOption>, val onChoose: (ContentFormat) -> Unit)

/** issue #551 — what book details needs for "Your review". */
internal class ReviewSlot(
    val review: BookReview?,
    val serverName: String,
    val onShow: () -> Unit,
    val onWrite: () -> Unit,
    /** issue #639 — the review of the book's series (Kavita), seen by the server's other readers. */
    val series: Boolean = false,
)

/** issue #639 — the series review card, for a Kavita book that is its series' only book. */
private fun seriesReviewSlot(
    state: BookDetailState,
    onOpen: (ReviewTarget.Series) -> Unit,
    onWrite: (ReviewTarget.Series) -> Unit,
): ReviewSlot? {
    val target = state.seriesReviewTarget ?: return null
    val review = state.seriesReview ?: return null
    return ReviewSlot(review.review, state.seriesReviewServerName, onShow = { onOpen(target) }, onWrite = { onWrite(target) }, series = true)
}

/**
 * issue #256 — "More in <series>": the series' other volumes in series order, merged across
 * servers, as a scrollable shelf at the bottom of Book Detail. "See all" opens the series.
 */
@Composable
private fun SeriesShelf(
    name: String,
    books: List<AggregatedBook>,
    onSeeAll: () -> Unit,
    onOpenBook: (serverId: String, bookId: String) -> Unit,
) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.weight(1f)) { SectionHeader("More in $name") }
        TextButton(onClick = onSeeAll) { Text("See all") }
    }
    Spacer(Modifier.height(8.dp))
    val slot = CoverAspects.slotOf(books.map { it.coverAspect ?: CoverAspects.shapeOf(it.coverUrl) })
    LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        items(books, key = { it.key }) { book ->
            Column(
                Modifier
                    .width(96.dp)
                    .clickable { onOpenBook(book.primary.serverId, book.primary.bookId) }
                    .semantics(mergeDescendants = true) {
                        contentDescription = listOfNotNull(
                            book.title,
                            seriesNumberLabel(book.seriesIndex)?.let { "book $it" },
                        ).joinToString(", ")
                    },
            ) {
                // Always numbered here, whatever the cover-badge setting — the position in the
                // series is the whole point of this shelf.
                CompositionLocalProvider(LocalCoverBadges provides LocalCoverBadges.current.copy(showSeriesNumber = true)) {
                    CoverImage(
                        coverUrl = book.coverUrl,
                        contentDescription = null,
                        format = book.format,
                        seriesIndex = book.seriesIndex,
                        aspectRatio = book.coverAspect,
                        slotAspect = slot,
                    )
                }
                Text(
                    book.title,
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 4.dp),
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun HeroBlock(
    detail: BookDetail,
    copies: List<BookCopy>,
    onSetStatus: (ReadingStatus) -> Unit,
    onSetRating: (Int) -> Unit,
    onOpenSeries: (String) -> Unit,
    collections: CollectionsSlot?,
    stacked: Boolean,
    onCoverClick: () -> Unit,
    cawpile: CawpileArea? = null,
) {
    val s = detail.summary
    val coverShape = s.coverAspect ?: CoverAspects.shapeOf(s.coverUrl)
    val coverUrl = s.coverUrl
    if (coverUrl != null && s.coverAspect != null) {
        SideEffect { CoverAspects.hint(coverUrl, s.coverAspect!!) }
    }
    val cover: @Composable (Modifier) -> Unit = { m ->
        Box(
            m
                .aspectRatio(coverShape)
                .clip(CoverShapeMedium)
                .clickable(onClick = onCoverClick)
                .background(MaterialTheme.colorScheme.surfaceVariant)
                .border(1.dp, MaterialTheme.colorScheme.outlineVariant, CoverShapeMedium),
        ) {
            var failed by remember(s.coverUrl) { mutableStateOf(false) }
            if (s.coverUrl != null && !failed) {
                // issue #163 — a cover added/changed server-side after this URL was first (and
                // maybe unsuccessfully) fetched would otherwise never be seen again: Coil keys
                // its memory/disk cache by URL, and this app's cover URLs are a fixed
                // `/books/{id}/cover` with no cache-busting param. Detail is the one place a
                // user is likely to check "did my newly-added cover show up", so it always
                // re-validates over the network here (WRITE_ONLY skips the cache *read*, not
                // the write) rather than trusting a stale cached miss/old image — the refreshed
                // result still populates the shared cache for the Library grid's benefit.
                val context = LocalPlatformContext.current
                AsyncImage(
                    model = remember(s.coverUrl) {
                        ImageRequest.Builder(context)
                            .data(s.coverUrl)
                            .memoryCachePolicy(CachePolicy.WRITE_ONLY)
                            .diskCachePolicy(CachePolicy.WRITE_ONLY)
                            .build()
                    },
                    contentDescription = null,
                    contentScale = CoverAspects.scaleFor(s.coverUrl, coverShape),
                    modifier = Modifier.fillMaxSize(),
                    onState = { state ->
                        failed = state is AsyncImagePainter.State.Error
                        if (state is AsyncImagePainter.State.Success) {
                            val size = state.painter.intrinsicSize
                            s.coverUrl?.let { CoverAspects.measured(it, size.width, size.height) }
                        }
                    },
                )
            } else {
                // Same "no cover" treatment as the grid's CoverImage — a genuine load failure
                // (no cover on the server, a 404) reads identically to "there's just no cover".
                Column(
                    Modifier.align(Alignment.Center),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Icon(
                        Icons.AutoMirrored.Filled.MenuBook,
                        contentDescription = null,
                        modifier = Modifier.size(40.dp),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        "No Cover",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
    val titleColumn: @Composable (Alignment.Horizontal) -> Unit = { alignment ->
        val centred = alignment == Alignment.CenterHorizontally
        val textAlign = if (centred) TextAlign.Center else null
        val gap = 8.dp
        // issue #784 — an issue is headed by its magazine, with its date and number under it.
        val issue = s.issue
        Column(horizontalAlignment = alignment) {
            Text(issue?.magazineName ?: s.title, style = MaterialTheme.typography.headlineMedium, textAlign = textAlign)
            if (issue != null) {
                Text(
                    IssueText.detailLine(issue, s.title),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    textAlign = textAlign,
                )
                IssueText.note(issue)?.let {
                    Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = textAlign)
                }
            }
            if (s.authorLine.isNotBlank()) {
                Text(
                    s.authorLine,
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = textAlign,
                )
            }
            s.series?.takeIf { issue == null }?.let {
                // issue #256 — tap the series to see the whole thing, in order.
                Text(
                    buildString {
                        append(it)
                        s.seriesIndex?.let { n -> append("  #${n.toString().removeSuffix(".0")}") }
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier
                        .clickable(onClickLabel = "Open series") { onOpenSeries(it) }
                        .padding(vertical = 4.dp),
                )
            }
            Spacer(Modifier.height(8.dp))
            // issue #298 — an OPDS catalog keeps no reading status or rating for its books.
            val catalogOnly = copies.isCatalogOnly()
            // issue #327 — only what the book's server can store: Komga has no ratings and
            // knows read and unread only. With copies on several servers, the richest wins.
            val statuses = copies.maxByOrNull { it.statuses.size }?.statuses ?: ReadingStatus.entries
            val rates = copies.isEmpty() || copies.any { it.hasRating }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(gap, alignment)) {
                AssistChip(onClick = {}, shape = Pill, label = { Text(formatLabel(detail)) })
                if (!catalogOnly && statuses.isNotEmpty()) ReadingStatusChip(detail.readingStatus, statuses, onSetStatus)
                collections?.let { CollectionsChip(it) }
            }
            // issue #495
            detail.readAlong?.takeIf { !catalogOnly }?.let { info ->
                Spacer(Modifier.height(6.dp))
                ReadAlongBadge(info)
            }
            if (!catalogOnly && rates) {
                Spacer(Modifier.height(6.dp))
                // issue #783 — the CAWPILE score beside the stars, and its scores (or the button) under them.
                Row(verticalAlignment = Alignment.CenterVertically) {
                    RatingRow(detail.rating, onSetRating)
                    cawpile?.rating?.let { CawpileChip(it.score, cawpile.onOpen) }
                }
                cawpile?.let { CawpileUnderStars(it, alignment) }
            }
            val serverNames = copies.map { it.serverName }.distinct()
            if (serverNames.isNotEmpty()) {
                FlowRow(
                    modifier = Modifier.padding(top = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp, alignment),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    serverNames.forEach { ServerChip(it) }
                }
            }
        }
    }

    if (stacked) {
        cover(Modifier.width(180.dp))
        Spacer(Modifier.height(16.dp))
        titleColumn(Alignment.Start)
    } else {
        // issue #395 — on a phone the cover leads, centred, with its title under it.
        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
            cover(Modifier.width(200.dp))
            Spacer(Modifier.height(16.dp))
            titleColumn(Alignment.CenterHorizontally)
        }
    }
}

/** A compact, non-interactive take on [AssistChip] — names the server a book lives on. */
@Composable
private fun ServerChip(name: String) {
    Row(
        modifier = Modifier
            .clip(Pill)
            .border(1.dp, MaterialTheme.colorScheme.outline, Pill)
            .padding(horizontal = 10.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Icon(
            Icons.Filled.Dns,
            contentDescription = null,
            modifier = Modifier.size(13.dp),
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(name, style = MaterialTheme.typography.labelMedium)
    }
}

/** issue #732 — how many collections the book is in, and what opens the sheet. */
class CollectionsSlot(val count: Int, val onClick: () -> Unit)

@Composable
private fun CollectionsChip(slot: CollectionsSlot) {
    val isIn = slot.count > 0
    AssistChip(
        onClick = slot.onClick,
        shape = Pill,
        label = { Text(CollectionTexts.chip(slot.count)) },
        leadingIcon = {
            Icon(Icons.Filled.CollectionsBookmark, contentDescription = null, modifier = Modifier.size(AssistChipDefaults.IconSize))
        },
        colors = if (isIn) {
            AssistChipDefaults.assistChipColors(
                containerColor = MaterialTheme.colorScheme.secondaryContainer,
                labelColor = MaterialTheme.colorScheme.onSecondaryContainer,
                leadingIconContentColor = MaterialTheme.colorScheme.onSecondaryContainer,
            )
        } else {
            AssistChipDefaults.assistChipColors()
        },
        border = if (isIn) null else AssistChipDefaults.assistChipBorder(enabled = true),
    )
}

@Composable
private fun ReadingStatusChip(current: ReadingStatus?, options: List<ReadingStatus>, onSet: (ReadingStatus) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        AssistChip(
            onClick = { open = true },
            shape = Pill,
            label = { Text(current?.label ?: "Set status") },
        )
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            options.forEach { status ->
                DropdownMenuItem(
                    text = { Text(status.label) },
                    trailingIcon = {
                        if (status == current) Icon(Icons.Filled.Check, contentDescription = "current")
                    },
                    onClick = { open = false; onSet(status) },
                )
            }
        }
    }
}

/** Tappable 1–5 star row (issue #264) — tapping star N sets the rating to N; there's no way to
 *  clear a rating from here (see [BookDetailState.setRating]'s doc comment on why "clear" was
 *  scoped out of v1). */
@Composable
private fun RatingRow(rating: Int?, onSetRating: (Int) -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
        for (star in 1..5) {
            val filled = rating != null && star <= rating
            Icon(
                if (filled) Icons.Filled.Star else Icons.Filled.StarBorder,
                contentDescription = "Rate $star star${if (star == 1) "" else "s"}",
                tint = if (filled) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
                modifier = Modifier
                    .clickable { onSetRating(star) }
                    .padding(6.dp)
                    .size(20.dp),
            )
        }
    }
}

/** issue #822 — the book's Track / Peek choice for its page: [peeking], and changing it. */
internal class PeekSlot(val peeking: Boolean, val onSet: (Boolean) -> Unit)

/** issue #822 — the room inside the tray round Read and the Track / Peek switch. */
private val TrayPadding = 6.dp

/** issue #822 — the line under the switch while the book is on Peek. */
internal const val PEEK_HELP = "Opens the book without saving your place or syncing progress. Remembered for this book."

/** Read, Read along and Listen, side by side (issue #617, decision 3). */
@Composable
private fun ReadButtons(
    readButton: @Composable (Modifier, PaddingValues) -> Unit,
    hasReadAlong: Boolean,
    listen: (() -> Unit)?,
    readAlong: ReadAlongActions,
) {
    val three = hasReadAlong && listen != null
    val tight = PaddingValues(horizontal = 10.dp)
    ButtonLines(spacing = if (three) 8.dp else 10.dp) {
        readButton(Modifier, if (three) tight else ButtonDefaults.ContentPadding)
        if (hasReadAlong) {
            FilledTonalButton(
                onClick = readAlong.onRead,
                modifier = Modifier.heightIn(min = 54.dp),
                contentPadding = if (three) tight else ButtonDefaults.ContentPadding,
            ) {
                ButtonLabel({ Icon(Icons.Filled.Headphones, contentDescription = null) }, "Read along")
            }
        }
        if (listen != null) {
            FilledTonalButton(
                onClick = listen,
                modifier = Modifier.heightIn(min = 54.dp),
                contentPadding = if (three) tight else ButtonDefaults.ContentPadding,
            ) {
                ButtonLabel({ Icon(Icons.Filled.Headphones, contentDescription = null) }, "Listen")
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ActionButtons(
    detail: BookDetail,
    copies: List<BookCopy>,
    download: Download?,
    progress: ReadingProgress?,
    supportsDownloads: Boolean,
    onOpen: (BookCopy) -> Unit,
    onDownload: () -> Unit,
    onRemoveDownload: () -> Unit,
    onOpenHighlights: () -> Unit,
    saveCopy: SaveCopyAction?,
    readAlong: ReadAlongActions,
    pairing: PairingSlot? = null,
    peek: PeekSlot? = null,
    formats: FormatSlot? = null,
) {
    // issue #932 — first, as every button below acts on the format picked here.
    if (formats != null && formats.options.isNotEmpty()) {
        FormatPicker(formats.options, formats.onChoose)
        Spacer(Modifier.height(12.dp))
    }
    val format = detail.summary.format
    // issue #298 — an OPDS book's actions are the catalog's own: Read (an open-access file)
    // now, Borrow later (#294). Its file can be kept or saved (#545).
    val catalogOnly = copies.isCatalogOnly()
    val isAudio = format == ContentFormat.AUDIOBOOK
    val canOpen = format == ContentFormat.EPUB ||
        format == ContentFormat.COMIC ||
        format == ContentFormat.PDF ||
        format == ContentFormat.AUDIOBOOK ||
        // issue #620 — opened as an EPUB made from them.
        format.needsConversion
    var showPicker by remember { mutableStateOf(false) }
    var showReadAlongDownload by remember { mutableStateOf(false) }
    // issue #495 — a book with narration reads, or reads along, side by side.
    val readAlongInfo = detail.readAlong?.takeIf { format == ContentFormat.EPUB && !catalogOnly }

    val readButton: @Composable (Modifier, PaddingValues) -> Unit = { m, padding ->
        Button(
            onClick = {
                if (copies.size > 1) showPicker = true else onOpen(copies.first())
            },
            enabled = canOpen,
            modifier = m.heightIn(min = 54.dp),
            contentPadding = padding,
        ) {
            // issue #822 — on Peek, the button says so.
            val peeking = peek?.peeking == true && canOpen
            ButtonLabel(
                { Icon(if (peeking) PeekMode.PEEK.icon else Icons.Filled.PlayArrow, contentDescription = null) },
                when {
                    peeking -> "Peek"
                    isAudio -> "Play"
                    canOpen -> "Read"
                    catalogOnly -> "No free copy to read"
                    else -> "Read (reader coming soon)"
                },
            )
        }
    }
    // issue #617 — Read, Read along and Listen stay separate; Listen is the paired audiobook.
    val listen = pairing?.onListen?.takeIf { !catalogOnly }
    // issue #822 — Track / Peek beside the button(s), in a tray, with a line saying what it does.
    val peekSlot = peek?.takeIf { canOpen }
    val several = readAlongInfo != null || listen != null
    if (peekSlot != null) {
        // issue #859 — the tray is a pill round one line, and a rounded rectangle (the Details
        // card's corners) round two, with Track / Peek centred under the button(s).
        val trayColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.08f)
        val stackedTray = MaterialTheme.shapes.large
        val switch: @Composable () -> Unit = {
            ChoiceRow(
                options = listOf(PeekMode.TRACK, PeekMode.PEEK),
                selected = if (peekSlot.peeking) PeekMode.PEEK else PeekMode.TRACK,
                label = { peekModeLabel(it, inReader = false) },
                onSelect = { peekSlot.onSet(it == PeekMode.PEEK) },
                icon = { it.icon },
                wrap = true,
                modifier = Modifier.semantics { contentDescription = "Progress" },
            )
        }
        if (several) {
            Column(
                Modifier.fillMaxWidth().background(trayColor, stackedTray).padding(TrayPadding),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                ReadButtons(readButton, readAlongInfo != null, listen, readAlong)
                Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) { switch() }
            }
        } else {
            // issue #859 — beside the switch while Read keeps its word on one line (tight sides
            // help), else Read across the tray and the switch centred under it, as with Listen.
            ButtonBesideSwitch(
                gap = 8.dp,
                lineGap = 6.dp,
                trayColor = trayColor,
                trayPadding = TrayPadding,
                stackedTray = stackedTray,
                modifier = Modifier.fillMaxWidth(),
                button = {
                    readButton(Modifier, PaddingValues(horizontal = 12.dp))
                },
                switch = switch,
            )
        }
        Text(
            if (peekSlot.peeking) {
                PEEK_HELP
            } else if (catalogOnly) {
                "Your place is saved on this device."
            } else {
                "Your place is saved and synced to ${copies.first().serverName}."
            },
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(start = 4.dp, end = 4.dp, top = 8.dp),
        )
    } else if (several) {
        ReadButtons(readButton, readAlongInfo != null, listen, readAlong)
    } else {
        readButton(Modifier.fillMaxWidth(), ButtonDefaults.ContentPadding)
    }
    ProgressRow(detail, progress)

    pairing?.card?.takeIf { !catalogOnly }?.let { card ->
        Spacer(Modifier.height(10.dp))
        card()
    }

    // issue #259 — audiobooks can span many files, so there's no single file to save a copy of.
    // issue #349 — a book read page by page from the server has no file to save or keep.
    // issue #674 — an audiobook made of several files is kept file by file.
    val streamed = detail.pageStream != null
    val fileActions = fileActions(
        format = format,
        streamed = streamed,
        catalogOnly = catalogOnly,
        hasFile = detail.primaryAcquisition != null,
        supportsDownloads = supportsDownloads,
    )
    val copyAction = saveCopy?.takeIf { fileActions.saveCopy }
    val offline = fileActions.offline
    if (offline || copyAction != null) {
        Spacer(Modifier.height(8.dp))
        Row(verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (offline) {
                val download495 = when {
                    readAlongInfo == null -> onDownload
                    readAlongInfo.hasTextOnly -> {
                        { readAlong.onLoadSizes(); showReadAlongDownload = true }
                    }
                    // issue #529 — a read-along EPUB with no plain copy beside it: nothing to choose.
                    else -> {
                        { readAlong.onDownload(true) }
                    }
                }
                Box(Modifier.weight(1f)) { DownloadButton(download, download495, onRemoveDownload) }
            }
            copyAction?.let { SaveCopyButton(it) }
        }
    }

    // issue #266 — EPUB only: both servers expose EPUB highlights as structured, listable
    // records; Grimmory's PDF annotations are one opaque blob for its own PDF.js viewer, so a
    // PDF list couldn't be offered on both servers alike.
    // issue #619 — a catalog's book has it too: its highlights and saved words stay on this device.
    if (format == ContentFormat.EPUB) {
        Spacer(Modifier.height(8.dp))
        OutlinedButton(
            onClick = onOpenHighlights,
            shape = Pill,
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
        ) {
            ButtonLabel({ Icon(Icons.Filled.FormatQuote, contentDescription = null) }, "Highlights and words")
        }
    }

    ServerLinks(copies)

    if (showReadAlongDownload && readAlongInfo != null) {
        ReadAlongDownloadSheet(
            title = detail.summary.title,
            info = readAlongInfo,
            audioBytes = readAlong.audioBytes,
            onDismiss = { showReadAlongDownload = false },
            onDownload = { withNarration ->
                showReadAlongDownload = false
                readAlong.onDownload(withNarration)
            },
        )
    }

    if (showPicker) {
        ModalBottomSheet(scrimColor = einkSheetScrim(), dragHandle = EinkAwareSheetHandle, onDismissRequest = { showPicker = false }) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp)
                    .padding(bottom = 24.dp)
                    .navigationBarsPadding(),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    if (isAudio) "Play From" else "Read From",
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.padding(bottom = 6.dp),
                )
                copies.forEach { copy ->
                    Button(
                        onClick = { showPicker = false; onOpen(copy) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 56.dp),
                    ) {
                        ButtonLabel(
                            { Icon(Icons.Filled.PlayArrow, contentDescription = null) },
                            copy.serverName,
                            style = MaterialTheme.typography.titleMedium,
                        )
                    }
                }
            }
        }
    }
}

/** Phase 4 (issue #115) — the mockup's progress row (a pill track + a "42% · 4h 52m left"
 * style line) directly under the Play/Read button. [ReadingProgress] only carries a
 * percentage, no duration — for audiobooks the remaining time is computed from
 * [BookDetail.audio]'s total duration, matching what the mockup shows; other formats just get
 * a plain "NN% read". Hidden entirely below 1% (nothing started yet), rather than showing an
 * empty bar. */
@Composable
private fun ProgressRow(detail: BookDetail, progress: ReadingProgress?) {
    val pct = progress?.percent?.coerceIn(0.0, 1.0) ?: return
    if (pct < 0.01) return
    val isAudio = detail.summary.format == ContentFormat.AUDIOBOOK
    val label = buildString {
        append((pct * 100).toInt())
        append("% ")
        val durationMs = detail.audio?.durationMs
        if (isAudio && durationMs != null && durationMs > 0) {
            append("· ").append(hoursMinutes((durationMs * (1 - pct)).toLong())).append(" left")
        } else {
            append(if (isAudio) "listened" else "read")
        }
    }
    Row(
        Modifier.fillMaxWidth().padding(top = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        LinearProgressIndicator(
            progress = { pct.toFloat() },
            modifier = Modifier.weight(1f).height(6.dp).clip(Pill),
        )
        Text(
            label,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** Phase 4 (issue #115) — the mockup's small-caps section header ("ABOUT", "DETAILS"), shared
 * by both sections below instead of each rolling its own Text style. */
/** issue #298 — every copy of this book comes from an OPDS catalog (none from a server). */
private fun List<BookCopy>.isCatalogOnly(): Boolean = isNotEmpty() && all { it.isCatalog }

/** Book details' file actions: keep it offline, save a copy to the device. */
internal data class FileActions(val offline: Boolean, val saveCopy: Boolean)

/**
 * issue #259 — an audiobook has no single file to save a copy of. Issue #349 — a book read
 * page by page has none to keep or save (an audiobook of several files is kept, #674). Issue #545 —
 * an OPDS book can be kept and saved like any other once the catalog offers it as a free file
 * (only open-access files are kept as its acquisitions); one it only lends or sells can't.
 */
internal fun fileActions(
    format: ContentFormat,
    streamed: Boolean,
    catalogOnly: Boolean,
    hasFile: Boolean,
    supportsDownloads: Boolean,
): FileActions {
    val file = !streamed && (!catalogOnly || hasFile)
    return FileActions(
        offline = supportsDownloads && file,
        saveCopy = file && format != ContentFormat.AUDIOBOOK,
    )
}

@Composable
internal fun SectionHeader(text: String) {
    Text(
        text.uppercase(),
        style = MaterialTheme.typography.labelLarge,
        letterSpacing = 1.4.sp,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
private fun AboutSection(detail: BookDetail) {
    SectionHeader("About")
    val description = detail.description?.takeIf { it.isNotBlank() }
    Text(
        description ?: "No description available.",
        style = MaterialTheme.typography.bodyMedium.passage(),
        color = if (description != null) {
            MaterialTheme.colorScheme.onSurface
        } else {
            MaterialTheme.colorScheme.onSurfaceVariant
        },
        modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
    )
}

@Composable
private fun DetailsSection(detail: BookDetail) {
    val s = detail.summary
    SectionHeader("Details")
    Spacer(Modifier.height(8.dp))
    // Phase 4 (issue #115) — the mockup wraps every meta row in one rounded card with divider
    // lines between rows, instead of bare label/value pairs floating on the page.
    val rows = listOfNotNull(
        "Format" to formatLabel(detail),
    ) + detail.extraDetails + listOfNotNull(

        s.series?.let {
            "Series" to buildString {
                append(it)
                s.seriesIndex?.let { n -> append(" #${n.toString().removeSuffix(".0")}") }
            }
        },
        detail.narratorLine.takeIf { it.isNotBlank() }?.let { "Narrator" to it },
        detail.publisher?.let { "Publisher" to it },
        detail.publishedDate?.let { "Published" to it },
        detail.language?.let { "Language" to bookLanguageName(it) },
        detail.isbn?.let { "ISBN" to it },
        detail.pageCount?.let { "Pages" to it.toString() },
        // issue #819 — an audiobook's length, where a book has its pages.
        audiobookLength(detail.audio?.durationMs)?.let { "Length" to it },
        detail.categories.takeIf { it.isNotEmpty() }?.let { "Categories" to it.joinToString(", ") },
        detail.fileSizeBytes?.let { "File size" to formatFileSize(it) },
    )
    Surface(
        color = MaterialTheme.colorScheme.surfaceVariant,
        shape = MaterialTheme.shapes.large,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(horizontal = 14.dp)) {
            rows.forEachIndexed { index, (label, value) ->
                MetaRow(label, value)
                if (index != rows.lastIndex) HorizontalDivider()
            }
        }
    }
}

/**
 * The file's extension (`epub`, `cbz`, `m4b`…), falling back to the content-type name; for a book
 * in several formats, each of them (issue #932).
 */
private fun formatLabel(detail: BookDetail): String =
    detail.formats.takeIf { it.isNotEmpty() }?.joinToString(", ") { it.fileExtension ?: it.format.name.lowercase() }
        ?: detail.fileExtension?.takeIf { it.isNotBlank() }
        ?: detail.summary.format.name.lowercase()

internal fun formatFileSize(bytes: Long): String = when {
    bytes >= 1_000_000_000 -> "${oneDecimal(bytes / 1_000_000_000.0)} GB"
    bytes >= 1_000_000 -> "${oneDecimal(bytes / 1_000_000.0)} MB"
    bytes >= 1_000 -> "${kotlin.math.round(bytes / 1_000.0).toLong()} KB"
    else -> "$bytes B"
}

/** `"%.1f".format(value)`'s JVM-only `java.util.Formatter` isn't available on Kotlin/Native —
 * this is the portable equivalent (always one decimal digit, half-up rounded). */
private fun oneDecimal(value: Double): String {
    val tenths = kotlin.math.round(value * 10).toLong()
    return "${tenths / 10}.${kotlin.math.abs(tenths % 10)}"
}

/** The icon and words of a pill button on this screen, centred (issue #395). */
@Composable
internal fun RowScope.ButtonLabel(
    icon: @Composable () -> Unit,
    label: String,
    style: androidx.compose.ui.text.TextStyle? = null,
) {
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        icon()
        // Not defaulted to LocalTextStyle.current directly: Text's own no-arg default already
        // does that, and passing an explicit TextStyle here (even TextStyle.Unspecified) would
        // bypass that inheritance instead of merging with it.
        if (style != null) Text(label, style = style) else Text(label)
    }
}

/** issue #260 — "View on <server>" for every copy whose server has a web app, opening that
 * book's own page there in the browser. One per copy, so a book merged from two servers
 * links to both. */
@Composable
private fun ServerLinks(copies: List<BookCopy>) {
    val uriHandler = LocalUriHandler.current
    copies.forEach { copy ->
        val url = copy.webUrl ?: return@forEach
        TextButton(
            onClick = { runCatching { uriHandler.openUri(url) } },
            modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
        ) {
            ButtonLabel(
                { Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = null) },
                "View on ${copy.serverName}",
            )
        }
    }
}

/** issue #259 — the "save a copy to Downloads" icon button's state, bundled so it passes
 * through Book Detail's layout as one value. */
data class SaveCopyAction(
    val saving: Boolean,
    /** "Downloads", or the folder picked in Settings. */
    val destination: String,
    val onClick: () -> Unit,
)

/** issue #259 — icon-only, beside "Make available offline": that keeps the app's own private
 * copy; this saves a copy of the file to Downloads (or the folder chosen in Settings) for use
 * outside the app. */
@Composable
private fun SaveCopyButton(action: SaveCopyAction) {
    OutlinedIconButton(
        onClick = action.onClick,
        enabled = !action.saving,
        modifier = Modifier.size(48.dp),
        // Same outline as the "Make available offline" pill beside it.
        border = ButtonDefaults.outlinedButtonBorder(enabled = !action.saving),
    ) {
        if (action.saving) {
            CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
        } else {
            Icon(Icons.Filled.Download, contentDescription = "Save a copy to ${action.destination}")
        }
    }
}

@Composable
private fun DownloadButton(
    download: Download?,
    onDownload: () -> Unit,
    onRemove: () -> Unit,
) {
    when (download?.status) {
        DownloadStatus.DONE -> OutlinedButton(
            onClick = onRemove,
            shape = Pill,
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
        ) {
            ButtonLabel({ Icon(Icons.Filled.CheckCircle, contentDescription = null) }, "Downloaded — remove")
        }

        DownloadStatus.QUEUED, DownloadStatus.RUNNING -> Column(Modifier.fillMaxWidth()) {
            OutlinedButton(
                onClick = onRemove,
                shape = Pill,
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
            ) {
                val pct = download.fraction?.let { " ${(it * 100).toInt()}%" }.orEmpty()
                ButtonLabel(
                    { Icon(Icons.Filled.Delete, contentDescription = null) },
                    if (download.status == DownloadStatus.RUNNING) "Downloading$pct — cancel" else "Queued — cancel",
                )
            }
            val fraction = download.fraction
            if (fraction != null) {
                LinearProgressIndicator(
                    progress = { fraction },
                    modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
                )
            } else {
                LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 6.dp))
            }
        }

        DownloadStatus.FAILED -> Column(Modifier.fillMaxWidth()) {
            OutlinedButton(
                onClick = onDownload,
                shape = Pill,
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
            ) {
                ButtonLabel({ Icon(Icons.Filled.ErrorOutline, contentDescription = null) }, "Download failed — retry")
            }
            download.error?.let {
                Text(
                    it,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(top = 4.dp),
                )
            }
        }

        null -> OutlinedButton(
            onClick = onDownload,
            shape = Pill,
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
        ) {
            ButtonLabel({ Icon(Icons.Filled.CloudDownload, contentDescription = null) }, "Make available offline")
        }
    }
}

@Composable
private fun MetaRow(label: String, value: String) {
    Row(Modifier.fillMaxWidth().padding(vertical = 10.dp), Arrangement.spacedBy(12.dp)) {
        Text(
            label.uppercase(),
            style = MaterialTheme.typography.bodySmall,
            fontSize = 11.sp,
            letterSpacing = 0.5.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.width(104.dp),
        )
        Text(value, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
    }
}

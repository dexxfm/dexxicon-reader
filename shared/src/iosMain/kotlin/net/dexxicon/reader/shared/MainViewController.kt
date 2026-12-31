package net.dexxicon.reader.shared

import platform.Foundation.NSURL
import platform.UIKit.UIApplication
import androidx.compose.foundation.isSystemInDarkTheme
import net.dexxicon.reader.core.datastore.AppPreferences
import net.dexxicon.reader.core.datastore.AppTheme
import net.dexxicon.reader.core.designsystem.theme.DexxiconTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.platform.LoadedFont
import androidx.compose.ui.viewinterop.UIKitViewController
import androidx.compose.ui.window.ComposeUIViewController
import coil3.SingletonImageLoader
import io.ktor.http.Url
import kotlinx.coroutines.launch
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.MutableSharedFlow
import androidx.compose.runtime.rememberUpdatedState
import net.dexxicon.reader.core.data.EndOfBookRules
import net.dexxicon.reader.core.data.pagePercent
import net.dexxicon.reader.core.datastore.ReaderDisplayPreferences
import net.dexxicon.reader.core.datastore.ReaderTapZone
import net.dexxicon.reader.core.datastore.ReaderTheme
import net.dexxicon.reader.core.datastore.ReaderBarItem
import net.dexxicon.reader.core.datastore.ReaderFontFamily
import net.dexxicon.reader.core.model.Bookmark
import net.dexxicon.reader.core.model.ContentFormat
import net.dexxicon.reader.core.model.Highlight
import net.dexxicon.reader.core.model.HighlightColor
import net.dexxicon.reader.core.serverapi.annotation.EPUB_SOURCE_NEEDED
import net.dexxicon.reader.core.serverapi.annotation.EpubPackage
import net.dexxicon.reader.core.serverapi.annotation.epubPositionAnchor
import net.dexxicon.reader.core.serverapi.annotation.epubSelectionCfiScript
import net.dexxicon.reader.core.serverapi.annotation.epubVisibleTextRangeScript
import net.dexxicon.reader.shared.carplay.CarPlayLibraryBridge
import net.dexxicon.reader.shared.di.AppContainer
import net.dexxicon.reader.shared.settings.reportProblem
import net.dexxicon.reader.shared.di.PlatformContext
import net.dexxicon.reader.shared.di.createAppContainer
import net.dexxicon.reader.shared.player.AirPlayButton
import net.dexxicon.reader.shared.player.AudiobookOptionsBridge
import net.dexxicon.reader.shared.player.SideColumnAirPlayButton
import net.dexxicon.reader.shared.player.NowPlaying
import net.dexxicon.reader.shared.player.PlayerActions
import net.dexxicon.reader.shared.player.CloseWhenBookFinishes
import net.dexxicon.reader.shared.player.PairedBookAction
import net.dexxicon.reader.shared.player.PlayerScreen
import net.dexxicon.reader.shared.player.playerSliderSetting
import net.dexxicon.reader.shared.player.PlayerUiSnapshot
import net.dexxicon.reader.shared.reader.AudiobookProgressSync
import net.dexxicon.reader.shared.reader.ReaderBarValues
import net.dexxicon.reader.shared.reader.rememberReaderPeek
import net.dexxicon.reader.shared.reader.ReaderChrome
import net.dexxicon.reader.shared.reader.ReaderScreenOnBridge
import net.dexxicon.reader.shared.reader.withChapterPositions
import net.dexxicon.reader.shared.reader.chapterIndexAtPosition
import net.dexxicon.reader.shared.reader.epub.epubAtEnd
import net.dexxicon.reader.shared.reader.epub.epubChapterBarScript
import net.dexxicon.reader.shared.reader.epub.epubLastPageScript
import net.dexxicon.reader.shared.reader.epub.needsEpubChapterBar
import net.dexxicon.reader.shared.reader.epub.EpubVisibleChapter
import net.dexxicon.reader.shared.reader.epub.hrefAndProgressionFromLocatorJson
import net.dexxicon.reader.shared.reader.epub.keptFor
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import net.dexxicon.reader.core.common.Outcome
import net.dexxicon.reader.core.common.Logger
import net.dexxicon.reader.shared.reader.comic.ComicProgressBridge
import net.dexxicon.reader.shared.reader.comic.ComicReader
import net.dexxicon.reader.shared.reader.comic.RarBlock
import net.dexxicon.reader.shared.reader.comic.RarBlocks
import net.dexxicon.reader.core.data.series.IssueRef
import net.dexxicon.reader.core.data.series.SeriesStreamRules
import net.dexxicon.reader.shared.reader.epub.EpubProgressBridge
import net.dexxicon.reader.shared.reader.lookup.lookUpSession
import net.dexxicon.reader.shared.reader.xray.xraySession
import net.dexxicon.reader.shared.reader.readalong.readAlongSession
import net.dexxicon.reader.shared.reader.readalong.ai.readAlongAiController
import net.dexxicon.reader.shared.reader.readalong.ai.readAlongAiOffered
import net.dexxicon.reader.shared.reader.readalong.ai.readAlongAiStartHere
import net.dexxicon.reader.shared.reader.readaloud.readAloudSession
import net.dexxicon.reader.shared.reader.readaloud.readAloudFinished
import net.dexxicon.reader.shared.reader.readaloud.readAloudPendingListen
import net.dexxicon.reader.shared.reader.readaloud.readAloudAskHandled
import net.dexxicon.reader.shared.reader.readaloud.readAlongHereHook
import net.dexxicon.reader.shared.reader.epub.EpubMarginGeometry
import net.dexxicon.reader.shared.reader.epub.EpubPageZoomViewController
import net.dexxicon.reader.shared.reader.epub.EpubReaderActions
import net.dexxicon.reader.shared.reader.epub.EpubReaderNativeState
import net.dexxicon.reader.shared.reader.epub.EpubReaderScreen
import net.dexxicon.reader.shared.reader.epub.EpubReaderUiState
import net.dexxicon.reader.shared.reader.epub.EpubScrub
import net.dexxicon.reader.shared.reader.epub.TocEntry
import net.dexxicon.reader.shared.reader.epub.progressionFromLocatorJson
import net.dexxicon.reader.shared.reader.epub.titleFromLocatorJson
import net.dexxicon.reader.shared.reader.pdf.PdfProgressBridge
import net.dexxicon.reader.shared.reader.curl.PageCurlController
import net.dexxicon.reader.shared.reader.curl.PageCurlOverlay
import net.dexxicon.reader.core.designsystem.component.PrintedPaper
import net.dexxicon.reader.shared.reader.pdf.PdfReaderActions
import net.dexxicon.reader.shared.reader.pdf.PdfReaderNativeState
import net.dexxicon.reader.shared.reader.pdf.PdfReaderScreen
import net.dexxicon.reader.shared.reader.pdf.PdfReaderUiState
import net.dexxicon.reader.shared.reader.pdf.pageFromLocatorJson
import net.dexxicon.reader.shared.reader.pdf.progressionFromLocatorJson as pdfProgressionFromLocatorJson
import platform.UIKit.UIViewController
import platform.Foundation.NSData
import platform.Foundation.NSBundle
import platform.Foundation.create
import platform.posix.memcpy
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.usePinned
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import kotlin.math.abs
import androidx.compose.runtime.produceState
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.withTimeoutOrNull

/**
 * One process-lifetime [AppContainer] — hoisted out of `MainViewController`'s Compose content
 * (previously a `remember { }` inside it) so a plain top-level Kotlin function can hand a piece
 * of it to Swift too (see [audiobookProgressSync] below), not just the Compose tree. Behavior
 * is unchanged for everything that already went through the old `remember`-scoped instance:
 * this app has exactly one root Compose UI for its whole lifetime on iOS, so a `remember` tied
 * to that composition and a plain process-lifetime singleton are already equivalent in
 * practice — this just makes that equivalence available outside Compose as well.
 */
internal val appContainer: AppContainer by lazy {
    createAppContainer(PlatformContext()).also { container ->
        // issue #173 — Coil3's Android integration auto-discovers a `SingletonImageLoader
        // .Factory` by checking whether `Application` implements it (see
        // `DexxiconApplication.newImageLoader`); there's no such auto-detection on iOS (or any
        // other non-Android target), so without registering one explicitly here, the first
        // `AsyncImage` call lazily builds a bare default `ImageLoader` with no network fetcher
        // at all — every cover request fails silently. `container.imageLoader` already wires
        // Coil to this same `AppContainer`'s authenticated Ktor client (see that property's
        // own doc comment on why cover images reuse it rather than a second, unauthenticated
        // one) — `setSafe` only takes effect if nothing has built the singleton loader yet,
        // which holds here since this runs before any Composable has had a chance to.
        SingletonImageLoader.setSafe { container.imageLoader }
        // issue #534 — reading time stops while the app is in the background.
        watchAppLifecycle(container.readingSessions)
    }
}

/**
 * issue #686 — the status bar (and home indicator) hide with the reader's controls: Swift's
 * `FullScreenReaderPresentation.setFullscreen` does the hiding, through [onFullscreenChange].
 */
@Composable
private fun ReaderStatusBar(chromeVisible: Boolean, onFullscreenChange: (Boolean) -> Unit) {
    val change by rememberUpdatedState(onFullscreenChange)
    // Only changes are sent: the reader opens with the status bar showing.
    val hiddenNow = remember { booleanArrayOf(false) }
    LaunchedEffect(chromeVisible) {
        val hidden = ReaderChrome.systemBarsHidden(chromeVisible)
        if (hidden != hiddenNow[0]) {
            hiddenNow[0] = hidden
            change(hidden)
        }
    }
}

private fun ReaderDisplayPreferences.iosEpubBackground(systemInDark: Boolean): Color = when (theme) {
    ReaderTheme.LIGHT -> Color.White
    ReaderTheme.SEPIA -> Color(0xFFFAF4E8)
    ReaderTheme.GREY -> Color(0xFFC8CBCF)
    ReaderTheme.DARK -> Color.Black
    ReaderTheme.EINK -> Color.White
    ReaderTheme.CUSTOM_1 -> Color(custom1Background or 0xFF000000.toInt())
    ReaderTheme.CUSTOM_2 -> Color(custom2Background or 0xFF000000.toInt())
    ReaderTheme.SEPIA_DARK, ReaderTheme.FERN, ReaderTheme.ARCTIC, ReaderTheme.MIDNIGHT, ReaderTheme.NORD,
    ReaderTheme.AMBER_NIGHT, ReaderTheme.DARK_MOSS -> Color(checkNotNull(paintedColors).background)
    ReaderTheme.SYSTEM -> if (systemInDark) Color.Black else Color.White
}

@Composable
private fun readerBarBook(serverId: String, bookId: String): ReaderBarValues {
    val values by produceState(ReaderBarValues(), serverId, bookId) {
        val download = appContainer.downloadRepository.get(serverId, bookId)
        val detail = when (val result = appContainer.catalogRepository.detail(serverId, bookId)) {
            is Outcome.Success -> result.value
            is Outcome.Failure -> {
                Logger.w("ReaderBars", "Could not load book metadata: ${result.error.message}")
                null
            }
        }
        value = ReaderBarValues(
            bookTitle = detail?.summary?.title ?: download?.title.orEmpty(),
            bookSeries = detail?.summary?.series ?: download?.series,
            authors = detail?.summary?.authors ?: download?.authors.orEmpty(),
        )
    }
    return values
}

private fun ReaderDisplayPreferences.needsBarBook(): Boolean = barItems.any {
    it.item == ReaderBarItem.BOOK_TITLE || it.item == ReaderBarItem.BOOK_SERIES || it.item == ReaderBarItem.AUTHOR_NAMES
}

/**
 * Entry point the iOS app wraps in a SwiftUI `UIViewControllerRepresentable`.
 *
 * [onOpenReader] (issue #99) is supplied by `ContentView.swift` as a plain Swift closure — the
 * natural, already-supported direction for a Kotlin/Native framework's exported function type,
 * unlike trying to have Kotlin instantiate Swift-authored reader UI directly (Kotlin/Native
 * only interops with Objective-C/C, not arbitrary Swift). Swift's implementation pushes a
 * fully native reader screen on its own `UINavigationController`, outside Compose entirely.
 */
fun MainViewController(onOpenReader: OnOpenReader) = ComposeUIViewController {
    // issue #874 — Settings › Feedback › Report a problem, as on Android (IosProblemReport.kt).
    App(appContainer, onOpenReader = onOpenReader, onRateApp = ::openAppStorePage, onReportProblem = ::reportProblem)
}

fun readerScreenOnBridge(): ReaderScreenOnBridge = ReaderScreenOnBridge(appContainer.readerPreferences)

/**
 * issue #114: lets Swift's `AudiobookPlayerViewController` resolve/report playback position
 * without needing its own path into `:shared`'s data layer — the same one process-lifetime
 * [AppContainer] the rest of the app already uses, not a second one. Swift calls this once
 * (`MainViewControllerKt.audiobookProgressSync()`, the same top-level-function convention
 * `MainViewControllerKt.MainViewController(...)` itself already uses) and holds onto the
 * result for as long as it needs it.
 */
fun audiobookProgressSync(): AudiobookProgressSync = appContainer.audiobookProgressSync

/**
 * issue #738 — the server's details for a downloaded audiobook that's already playing: called
 * back on the main thread, and only when there's something to fill in (see [lateAudiobookInfo]).
 */
fun loadLateAudiobookInfo(serverId: String, bookId: String, onLoaded: (AudiobookLaunchInfo) -> Unit) {
    CoroutineScope(Dispatchers.Main).launch {
        appContainer.lateAudiobookInfo(serverId, bookId)?.let(onLoaded)
    }
}

/** The audiobook settings `AudiobookPlaybackController` applies (issue #425). */
fun audiobookOptions(): AudiobookOptionsBridge = appContainer.audiobookOptions

/** See `AppContainer.audioAuthHeader` (issue #352). */
fun audioAuthHeader(url: String, rejected: String?, onResult: (String?) -> Unit) =
    appContainer.audioAuthHeader(url, rejected, onResult)

/**
 * issue #240 — CarPlay's `CarPlaySceneDelegate` calls this once (same top-level-function
 * convention as [audiobookProgressSync]) to build its `CPListTemplate` browse tree.
 */
fun carPlayLibraryBridge(): CarPlayLibraryBridge = appContainer.carPlayLibraryBridge

/**
 * Phase 4 Stage I (issue #146) — the iOS half of the same bridge Android's
 * `DexxiconApplication.wireMiniPlayer()` builds: `AudiobookPlaybackController`'s own `didSet`
 * observer calls this on every playback state change (see that file's `pushNowPlaying()`), the
 * same top-level-function convention as [audiobookProgressSync]. `null` means nothing is
 * playing, which hides `:shared`'s `MiniPlayer` entirely — see [NowPlaying]'s own doc comment.
 */
fun updateNowPlaying(nowPlaying: NowPlaying?) {
    appContainer.updateNowPlaying(nowPlaying)
    // issue #534 — the listening session follows the player.
    appContainer.readingSessions.notePlayback(nowPlaying)
}

/**
 * Wires the mini-player's play/pause/dismiss/reopen taps back to the real
 * `AudiobookPlaybackController.shared` — called once from `ContentView.swift`, the same "point
 * this container's actions at the real native player" step Android's `wireMiniPlayer()` does
 * at app startup. See [AppContainer.onMiniPlayerPlayPause]'s own doc comment for why these are
 * plain mutable properties rather than constructor params.
 */
fun setMiniPlayerActions(playPause: () -> Unit, dismiss: () -> Unit, reopen: () -> Unit) {
    appContainer.onMiniPlayerPlayPause = playPause
    appContainer.onMiniPlayerDismiss = dismiss
    appContainer.onMiniPlayerReopen = reopen
}

/**
 * Phase 1 of the shared-reader-chrome redesign (issue #183) — the full player screen's own
 * bridge, alongside (not replacing) [updateNowPlaying]/[setMiniPlayerActions]'s narrower
 * mini-player slice. `AudiobookPlaybackController`'s `didSet` observer calls this on every
 * playback state change, same as it already calls [updateNowPlaying].
 */
fun updatePlayerState(state: PlayerUiSnapshot?) {
    appContainer.updatePlayerState(state)
}

/** issue #408 — `StoreReview` asks this when a book is closed, and shows Apple's popup if so. */
fun takeReviewRequest(onResult: (Boolean) -> Unit) {
    appContainer.takeReviewRequest(onResult)
}

/** This app's App Store page, opened at the review form (issue #408). */
private const val APP_STORE_REVIEW_PAGE = "https://apps.apple.com/app/id6811600657?action=write-review"

private fun openAppStorePage() {
    val page = NSURL.URLWithString(APP_STORE_REVIEW_PAGE) ?: return
    UIApplication.sharedApplication.openURL(page, options = emptyMap<Any?, Any>(), completionHandler = null)
}

/** issue #394 — `AudiobookPlaybackController` calls this when a book plays to its end. */
fun audiobookFinished(serverId: String, bookId: String) {
    appContainer.audiobookFinished(serverId, bookId)
}

/**
 * Wires the full player screen's commands back to `AudiobookPlaybackController.shared` — called
 * once from `ContentView.swift` at startup, same as [setMiniPlayerActions]. Individual named
 * closure parameters (not a single [PlayerActions] Swift would have to construct) match that
 * function's own established calling convention.
 */
fun setPlayerActions(
    playPause: () -> Unit,
    skipForward: () -> Unit,
    skipBack: () -> Unit,
    nextChapter: () -> Unit,
    previousChapter: () -> Unit,
    seekTo: (Long) -> Unit,
    seekToChapter: (Int) -> Unit,
    setSpeed: (Float) -> Unit,
    setSleepTimer: (Long?) -> Unit,
    setSleepTimerEndOfChapter: () -> Unit,
) {
    appContainer.playerActions = PlayerActions(
        playPause = playPause,
        skipForward = skipForward,
        skipBack = skipBack,
        nextChapter = nextChapter,
        previousChapter = previousChapter,
        seekTo = seekTo,
        seekToChapter = seekToChapter,
        setSpeed = setSpeed,
        setSleepTimer = setSleepTimer,
        setSleepTimerEndOfChapter = setSleepTimerEndOfChapter,
    )
}

/**
 * The app's theme, as chosen in Settings, for a Compose root of its own: the player (issue #395)
 * and each reader (issue #460). Each is a separate `ComposeUIViewController`, so none of them is
 * inside the main root's theme, and without this one they fall back to Material's default light
 * colours whatever the app is set to. Android's `ReaderActivity` does the same.
 */
@Composable
private fun AppThemed(reader: Boolean = false, content: @Composable () -> Unit) {
    val preferences by appContainer.appPreferences.preferences.collectAsState(initial = AppPreferences())
    // issue #613 — a reader's chrome goes E-ink with the app, or with the E-ink page theme.
    val readerTheme by appContainer.readerPreferences.preferences.collectAsState(ReaderDisplayPreferences())
    val eink = preferences.theme == AppTheme.EINK || (reader && readerTheme.theme == ReaderTheme.EINK)
    val darkTheme = when (preferences.theme) {
        AppTheme.LIGHT -> false
        AppTheme.DARK -> true
        AppTheme.SYSTEM -> isSystemInDarkTheme()
        AppTheme.EINK -> false
    }
    DexxiconTheme(darkTheme = darkTheme, eink = eink, content = content)
}

/**
 * Second Compose root for iOS (issue #183) — mirrors [MainViewController] itself: a plain
 * top-level function returning a real `UIViewController` via `ComposeUIViewController`, ready
 * for Swift to present modally (via `FullScreenReaderPresentation`) exactly like every other
 * native reader here. Reads the same process-lifetime [appContainer] the rest of the app uses,
 * so it renders whatever `AudiobookPlaybackController` already pushed via [updatePlayerState] —
 * no separate load-on-appear step, since by the time this is presented `ContentView.swift` has
 * already called `AudiobookPlaybackController.shared.start(book:authHeader:)`.
 */
fun PlayerViewController(onBack: () -> Unit): UIViewController = ComposeUIViewController {
    val state by appContainer.playerState.collectAsState()
    val actions = appContainer.playerActions
    if (actions != null) {
        // issue #395 — a root of its own, so it needs the app's theme itself.
        AppThemed {
            Box(Modifier.fillMaxSize().sideColumnFullHeight()) {
                // issue #821
                val sliderSetting = playerSliderSetting(appContainer.playerPreferences)
                PlayerScreen(
                    slider = sliderSetting.slider,
                    onSwapSlider = sliderSetting.swap,
                    state = state,
                    actions = actions,
                    onBack = onBack,
                    // issue #469 — AirPlay, iOS's audio output picker.
                    topBarActions = { AirPlayButton() },
                    sideColumnActions = { SideColumnAirPlayButton() },
                    // issue #617 — the book, for an audiobook paired with one.
                    bookAction = { PairedBookAction(appContainer, state, onBack) },
                    // issue #822 — Peek for the book playing.
                    peek = rememberReaderPeek(appContainer, state?.serverId, state?.bookId, audiobook = true),
                )
            }
        }
        CloseWhenBookFinishes(appContainer, onBack)
    }
}

/**
 * Phase 2 of the shared-reader-chrome redesign (issue #183) — lets Swift's
 * `EpubReaderViewController` resolve/report reading position and (elsewhere) push preferences,
 * the same "hand a piece of the container to Swift" shape as [audiobookProgressSync].
 */
fun epubProgressBridge(): EpubProgressBridge = appContainer.epubProgressBridge

fun loadEpubPreferences(completion: (ReaderDisplayPreferences) -> Unit) {
    CoroutineScope(Dispatchers.Main).launch {
        epubStartPreferences = appContainer.readerPreferences.preferences.first()
        completion(epubStartPreferences)
    }
}

/** The reading settings the EPUB now opening starts with, so its screen's first frame has them too. */
private var epubStartPreferences = ReaderDisplayPreferences()

fun loadEpubFonts(completion: (String?, String?) -> Unit) {
    CoroutineScope(Dispatchers.Main).launch {
        try {
            val library = appContainer.fontLibrary
            library.load()
            val fonts = buildJsonArray {
                library.families.value.filter { it.enabled && it.id !in library.missingFamilies.value }.forEach { family ->
                    add(buildJsonObject {
                        put("id", family.id)
                        put("faces", buildJsonArray {
                            family.faces.forEach { face ->
                                add(buildJsonObject {
                                    put("path", library.filePath(family, face))
                                    put("style", face.style)
                                    put("weightMin", face.weightMin ?: face.weight)
                                    put("weightMax", face.weightMax ?: face.weight)
                                })
                            }
                        })
                    })
                }
            }
            completion(fonts.toString(), null)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // PR #374 — the book still opens, with its own fonts.
            completion("[]", e.message ?: "Couldn't load downloaded fonts.")
        }
    }
}

/** Swift's `EPUBNavigatorDelegate` calls this on every `locationDidChange`/on open, the same
 * "native engine pushes a fresh snapshot" shape as [updatePlayerState]. */
fun updateEpubReaderState(state: EpubReaderNativeState?) {
    appContainer.updateEpubReaderState(state)
}

/**
 * Wires the shared EPUB chrome's navigation/preference commands back to the real Readium
 * Swift navigator — called once by Swift right after it builds the navigator (it needs the
 * real `Publication`/`Locator` types the shared chrome never sees), same convention as
 * [setPlayerActions].
 */
fun setEpubReaderActions(
    goToBookmark: (Bookmark) -> Unit,
    goToHighlight: (Highlight) -> Unit,
    goToToc: (TocEntry) -> Unit,
    jumpToRemoteResume: () -> Unit,
    submitPreferences: (ReaderDisplayPreferences, EpubMarginGeometry) -> Unit,
    onMarginTap: (String) -> Unit,
    applyHighlights: (List<Highlight>) -> Unit,
    goToPosition: (Int) -> Unit,
) {
    appContainer.resetEpubChrome()
    epubPositionCount.value = 0
    epubChapterHrefs.value = null
    epubChapterStarts.value = emptyList()
    epubFragmentChapter.value = null
    epubLastPage.value = null
    appContainer.epubReaderActions = EpubReaderActions(
        goToBookmark = goToBookmark,
        goToHighlight = goToHighlight,
        goToToc = goToToc,
        jumpToRemoteResume = jumpToRemoteResume,
        submitPreferences = submitPreferences,
        onMarginTap = onMarginTap,
        applyHighlights = applyHighlights,
        goToPosition = goToPosition,
    )
}

/**
 * issue #583 — how many Readium positions the open EPUB has, from Swift once it has counted
 * them, so the chrome knows the last page. 0 until then (and for each new book).
 */
private val epubPositionCount = MutableStateFlow(0)
private val epubChapterStarts = MutableStateFlow<List<Int?>>(emptyList())
private val epubFragmentChapter = MutableStateFlow<EpubVisibleChapter?>(null)
private val epubLastPage = MutableStateFlow<Pair<String, Boolean>?>(null)
private val epubForwardTurns = MutableSharedFlow<Boolean>(extraBufferCapacity = 1)

fun epubReaderSetPositionCount(count: Int) {
    epubPositionCount.value = count
}

/**
 * issue #615 — the files behind the contents entries (in [EpubReaderUiState.Ready.toc] order) and
 * behind each Readium position, from Swift once it has counted them, for the scrub bar's chapters.
 */
internal val epubChapterHrefs = MutableStateFlow<Pair<List<String>, List<String>>?>(null)

fun epubReaderSetChapterHrefs(tocHrefs: List<String>, positionHrefs: List<String>) {
    epubChapterHrefs.value = tocHrefs to positionHrefs
}

fun epubReaderSetChapterStarts(starts: String) {
    epubChapterStarts.value = starts.split(',').map { it.toIntOrNull() }
}

fun epubReaderSetFragmentChapter(locatorJson: String, index: Int) {
    epubFragmentChapter.value = hrefAndProgressionFromLocatorJson(locatorJson).first?.let { href ->
        EpubVisibleChapter(href, index.takeIf { it >= 0 })
    }
}

fun epubReaderNeedsChapterBar(preferences: ReaderDisplayPreferences): Boolean = preferences.needsEpubChapterBar()

fun epubReaderChapterBarScript(tocHrefs: List<String>, currentHref: String): String? =
    epubChapterBarScript(tocHrefs, currentHref)

/**
 * issue #908 — whether the page at [locatorJson] is the last of a book that isn't fixed-layout:
 * from Swift, which asks the page with [epubReaderLastPageScript] when it's in the book's last file.
 */
fun epubReaderSetLastPage(locatorJson: String, last: Boolean) {
    epubLastPage.value = locatorJson to last
}

fun epubReaderLastPageScript(scroll: Boolean): String = epubLastPageScript(scroll)

/** issue #583 — a forward turn Swift made is over; [turned] is whether it moved the page. */
fun epubReaderForwardTurn(turned: Boolean) {
    epubForwardTurns.tryEmit(turned)
}

/** issue #583 — whether an EPUB locator is on the book's last page. */
internal fun epubLocatorAtEnd(locatorJson: String?, positionCount: Int, reflowable: Boolean, lastPage: Boolean?): Boolean {
    val json = locatorJson ?: return false
    val locations = runCatching { Json.parseToJsonElement(json).jsonObject["locations"]?.jsonObject }.getOrNull() ?: return false
    return epubAtEnd(
        inLastFile = lastPage == true,
        lastPageOfFile = lastPage,
        position = locations["position"]?.jsonPrimitive?.intOrNull,
        positionCount = positionCount,
        totalProgression = locations["totalProgression"]?.jsonPrimitive?.doubleOrNull,
        fixedLayout = !reflowable,
    )
}

/**
 * issue #583 — a reader's way on to the end of the book: closes the reader and asks the app for
 * the end-of-book screens. Null when they're switched off for books.
 */
@Composable
private fun rememberEndOfBook(serverId: String, bookId: String, onBack: () -> Unit, beforeClose: () -> Unit = {}): (() -> Unit)? {
    val settings by appContainer.endOfBookSettings.collectAsState()
    val back by rememberUpdatedState(onBack)
    val before by rememberUpdatedState(beforeClose)
    val finish = remember(serverId, bookId) {
        {
            before()
            appContainer.bookFinished(serverId, bookId)
            back()
        }
    }
    return finish.takeIf { EndOfBookRules.offered(settings, audiobook = false) }
}

/** A native edge-tap-navigator centre tap toggles the shared chrome's visibility — called by
 * Swift's `EPUBNavigatorDelegate.navigator(_:didTapAt:)` when a tap lands outside the page-turn
 * middle zone, the Swift equivalent of Android's own `EdgeTapNavigator(onCenterTap = ...)`. */
fun epubReaderToggleChrome() {
    appContainer.toggleEpubChrome()
}

/** issue #699 — what a tap at [position] across the screen does, from 0 to 1, as Android's readers
 * do it: "left" or "right" turns the page (never with "Tap edges to turn pages" off, [turnsPages]),
 * "center" shows or hides the controls. */
fun epubTapDirection(position: Float, turnsPages: Boolean): String =
    when (if (turnsPages) ReaderTapZone.at(position) else ReaderTapZone.MIDDLE) {
        ReaderTapZone.LEFT -> "left"
        ReaderTapZone.RIGHT -> "right"
        ReaderTapZone.MIDDLE -> "center"
    }

/** A native decoration tap opens the highlight editor sheet — called by Swift's
 * `observeDecorationInteractions(inGroup:onActivated:)` callback. `null` closes it (matches
 * the shared chrome's own `onActiveHighlightChange(null)` dismiss path). */
fun epubReaderSetActiveHighlight(id: String?) {
    appContainer.setEpubActiveHighlightId(id)
}

/** The text-selection "Highlight" menu item's action handler calls this directly — entirely
 * native-triggered (never routed through the shared chrome), so it's a plain fire-and-forget
 * function rather than part of [EpubReaderActions]. */
fun epubReaderAddHighlight(
    serverId: String,
    bookId: String,
    locatorJson: String,
    progression: Double,
    text: String,
    chapterTitle: String?,
    cfi: String?,
    sourceUrl: String?,
    /** issue #619 — a translation kept with it; null for none. */
    note: String?,
) {
    appContainer.addEpubHighlight(serverId, bookId, locatorJson, progression, text, chapterTitle, cfi, sourceUrl, note)
}

fun epubRootFilePath(containerXml: String): String? = EpubPackage.rootFilePath(containerXml)

fun epubSpineStep(packageXml: String, packagePath: String, chapterHref: String): Int? =
    EpubPackage.spineStep(packageXml, packagePath, chapterHref)

fun epubCfiScript(chapterXml: String, spineStep: Int, expectedText: String, selectionKey: String): String =
    epubSelectionCfiScript(chapterXml, spineStep, expectedText, selectionKey)

/** issue #462 — a null [chapterXml] uses the copy the page already holds; see [epubPositionNeedsSource]. */
fun epubPositionScript(chapterXml: String?, spineStep: Int, text: String, key: String): String =
    epubSelectionCfiScript(chapterXml, spineStep, text, key, point = true)

/** Whether [epubPositionScript] without a chapter answered that the page doesn't hold it yet. */
fun epubPositionNeedsSource(result: String?): Boolean = result == EPUB_SOURCE_NEEDED

fun epubVisibleRangeScript(key: String): String = epubVisibleTextRangeScript(key)

fun epubSpineHref(packageXml: String, packagePath: String, step: Int): String? =
    EpubPackage.spineHref(packageXml, packagePath, step)

class EpubPositionAnchorBridge(val text: String, val before: String?, val after: String?)

fun epubCfiAnchor(cfi: String, chapterXml: String): EpubPositionAnchorBridge? =
    epubPositionAnchor(cfi, chapterXml)?.let { EpubPositionAnchorBridge(it.text, it.before, it.after) }

/**
 * Third Compose root for iOS (issue #183) — same shape as [PlayerViewController], but the
 * actual page-rendering surface is genuinely native (Readium's `EPUBNavigatorViewController`,
 * a real `UIViewController` Swift has already built and delegate-wired by the time this is
 * presented), so [navigatorViewController] is embedded via `UIKitViewController` rather than
 * this screen rendering the whole surface itself the way [PlayerViewController] can for audio.
 *
 * [serverId]/[bookId] are only needed here for the two calls that are portable enough to make
 * directly against [AppContainer.bookmarkRepository]/[AppContainer.highlightRepository] —
 * everything that needs the real `Locator`/`Publication` (going *to* a bookmark/highlight/TOC
 * entry, submitting preferences, applying decorations) is answered by
 * [AppContainer.epubReaderActions] instead, which Swift sets right after building the
 * navigator (see [setEpubReaderActions]).
 */
fun EpubReaderViewController(
    onBack: () -> Unit,
    navigatorViewController: UIViewController,
    serverId: String,
    bookId: String,
    onFullscreenChange: (Boolean) -> Unit,
    /** issue #805 — the Curl page turn, drawn over the navigator. */
    curl: PageCurlController,
): UIViewController = ComposeUIViewController {
    val native by appContainer.epubReaderState.collectAsState()
    val chromeShown by appContainer.epubChromeVisible.collectAsState()
    // issue #840 — the controls and the status bar step aside while the settings panel is open.
    var settingsShown by remember { mutableStateOf(false) }
    val chromeVisible = chromeShown && !settingsShown
    val activeHighlightId by appContainer.epubActiveHighlightId.collectAsState()
    // issue #495
    val readAlong by readAlongSession.collectAsState()
    // issue #611 — the phone's voice; the car's book has no bar here.
    val readAloud by readAloudSession.collectAsState()
    val readAloudHere = readAloud?.takeIf { it.inReader }
    // issue #870 — Read Along (AI) with the book's paired audiobook.
    val readAlongAi by readAlongAiController.collectAsState()
    val readAlongAiShown by readAlongAiOffered.collectAsState()
    val pendingListen by readAloudPendingListen.collectAsState()
    // issue #619 — the dictionary and translation sheet.
    val lookUp by lookUpSession.collectAsState()
    // issue #811 — X-Ray, for a reflowable book.
    val xray by xraySession.collectAsState()
    val bookmarks by appContainer.bookmarkRepository.observe(serverId, bookId).collectAsState(emptyList())
    val highlights by appContainer.highlightRepository.observe(serverId, bookId).collectAsState(emptyList())
    val highlightColors by produceState(HighlightColor.palette(null), serverId) {
        value = appContainer.highlightRepository.colorChoices(serverId)
    }
    val preferences by appContainer.readerPreferences.preferences.collectAsState(epubStartPreferences)
    val downloadedFonts by appContainer.fontLibrary.families.collectAsState()
    val missingFonts by appContainer.fontLibrary.missingFamilies.collectAsState()
    // The font file is read off the main thread.
    val barFontFamily by produceState<FontFamily?>(
        null, preferences.fontFamily, preferences.customFontFamilyId, preferences.barItems, downloadedFonts, missingFonts,
    ) {
        val id = preferences.customFontFamilyId
        val family = downloadedFonts.firstOrNull { it.id == id && it.enabled && it.id !in missingFonts }
        val face = family?.faces?.filter { it.style.equals("normal", ignoreCase = true) }
            ?.minByOrNull { kotlin.math.abs(it.weight - 400) } ?: family?.faces?.firstOrNull()
        val asset = when (preferences.fontFamily) {
            ReaderFontFamily.ACCESSIBLE_DFA -> "readium-css/fonts/AccessibleDfA.otf"
            ReaderFontFamily.IA_WRITER_DUOSPACE -> "readium-css/fonts/iAWriterDuospace-Regular.ttf"
            ReaderFontFamily.OPEN_DYSLEXIC -> "fonts/OpenDyslexic-Regular.otf"
            else -> null
        }
        val path = when {
            preferences.barItems.isEmpty() -> null
            id != null && family != null && face != null -> appContainer.fontLibrary.filePath(family, face)
            id != null -> null
            asset != null -> NSBundle.mainBundle.resourcePath?.let { "$it/Readium_ReadiumNavigator.bundle/Assets/Static/$asset" }
            else -> null
        }
        if (id != null && path == null && preferences.barItems.isNotEmpty()) {
            Logger.w("ReaderBars", "Downloaded bar font is unavailable: $id")
        }
        value = if (path == null) {
            null
        } else {
            val data = withContext(Dispatchers.Default) { NSData.create(contentsOfFile = path)?.toByteArray() }
            if (data == null) {
                Logger.w("ReaderBars", "Could not read the bar font: $path")
                null
            } else {
                FontFamily(LoadedFont(path, { data }, FontWeight.Normal, FontStyle.Normal))
            }
        }
    }
    val actions = appContainer.epubReaderActions
    val scope = rememberCoroutineScope()
    ReaderStatusBar(chromeVisible, onFullscreenChange)
    val positionCount by epubPositionCount.collectAsState()
    val chapterStarts by epubChapterStarts.collectAsState()
    val fragmentChapter by epubFragmentChapter.collectAsState()
    // issue #822 — Peek for this book; read on Peek, its end doesn't finish it.
    val peek = rememberReaderPeek(appContainer, serverId, bookId, audiobook = false)
    val peeking = peek?.peeking?.collectAsState()?.value == true
    val endOfBook = rememberEndOfBook(serverId, bookId, onBack)?.takeUnless { peeking }
    val endOfBookNow by rememberUpdatedState(endOfBook)
    // issue #611 — the end of the book read aloud: on to the end-of-book page.
    LaunchedEffect(Unit) { readAloudFinished.collect { endOfBookNow?.invoke() } }
    val barBook = if (preferences.needsBarBook()) readerBarBook(serverId, bookId) else ReaderBarValues()

    // issue #183: pulls server-side bookmarks/highlights into the local DB (and pushes any
    // locally-pending ones) on open — the same two calls Android's EpubReaderViewModel.init{}
    // already makes. Missing this meant iOS could only ever see bookmarks/highlights created
    // on that same device, never ones synced from elsewhere (confirmed live: bookmarks made on
    // Android never showed up here without it).
    LaunchedEffect(serverId, bookId) {
        runCatching { appContainer.bookmarkRepository.syncFromServer(serverId, bookId, ContentFormat.EPUB) }
        runCatching { appContainer.highlightRepository.syncFromServer(serverId, bookId) }
    }

    val screenState = native?.screenState ?: EpubReaderUiState.Loading
    val currentLocatorJson = native?.currentLocatorJson
    val currentProgression = currentLocatorJson?.let(::progressionFromLocatorJson)
    val chapterHrefs by epubChapterHrefs.collectAsState()
    val toc = (screenState as? EpubReaderUiState.Ready)?.toc.orEmpty()
    val chapterMarks = remember(toc, chapterHrefs) {
        chapterHrefs?.let { (tocHrefs, positionHrefs) -> EpubScrub.chapterMarks(toc, tocHrefs, positionHrefs) }.orEmpty()
    }
    val bookPosition = currentLocatorJson?.let(::pageFromLocatorJson)
    val currentHref = currentLocatorJson?.let { hrefAndProgressionFromLocatorJson(it).first }
    // The last answer stays up while the next page's is pending, until the resource changes.
    LaunchedEffect(currentHref) { epubFragmentChapter.update { it.keptFor(currentHref) } }
    val visibleChapter = fragmentChapter.keptFor(currentHref)
    val chapterIndex = if (visibleChapter != null) visibleChapter.index else chapterIndexAtPosition(chapterStarts, bookPosition)

    val currentBookmark = remember(bookmarks, currentProgression) {
        val here = currentProgression
        if (here == null) {
            null
        } else {
            bookmarks.filter { !it.isForeign }
                .minByOrNull { abs(it.progression - here) }
                ?.takeIf { abs(it.progression - here) < 0.001 }
        }
    }

    LaunchedEffect(highlights) {
        actions?.applyHighlights?.invoke(highlights)
    }

    // issue #583 — on the last page, a forward turn goes on to the end of the book.
    val reflowable = (screenState as? EpubReaderUiState.Ready)?.isReflowable ?: true
    val lastPage by epubLastPage.collectAsState()
    val atEnd = epubLocatorAtEnd(currentLocatorJson, positionCount, reflowable, lastPage?.takeIf { it.first == currentLocatorJson }?.second)
    val atEndNow by rememberUpdatedState(atEnd)
    val endNow by rememberUpdatedState(endOfBook)
    // Swift's Readium says whether a turn moved the page (Android's can't be trusted to). It's heard
    // once the turn is over, when the page may already be the last one: arriving there isn't the end.
    LaunchedEffect(Unit) {
        epubForwardTurns.collect { turned -> if (!turned && atEndNow) endNow?.invoke() }
    }

    // issue #460 — the toolbars in the app's theme, as on Android.
    if (actions != null) AppThemed(reader = true) {
        Box(Modifier.fillMaxSize()) {
            EpubReaderScreen(
                state = screenState,
                bookKey = "$serverId/$bookId",
                onBack = onBack,
                preferences = preferences,
                downloadedFonts = downloadedFonts.filterNot { it.id in missingFonts },
                bookmarks = bookmarks,
                highlights = highlights,
                currentBookmark = currentBookmark,
                chromeVisible = chromeVisible,
                onSettingsShown = { settingsShown = it },
                pageBackground = preferences.iosEpubBackground(isSystemInDarkTheme()),
                barFontFamily = barFontFamily,
                barValues = barBook.copy(
                    chapterTitle = (screenState as? EpubReaderUiState.Ready)?.let { ready ->
                        chapterIndex?.let { ready.toc.getOrNull(it)?.title }
                    },
                    chapterNumber = chapterIndex?.plus(1),
                    bookPage = bookPosition,
                    bookPages = positionCount.takeIf { it > 0 },
                    bookProgress = currentProgression,
                ).withChapterPositions(chapterIndex, chapterStarts, bookPosition, positionCount),
                activeHighlightId = activeHighlightId,
                onActiveHighlightChange = { appContainer.setEpubActiveHighlightId(it) },
                onAddBookmark = {
                    currentLocatorJson?.let { json ->
                        scope.launch {
                            appContainer.bookmarkRepository.add(
                                serverId = serverId,
                                bookId = bookId,
                                locatorJson = json,
                                progression = progressionFromLocatorJson(json) ?: 0.0,
                                title = titleFromLocatorJson(json).orEmpty(),
                            )
                        }
                    }
                },
                onDeleteBookmark = { id -> scope.launch { appContainer.bookmarkRepository.delete(id) } },
                onGoToBookmark = actions.goToBookmark,
                onGoToToc = actions.goToToc,
                onGoToHighlight = actions.goToHighlight,
                onSetNote = { id, note -> scope.launch { appContainer.highlightRepository.updateNote(id, note) } },
                onSetColor = { id, color: HighlightColor -> scope.launch { appContainer.highlightRepository.updateColor(id, color) } },
                onSetStyle = { id, style -> scope.launch { appContainer.highlightRepository.updateStyle(id, style) } },
                highlightColors = highlightColors,
                onDeleteHighlight = { id, localOnly -> scope.launch { appContainer.highlightRepository.delete(id, localOnly) } },
                onRetryHighlightUpload = { id -> scope.launch { appContainer.highlightRepository.retryBookOrbitCreate(id) } },
                onJumpToRemoteResume = actions.jumpToRemoteResume,
                onDismissRemoteResume = {},
                onUpdatePreferences = { transform -> appContainer.readerPreferences.update(transform) },
                onMarginTap = { position ->
                    actions.onMarginTap(epubTapDirection(position, preferences.tapNavigation))
                },
                onMarginSwipe = { forward -> actions.onMarginTap(if (forward) "right" else "left") },
                // issue #856 — a finger on the margins, not on a control over them, can curl the page.
                onMarginHold = curl::holdMargin,
                readAlong = readAlong?.controller,
                onReadAlongHere = { readAlongHereHook?.invoke() },
                readAloud = readAloudHere?.controller,
                readAlongAi = readAlongAi,
                readAlongAiOffered = readAlongAiShown,
                onReadAlongAiHere = ::readAlongAiStartHere,
                pendingListen = pendingListen,
                onPendingListenHandled = ::readAloudAskHandled,
                lookUp = lookUp,
                xray = xray,
                coverUrl = readAlong?.coverUrl ?: readAloudHere?.coverUrl,
                bookTitle = readAlong?.title ?: readAloudHere?.title.orEmpty(),
                onEndOfBook = endOfBook,
                atEnd = atEnd,
                position = EpubScrub.positionOf(currentLocatorJson),
                positionCount = positionCount,
                pageKey = currentLocatorJson,
                chapters = chapterMarks,
                onGoToPosition = actions.goToPosition,
                peek = peek,
                readerContent = { geometry, zoom ->
                    LaunchedEffect(actions, preferences, geometry) {
                        actions.submitPreferences(preferences, geometry)
                    }
                    // issue #861 — while the controls show, the curl stays on the page, between the bars.
                    SideEffect { curl.keepOnSheet = chromeVisible }
                    UIKitViewController(
                        factory = { EpubPageZoomViewController(navigatorViewController) },
                        modifier = Modifier.fillMaxSize(),
                        update = { it.zoom = zoom },
                    )
                    // issue #805 — the whole page curls, its margins too.
                    val page = preferences.iosEpubBackground(isSystemInDarkTheme())
                    PageCurlOverlay(
                        curl,
                        backdrop = page,
                        paper = page,
                        geometry.left,
                        geometry.top,
                        geometry.right,
                        geometry.bottom,
                    )
                },
            )
        }
    }
}

/**
 * Phase 3 of the shared-reader-chrome redesign (issue #183) — lets Swift's
 * `PdfReaderViewController` resolve/save reading position, same shape as [epubProgressBridge].
 */
fun pdfProgressBridge(): PdfProgressBridge = appContainer.pdfProgressBridge

/** Swift's `PDFNavigatorDelegate` calls this on every `locationDidChange`/on open, same shape
 * as [updateEpubReaderState]. */
fun updatePdfReaderState(state: PdfReaderNativeState?) {
    appContainer.updatePdfReaderState(state)
}

/** Wires the shared PDF chrome's navigation/preference commands back to the real Readium
 * Swift navigator, same convention as [setEpubReaderActions]. */
fun setPdfReaderActions(
    goToPage: (Int) -> Unit,
    goToLocatorJson: (String) -> Unit,
    goToToc: (TocEntry) -> Unit,
    submitPreferences: (ReaderDisplayPreferences) -> Unit,
) {
    appContainer.resetPdfChrome()
    pdfChapterStarts.value = emptyList()
    appContainer.pdfReaderActions = PdfReaderActions(
        goToPage = goToPage,
        goToLocatorJson = goToLocatorJson,
        goToToc = goToToc,
        submitPreferences = submitPreferences,
    )
}

internal val pdfChapterStarts = MutableStateFlow<List<Int?>>(emptyList())

fun pdfReaderSetChapterStarts(starts: String) {
    pdfChapterStarts.value = starts.split(',').map { it.toIntOrNull() }
}

/** A native PDF centre tap toggles the shared chrome. */
fun pdfReaderToggleChrome() {
    appContainer.togglePdfChrome()
}

/**
 * Fourth Compose root for iOS (issue #183) — same shape as [EpubReaderViewController], minus
 * highlights/decorations. Bookmarks resolve
 * to a plain page number via [pageFromLocatorJson] (portable string parsing — see
 * [PdfReaderActions]'s own doc comment), so `onGoToBookmark` doesn't need a dedicated Swift
 * action the way EPUB's did.
 */
fun PdfReaderViewController(
    onBack: () -> Unit,
    navigatorViewController: UIViewController,
    serverId: String,
    bookId: String,
    onFullscreenChange: (Boolean) -> Unit,
    /** issue #805 — the Curl page turn, drawn over the navigator. */
    curl: PageCurlController,
): UIViewController = ComposeUIViewController {
    val native by appContainer.pdfReaderState.collectAsState()
    val chromeShown by appContainer.pdfChromeVisible.collectAsState()
    // issue #840 — the controls and the status bar step aside while the settings panel is open.
    var settingsShown by remember { mutableStateOf(false) }
    val chromeVisible = chromeShown && !settingsShown
    val bookmarks by appContainer.bookmarkRepository.observe(serverId, bookId).collectAsState(emptyList())
    val preferences by appContainer.readerPreferences.preferences.collectAsState(ReaderDisplayPreferences())
    val actions = appContainer.pdfReaderActions
    val scope = rememberCoroutineScope()
    ReaderStatusBar(chromeVisible, onFullscreenChange)
    val endOfBook = rememberEndOfBook(serverId, bookId, onBack)
    // issue #822 — Peek for this book.
    val peek = rememberReaderPeek(appContainer, serverId, bookId, audiobook = false)
    val barBook = if (preferences.needsBarBook()) readerBarBook(serverId, bookId) else ReaderBarValues()
    val chapterStarts by pdfChapterStarts.collectAsState()
    // issue #811, part 4 — X-Ray for a PDF with text, and the Look up sheet its cards show in.
    val lookUp by lookUpSession.collectAsState()
    val xray by xraySession.collectAsState()

    // issue #183: same reasoning as EpubReaderViewController's own sync call — pulls
    // server-side bookmarks into the local DB (and pushes any locally-pending ones) on open.
    LaunchedEffect(serverId, bookId) {
        runCatching { appContainer.bookmarkRepository.syncFromServer(serverId, bookId, ContentFormat.PDF) }
    }

    val screenState = native?.screenState ?: PdfReaderUiState.Loading
    val currentLocatorJson = native?.currentLocatorJson
    val currentPage = currentLocatorJson?.let(::pageFromLocatorJson) ?: 1

    val currentBookmark = remember(bookmarks, currentPage) {
        bookmarks.firstOrNull { !it.isForeign && it.locatorJson.let(::pageFromLocatorJson) == currentPage }
    }

    LaunchedEffect(preferences) {
        actions?.submitPreferences?.invoke(preferences)
    }

    // issue #460 — the toolbars in the app's theme, as on Android.
    if (actions != null) AppThemed(reader = true) {
        Box(Modifier.fillMaxSize()) {
            PdfReaderScreen(
                state = screenState,
                bookKey = "$serverId/$bookId",
                onBack = onBack,
                preferences = preferences,
                bookmarks = bookmarks,
                currentBookmark = currentBookmark,
                currentPage = currentPage,
                barValues = barBook.copy(
                    chapterTitle = (screenState as? PdfReaderUiState.Ready)?.let { ready ->
                        ready.toc.firstOrNull { it.ref == ready.currentTocRef }?.title
                    },
                    chapterNumber = (screenState as? PdfReaderUiState.Ready)?.currentTocRef?.toIntOrNull()?.plus(1),
                ).withChapterPositions(
                    (screenState as? PdfReaderUiState.Ready)?.currentTocRef?.toIntOrNull(),
                    chapterStarts,
                    currentPage,
                    (screenState as? PdfReaderUiState.Ready)?.pageCount,
                ),
                chromeVisible = chromeVisible,
                onSettingsShown = { settingsShown = it },
                onAddBookmark = {
                    currentLocatorJson?.let { json ->
                        val page = pageFromLocatorJson(json)
                        scope.launch {
                            appContainer.bookmarkRepository.add(
                                serverId = serverId,
                                bookId = bookId,
                                locatorJson = json,
                                progression = pdfProgressionFromLocatorJson(json) ?: 0.0,
                                title = page?.let { "Page $it" } ?: "Bookmark",
                            )
                        }
                    }
                },
                onDeleteBookmark = { id -> scope.launch { appContainer.bookmarkRepository.delete(id) } },
                onGoToBookmark = { b ->
                    val page = pageFromLocatorJson(b.locatorJson)
                    if (page != null) actions.goToPage(page) else actions.goToLocatorJson(b.locatorJson)
                },
                onGoToToc = actions.goToToc,
                onGoToPage = actions.goToPage,
                onUpdatePreferences = { transform -> appContainer.readerPreferences.update(transform) },
                onEndOfBook = endOfBook,
                peek = peek,
                lookUp = lookUp,
                xray = xray,
                readerContent = {
                    UIKitViewController(
                        factory = { navigatorViewController },
                        modifier = Modifier.fillMaxSize(),
                    )
                    // issue #805 — a PDF page is printed on white, whatever the theme.
                    PageCurlOverlay(curl, backdrop = PrintedPaper, paper = PrintedPaper)
                },
            )
        }
    }
}

/**
 * Phase 4 of the shared-reader-chrome redesign (issue #183) — lets Swift's
 * `ComicPagerViewController` resolve/save reading position, same shape as [pdfProgressBridge].
 * Comics had no iOS position save/resume at all before this phase.
 */
fun comicProgressBridge(): ComicProgressBridge = appContainer.comicProgressBridge

/**
 * issue #643 — a reader has finished closing (Swift calls this once its dismissal is done): the
 * page between issues may now ask its question, which never showed while the reader covered it.
 */
fun readerDismissed() {
    appContainer.seriesStream.readerGone()
}

/**
 * issue #349 — a comic read page by page from the server (a Kavita chapter made of several
 * files): its image URL with `{pageNumber}` (0-based) to fill in, or null for a normal file.
 * Plain values rather than the model class, so Swift needs no exported type for it.
 */
fun comicPageStreamTemplate(serverId: String, bookId: String): String? =
    appContainer.pageStream(serverId, bookId)?.hrefTemplate

/**
 * issue #707 — for Swift code that sends its own requests over a long time: a new `Authorization`
 * value when [status] means the server turned [rejected] down, else null.
 */
fun renewedAuthHeader(url: String, status: Int, rejected: String?, completion: (String?) -> Unit) {
    CoroutineScope(Dispatchers.Main).launch {
        val provider = appContainer.authHeaderProvider
        completion(
            runCatching {
                if (provider.isAuthRejection(Url(url), status)) provider.awaitRefreshedAuthHeader(Url(url), rejected) else null
            }.getOrNull(),
        )
    }
}

/** issue #349 — how many pages [comicPageStreamTemplate]'s book has (0 when it isn't one). */
fun comicPageStreamCount(serverId: String, bookId: String): Int =
    appContainer.pageStream(serverId, bookId)?.count ?: 0

/** issue #353 — the number [comicPageStreamTemplate]'s server gives the first page: 0, or 1 for Stump. */
fun comicPageStreamFirstPage(serverId: String, bookId: String): Int =
    appContainer.pageStream(serverId, bookId)?.firstPage ?: 0

/**
 * The comic reader's Compose root for iOS (issue #464). The pages are drawn by the shared
 * [ComicReader], the same code as Android's, so Swift's `ComicPagerViewController` only opens
 * the book (a ZIP archive or a page stream) and answers [loadPage]: page `n` (1-based)'s
 * encoded image, handed to the completion — from any thread — or null if it can't be read.
 * The reading position is saved from here, a second after the reader settles on a page.
 */
fun ComicReaderViewController(
    title: String,
    pageCount: Int,
    initialPage: Int,
    loadPage: (page: Int, completion: (NSData?) -> Unit) -> Unit,
    serverId: String,
    bookId: String,
    onBack: () -> Unit,
    onFullscreenChange: (Boolean) -> Unit,
): UIViewController = ComposeUIViewController {
    val preferences by appContainer.readerPreferences.preferences.collectAsState(ReaderDisplayPreferences())
    var chromeVisible by remember { mutableStateOf(true) }
    // issue #840 — the controls and the status bar step aside while the settings panel is open.
    var settingsShown by remember { mutableStateOf(false) }
    ReaderStatusBar(chromeVisible && !settingsShown, onFullscreenChange)
    val scope = rememberCoroutineScope()
    val barBook = if (preferences.needsBarBook()) readerBarBook(serverId, bookId) else ReaderBarValues()
    var saveJob by remember { mutableStateOf<Job?>(null) }
    // issue #583 — the last page is saved at once: the reader closes before the usual second's wait.
    // issue #612 — and the series goes on into its next issue, when that's on.
    // issue #656 — reaching the last page finishes the comic (saved as the end, marked Read), as on Android.
    val stream = appContainer.seriesStream
    val streamSettings by stream.settings.collectAsState()
    val endSettings by appContainer.endOfBookSettings.collectAsState()
    val back by rememberUpdatedState(onBack)
    val finishComic = remember(serverId, bookId) {
        {
            saveJob?.cancel()
            appContainer.comicProgressBridge.save(serverId = serverId, bookId = bookId, page = pageCount, pageCount = pageCount, finished = true)
            stream.comicFinished(serverId, bookId)
            back()
        }
    }
    val endOfBook = finishComic.takeIf {
        SeriesStreamRules.handlesEnd(streamSettings) || EndOfBookRules.offered(endSettings, audiobook = false)
    }
    // Closed before the last page: a run of issues stops here.
    val close = remember(serverId, bookId) {
        {
            stream.readerClosed(serverId, bookId)
            back()
        }
    }
    val notice by stream.notice.collectAsState()
    // issue #622 — the picture settings: the comic's own, its series' or all comics'.
    val series = comicSeries(serverId, bookId)
    val picture by remember(series) {
        series?.let { appContainer.readerPreferences.comicPicture(serverId, bookId, it.name) } ?: emptyFlow()
    }.collectAsState(null)

    // issue #460 — the toolbar in the app's theme, as on Android.
    AppThemed(reader = true) {
        ComicReader(
            title = title,
            pageCount = pageCount,
            initialPage = initialPage,
            loadPage = { page ->
                suspendCancellableCoroutine { continuation ->
                    loadPage(page) { data -> continuation.resume(data?.toByteArray()) }
                }
            },
            preferences = preferences,
            barValues = barBook,
            onUpdatePreferences = { transform -> appContainer.readerPreferences.update(transform) },
            onPageChanged = { page ->
                saveJob?.cancel()
                saveJob = scope.launch {
                    delay(1_000)
                    appContainer.comicProgressBridge.save(
                        serverId = serverId,
                        bookId = bookId,
                        page = page,
                        pageCount = pageCount,
                    )
                }
            },
            onLastPage = { page ->
                saveJob?.cancel()
                appContainer.comicProgressBridge.save(serverId = serverId, bookId = bookId, page = page, pageCount = pageCount, finished = true)
                appContainer.bookActions.finishAtLastPage(serverId, bookId, pagePercent(pageCount, pageCount))
            },
            onBack = close,
            chromeVisible = chromeVisible && !settingsShown,
            onToggleChrome = { chromeVisible = !chromeVisible },
            onSettingsShown = { settingsShown = it },
            onFinished = endOfBook,
            notice = notice?.takeIf { it.over == IssueRef(serverId, bookId) }?.text,
            onNoticeUndo = stream::undoNotice,
            onNoticeDone = stream::noticeDone,
            picture = picture,
            onPictureChange = { filters, use ->
                scope.launch {
                    appContainer.readerPreferences.setComicPicture(serverId, bookId, series?.name, filters, use)
                }
            },
            // issue #822 — Peek for this comic.
            peek = rememberReaderPeek(appContainer, serverId, bookId, audiobook = false),
        )
    }
}

/** issue #622 — a comic's series name (null name for none), once known: null until then. */
private class ComicSeries(val name: String?)

/**
 * issue #622 — the series a comic belongs to, for its picture settings: from its download, else
 * from its server (given a few seconds; a comic whose server doesn't answer counts as having none).
 */
@Composable
private fun comicSeries(serverId: String, bookId: String): ComicSeries? {
    val series by produceState<ComicSeries?>(null, serverId, bookId) {
        val downloaded = appContainer.downloadRepository.get(serverId, bookId)?.series
        value = ComicSeries(
            downloaded?.takeIf { it.isNotBlank() } ?: withTimeoutOrNull(4_000) {
                (appContainer.catalogRepository.detail(serverId, bookId) as? Outcome.Success)?.value?.summary?.series
            },
        )
    }
    return series
}

/** issue #923 — [RarBlocks.signatureSize] and [RarBlocks.block], for iOS's reading of a CBR as it downloads. */
fun rarSignatureSize(head: NSData): Int = RarBlocks.signatureSize(head.toByteArray())

fun rarBlock(head: NSData, signatureSize: Int): RarBlock? = RarBlocks.block(head.toByteArray(), signatureSize)

/** Copies an `NSData`'s bytes into a Kotlin array. */
@OptIn(ExperimentalForeignApi::class)
private fun NSData.toByteArray(): ByteArray {
    val size = length.toInt()
    val result = ByteArray(size)
    if (size > 0) result.usePinned { pinned -> memcpy(pinned.addressOf(0), bytes, length) }
    return result
}

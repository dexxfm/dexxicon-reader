package net.dexxicon.reader

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.WindowManager
import androidx.activity.compose.setContent
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.fragment.app.Fragment
import androidx.fragment.app.FragmentActivity
import androidx.fragment.app.FragmentFactory
import androidx.fragment.app.commitNow
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject
import kotlinx.coroutines.launch
import net.dexxicon.reader.core.data.pagePercent
import net.dexxicon.reader.core.data.sync.sessions.ReadingSessions
import net.dexxicon.reader.core.database.DexxiconDatabase
import net.dexxicon.reader.core.datastore.AppPreferences
import net.dexxicon.reader.core.datastore.AppPreferencesStore
import net.dexxicon.reader.core.datastore.AppTheme
import net.dexxicon.reader.core.datastore.ReaderDisplayPreferences
import net.dexxicon.reader.core.datastore.ReaderTheme
import net.dexxicon.reader.core.designsystem.theme.DexxiconTheme
import net.dexxicon.reader.core.model.ContentFormat
import net.dexxicon.reader.core.network.DexxiconHttpClient
import net.dexxicon.reader.feature.player.PlayerOutputActions
import net.dexxicon.reader.feature.player.PlayerViewModel
import net.dexxicon.reader.feature.player.navigation.PlayerRoute
import net.dexxicon.reader.feature.reader.comic.navigation.ComicReaderRoute
import net.dexxicon.reader.feature.reader.comic.navigation.comicReaderSection
import net.dexxicon.reader.feature.reader.epub.navigation.EpubReaderRoute
import net.dexxicon.reader.feature.reader.epub.navigation.epubReaderSection
import net.dexxicon.reader.feature.reader.pdf.navigation.PdfReaderRoute
import net.dexxicon.reader.feature.reader.pdf.navigation.pdfReaderSection
import net.dexxicon.reader.shared.di.AndroidAppContainer
import net.dexxicon.reader.shared.player.CloseWhenBookFinishes
import net.dexxicon.reader.core.data.EndOfBookRules
import net.dexxicon.reader.core.data.series.SeriesStreamRules
import net.dexxicon.reader.shared.player.PairedBookAction
import net.dexxicon.reader.shared.player.PlayerScreen
import net.dexxicon.reader.shared.reader.rememberReaderPeek
import net.dexxicon.reader.shared.player.playerSliderSetting
import net.dexxicon.reader.shared.reader.ReaderScreenOnController
import okhttp3.OkHttpClient

/**
 * Phase 4 Stage I (issue #146) — a book's actual reading/listening surface, presented as its
 * own Activity rather than a destination inside `:shared`'s own `App()` NavHost. Mirrors iOS's
 * architecture exactly: `ContentView.swift`'s `onOpenReader` implementation calls
 * `hostVC.present(reader, animated: true)`, pushing a fully native `UIViewController` *outside*
 * the Compose/SwiftUI tree `:shared`'s `App()` owns — the four native reader/player screens
 * here (Readium/Media3, permanently native — see the Phase 4 plan's own scope note) were never
 * going to move into `:shared`'s commonMain NavHost, so `onOpenReader`'s Android implementation
 * (see [MainActivity]) does the same thing Swift already does: hand off to a separate screen
 * outside `:shared`'s own navigation graph, instead of a route inside it.
 *
 * The four reader `*Section` builders below are untouched from their old home in
 * `DexxiconNavHost.kt` — each already resolves its own `serverId`/`bookId` from this NavHost's
 * typed route via `SavedStateHandle` (Hilt `@Inject`-ed ViewModels), so nothing about how they
 * work needed to change, only which NavHost hosts them.
 */
@AndroidEntryPoint
class ReaderActivity : FragmentActivity() {
    private lateinit var screenOnController: ReaderScreenOnController

    @Inject
    lateinit var appPreferences: AppPreferencesStore

    /** Phase 1 of the shared-reader-chrome redesign (issue #183) — same pair [MainActivity]
     * already injects to resolve the one process-lifetime [AndroidAppContainer], now needed
     * here too so the player destination can read/command [net.dexxicon.reader.shared.player.PlayerScreen]'s
     * state from the same container the mini-player uses, instead of `feature/player`'s own
     * (now superseded) Compose UI. */
    @Inject
    lateinit var database: DexxiconDatabase

    @Inject
    @DexxiconHttpClient
    lateinit var okHttpClient: OkHttpClient

    /** issue #534 — reading time counts only while the reader is in sight. */
    @Inject
    lateinit var readingSessions: ReadingSessions

    override fun onStart() {
        super.onStart()
        readingSessions.foreground()
    }

    override fun onStop() {
        readingSessions.background()
        super.onStop()
    }

    /** issue #643 — the reader is going: a question on the page between issues may show. */
    override fun onPause() {
        screenOnController.setForeground(false)
        super.onPause()
        if (isFinishing && openedFormat == ContentFormat.COMIC) {
            AndroidAppContainer.get(applicationContext, database, okHttpClient).seriesStream.readerGone()
        }
    }

    override fun onResume() {
        super.onResume()
        screenOnController.setForeground(true)
    }

    // issue #700 — one call per touch, key press or wheel step: the moves in between don't matter.
    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_DOWN) screenOnController.activity()
        return super.dispatchTouchEvent(event)
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) screenOnController.activity()
        return super.dispatchKeyEvent(event)
    }

    override fun dispatchGenericMotionEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_SCROLL) screenOnController.activity()
        return super.dispatchGenericMotionEvent(event)
    }

    /** issue #612 — a comic closed before its last page stops a run of issues there.
     *  issue #796 — any book closed: new or changed highlights go to Readwise, when that's on. */
    override fun onDestroy() {
        if (isFinishing) {
            val container = AndroidAppContainer.get(applicationContext, database, okHttpClient)
            if (openedFormat == ContentFormat.COMIC) {
                container.seriesStream
                    .readerClosed(intent.getStringExtra(EXTRA_SERVER_ID).orEmpty(), intent.getStringExtra(EXTRA_BOOK_ID).orEmpty())
            }
            container.readwise.readerClosed()
        }
        super.onDestroy()
    }

    private var openedFormat: ContentFormat? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        // issue #307 — must be in place before super.onCreate restores fragments.
        supportFragmentManager.fragmentFactory = DiscardReadiumNavigatorsFactory
        super.onCreate(savedInstanceState)
        discardRestoredNavigators()

        val serverId = intent.getStringExtra(EXTRA_SERVER_ID).orEmpty()
        val bookId = intent.getStringExtra(EXTRA_BOOK_ID).orEmpty()
        val format = intent.getStringExtra(EXTRA_FORMAT)?.let { runCatching { ContentFormat.valueOf(it) }.getOrNull() }
            ?: ContentFormat.EPUB
        openedFormat = format
        screenOnController = ReaderScreenOnController(lifecycleScope) { keepOn ->
            if (keepOn) {
                window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            } else {
                window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            }
        }
        if (format != ContentFormat.AUDIOBOOK) {
            val app = AndroidAppContainer.get(applicationContext, database, okHttpClient)
            lifecycleScope.launch {
                app.readerPreferences.preferences.collect {
                    screenOnController.setEnabled(it.keepScreenOnWhileReading)
                }
            }
        }

        setContent {
            val prefs by remember { appPreferences.preferences }.collectAsState(initial = AppPreferences())
            val darkTheme = when (prefs.theme) {
                AppTheme.LIGHT -> false
                AppTheme.DARK -> true
                AppTheme.SYSTEM -> isSystemInDarkTheme()
                AppTheme.EINK -> false
            }
            val app = remember { AndroidAppContainer.get(applicationContext, database, okHttpClient) }
            // issue #613 — the reader's chrome goes E-ink with the app, or with the E-ink page theme.
            val readerPrefs by remember { app.readerPreferences.preferences }
                .collectAsState(initial = ReaderDisplayPreferences())
            val eink = prefs.theme == AppTheme.EINK || readerPrefs.theme == ReaderTheme.EINK
            DexxiconTheme(darkTheme = darkTheme, eink = eink) {
                val navController = rememberNavController()
                // issue #583 — past the last page: close, and the app shows the end of the book.
                val endSettings by app.endOfBookSettings.collectAsState()
                val onFinished: (() -> Unit)? = if (EndOfBookRules.offered(endSettings, audiobook = false)) {
                    {
                        app.bookFinished(serverId, bookId)
                        finish()
                    }
                } else {
                    null
                }
                // issue #612 — a comic goes on into the next issue of its series when that's on.
                val stream = app.seriesStream
                val streamSettings by stream.settings.collectAsState()
                val onComicFinished: (() -> Unit)? =
                    if (SeriesStreamRules.handlesEnd(streamSettings) || EndOfBookRules.offered(endSettings, audiobook = false)) {
                        {
                            stream.comicFinished(serverId, bookId)
                            finish()
                        }
                    } else {
                        null
                    }
                NavHost(
                    navController = navController,
                    startDestination = format.startRoute(serverId, bookId),
                ) {
                    // issue #155: this NavHost's sole destination is whichever reader/player
                    // route `format` picked above — there's nothing else to pop back to, so
                    // each section's own onBack falls through to finishing this Activity.
                    epubReaderSection(navController, onExit = ::finish, onFinished = onFinished)
                    comicReaderSection(
                        navController,
                        onExit = ::finish,
                        onFinished = onComicFinished,
                        // issue #656 — reaching the last page marks the comic Read, as on iPhone.
                        onLastPage = { pages -> app.bookActions.finishAtLastPage(serverId, bookId, pagePercent(pages, pages)) },
                        notices = stream.notice,
                        onNoticeUndo = stream::undoNotice,
                        onNoticeDone = stream::noticeDone,
                    )
                    pdfReaderSection(navController, onExit = ::finish, onFinished = onFinished)
                    // issue #183: renders the shared PlayerScreen instead of feature/player's
                    // own (now superseded) Compose UI. PlayerViewModel is still injected purely
                    // for its side effect — its init{} block resolves the book and starts
                    // playback on the real AudiobookPlayer, exactly as before — but its own
                    // screen/playback StateFlows are no longer read for rendering; the shared
                    // screen reads AndroidAppContainer's playerState/playerActions instead,
                    // the same bridge DexxiconApplication.wireMiniPlayer() already populates.
                    composable<PlayerRoute> {
                        // issue #190: `screen` is read again (it wasn't at all, between #184
                        // and this fix) purely for `error` — resolving the book/starting
                        // playback failing (no audio acquisition, a catalog fetch error) — the
                        // one thing the shared screen's own `state` (AndroidAppContainer's
                        // playerState, sourced from AudiobookPlayer directly) can't represent,
                        // since it stays null until playback has actually started. Without
                        // this, that failure left the player stuck on an unexplained, permanent
                        // loading spinner — `state` never becomes non-null because `play()` is
                        // never reached.
                        val playerViewModel = hiltViewModel<PlayerViewModel>()
                        val screen by playerViewModel.screen.collectAsStateWithLifecycle()
                        val container = remember {
                            AndroidAppContainer.get(applicationContext, database, okHttpClient)
                        }
                        val state by container.playerState.collectAsStateWithLifecycle()
                        val actions = container.playerActions
                        val close: () -> Unit = { if (!navController.popBackStack()) finish() }
                        CloseWhenBookFinishes(container, close)
                        // issue #821 — the slider's setting, shared with Settings › Audiobooks.
                        val sliderSetting = playerSliderSetting(container.playerPreferences)
                        if (actions != null) {
                            PlayerScreen(
                                slider = sliderSetting.slider,
                                onSwapSlider = sliderSetting.swap,
                                state = state,
                                actions = actions,
                                onBack = close,
                                error = screen.error,
                                // issue #216 — same reasoning as `error` above: a per-open
                                // decision the shared screen's own `state` (sourced straight
                                // from the player engine) has no way to represent.
                                resumeConflict = screen.resumeConflict,
                                onResumeConflict = playerViewModel::resolveResumeConflict,
                                // issue #423 — Cast and audio output are Android's own.
                                topBarActions = {
                                    val playback by playerViewModel.playback.collectAsStateWithLifecycle()
                                    PlayerOutputActions(
                                        preferredDeviceId = playback.preferredAudioDeviceId,
                                        onPickOutput = playerViewModel::setAudioOutput,
                                    )
                                },
                                // issue #617 — the book, for an audiobook paired with one.
                                bookAction = { PairedBookAction(container, state, close) },
                                // issue #822 — Peek for the book playing.
                                peek = rememberReaderPeek(container, state?.serverId, state?.bookId, audiobook = true),
                            )
                        }
                    }
                }
            }
        }
    }

    /**
     * issue #307 — when this Activity is recreated (a system dark-mode or font-size change,
     * process death), the FragmentManager tries to restore the Readium navigator fragment a
     * reader screen had added. Readium's fragments can only be built by the factory the
     * screen installs once its publication has loaded, and they sat in a container view that
     * Compose re-creates with a new id, so a restored one could never work. It crashed with
     * "could not find Fragment constructor". Restore a placeholder instead and drop it here:
     * the reader screen then adds a fresh navigator, as on first open, and its ViewModel (which
     * survives recreation) seeds it with the last position read.
     */
    private fun discardRestoredNavigators() {
        val stale = supportFragmentManager.fragments.filterIsInstance<DiscardedNavigatorFragment>()
        if (stale.isNotEmpty()) {
            supportFragmentManager.commitNow(allowStateLoss = true) { stale.forEach(::remove) }
        }
    }

    companion object {
        private const val EXTRA_SERVER_ID = "serverId"
        private const val EXTRA_BOOK_ID = "bookId"
        private const val EXTRA_FORMAT = "format"

        /** Matches `DexxiconNavHost.kt`'s old per-format routing exactly (issue #101/#106-108):
         * comics get their own reader, PDF its own, audiobooks the player — everything else
         * (EPUB, and MOBI/AZW3/FB2, which the EPUB reader converts first: issue #620) shares
         * the EPUB Navigator. */
        private fun ContentFormat.startRoute(serverId: String, bookId: String): Any = when (this) {
            ContentFormat.COMIC -> ComicReaderRoute(serverId, bookId)
            ContentFormat.PDF -> PdfReaderRoute(serverId, bookId)
            ContentFormat.AUDIOBOOK -> PlayerRoute(serverId, bookId)
            else -> EpubReaderRoute(serverId, bookId)
        }

        fun intent(context: Context, serverId: String, bookId: String, format: ContentFormat): Intent =
            Intent(context, ReaderActivity::class.java)
                .putExtra(EXTRA_SERVER_ID, serverId)
                .putExtra(EXTRA_BOOK_ID, bookId)
                .putExtra(EXTRA_FORMAT, format.name)
    }
}

/** issue #307 — stands in for a Readium navigator fragment the system tried to restore. */
class DiscardedNavigatorFragment : Fragment()

/** issue #307 — see [ReaderActivity.discardRestoredNavigators]. */
private object DiscardReadiumNavigatorsFactory : FragmentFactory() {
    override fun instantiate(classLoader: ClassLoader, className: String): Fragment =
        if (className.startsWith("org.readium.r2.navigator.")) {
            DiscardedNavigatorFragment()
        } else {
            super.instantiate(classLoader, className)
        }
}

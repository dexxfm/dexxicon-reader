package net.dexxicon.reader.shared

import net.dexxicon.reader.core.designsystem.theme.einkSheetScrim
import net.dexxicon.reader.shared.servers.LibrariesField
import net.dexxicon.reader.shared.servers.LibrariesSheet
import net.dexxicon.reader.shared.servers.WebDavProgressRow
import net.dexxicon.reader.shared.servers.WebDavProgressSheet
import net.dexxicon.reader.shared.servers.webDavProgressSummary

import net.dexxicon.reader.core.designsystem.theme.EinkAwareSheetHandle
import net.dexxicon.reader.core.designsystem.theme.LocalEink
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.absolutePadding
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Dns
import androidx.compose.material.icons.filled.DragHandle
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Switch
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.layout.size
import net.dexxicon.reader.shared.servers.enabledNote
import net.dexxicon.reader.shared.servers.testedErrorLine
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuAnchorType
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.produceState
import net.dexxicon.reader.core.common.currentTimeMillis
import net.dexxicon.reader.core.data.social.SocialEntry
import net.dexxicon.reader.core.data.social.SocialRules
import net.dexxicon.reader.core.serverapi.mal.MalRankingType
import net.dexxicon.reader.shared.social.FriendReviewScreen
import net.dexxicon.reader.shared.social.FriendsScreen
import net.dexxicon.reader.shared.social.LocalOpenSocialEntry
import net.dexxicon.reader.shared.social.SocialFeedState
import net.dexxicon.reader.shared.social.SocialScreen
import net.dexxicon.reader.shared.social.TrendingBookScreen
import net.dexxicon.reader.shared.social.MalBookScreen
import net.dexxicon.reader.shared.social.TrendingState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.navigation.NavDestination
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavDestination.Companion.hierarchy
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.toRoute
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import net.dexxicon.reader.core.datastore.AppPreferences
import net.dexxicon.reader.core.datastore.AppTheme
import net.dexxicon.reader.core.designsystem.component.BackPill
import net.dexxicon.reader.core.designsystem.component.CoverAspects
import net.dexxicon.reader.core.designsystem.component.CoverBadges
import net.dexxicon.reader.core.designsystem.nav.FloatingPillNavBar
import net.dexxicon.reader.core.designsystem.nav.LocalFloatingBarsHeight
import net.dexxicon.reader.shared.collections.CollectionsHost
import net.dexxicon.reader.shared.collections.LocalCollections
import net.dexxicon.reader.core.designsystem.nav.PillNavigationRail
import net.dexxicon.reader.core.designsystem.theme.DexxiconTheme
import net.dexxicon.reader.core.model.AggregatedBook
import net.dexxicon.reader.core.model.BookGroup
import net.dexxicon.reader.core.model.BookGroupKind
import net.dexxicon.reader.core.model.HomeSection
import net.dexxicon.reader.core.model.SeriesEntry
import net.dexxicon.reader.core.model.Server
import net.dexxicon.reader.shared.cawpile.CawpileEditorScreen
import net.dexxicon.reader.shared.cawpile.CawpileServerSwitch
import net.dexxicon.reader.shared.catalog.BookDetailScreen
import net.dexxicon.reader.shared.catalog.BooksScreen
import net.dexxicon.reader.shared.catalog.HighlightsScreen
import net.dexxicon.reader.shared.di.AppContainer
import net.dexxicon.reader.shared.home.HomeScreen
import net.dexxicon.reader.shared.home.HomeState
import net.dexxicon.reader.shared.home.title
import net.dexxicon.reader.shared.library.BookGroupScreen
import net.dexxicon.reader.shared.library.MagazineScreen
import net.dexxicon.reader.shared.library.MagazineYearScreen
import net.dexxicon.reader.shared.library.MagazineRef
import net.dexxicon.reader.core.model.Magazine
import net.dexxicon.reader.shared.library.LibraryScope
import net.dexxicon.reader.shared.library.LibraryScreen
import net.dexxicon.reader.shared.library.LibraryState
import net.dexxicon.reader.shared.library.label
import net.dexxicon.reader.shared.nav.TopLevelDestination
import net.dexxicon.reader.shared.player.MiniPlayer
import net.dexxicon.reader.shared.servers.AddServerState
import net.dexxicon.reader.shared.servers.AddSyncServerScreen
import net.dexxicon.reader.shared.servers.ReadingSyncRow
import net.dexxicon.reader.shared.servers.ReadingSyncSheet
import net.dexxicon.reader.shared.servers.ServersSectionLabel
import net.dexxicon.reader.shared.servers.SyncServersSection
import net.dexxicon.reader.shared.servers.readingSyncLine
import net.dexxicon.reader.shared.servers.readingSyncSummary
import net.dexxicon.reader.core.data.sync.hasOwnProgressSync
import net.dexxicon.reader.core.model.SyncServer
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.window.DialogProperties
import net.dexxicon.reader.shared.servers.ServerKind
import net.dexxicon.reader.shared.servers.ServersState
import net.dexxicon.reader.shared.servers.SsoState
import net.dexxicon.reader.shared.servers.TestState
import net.dexxicon.reader.shared.servers.rememberLocalNetworkGate
import net.dexxicon.reader.shared.servers.serverEditLabel
import net.dexxicon.reader.shared.settings.AudiobookDefaultsScreen
import net.dexxicon.reader.shared.settings.PairedBooksScreen
import net.dexxicon.reader.shared.settings.BookDefaultsScreen
import net.dexxicon.reader.shared.settings.MangaSourceScreen
import net.dexxicon.reader.shared.settings.WhatsNextSetupScreen
import net.dexxicon.reader.shared.endofbook.EndOfBookScreen
import net.dexxicon.reader.shared.seriesstream.BetweenExit
import net.dexxicon.reader.shared.seriesstream.SeriesBetweenScreen
import net.dexxicon.reader.shared.seriesstream.SeriesRunReviewScreen
import net.dexxicon.reader.shared.settings.DictionaryAddScreen
import net.dexxicon.reader.shared.settings.DictionarySettingsScreen
import net.dexxicon.reader.shared.settings.FontsScreen
import net.dexxicon.reader.shared.settings.HomeLayoutScreen
import net.dexxicon.reader.shared.settings.StatsLayoutScreen
import net.dexxicon.reader.core.model.stats.HistoryPeriod
import net.dexxicon.reader.core.model.stats.StatsCardTab
import net.dexxicon.reader.shared.stats.ReadCawpileScreen
import net.dexxicon.reader.shared.stats.ReadPageScreen
import net.dexxicon.reader.shared.stats.ReadingHistoryScreen
import net.dexxicon.reader.shared.stats.ReadsScreen
import net.dexxicon.reader.shared.stats.ScoredReadsScreen
import net.dexxicon.reader.shared.hardcover.BookOrbitQuestion
import net.dexxicon.reader.shared.hardcover.HardcoverGoals
import net.dexxicon.reader.shared.hardcover.HardcoverNotFoundScreen
import net.dexxicon.reader.shared.hardcover.HardcoverSettingsScreen
import net.dexxicon.reader.core.data.sites.ReadingSite
import net.dexxicon.reader.shared.sites.AniListSettingsScreen
import net.dexxicon.reader.shared.sites.ComicVineSettingsScreen
import net.dexxicon.reader.shared.sites.MalSettingsScreen
import net.dexxicon.reader.shared.sites.MetronNewThisWeek
import net.dexxicon.reader.shared.sites.MetronSettingsScreen
import net.dexxicon.reader.shared.sites.ReadingSitesScreen
import net.dexxicon.reader.shared.sites.SiteListRef
import net.dexxicon.reader.shared.sites.SiteListScreen
import net.dexxicon.reader.shared.sites.SiteNotFoundScreen
import net.dexxicon.reader.shared.sites.SiteScreen
import net.dexxicon.reader.shared.settings.ProblemReportRunner
import net.dexxicon.reader.shared.settings.SettingsScreen
import net.dexxicon.reader.shared.profile.EditProfileScreen
import net.dexxicon.reader.shared.profile.NewProfileScreen
import net.dexxicon.reader.shared.profile.OpeningProfile
import net.dexxicon.reader.shared.profile.ProfileButton
import net.dexxicon.reader.shared.profile.ProfileSwitcher
import net.dexxicon.reader.shared.profile.ProfilesScreen
import net.dexxicon.reader.shared.settings.SharingSettingsScreen
import net.dexxicon.reader.shared.readwise.ReadwiseBookRef
import net.dexxicon.reader.shared.readwise.ReadwiseConnectScreen
import net.dexxicon.reader.shared.readwise.ReadwiseSettingsScreen
import net.dexxicon.reader.shared.backup.BackupScreen
import net.dexxicon.reader.shared.backup.BackupWording
import net.dexxicon.reader.shared.backup.RestoreNotice
import net.dexxicon.reader.shared.backup.backupWebDavForm
import net.dexxicon.reader.shared.sso.SsoWebViewScreen
import net.dexxicon.reader.shared.sso.buildAuthorizeUrl
import net.dexxicon.reader.shared.sso.systemSignInSheet
import net.dexxicon.reader.shared.stats.AllSessionsScreen
import net.dexxicon.reader.shared.stats.BookSessionsScreen
import net.dexxicon.reader.shared.catalog.ReviewEditorScreen
import net.dexxicon.reader.shared.catalog.ReviewTarget
import net.dexxicon.reader.shared.catalog.YourReviewScreen
import net.dexxicon.reader.shared.stats.StatsScreen
import net.dexxicon.reader.shared.stats.StatsState
import net.dexxicon.reader.shared.stats.monthsShareSubject
import net.dexxicon.reader.shared.share.ShareSheet
import net.dexxicon.reader.shared.stats.YearStoryScreen
import androidx.compose.runtime.CompositionLocalProvider
import net.dexxicon.reader.shared.tour.FirstOpen
import net.dexxicon.reader.shared.tour.LibraryCoachMarks
import net.dexxicon.reader.shared.tour.LibraryTip
import net.dexxicon.reader.shared.tour.LocalTourTargets
import net.dexxicon.reader.shared.tour.OnboardingScreen
import net.dexxicon.reader.shared.tour.TourDialog
import net.dexxicon.reader.shared.tour.TourOfferScreen
import net.dexxicon.reader.shared.tour.TourStop
import net.dexxicon.reader.shared.tour.TourTargets
import net.dexxicon.reader.shared.tour.firstOpen
import net.dexxicon.reader.shared.tour.homeTip
import net.dexxicon.reader.shared.tour.libraryTips
import net.dexxicon.reader.shared.tour.statsTip
import net.dexxicon.reader.shared.tour.tipDue

// Phase 2: the real app shell — a servers list (with a "no servers yet" empty state, now
// reached from Settings — issue #133) behind a NavHost, an add-server form (native login,
// Slice 1 issue #62; SSO WebView, Slice 2 issue #70), and read-only catalog browsing (issue
// #78) — wired to the Phase 1/2 data layer via [AppContainer]. Renders identically on Android
// ([SharedPreviewActivity], debug-only) and iOS ([MainViewController]).
//
// Phase 3 (issue #99): actually reading a book hands off to [onOpenReader] — see
// [net.dexxicon.reader.shared.OnOpenReader]'s doc comment for why this is a plain callback
// the platform host supplies, not a screen this NavHost owns itself.
@Serializable private object ManageServersRoute
@Serializable private object AddServerRoute
/** issue #542 — Add (null) or Edit a sync server. */
@Serializable private data class SyncServerRoute(val syncServerId: String? = null)
@Serializable private data class EditServerRoute(val serverId: String, val reauth: Boolean = false)
@Serializable private object LibraryRoute
@Serializable private object HomeRoute
@Serializable private data class HomeSectionRoute(val section: String)
@Serializable private object SettingsRoute
@Serializable private object StatsRoute
/** issue #569 — the Social tab, Friends, and one friend's entry (by its feed key). */
@Serializable private object SocialRoute
@Serializable private object FriendsRoute
@Serializable private data class FriendEntryRoute(val key: String)
/** issue #576 — a trending book from Social › Trending, by its Hardcover id. */
@Serializable private data class TrendingBookRoute(val id: Int)

/** issue #596 — a MyAnimeList manga's own page; [ranking] is the ranking it was opened from. */
@Serializable private data class MalBookRoute(val id: Int, val ranking: String? = null)
@Serializable private object AudiobookDefaultsRoute
@Serializable private object BookDefaultsRoute
@Serializable private object FontsRoute
@Serializable private object DictionaryRoute
@Serializable private object DictionaryAddRoute
@Serializable private object HomeLayoutRoute
@Serializable private object SharingRoute
/** issue #937 — Settings › Profiles, adding one, and editing one (the first profile's id is empty). */
@Serializable private object ProfilesRoute
@Serializable private object NewProfileRoute
@Serializable private data class EditProfileRoute(val id: String = "")
@Serializable private object BackupRoute
/** issue #796 — Settings › Export highlights › Readwise, and connecting it (from a book, or to change the token). */
@Serializable private object ReadwiseRoute
@Serializable private data class ReadwiseConnectRoute(
    val serverId: String? = null,
    val bookId: String? = null,
    val title: String? = null,
    val changing: Boolean = false,
)
/** issue #568 — Settings › Hardcover, and its Not found list. */
@Serializable private object HardcoverRoute
@Serializable private object HardcoverNotFoundRoute
/** issue #573 — Settings › Hardcover opened straight to Hardcover's page, to allow lists. */
@Serializable private object HardcoverAllowListsRoute
/** issues #585–#587 — Settings › Reading sites, each site's screen, its Not found list, and a site list. */
@Serializable private object ReadingSitesRoute
@Serializable private data class SiteSettingsRoute(val site: String)
@Serializable private data class SiteNotFoundRoute(val site: String)
@Serializable private data class SiteListRoute(val kind: String, val name: String, val id: Int = 0, val sub: String? = null)
@Serializable private data class BooksRoute(val serverId: String)
@Serializable private data class BookDetailRoute(val serverId: String, val bookId: String)
/** issue #583 — the end of a book (review page, then What's next); [token] tells one finish from the next. */
@Serializable private data class EndOfBookRoute(val serverId: String, val bookId: String, val token: Long)

/** issue #612 — the page between two issues of a series. */
@Serializable private data class SeriesBetweenRoute(val serverId: String, val bookId: String, val token: Long)

/** issue #612 — the full review page when a run of issues stops. */
@Serializable private data class SeriesRunRoute(val token: Long)
/** issue #583 — Customize What's next. */
@Serializable private object WhatsNextSetupRoute
@Serializable private object PairedBooksRoute
@Serializable private object MangaSourceRoute

/** issue #266 — one EPUB's highlights. */
@Serializable private data class HighlightsRoute(val serverId: String, val bookId: String, val title: String)
/** issue #551 — your review of a book, and its editor. */
@Serializable private data class ReviewRoute(val serverId: String, val bookId: String)
@Serializable private data class ReviewEditRoute(val serverId: String, val bookId: String)
/** issue #783 — Rate with CAWPILE; [fromEnd] when opened from the end of the book. */
@Serializable private data class CawpileRoute(val serverId: String, val bookId: String, val fromEnd: Boolean = false)

/** issue #798 — Reading history: its summary, a period's reads, one read and its CAWPILE. */
@Serializable private data class ReadingHistoryRoute(val serverId: String = "")
@Serializable private data class HistoryReadsRoute(val serverId: String, val year: Int = 0, val quarter: Int = 0)
@Serializable private object ScoredReadsRoute
@Serializable private data class HistoryReadRoute(val serverId: String, val readId: Long)
@Serializable private data class ReadCawpileRoute(val serverId: String, val readId: Long)

/** issue #800 — Arrange Stats, opened on Me or My Server. */
@Serializable private data class StatsLayoutRoute(val server: Boolean = false)
/** issue #553 — your review of a Kavita series, and its editor. */
@Serializable private data class SeriesReviewRoute(val serverId: String, val seriesId: String, val name: String, val coverUrl: String? = null)
@Serializable private data class SeriesReviewEditRoute(val serverId: String, val seriesId: String, val name: String, val coverUrl: String? = null)

private fun ReviewTarget.Series.route() = SeriesReviewRoute(serverId, seriesId, name, coverUrl)
private fun ReviewTarget.Series.editRoute() = SeriesReviewEditRoute(serverId, seriesId, name, coverUrl)
private fun SeriesReviewRoute.target() = ReviewTarget.Series(serverId, seriesId, name, coverUrl)
private fun SeriesReviewEditRoute.target() = ReviewTarget.Series(serverId, seriesId, name, coverUrl)

/** issue #535 — one book's reading sessions, from its "Your reading" section. */
@Serializable private data class BookSessionsRoute(val serverId: String, val bookId: String, val title: String)

/** issue #535 — every book's recent sessions, from Stats › Me. */
@Serializable private object AllSessionsRoute

/** Batch B (issues #253, #254) — one library, collection or smart shelf. */
@Serializable private data class GroupRoute(
    val serverId: String,
    val kind: String,
    val id: String,
    val name: String,
    val serverName: String? = null,
    /** issue #553 — for the series' review screens. */
    val coverUrl: String? = null,
)

/** issue #256 — one series, merged across servers. [serverIds]/[ids] (parallel lists) are the
 *  per-server groups when the caller already knows them (the Series tab); empty means "look it
 *  up by name" (a book's own series line). */
@Serializable private data class SeriesRoute(
    val name: String,
    val serverIds: List<String> = emptyList(),
    val ids: List<String> = emptyList(),
)

/** issue #784 — a magazine (a BookOrbit series of issues), and one year of it ([year] null: no date). */
@Serializable private data class MagazineRoute(val serverId: String, val id: String, val name: String, val serverName: String? = null)
@Serializable private data class MagazineYearRoute(val serverId: String, val id: String, val name: String, val year: Int? = null)

/** Same breakpoint as native's `DexxiconApp.kt` — Material's "medium" window-width class. */
private val RAIL_BREAKPOINT = 600.dp

/** issue #937 — how tall the screen has to be for the profile button to stand under the side menu,
 * with the mini player showing too. */
private val RAIL_BUTTON_MIN_HEIGHT = 650.dp


/** Phase 5 (issue #115) — same breakpoint [BookDetailContent][net.dexxicon.reader.shared.catalog.BookDetailContent]
 * already uses for its own cover/text split, reused here so Library's two-pane switch lines
 * up with Book Detail's. */
private val TWO_PANE_BREAKPOINT = 720.dp

/** Width of the pinned Library pane in two-pane mode — wide enough for a comfortable grid,
 * narrow enough to leave Book Detail the majority of the screen. */
private val LIBRARY_PANE_WIDTH = 360.dp

/**
 * Phase 4 Stage D (issue #133) — maps [TopLevelDestination] onto this NavHost's actual routes.
 * Home lands on [HomeRoute] (Continue reading/listening, On Deck, Downloaded); Library lands
 * on [LibraryRoute] ([net.dexxicon.reader.shared.library.LibraryScreen] — the merged,
 * de-duplicated grid across every server, matching native's Library tab), replacing the
 * server-list-first [ManageServersRoute] Stage D's predecessor used here — server management
 * moved to Settings instead (see [SettingsScreen]'s doc comment); Settings is [SettingsRoute].
 */
private fun TopLevelDestination.toRoute(): Any = when (this) {
    TopLevelDestination.HOME -> HomeRoute
    TopLevelDestination.LIBRARY -> LibraryRoute
    TopLevelDestination.SOCIAL -> SocialRoute
    TopLevelDestination.STATS -> StatsRoute
    TopLevelDestination.SETTINGS -> SettingsRoute
}

@Composable
fun App(
    container: AppContainer,
    onOpenReader: OnOpenReader,
    /** Phase 4 Stage I (issue #146) — native's session-expiry re-auth deep link
     * (`ReauthCoordinator`/`SignInNotifier`, both Android-only — see [ServersScreen]'s doc
     * comment on why detection stays native) needs a way to reach [EditServerRoute] without
     * this NavHost's [nav] leaking outside this composable. iOS never has anything to emit
     * here, hence the no-op default. */
    reauthRequests: Flow<String> = emptyFlow(),
    /** issue #262 — threads through to [SettingsScreen]'s own `onReportProblem` param; see
     * its doc comment for what each platform passes (iPhone and iPad since issue #874). This was never actually connected here
     * after Stage H (issue #145) moved Settings into this shared NavHost, silently dropping
     * the "Report a problem" button on every platform despite the rest of the screen porting
     * cleanly. Issue #874: it returns once the platform's mail or share sheet is open, and
     * "Preparing the report…" shows until then ([ProblemReportRunner]). */
    onReportProblem: (suspend () -> Unit)? = null,
    /** issue #408 — threads through to [SettingsScreen]'s `onRateApp`. */
    onRateApp: (() -> Unit)? = null,
    /** issue #259 — threads through to [SettingsScreen]'s `onPickSaveFolder`; null on iOS. */
    onPickSaveFolder: (() -> Unit)? = null,
    /** issue #641 — the platform's own one-off notices (Android: a download the storage limit
     * blocked), shown here so they clear the mini player like every screen's own messages. */
    messages: Flow<String> = emptyFlow(),
) {
    // Phase 4 Stage E1 (issue #136) — Settings' theme chips need this to actually do
    // something; a control that doesn't visibly change anything is worse than no control.
    val theme by container.appPreferences.preferences.collectAsState(initial = AppPreferences())
    val darkTheme = when (theme.theme) {
        AppTheme.LIGHT -> false
        AppTheme.DARK -> true
        AppTheme.SYSTEM -> isSystemInDarkTheme()
        AppTheme.EINK -> false
    }
    // issue #937 — while someone picks who's reading, and while another profile opens, nothing of
    // this one is on the screen, or asks anything over it.
    container.profiles?.let { profiles ->
        val asking by profiles.asking.collectAsState()
        val next by profiles.opening.collectAsState()
        val opening = next
        if (asking || opening != null) {
            DexxiconTheme(darkTheme = darkTheme, eink = theme.theme == AppTheme.EINK) {
                if (opening != null) OpeningProfile(opening) else ProfileSwitcher(profiles, onClose = null)
            }
            return
        }
    }
    val profileList = container.profiles?.list?.collectAsState()?.value
    var switchingProfile by rememberSaveable { mutableStateOf(false) }
    val nowPlaying by container.nowPlaying.collectAsState()
    // Batch B — one LibraryState for both the Library tab and the two-pane layout's Library
    // pane (see LibraryScreen's doc comment). Lazy so nothing loads until Library is opened.
    val appScope = rememberCoroutineScope()
    val endOfBook = container.endOfBookSessions
    val libraryState = remember { lazy { LibraryState(container, appScope) } }
    val homeState = remember { lazy { HomeState(container, appScope) } }
    // issue #455 — kept for the session, like Library's, so switching tabs doesn't reload it.
    val statsState = remember {
        lazy {
            StatsState(
                container.statsRepository,
                appScope,
                history = container.readingHistory,
                layouts = container.appPreferences::statsLayout,
            )
        }
    }
    // issue #569 — likewise Social's feed: lazy, so nothing is asked until the tab is opened.
    val socialState = remember { lazy { SocialFeedState(container.social, appScope, now = { currentTimeMillis() }) } }
    // issue #576 — Social › Trending; also lazy.
    val trendingState = remember { lazy { TrendingState(container.trending, container.malTrending, appScope) { ids -> container.aniListInfo.trendingLines(ids) } } }
    // issue #506 — snapshot state, unlike Lazy.isInitialized(), so the Year in Review overlay
    // starts watching the story as soon as Stats is first opened.
    var statsOpened by remember { mutableStateOf(false) }
    // issue #557 — what this open shows first (the welcome for a new user, the tour offer for one
    // updating), decided once; the welcome again from Settings; and where Library's controls are.
    var opening by remember { mutableStateOf<FirstOpen?>(null) }
    var welcomeAgain by remember { mutableStateOf(false) }
    val tour by container.appPreferences.tour.collectAsState(initial = null)
    val tourTargets = remember { TourTargets() }
    LaunchedEffect(Unit) {
        val prefs = container.appPreferences.tour.first()
        opening = firstOpen(prefs.welcomeDone, hasServers = container.serverRepository.servers.first().isNotEmpty())
    }
    // Declared cover shapes outlive the process so Home can frame covers before any re-fetch.
    LaunchedEffect(Unit) {
        snapshotFlow { CoverAspects.declaredSnapshot() }.drop(1).collectLatest { shapes ->
            delay(2_000)
            container.appPreferences.addCoverShapes(shapes)
        }
    }
    // Shapes also arrive from sync, so keep listening rather than loading once.
    LaunchedEffect(Unit) {
        container.appPreferences.coverShapes.collect { CoverAspects.restore(it) }
    }
    DexxiconTheme(
        darkTheme = darkTheme,
        eink = theme.theme == AppTheme.EINK,
        coverBadges = CoverBadges(
            showFormat = theme.showFormatBadges,
            showSeriesNumber = theme.showSeriesNumbers,
        ),
    ) {
        val nav = rememberNavController()
        val openSeries: (SeriesEntry) -> Unit = { entry ->
            nav.navigate(SeriesRoute(entry.name, entry.groups.map { it.serverId }, entry.groups.map { it.id }))
        }
        val openSeriesNamed: (String) -> Unit = { name -> nav.navigate(SeriesRoute(name)) }
        val openGroup: (BookGroup) -> Unit = { group ->
            nav.navigate(GroupRoute(group.serverId, group.kind.name, group.id, group.name, group.serverName, group.coverUrl))
        }
        val openBookDetail: (String, String) -> Unit = { serverId, bookId -> nav.navigate(BookDetailRoute(serverId, bookId)) }
        // issue #784 — a magazine, from Library, Home, an issue's details or the end of an issue.
        val openMagazine: (Magazine) -> Unit = { m -> nav.navigate(MagazineRoute(m.serverId, m.id, m.name, m.serverName)) }
        val openMagazineOf: (MagazineRef) -> Unit = { ref ->
            appScope.launch {
                val serverName = container.serverRepository.get(ref.serverId)?.displayName
                nav.navigate(MagazineRoute(ref.serverId, ref.id, ref.name, serverName))
            }
        }
        val openSiteList: (SiteListRef) -> Unit = { ref ->
            if (ref.kind == SiteListRef.HC_ALLOW) nav.navigate(HardcoverAllowListsRoute)
            else nav.navigate(SiteListRoute(ref.kind, ref.name, ref.id, ref.sub))
        }
        // issue #328 — a Library card can stand for a whole series (Kavita): it opens the list.
        val openLibraryBook: (AggregatedBook) -> Unit = { book ->
            val group = book.opensGroup
            if (group != null) openGroup(group) else nav.navigate(BookDetailRoute(book.primary.serverId, book.primary.bookId))
        }
        // issue #569 — a friend's entry, from Social, book details or a series.
        val openSocialEntry: (SocialEntry) -> Unit = { entry -> nav.navigate(FriendEntryRoute(entry.key)) }
        // issues #731, #732 — a book's menu on any screen opens the collection sheets from here.
        val appSnackbar = remember { SnackbarHostState() }
        // issue #874 — Report a problem's "Preparing the report…", in the same snackbar.
        val currentReportProblem by rememberUpdatedState(onReportProblem)
        val problemReport = remember { ProblemReportRunner(appScope, appSnackbar) { currentReportProblem?.invoke() } }
        val currentOpenGroup by rememberUpdatedState(openGroup)
        val collections = remember {
            CollectionsHost(container.collections, appScope, appSnackbar, container.isOffline) { currentOpenGroup(it) }
        }
        CompositionLocalProvider(LocalOpenSocialEntry provides openSocialEntry, LocalCollections provides collections) {
        collections.Sheets()
        val backStackEntry by nav.currentBackStackEntryAsState()
        val currentDestination: NavDestination? = backStackEntry?.destination
        val currentTopLevel = TopLevelDestination.entries.firstOrNull { destination ->
            currentDestination.isOnTopLevel(destination)
        }

        LaunchedEffect(Unit) {
            reauthRequests.collect { serverId -> nav.navigate(EditServerRoute(serverId, reauth = true)) }
        }

        // issue #756 — backups stopped for want of a sign-in: said once per stop (owner,
        // 2026-12-15), with Open to Settings › Backup: when the app opens, or when an automatic
        // backup stops while it's open. A stop met on the Backup page (whose banner says it) is
        // left for the next time the app opens.
        LaunchedEffect(container.backupManager) {
            val manager = container.backupManager ?: return@LaunchedEffect
            manager.settings.map { BackupWording.startupNotice(it) }.distinctUntilChanged().collect { notice ->
                val text = notice ?: return@collect
                if (nav.currentDestination?.hasRoute(BackupRoute::class) == true) return@collect
                manager.markProblemNoticed()
                val result = appSnackbar.showSnackbar(
                    text,
                    actionLabel = "Open",
                    withDismissAction = true,
                    duration = SnackbarDuration.Long,
                )
                if (result == SnackbarResult.ActionPerformed) {
                    nav.switchTopLevel(TopLevelDestination.SETTINGS)
                    nav.navigate(BackupRoute)
                }
            }
        }

        // issue #796 — after a send the reader asked for: what went, with Open to the book in Readwise.
        val readwiseUri = LocalUriHandler.current
        LaunchedEffect(container.readwise) {
            container.readwise.notices.collect { notice ->
                val result = appSnackbar.showSnackbar(
                    notice.text,
                    actionLabel = notice.url?.let { "Open" },
                    withDismissAction = notice.url == null,
                    duration = SnackbarDuration.Long,
                )
                if (result == SnackbarResult.ActionPerformed) notice.url?.let { runCatching { readwiseUri.openUri(it) } }
            }
        }

        // issue #394 — the player has closed on a finished book: show that book's details,
        // unless they're already what it was opened from.
        LaunchedEffect(nav) {
            container.bookDetailRequest.filterNotNull().collect { book ->
                val shown = nav.currentBackStackEntry
                    ?.takeIf { it.destination.hasRoute(BookDetailRoute::class) }
                    ?.toRoute<BookDetailRoute>()
                if (shown?.serverId != book.serverId || shown.bookId != book.bookId) {
                    nav.navigate(BookDetailRoute(book.serverId, book.bookId))
                }
                container.requestBookDetail(null)
            }
        }

        // issue #617 — "Read the book" in the player: the book opens once the player has closed.
        LaunchedEffect(nav) {
            container.openBookRequest.filterNotNull().collect { book ->
                container.requestOpenBook(null)
                val detail = container.detailForReading(book.serverId, book.bookId).detail ?: return@collect
                container.openReader(detail, book.serverId, book.bookId, onOpenReader)
            }
        }

        // issue #612 — a comic's reader went past the last page with the series stream on.
        LaunchedEffect(nav) {
            container.seriesStream.betweenRequest.filterNotNull().collect { ref ->
                nav.navigate(SeriesBetweenRoute(ref.serverId, ref.bookId, currentTimeMillis())) {
                    popUpTo<SeriesBetweenRoute> { inclusive = true }
                }
                container.seriesStream.betweenShown()
            }
        }

        // issue #612 — a run of issues stopped: its full review page.
        LaunchedEffect(nav) {
            container.seriesStream.runReviewRequest.filterNotNull().collect { token ->
                nav.navigate(SeriesRunRoute(token)) {
                    popUpTo<SeriesRunRoute> { inclusive = true }
                }
                container.seriesStream.runReviewShown()
            }
        }

        // issue #583 — a reader went past the last page, or an audiobook played to its end.
        LaunchedEffect(nav) {
            container.endOfBookRequest.filterNotNull().collect { book ->
                // Replaces an older book's end still underneath (one reached from its What's next).
                nav.navigate(EndOfBookRoute(book.serverId, book.bookId, currentTimeMillis())) {
                    popUpTo<EndOfBookRoute> { inclusive = true }
                }
                container.requestEndOfBook(null)
            }
        }

        BoxWithConstraints(Modifier.fillMaxSize().sideColumnFullHeight()) {
            val wide = maxWidth >= RAIL_BREAKPOINT
            // issue #343 — where the system bars run down one side (the iPhone Duo, closed or open
            // in landscape), the pill stands in that column instead of the bottom pill or the rail.
            val sideColumn = sideBarColumn()
            // issue #355 — the Duo's inner screen held upright: the nav stands in the status band.
            val statusBand = if (sideColumn == null) statusBand() else null
            val showBottomBar = (!wide || sideColumn != null) && currentTopLevel != null && statusBand == null

            // Phase 5 (issue #115) — Library + Book Detail side by side once the screen is
            // wide enough: only when Detail is what's actually on top of the back stack *and*
            // Library is what pushed it, so plain Library browsing (nothing selected yet)
            // still uses the full width, and Detail reached from Home/a server's own catalog
            // (no Library pane to pin) stays single-pane too.
            val showTwoPane = maxWidth >= TWO_PANE_BREAKPOINT &&
                currentDestination?.hasRoute(BookDetailRoute::class) == true &&
                nav.previousBackStackEntry?.destination?.hasRoute(LibraryRoute::class) == true
            // issue #395 — the menu stays at the side while a book is open beside the Library.
            val showRail = wide && (currentTopLevel != null || showTwoPane) &&
                sideColumn == null && statusBand == null

            // issue #937 — at the foot of the side menu, or at the top of Home without one (or where
            // the menu's pill leaves no room under it, as on a phone held sideways).
            val buttonInRail = showRail && maxHeight >= RAIL_BUTTON_MIN_HEIGHT
            val profileButton: (@Composable (Dp) -> Unit)? = container.profiles
                ?.takeIf { profileList?.several == true }
                ?.let { profiles -> { size -> ProfileButton(profiles, onClick = { switchingProfile = true }, size = size) } }

            Scaffold { innerPadding ->
                // issue #140 — without this, a screen further down the tree (Home/Library's
                // own Scaffold+TopAppBar) that also asks for WindowInsets.statusBars sees it
                // as still unconsumed and pads for it a second time, doubling the headroom
                // above the title. This marks innerPadding's region as already spent. With no
                // `bottomBar` slot any more (issue #132 — the pill nav floats over content
                // below instead of reserving Scaffold space), `innerPadding` now only carries
                // the raw top/side system-bar insets; the floating group re-adds its own
                // `navigationBarsPadding()` directly, same as native's did before it too.
                Box(Modifier.fillMaxSize()) {
                    // issue #641 — the floating group's height, measured below; screens lift
                    // their snackbars by it so none is drawn behind the mini player.
                    val density = LocalDensity.current
                    var floatingBarsHeight by remember { mutableStateOf(0.dp) }
                    CompositionLocalProvider(LocalFloatingBarsHeight provides floatingBarsHeight) {
                    Row(
                        Modifier.fillMaxSize().padding(innerPadding).consumeWindowInsets(innerPadding)
                            // Issue #343 — on the iPhone Duo content now reaches the display's
                            // rounded corners; a few points on the far side keep text off them.
                            .then(
                                when {
                                    sideColumn == null -> Modifier
                                    sideColumn.onRight -> Modifier.absolutePadding(left = SIDE_COLUMN_EDGE_GAP)
                                    else -> Modifier.absolutePadding(right = SIDE_COLUMN_EDGE_GAP)
                                },
                            ),
                    ) {
                        if (showRail) {
                            PillNavigationRail(
                                destinations = TopLevelDestination.entries,
                                current = currentTopLevel ?: TopLevelDestination.LIBRARY,
                                icon = { it.icon },
                                label = { it.label },
                                onSelect = { nav.switchTopLevel(it) },
                                foot = profileButton?.takeIf { buttonInRail }?.let { button -> { button(56.dp) } },
                            )
                        }
                        if (showTwoPane) {
                            // A separate LibraryScreen call (own LibraryState, own remember
                            // scope) rather than reusing the NavHost's composable<LibraryRoute>
                            // block below — that block only composes when LibraryRoute is
                            // literally the back stack's top entry, which it isn't once
                            // BookDetailRoute is pushed on top of it. This call site stays in
                            // composition for as long as showTwoPane is true, so its state
                            // survives navigating between different books' Detail screens.
                            Box(Modifier.width(LIBRARY_PANE_WIDTH).fillMaxSize()) {
                                LibraryScreen(
                                    state = libraryState.value,
                                    onOpenBook = openLibraryBook,
                                    onOpenReader = onOpenReader,
                                    onOpenSeries = openSeries,
                                    onOpenGroup = openGroup,
                                    onOpenSiteList = openSiteList,
                                    onOpenMagazine = openMagazine,
                                )
                            }
                            Spacer(Modifier.width(16.dp))
                        }
                        val eink = LocalEink.current
                        NavHost(
                        navController = nav,
                        startDestination = HomeRoute,
                        modifier = Modifier.weight(1f).fillMaxSize(),
                        // issue #613 — no cross-fade between screens under E-ink.
                        enterTransition = { if (eink) EnterTransition.None else fadeIn(animationSpec = tween(700)) },
                        exitTransition = { if (eink) ExitTransition.None else fadeOut(animationSpec = tween(700)) },
                    ) {
                        composable<HomeRoute> {
                            HomeScreen(
                                state = homeState.value,
                                onOpenBook = { serverId, bookId -> nav.navigate(BookDetailRoute(serverId, bookId)) },
                                onOpenReader = onOpenReader,
                                onOpenSection = { nav.navigate(HomeSectionRoute(it.name)) },
                                onOpenGroup = openGroup,
                                onOpenMagazine = openMagazineOf,
                                profileButton = profileButton?.takeUnless { buttonInRail }?.let { button -> { button(38.dp) } },
                                siteShelf = {
                                    MetronNewThisWeek(container, openBookDetail) {
                                        nav.navigate(SiteListRoute(SiteListRef.MT_PULL, "Pull list"))
                                    }
                                },
                            )
                        }
                        composable<HomeSectionRoute> { entry ->
                            val section = HomeSection.valueOf(entry.toRoute<HomeSectionRoute>().section)
                            BookGroupScreen(
                                container = container,
                                scope = LibraryScope.Home(section),
                                title = section.title,
                                subtitle = null,
                                onBack = { nav.popBackStack() },
                                onOpenBook = openLibraryBook,
                                onOpenReader = onOpenReader,
                                homeState = homeState.value,
                            )
                        }
                        composable<LibraryRoute> {
                            // issue #557 — only the main Library's controls get the tour's tips.
                            CompositionLocalProvider(LocalTourTargets provides tourTargets) {
                                LibraryScreen(
                                    state = libraryState.value,
                                    onOpenBook = openLibraryBook,
                                    onOpenReader = onOpenReader,
                                    onOpenSeries = openSeries,
                                    onOpenGroup = openGroup,
                                    onOpenSiteList = openSiteList,
                                    onOpenMagazine = openMagazine,
                                )
                            }
                        }
                        composable<GroupRoute> { entry ->
                            val route = entry.toRoute<GroupRoute>()
                            val kind = BookGroupKind.valueOf(route.kind)
                            val group = BookGroup(route.serverId, kind, route.id, route.name, serverName = route.serverName, coverUrl = route.coverUrl)
                            BookGroupScreen(
                                container = container,
                                onAllowHardcoverLists = { nav.navigate(HardcoverAllowListsRoute) },
                                onOpenHardcoverSettings = { nav.navigate(HardcoverRoute) },
                                onOpenHardcoverNotFound = { nav.navigate(HardcoverNotFoundRoute) },
                                scope = LibraryScope.Groups(route.name, listOf(group)),
                                title = route.name,
                                subtitle = listOfNotNull(kind.label(), route.serverName).joinToString(" · "),
                                onBack = { nav.popBackStack() },
                                onOpenBook = openLibraryBook,
                                onOpenReader = onOpenReader,
                                pinnable = group.takeIf { kind != BookGroupKind.SERIES },
                                onOpenSeriesReview = { nav.navigate(it.route()) },
                                onWriteSeriesReview = { nav.navigate(it.editRoute()) },
                            )
                        }
                        composable<SeriesRoute> { entry ->
                            val route = entry.toRoute<SeriesRoute>()
                            val scope = if (route.serverIds.isEmpty()) {
                                LibraryScope.SeriesNamed(route.name)
                            } else {
                                LibraryScope.Groups(
                                    route.name,
                                    route.serverIds.zip(route.ids) { serverId, id ->
                                        BookGroup(serverId, BookGroupKind.SERIES, id, route.name)
                                    },
                                )
                            }
                            BookGroupScreen(
                                container = container,
                                scope = scope,
                                title = route.name,
                                subtitle = "Series",
                                onBack = { nav.popBackStack() },
                                onOpenBook = openLibraryBook,
                                onOpenReader = onOpenReader,
                                onOpenSeriesReview = { nav.navigate(it.route()) },
                                onWriteSeriesReview = { nav.navigate(it.editRoute()) },
                            )
                        }
                        composable<MagazineRoute> { entry ->
                            val route = entry.toRoute<MagazineRoute>()
                            MagazineScreen(
                                container = container,
                                serverId = route.serverId,
                                magazineId = route.id,
                                name = route.name,
                                serverName = route.serverName,
                                onBack = { nav.popBackStack() },
                                onOpenYear = { year -> nav.navigate(MagazineYearRoute(route.serverId, route.id, route.name, year)) },
                            )
                        }
                        composable<MagazineYearRoute> { entry ->
                            val route = entry.toRoute<MagazineYearRoute>()
                            MagazineYearScreen(
                                container = container,
                                serverId = route.serverId,
                                magazineId = route.id,
                                name = route.name,
                                year = route.year,
                                onBack = { nav.popBackStack() },
                                onOpenBook = openBookDetail,
                            )
                        }
                        composable<ManageServersRoute> {
                            ServersScreen(
                                container = container,
                                onBack = { nav.popBackStack() },
                                onAddServer = { nav.navigate(AddServerRoute) },
                                onEditServer = { serverId -> nav.navigate(EditServerRoute(serverId)) },
                                onAddSyncServer = { nav.navigate(SyncServerRoute()) },
                                onEditSyncServer = { id -> nav.navigate(SyncServerRoute(id)) },
                                onOpenServer = { serverId -> nav.navigate(BooksRoute(serverId)) },
                            )
                        }
                        composable<SocialRoute> {
                            SocialScreen(
                                state = socialState.value,
                                onOpenEntry = openSocialEntry,
                                onOpenFriends = { nav.navigate(FriendsRoute) },
                                trending = trendingState.value,
                                onOpenTrending = { book ->
                                    val link = book.library
                                    val here = link?.bookId
                                    if (link != null && here != null) {
                                        nav.navigate(BookDetailRoute(link.serverId, here))
                                    } else {
                                        nav.navigate(TrendingBookRoute(book.id))
                                    }
                                },
                                onOpenManga = { book ->
                                    val link = book.library
                                    val here = link?.bookId
                                    if (link != null && here != null) {
                                        nav.navigate(BookDetailRoute(link.serverId, here))
                                    } else {
                                        nav.navigate(MalBookRoute(book.id, trendingState.value.ranking?.name))
                                    }
                                },
                            )
                        }
                        composable<MalBookRoute> { entry ->
                            val route = entry.toRoute<MalBookRoute>()
                            MalBookScreen(
                                repository = container.malTrending,
                                friends = { id -> container.aniListInfo.friendsOnMal(id) },
                                mangaId = route.id,
                                ranking = route.ranking?.let { name -> MalRankingType.entries.firstOrNull { it.name == name } },
                                onBack = { nav.popBackStack() },
                                onOpenBook = { link -> link.bookId?.let { nav.navigate(BookDetailRoute(link.serverId, it)) } },
                            )
                        }
                        composable<TrendingBookRoute> { entry ->
                            TrendingBookScreen(
                                repository = container.trending,
                                bookId = entry.toRoute<TrendingBookRoute>().id,
                                onBack = { nav.popBackStack() },
                                onOpenBook = { link -> link.bookId?.let { nav.navigate(BookDetailRoute(link.serverId, it)) } },
                            )
                        }
                        composable<FriendsRoute> {
                            FriendsScreen(repository = container.social, malAccount = container.malAccount, onBack = { nav.popBackStack() })
                        }
                        composable<FriendEntryRoute> { entry ->
                            val key = entry.toRoute<FriendEntryRoute>().key
                            val friend = remember(key) { container.social.entry(key) }
                            val here = friend?.library
                            val canReview by produceState(false, here) {
                                value = here != null && container.serverRepository.get(here.serverId)?.type?.let { type ->
                                    if (here.seriesId != null) type.hasSeriesReviews else type.hasReviews
                                } == true
                            }
                            FriendReviewScreen(
                                entry = friend,
                                others = remember(key) { friend?.let { container.social.othersAbout(it) }.orEmpty() },
                                onBack = { nav.popBackStack() },
                                onOpenBook = here?.let { link ->
                                    {
                                        val bookId = link.bookId
                                        val seriesId = link.seriesId
                                        when {
                                            bookId != null -> nav.navigate(BookDetailRoute(link.serverId, bookId))
                                            seriesId != null -> nav.navigate(SeriesRoute(link.seriesName ?: friend.title, listOf(link.serverId), listOf(seriesId)))
                                        }
                                    }
                                } ?: SocialRules.hardcoverBookId(friend?.bookKey)?.let { id ->
                                    // issue #596 — a Hardcover book you don't have opens its page in the app.
                                    { nav.navigate(TrendingBookRoute(id)) }
                                },
                                onWriteReview = if (!canReview || here == null) null else {
                                    {
                                        val bookId = here.bookId
                                        val seriesId = here.seriesId
                                        when {
                                            seriesId != null -> nav.navigate(
                                                SeriesReviewEditRoute(here.serverId, seriesId, here.seriesName ?: friend.title, friend.coverUrl),
                                            )
                                            bookId != null -> nav.navigate(ReviewEditRoute(here.serverId, bookId))
                                        }
                                    }
                                },
                                onOpenOther = openSocialEntry,
                            )
                        }
                        composable<StatsRoute> {
                            var sharingMonth by remember { mutableStateOf(false) }
                            StatsScreen(
                                state = statsState.value,
                                onOpenBook = openBookDetail,
                                onOpenAllSessions = { nav.navigate(AllSessionsRoute) },
                                onShareMonth = { sharingMonth = true },
                                goals = { HardcoverGoals(container) },
                                onOpenHistory = { nav.navigate(ReadingHistoryRoute()) },
                                onOpenRead = { read -> nav.navigate(HistoryReadRoute(read.serverId, read.id)) },
                                onOpenScored = { nav.navigate(ScoredReadsRoute) },
                                onArrange = { tab -> nav.navigate(StatsLayoutRoute(server = tab == StatsCardTab.SERVER)) },
                            )
                            if (sharingMonth) {
                                ShareSheet(
                                    container = container,
                                    load = { monthsShareSubject(statsState.value, container.sessionHistory) },
                                    onDismiss = { sharingMonth = false },
                                )
                            }
                            LaunchedEffect(Unit) { statsOpened = true }
                        }
                        composable<SettingsRoute> {
                            SettingsScreen(
                                container = container,
                                onManageServers = { nav.navigate(ManageServersRoute) },
                                onOpenProfiles = { nav.navigate(ProfilesRoute) },
                                onOpenAudiobookDefaults = { nav.navigate(AudiobookDefaultsRoute) },
                                onOpenBookDefaults = { nav.navigate(BookDefaultsRoute) },
                                onOpenFonts = { nav.navigate(FontsRoute) },
                                onOpenDictionary = { nav.navigate(DictionaryRoute) },
                                onOpenHomeLayout = { nav.navigate(HomeLayoutRoute) },
                                onOpenStatsLayout = { nav.navigate(StatsLayoutRoute()) },
                                onOpenSharing = { nav.navigate(SharingRoute) },
                                onOpenHardcover = { nav.navigate(ReadingSitesRoute) },
                                onShowWelcome = { welcomeAgain = true },
                                onOpenBackup = { nav.navigate(BackupRoute) },
                                onOpenReadwise = { nav.navigate(ReadwiseRoute) },
                                onReportProblem = if (onReportProblem != null) problemReport::start else null,
                                onRateApp = onRateApp,
                                onPickSaveFolder = onPickSaveFolder,
                            )
                        }
                        composable<AudiobookDefaultsRoute> {
                            AudiobookDefaultsScreen(
                                container = container,
                                onBack = { nav.popBackStack() },
                                onCustomizeWhatsNext = { nav.navigate(WhatsNextSetupRoute) },
                                onOpenPairs = { nav.navigate(PairedBooksRoute) },
                            )
                        }
                        composable<PairedBooksRoute> {
                            PairedBooksScreen(container = container, onBack = { nav.popBackStack() })
                        }
                        composable<BookDefaultsRoute> {
                            BookDefaultsScreen(
                                container = container,
                                onBack = { nav.popBackStack() },
                                onCustomizeWhatsNext = { nav.navigate(WhatsNextSetupRoute) },
                            )
                        }
                        composable<WhatsNextSetupRoute> {
                            WhatsNextSetupScreen(
                                container = container,
                                onBack = { nav.popBackStack() },
                                onMangaSource = { nav.navigate(MangaSourceRoute) },
                            )
                        }
                        composable<MangaSourceRoute> {
                            MangaSourceScreen(container = container, onBack = { nav.popBackStack() })
                        }
                        composable<EndOfBookRoute> { entry ->
                            val route = entry.toRoute<EndOfBookRoute>()
                            val state = remember(route.token) { endOfBook.get(route.token, route.serverId, route.bookId) }
                            val uriHandler = LocalUriHandler.current
                            EndOfBookScreen(
                                state = state,
                                onClose = {
                                    endOfBook.close(route.token)
                                    nav.popBackStack()
                                },
                                onShowDetails = {
                                    endOfBook.close(route.token)
                                    nav.popBackStack()
                                    nav.navigate(BookDetailRoute(route.serverId, route.bookId))
                                },
                                onConnectHardcover = { nav.navigate(HardcoverRoute) },
                                onOpenCawpile = { nav.navigate(CawpileRoute(route.serverId, route.bookId, fromEnd = true)) },
                                onOpenMagazine = openMagazineOf,
                                onCustomize = { nav.navigate(WhatsNextSetupRoute) },
                                onOpenBook = { link -> link.bookId?.let { nav.navigate(BookDetailRoute(link.serverId, it)) } },
                                onOpenHardcoverBook = { nav.navigate(TrendingBookRoute(it)) },
                                // issue #608 — a manga you don't have: MyAnimeList's page in the app when signed in, else the site.
                                onOpenMalBook = { malId, webUrl ->
                                    appScope.launch {
                                        if (container.malAccount.isConnected()) nav.navigate(MalBookRoute(malId))
                                        else webUrl?.let { runCatching { uriHandler.openUri(it) } }
                                    }
                                },
                                onRead = { link ->
                                    val id = link.bookId
                                    if (id != null) {
                                        appScope.launch {
                                            val detail = container.detailForReading(link.serverId, id).detail ?: return@launch
                                            container.openReader(detail, link.serverId, id, onOpenReader)
                                        }
                                    }
                                },
                            )
                        }
                        composable<SeriesBetweenRoute> { entry ->
                            val route = entry.toRoute<SeriesBetweenRoute>()
                            val stream = container.seriesStream
                            val state = remember(route.token) { stream.between(route.token, route.serverId, route.bookId) }
                            // issue #802 — the page passes CAWPILE's stars on itself, as the end of a book does.
                            SeriesBetweenScreen(state, onOpenCawpile = { nav.navigate(CawpileRoute(route.serverId, route.bookId, fromEnd = true)) }) { exit ->
                                stream.closeBetween(route.token)
                                if (nav.currentBackStackEntry?.id == entry.id) nav.popBackStack()
                                when (exit) {
                                    BetweenExit.EndOfBook -> container.bookFinished(route.serverId, route.bookId)
                                    BetweenExit.Stopped -> stream.releaseReview()
                                    is BetweenExit.Open -> appScope.launch {
                                        container.openReader(exit.detail, exit.serverId, exit.bookId, onOpenReader)
                                    }
                                }
                            }
                        }
                        composable<SeriesRunRoute> { entry ->
                            val route = entry.toRoute<SeriesRunRoute>()
                            val stream = container.seriesStream
                            val state = remember(route.token) { stream.runReview(route.token) }
                            if (state == null) {
                                LaunchedEffect(Unit) { nav.popBackStack() }
                            } else {
                                SeriesRunReviewScreen(state) {
                                    stream.closeRunReview(route.token)
                                    if (nav.currentBackStackEntry?.id == entry.id) nav.popBackStack()
                                }
                            }
                        }
                        composable<FontsRoute> {
                            FontsScreen(container = container, onBack = { nav.popBackStack() })
                        }
                        composable<DictionaryRoute> {
                            DictionarySettingsScreen(container.lookUp, onBack = { nav.popBackStack() }, onAdd = { nav.navigate(DictionaryAddRoute) })
                        }
                        composable<DictionaryAddRoute> {
                            DictionaryAddScreen(container.lookUp, onBack = { nav.popBackStack() })
                        }
                        composable<HomeLayoutRoute> {
                            HomeLayoutScreen(container = container, onBack = { nav.popBackStack() })
                        }
                        composable<StatsLayoutRoute> { entry ->
                            val route = entry.toRoute<StatsLayoutRoute>()
                            StatsLayoutScreen(
                                container = container,
                                initialTab = if (route.server) StatsCardTab.SERVER else StatsCardTab.ME,
                                onBack = { nav.popBackStack() },
                            )
                        }
                        composable<ReadingHistoryRoute> { entry ->
                            val route = entry.toRoute<ReadingHistoryRoute>()
                            ReadingHistoryScreen(
                                repository = container.readingHistory,
                                serverId = route.serverId.ifEmpty { null },
                                thisYear = statsState.value.todayDate.year,
                                onBack = { nav.popBackStack() },
                                onOpenReads = { serverId, period ->
                                    nav.navigate(HistoryReadsRoute(serverId, period.year ?: 0, period.quarter ?: 0))
                                },
                                onOpenBook = openBookDetail,
                            )
                        }
                        composable<HistoryReadsRoute> { entry ->
                            val route = entry.toRoute<HistoryReadsRoute>()
                            ReadsScreen(
                                repository = container.readingHistory,
                                serverId = route.serverId,
                                period = HistoryPeriod(route.year.takeIf { it > 0 }, route.quarter.takeIf { it > 0 && route.year > 0 }),
                                thisYear = statsState.value.todayDate.year,
                                onBack = { nav.popBackStack() },
                                onOpenRead = { read -> nav.navigate(HistoryReadRoute(read.serverId, read.id)) },
                            )
                        }
                        composable<ScoredReadsRoute> {
                            ScoredReadsScreen(
                                repository = container.readingHistory,
                                thisYear = statsState.value.todayDate.year,
                                onBack = { nav.popBackStack() },
                                onOpenRead = { read -> nav.navigate(HistoryReadRoute(read.serverId, read.id)) },
                            )
                        }
                        composable<HistoryReadRoute> { entry ->
                            val route = entry.toRoute<HistoryReadRoute>()
                            ReadPageScreen(
                                container = container,
                                repository = container.readingHistory,
                                serverId = route.serverId,
                                readId = route.readId,
                                thisYear = statsState.value.todayDate.year,
                                onBack = { nav.popBackStack() },
                                onOpenBook = openBookDetail,
                                onOpenHighlights = { serverId, bookId, title -> nav.navigate(HighlightsRoute(serverId, bookId, title)) },
                                onEditCawpile = { serverId, readId -> nav.navigate(ReadCawpileRoute(serverId, readId)) },
                            )
                        }
                        composable<ReadCawpileRoute> { entry ->
                            val route = entry.toRoute<ReadCawpileRoute>()
                            ReadCawpileScreen(
                                container = container,
                                repository = container.readingHistory,
                                serverId = route.serverId,
                                readId = route.readId,
                                onClose = { nav.popBackStack() },
                            )
                        }
                        composable<ReadwiseRoute> {
                            ReadwiseSettingsScreen(
                                container = container,
                                onBack = { nav.popBackStack() },
                                onChangeToken = { nav.navigate(ReadwiseConnectRoute(changing = true)) },
                            )
                        }
                        composable<ReadwiseConnectRoute> { entry ->
                            val route = entry.toRoute<ReadwiseConnectRoute>()
                            val book = if (route.serverId != null && route.bookId != null) {
                                ReadwiseBookRef(route.serverId, route.bookId, route.title.orEmpty())
                            } else {
                                null
                            }
                            ReadwiseConnectScreen(
                                container = container,
                                book = book,
                                changing = route.changing,
                                onBack = { nav.popBackStack() },
                                onDone = { nav.popBackStack() },
                            )
                        }
                        composable<ProfilesRoute> {
                            container.profiles?.let { profiles ->
                                ProfilesScreen(
                                    profiles = profiles,
                                    onAdd = { nav.navigate(NewProfileRoute) },
                                    onEdit = { nav.navigate(EditProfileRoute(it)) },
                                    onBack = { nav.popBackStack() },
                                )
                            }
                        }
                        composable<NewProfileRoute> {
                            container.profiles?.let { NewProfileScreen(it, onBack = { nav.popBackStack() }) }
                        }
                        composable<EditProfileRoute> { entry ->
                            container.profiles?.let {
                                EditProfileScreen(it, entry.toRoute<EditProfileRoute>().id, onBack = { nav.popBackStack() })
                            }
                        }
                        composable<SharingRoute> {
                            SharingSettingsScreen(container = container, onBack = { nav.popBackStack() })
                        }
                        composable<BackupRoute> {
                            BackupScreen(
                                container = container,
                                onBack = { nav.popBackStack() },
                                onRestored = { summary -> if (summary.needSignIn > 0) nav.navigate(ManageServersRoute) },
                                webDavForm = backupWebDavForm(container),
                            )
                        }
                        composable<HardcoverRoute> {
                            HardcoverSettingsScreen(
                                container = container,
                                onBack = { nav.popBackStack() },
                                onOpenNotFound = { nav.navigate(HardcoverNotFoundRoute) },
                            )
                        }
                        composable<HardcoverAllowListsRoute> {
                            HardcoverSettingsScreen(
                                container = container,
                                onBack = { nav.popBackStack() },
                                onOpenNotFound = { nav.navigate(HardcoverNotFoundRoute) },
                                signInAtOnce = true,
                            )
                        }
                        composable<HardcoverNotFoundRoute> {
                            HardcoverNotFoundScreen(container = container, onBack = { nav.popBackStack() })
                        }
                        composable<ReadingSitesRoute> {
                            ReadingSitesScreen(container = container, onBack = { nav.popBackStack() }) { screen ->
                                when (screen) {
                                    SiteScreen.HARDCOVER -> nav.navigate(HardcoverRoute)
                                    SiteScreen.MYANIMELIST -> nav.navigate(SiteSettingsRoute(ReadingSite.MYANIMELIST.name))
                                    SiteScreen.ANILIST -> nav.navigate(SiteSettingsRoute(ReadingSite.ANILIST.name))
                                    SiteScreen.COMIC_VINE -> nav.navigate(SiteSettingsRoute(ReadingSite.COMIC_VINE.name))
                                    SiteScreen.METRON -> nav.navigate(SiteSettingsRoute(ReadingSite.METRON.name))
                                }
                            }
                        }
                        composable<SiteSettingsRoute> { entry ->
                            val site = ReadingSite.valueOf(entry.toRoute<SiteSettingsRoute>().site)
                            val back = { nav.popBackStack(); Unit }
                            val notFound = { nav.navigate(SiteNotFoundRoute(site.name)) }
                            when (site) {
                                ReadingSite.MYANIMELIST -> MalSettingsScreen(container, back, notFound)
                                ReadingSite.COMIC_VINE -> ComicVineSettingsScreen(container, back, notFound)
                                ReadingSite.METRON -> MetronSettingsScreen(container, back, notFound)
                                ReadingSite.ANILIST -> AniListSettingsScreen(container, back, notFound)
                            }
                        }
                        composable<SiteNotFoundRoute> { entry ->
                            SiteNotFoundScreen(container, ReadingSite.valueOf(entry.toRoute<SiteNotFoundRoute>().site)) { nav.popBackStack() }
                        }
                        composable<SiteListRoute> { entry ->
                            val route = entry.toRoute<SiteListRoute>()
                            SiteListScreen(
                                container = container,
                                ref = SiteListRef(route.kind, route.name, route.id, route.sub),
                                onBack = { nav.popBackStack() },
                                onOpenBook = { serverId, bookId -> nav.navigate(BookDetailRoute(serverId, bookId)) },
                                onOpenHardcoverBook = { id -> nav.navigate(TrendingBookRoute(id)) },
                            )
                        }
                        composable<AddServerRoute> {
                            AddServerScreen(
                                container = container,
                                editingId = null,
                                onBack = { nav.popBackStack() },
                                onSaved = { nav.popBackStack() },
                            )
                        }
                        composable<EditServerRoute> { entry ->
                            val route = entry.toRoute<EditServerRoute>()
                            AddServerScreen(
                                container = container,
                                editingId = route.serverId,
                                onBack = { nav.popBackStack() },
                                onSaved = {
                                    // issue #776 — signed in again after a restore: off its Sign in list.
                                    appScope.launch { container.backupManager?.signedIn(route.serverId) }
                                    nav.popBackStack()
                                },
                                reauth = route.reauth,
                            )
                        }
                        composable<SyncServerRoute> { entry ->
                            AddSyncServerScreen(
                                container = container,
                                editingId = entry.toRoute<SyncServerRoute>().syncServerId,
                                onBack = { nav.popBackStack() },
                                onSaved = { nav.popBackStack() },
                            )
                        }
                        composable<BooksRoute> { entry ->
                            val route = entry.toRoute<BooksRoute>()
                            BooksScreen(
                                container = container,
                                serverId = route.serverId,
                                onBack = { nav.popBackStack() },
                                onOpenBook = { bookId -> nav.navigate(BookDetailRoute(route.serverId, bookId)) },
                                onOpenReader = onOpenReader,
                            )
                        }
                        composable<BookDetailRoute> { entry ->
                            val route = entry.toRoute<BookDetailRoute>()
                            BookDetailScreen(
                                container = container,
                                serverId = route.serverId,
                                bookId = route.bookId,
                                onBack = { nav.popBackStack() },
                                onOpenReader = onOpenReader,
                                onOpenSeries = openSeriesNamed,
                                onOpenBook = openBookDetail,
                                onOpenHighlights = { title -> nav.navigate(HighlightsRoute(route.serverId, route.bookId, title)) },
                                onOpenSessions = { title -> nav.navigate(BookSessionsRoute(route.serverId, route.bookId, title)) },
                                onOpenReview = { nav.navigate(ReviewRoute(route.serverId, route.bookId)) },
                                onWriteReview = { nav.navigate(ReviewEditRoute(route.serverId, route.bookId)) },
                                onOpenCawpile = { nav.navigate(CawpileRoute(route.serverId, route.bookId)) },
                                onOpenMagazine = openMagazineOf,
                                onOpenSeriesReview = { nav.navigate(it.route()) },
                                onWriteSeriesReview = { nav.navigate(it.editRoute()) },
                                onOpenArc = { id, name -> nav.navigate(SiteListRoute(SiteListRef.CV_ARC, name, id)) },
                            )
                        }
                        composable<ReviewRoute> { entry ->
                            val route = entry.toRoute<ReviewRoute>()
                            YourReviewScreen(
                                container = container,
                                target = ReviewTarget.Book(route.serverId, route.bookId),
                                onBack = { nav.popBackStack() },
                                onEdit = { nav.navigate(ReviewEditRoute(route.serverId, route.bookId)) },
                            )
                        }
                        composable<ReviewEditRoute> { entry ->
                            val route = entry.toRoute<ReviewEditRoute>()
                            ReviewEditorScreen(
                                container = container,
                                target = ReviewTarget.Book(route.serverId, route.bookId),
                                onClose = { nav.popBackStack() },
                                // A deleted review leaves nothing to show: back to book details.
                                onDeleted = { nav.popBackStack<BookDetailRoute>(inclusive = false) },
                                onOpenCawpile = { nav.navigate(CawpileRoute(route.serverId, route.bookId)) },
                            )
                        }
                        composable<CawpileRoute> { entry ->
                            val route = entry.toRoute<CawpileRoute>()
                            CawpileEditorScreen(
                                container = container,
                                serverId = route.serverId,
                                bookId = route.bookId,
                                fromEnd = route.fromEnd,
                                onClose = { nav.popBackStack() },
                            )
                        }
                        composable<SeriesReviewRoute> { entry ->
                            val route = entry.toRoute<SeriesReviewRoute>()
                            YourReviewScreen(
                                container = container,
                                target = route.target(),
                                onBack = { nav.popBackStack() },
                                onEdit = { nav.navigate(route.target().editRoute()) },
                            )
                        }
                        composable<SeriesReviewEditRoute> { entry ->
                            val route = entry.toRoute<SeriesReviewEditRoute>()
                            ReviewEditorScreen(
                                container = container,
                                target = route.target(),
                                onClose = { nav.popBackStack() },
                                // A deleted review leaves nothing to show: back to the series.
                                onDeleted = {
                                    if (!nav.popBackStack<SeriesReviewRoute>(inclusive = true)) nav.popBackStack()
                                },
                            )
                        }
                        composable<BookSessionsRoute> { entry ->
                            val route = entry.toRoute<BookSessionsRoute>()
                            BookSessionsScreen(
                                repository = container.sessionHistory,
                                serverId = route.serverId,
                                bookId = route.bookId,
                                bookTitle = route.title,
                                onBack = { nav.popBackStack() },
                            )
                        }
                        composable<AllSessionsRoute> {
                            AllSessionsScreen(
                                repository = container.sessionHistory,
                                onBack = { nav.popBackStack() },
                                onOpenBook = openBookDetail,
                            )
                        }
                        composable<HighlightsRoute> { entry ->
                            val route = entry.toRoute<HighlightsRoute>()
                            HighlightsScreen(
                                container = container,
                                serverId = route.serverId,
                                bookId = route.bookId,
                                bookTitle = route.title,
                                onBack = { nav.popBackStack() },
                                onOpenReader = onOpenReader,
                                onConnectReadwise = { nav.navigate(ReadwiseConnectRoute(route.serverId, route.bookId, route.title)) },
                            )
                        }
                    }
                    }
                    }
                    // issue #132 — floats over the content above rather than sitting in a
                    // Scaffold `bottomBar` slot that reserves its own layout space; each
                    // screen's own bottom-most content (e.g. Home's grid) adds its own
                    // clearance so the floating group never permanently covers it — see
                    // FloatingNavClearance's own doc comment.
                    Column(
                        Modifier.align(Alignment.BottomCenter).navigationBarsPadding()
                            // Beside the side column, not under it (issue #343).
                            .then(
                                when {
                                    sideColumn == null -> Modifier
                                    sideColumn.onRight -> Modifier.absolutePadding(right = sideColumn.width)
                                    else -> Modifier.absolutePadding(left = sideColumn.width)
                                },
                            )
                            // Inside navigationBarsPadding(): only the group itself, not the inset.
                            .onSizeChanged { floatingBarsHeight = with(density) { it.height.toDp() } },
                    ) {
                        nowPlaying?.let { playback ->
                            MiniPlayer(
                                playback = playback,
                                onOpen = container.onMiniPlayerReopen,
                                onPlayPause = container.onMiniPlayerPlayPause,
                                onDismiss = container.onMiniPlayerDismiss,
                            )
                        }
                        if (showBottomBar && sideColumn == null) {
                            FloatingPillNavBar(
                                destinations = TopLevelDestination.entries,
                                current = currentTopLevel,
                                icon = { it.icon },
                                label = { it.label },
                                onSelect = { nav.switchTopLevel(it) },
                            )
                        }
                    }
                    // issue #641 — the platform's notices, above the floating group too.
                    LaunchedEffect(messages) { messages.collect { appSnackbar.showSnackbar(it) } }
                    SnackbarHost(
                        appSnackbar,
                        Modifier.align(Alignment.BottomCenter).navigationBarsPadding()
                            .padding(bottom = floatingBarsHeight),
                    )
                    if (statusBand != null && currentTopLevel != null) {
                        // The same menu, centred across the band, level with the status icons.
                        FloatingPillNavBar(
                            destinations = TopLevelDestination.entries,
                            current = currentTopLevel,
                            icon = { it.icon },
                            label = { it.label },
                            onSelect = { nav.switchTopLevel(it) },
                            inSystemSpace = true,
                            iconPainter = { destination, selected ->
                                systemSymbol(if (selected) "${destination.symbol}.fill" else destination.symbol)
                            },
                            modifier = Modifier.align(Alignment.TopCenter).height(statusBand.height)
                                .padding(top = STATUS_BAND_ROW_OFFSET),
                        )
                    }
                    if (showBottomBar && sideColumn != null) {
                        // The menu upright, centred down the column, with the system's own symbols.
                        FloatingPillNavBar(
                            destinations = TopLevelDestination.entries,
                            current = currentTopLevel,
                            icon = { it.icon },
                            label = { it.label },
                            onSelect = { nav.switchTopLevel(it) },
                            vertical = true,
                            iconPainter = { destination, selected ->
                                systemSymbol(if (selected) "${destination.symbol}.fill" else destination.symbol)
                            },
                            modifier = Modifier.align(sideColumn.alignment).width(sideColumn.width),
                        )
                    }
                    // issue #568 — BookOrbit may sync to Hardcover itself: ask once per server.
                    BookOrbitQuestion(container)
                    // issue #506 — Year in Review covers the whole screen, nav and system bars too.
                    if (statsOpened) {
                        val stats = statsState.value
                        val story = stats.shownStory
                        if (story != null) {
                            YearStoryScreen(story = story, onClose = stats::closeStory)
                        }
                    }
                    // issue #557 — the welcome, the tour offer and the tour's tips, over everything.
                    val openingNow = opening
                    val addedProfile = container.profiles?.active?.isFirst == false
                    val prefs = tour
                    when {
                        // A moment, while the app works out whether this is a first open.
                        openingNow == null -> Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background))
                        openingNow == FirstOpen.WELCOME || welcomeAgain -> OnboardingScreen(
                            container = container,
                            onTourAnswer = { on -> appScope.launch { container.appPreferences.setTourOn(on) } },
                            onFinish = {
                                appScope.launch {
                                    // issue #937 — an added profile isn't asked about the tour, so it has none.
                                    if (addedProfile && !welcomeAgain) container.appPreferences.setTourOn(false)
                                    container.appPreferences.setWelcomeDone()
                                }
                                opening = FirstOpen.NONE
                                welcomeAgain = false
                                nav.switchTopLevel(TopLevelDestination.HOME)
                            },
                            onClose = if (welcomeAgain) ({ welcomeAgain = false }) else null,
                            serverOnly = addedProfile && !welcomeAgain,
                        )
                        openingNow == FirstOpen.TOUR_OFFER -> TourOfferScreen { on ->
                            appScope.launch {
                                container.appPreferences.setTourOn(on)
                                container.appPreferences.setWelcomeDone()
                            }
                            opening = FirstOpen.NONE
                        }
                        prefs == null -> Unit
                        currentDestination?.hasRoute(HomeRoute::class) == true && prefs.tipDue(TourStop.HOME) -> TourDialog(
                            title = "Your Home shelves",
                            items = homeTip,
                            foot = "Reorder or hide shelves in Settings, under Arrange Home.",
                            onGotIt = { appScope.launch { container.appPreferences.markTourSeen(TourStop.HOME.key) } },
                            onTurnOff = { appScope.launch { container.appPreferences.setTourOn(false) } },
                        )
                        currentDestination?.hasRoute(StatsRoute::class) == true && prefs.tipDue(TourStop.STATS) -> TourDialog(
                            title = "Two kinds of stats",
                            items = statsTip,
                            foot = "Stats come from every server you\u2019ve added and turned on.",
                            onGotIt = { appScope.launch { container.appPreferences.markTourSeen(TourStop.STATS.key) } },
                            onTurnOff = { appScope.launch { container.appPreferences.setTourOn(false) } },
                        )
                        currentDestination?.hasRoute(LibraryRoute::class) == true && prefs.tipDue(TourStop.LIBRARY) -> {
                            // The tips are for the controls showing once Library has laid out.
                            var tips by remember { mutableStateOf<List<LibraryTip>?>(null) }
                            LaunchedEffect(Unit) {
                                delay(600)
                                tips = libraryTips(tourTargets.bounds.keys)
                            }
                            tips?.takeIf { it.isNotEmpty() }?.let {
                                LibraryCoachMarks(tourTargets, it) {
                                    appScope.launch { container.appPreferences.markTourSeen(TourStop.LIBRARY.key) }
                                }
                            }
                        }
                    }
                    // issue #937 — "Who's reading?", from the profile button.
                    container.profiles?.takeIf { switchingProfile }?.let { profiles ->
                        ProfileSwitcher(profiles, onClose = { switchingProfile = false })
                    }
                }
            }
        }
        }
    }
}

private fun NavHostController.switchTopLevel(destination: TopLevelDestination) {
    navigate(destination.toRoute()) {
        popUpTo(graph.findStartDestination().id) { saveState = true }
        launchSingleTop = true
        restoreState = true
    }
}

private fun NavDestination?.isOnTopLevel(destination: TopLevelDestination): Boolean {
    val route = destination.toRoute()
    return this?.hierarchy?.any { it.hasRoute(route::class) } == true
}

/** Public — Phase 4 Stage G (issue #144): native `:app` calls this directly (thin wrapper via
 * `AndroidAppContainer`, same pattern as `feature/library/LibraryScreen.kt`) instead of its
 * own separate `feature/servers` implementation. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ServersScreen(
    container: AppContainer,
    onBack: () -> Unit,
    onAddServer: () -> Unit,
    onEditServer: (serverId: String) -> Unit,
    onOpenServer: (serverId: String) -> Unit,
    onAddSyncServer: () -> Unit = {},
    onEditSyncServer: (syncServerId: String) -> Unit = {},
) {
    // issue #507 — turned-off servers are listed too, so they can be turned on again.
    val servers by container.serverRepository.allServers.collectAsState(initial = null)
    // issue #542 — sync servers, in their own section.
    val syncs by container.syncServerRepository.syncServers.collectAsState(initial = emptyList())
    var pendingSyncDelete by remember { mutableStateOf<SyncServer?>(null) }
    val scope = rememberCoroutineScope()
    val serversState = remember { ServersState(container.serverRepository, scope, container.serverCheck) }
    var pendingDelete by remember { mutableStateOf<Server?>(null) }
    // issue #544 — Turn on's outcome.
    val snackbar = remember { SnackbarHostState() }

    Scaffold(
        // issue #641 — clear of the mini player.
        snackbarHost = { SnackbarHost(snackbar, Modifier.padding(bottom = LocalFloatingBarsHeight.current)) },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            Row(
                Modifier.padding(horizontal = 20.dp, vertical = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                BackPill(onBack)
                Spacer(Modifier.width(12.dp))
                Text("Servers", style = MaterialTheme.typography.headlineSmall)
            }
            val list = servers
            when {
                list == null -> Unit // first emission still pending
                list.isEmpty() -> EmptyServersState(Modifier.fillMaxSize(), onAddServer)
                else -> Column(
                    Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp),
                ) {
                    // issue #628 — after a restore: sign in to each server again.
                    RestoreNotice(container, list, snackbar, onSignIn = onEditServer)
                    ServersSectionLabel("Libraries")
                    if (list.size > 1) {
                    Text(
                        "Press and hold the handle to reorder. This order sets which library's " +
                            "books come first when browsing.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(bottom = 4.dp),
                    )
                }
                ReorderableServers(
                    servers = list,
                    accounts = serversState.accounts,
                    syncLine = { server ->
                        readingSyncLine(hasOwnProgressSync(server), syncs.firstOrNull { it.id == server.syncServerId }?.displayName)
                    },
                    onOpen = { onOpenServer(it.id) },
                    // Every server opens the same edit form (#90, #144), OPDS included (#540).
                    editLabel = { server -> serverEditLabel(server.authMode) },
                    onEdit = { onEditServer(it.id) },
                    onRemove = { pendingDelete = it },
                    testingId = serversState.testingId,
                    onToggle = { server ->
                        if (server.enabled) {
                            serversState.setEnabled(server.id, false)
                        } else {
                            // issue #544 — turned on only once it answers.
                            serversState.turnOn(server) { connected ->
                                scope.launch {
                                    snackbar.currentSnackbarData?.dismiss()
                                    if (connected) {
                                        snackbar.showSnackbar("${server.displayName} connected and turned on.")
                                    } else {
                                        val result = snackbar.showSnackbar(
                                            "${server.displayName} is still off. It couldn't connect.",
                                            actionLabel = "Edit",
                                            duration = SnackbarDuration.Long,
                                        )
                                        if (result == SnackbarResult.ActionPerformed) onEditServer(server.id)
                                    }
                                }
                            }
                        }
                    },
                    onReorder = serversState::reorder,
                )
                OutlinedButton(
                    onClick = onAddServer,
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                ) {
                    Icon(Icons.Filled.Add, contentDescription = null)
                    Text("  Add server")
                }
                SyncServersSection(
                    syncs = syncs,
                    libraries = list,
                    onAdd = onAddSyncServer,
                    onEdit = { onEditSyncServer(it.id) },
                    onRemove = { pendingSyncDelete = it },
                )
                Spacer(Modifier.height(24.dp))
                }
            }
        }
    }

    // issue #542 — a removed sync server leaves its libraries with none.
    pendingSyncDelete?.let { sync ->
        val users = servers.orEmpty().filter { it.syncServerId == sync.id }.map { it.displayName }
        AlertDialog(
            onDismissRequest = { pendingSyncDelete = null },
            title = { Text("Remove ${sync.displayName}?") },
            text = {
                Text(
                    (if (users.isEmpty()) "" else "${users.joinToString(", ")} will have no reading sync. ") +
                        "Nothing changes on the sync server itself.",
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    scope.launch { container.syncServerRepository.remove(sync.id) }
                    pendingSyncDelete = null
                }) { Text("Remove") }
            },
            dismissButton = { TextButton(onClick = { pendingSyncDelete = null }) { Text("Cancel") } },
        )
    }

    // A confirmation dialog, not a swipe gesture — issue #72 deliberately keeps this to a
    // tap + confirm so a stray touch (or an unfamiliar swipe direction on a round-cornered
    // list) can never silently drop a configured server.
    pendingDelete?.let { server ->
        AlertDialog(
            onDismissRequest = { pendingDelete = null },
            title = { Text("Remove ${server.displayName}?") },
            text = { Text("This only removes it from Dexxicon — nothing changes on the server itself.") },
            confirmButton = {
                TextButton(onClick = {
                    scope.launch { container.serverRepository.delete(server.id) }
                    pendingDelete = null
                }) { Text("Remove") }
            },
            dismissButton = {
                TextButton(onClick = { pendingDelete = null }) { Text("Cancel") }
            },
        )
    }
}

@Composable
private fun EmptyServersState(modifier: Modifier, onAddServer: () -> Unit) {
    Column(
        modifier = modifier.padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
    ) {
        Text("No servers yet", style = MaterialTheme.typography.headlineSmall)
        Text(
            "Add your BookOrbit, Grimmory, Komga, Kavita, Audiobookshelf, Calibre, Stump, Codex or Storyteller library, or a WebDAV folder, to start browsing and reading.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Button(onClick = onAddServer) { Text("Add a server") }
    }
}

/**
 * The Servers list with long-press drag-to-reorder (Phase 4 Stage E1, issue #136) — ported
 * from native's `feature/settings/SettingsScreen.kt`. The order shown here is the display
 * priority used everywhere servers are listed or their books merged. Previously
 * deliberately skipped in favor of plain up/down buttons (issue #92 — see [ServersState]'s
 * doc comment for why); with Stage D moving this screen out from under the Library tab, this
 * is the natural point to close that UX gap instead of leaving it permanent.
 */
@Composable
private fun ReorderableServers(
    servers: List<Server>,
    accounts: Map<String, String>,
    syncLine: (Server) -> String,
    onOpen: (Server) -> Unit,
    editLabel: (Server) -> String,
    onEdit: (Server) -> Unit,
    onRemove: (Server) -> Unit,
    onToggle: (Server) -> Unit,
    onReorder: (List<String>) -> Unit,
    testingId: String? = null,
) {
    // A local copy so the drag reflows instantly; re-synced from upstream when not dragging.
    var order by remember(servers) { mutableStateOf(servers) }
    var dragIndex by remember { mutableStateOf<Int?>(null) }
    var dragDelta by remember { mutableStateOf(0f) }
    val rowHeights = remember { mutableStateMapOf<String, Int>() }
    val canReorder = servers.size > 1

    Column(Modifier.fillMaxWidth()) {
        order.forEachIndexed { index, server ->
            val dragging = dragIndex == index
            Box(
                Modifier
                    .fillMaxWidth()
                    .onSizeChanged { rowHeights[server.id] = it.height }
                    .zIndex(if (dragging) 1f else 0f)
                    .offset { IntOffset(0, if (dragging) dragDelta.roundToInt() else 0) }
                    .then(if (dragging) Modifier.shadow(6.dp) else Modifier)
                    .background(
                        if (dragging) MaterialTheme.colorScheme.surfaceContainerHighest
                        else MaterialTheme.colorScheme.surface,
                    ),
            ) {
                ServerRow(
                    server = server,
                    account = accounts[server.id],
                    syncLine = syncLine(server),
                    editLabel = editLabel(server),
                    onOpen = { onOpen(server) },
                    onEdit = { onEdit(server) },
                    onRemove = { onRemove(server) },
                    onToggle = { onToggle(server) },
                    testing = server.id == testingId,
                    dragHandle = if (!canReorder) null else { modifier ->
                        Icon(
                            Icons.Filled.DragHandle,
                            contentDescription = "Drag to reorder",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = modifier.pointerInput(order.size) {
                                detectDragGesturesAfterLongPress(
                                    onDragStart = { dragIndex = index; dragDelta = 0f },
                                    onDragEnd = {
                                        if (dragIndex != null) onReorder(order.map { it.id })
                                        dragIndex = null
                                        dragDelta = 0f
                                    },
                                    onDragCancel = {
                                        order = servers
                                        dragIndex = null
                                        dragDelta = 0f
                                    },
                                    onDrag = { change, amount ->
                                        change.consume()
                                        val cur = dragIndex ?: return@detectDragGesturesAfterLongPress
                                        dragDelta += amount.y
                                        val h = rowHeights[order[cur].id] ?: return@detectDragGesturesAfterLongPress
                                        if (dragDelta > h / 2 && cur < order.lastIndex) {
                                            order = order.toMutableList().apply { add(cur + 1, removeAt(cur)) }
                                            dragIndex = cur + 1
                                            dragDelta -= h
                                        } else if (dragDelta < -h / 2 && cur > 0) {
                                            order = order.toMutableList().apply { add(cur - 1, removeAt(cur)) }
                                            dragIndex = cur - 1
                                            dragDelta += h
                                        }
                                    },
                                )
                            },
                        )
                    },
                )
            }
        }
    }
}

@Composable
private fun ServerRow(
    server: Server,
    account: String?,
    syncLine: String,
    editLabel: String,
    onOpen: () -> Unit,
    onEdit: () -> Unit,
    onRemove: () -> Unit,
    onToggle: () -> Unit,
    testing: Boolean = false,
    dragHandle: (@Composable (Modifier) -> Unit)? = null,
) {
    var menuOpen by remember { mutableStateOf(false) }
    // issue #507 — a turned-off server stays listed, dimmed, until it's turned on again.
    val dim = if (server.enabled) Modifier else Modifier.alpha(0.55f)
    ListItem(
        headlineContent = { Text(server.displayName, dim) },
        supportingContent = {
            Column {
                when {
                    // issue #544 — Turn on tests first.
                    testing -> Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(Modifier.size(12.dp), strokeWidth = 2.dp)
                        Text(
                            "  Turning on · testing the connection…",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                    !server.enabled -> Text(
                        "Turned off · not browsed or synced",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Text(server.baseUrl, dim, style = MaterialTheme.typography.bodySmall)
                // issue #92 — "me" endpoint reads back who the app is actually signed in
                // as; absent until that call resolves (or for a server type it doesn't
                // apply to).
                account?.let {
                    Text(
                        "Signed in as $it",
                        dim,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                // issue #542 — where its reading progress is shared.
                Text(
                    syncLine,
                    dim,
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = if (syncLine.endsWith(": none")) null else FontWeight.SemiBold,
                    color = if (syncLine.endsWith(": none")) MaterialTheme.colorScheme.onSurfaceVariant
                    else MaterialTheme.colorScheme.primary,
                )
                // issue #544 — why it's off, at full strength so it stays readable.
                val error = server.lastError
                if (!server.enabled && !testing && error != null) {
                    Row(Modifier.padding(top = 2.dp)) {
                        Icon(
                            Icons.Filled.ErrorOutline,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.error,
                            modifier = Modifier.size(16.dp).padding(top = 1.dp),
                        )
                        Text(
                            " " + testedErrorLine(error, server.lastTestedAt),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                }
            }
        },
        leadingContent = {
            if (dragHandle != null) dragHandle(Modifier) else Icon(Icons.Filled.Dns, contentDescription = null)
        },
        trailingContent = {
            IconButton(onClick = { menuOpen = true }) {
                Icon(Icons.Filled.MoreVert, contentDescription = "More")
                DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                    DropdownMenuItem(
                        text = { Text(editLabel) },
                        onClick = { menuOpen = false; onEdit() },
                    )
                    DropdownMenuItem(
                        text = { Text(if (server.enabled) "Turn off" else "Turn on") },
                        enabled = !testing,
                        onClick = { menuOpen = false; onToggle() },
                    )
                    DropdownMenuItem(
                        text = { Text("Remove") },
                        onClick = { menuOpen = false; onRemove() },
                    )
                }
            }
        },
        modifier = Modifier.fillMaxWidth().clickable(enabled = server.enabled, onClick = onOpen),
    )
}

/**
 * Public — see [ServersScreen]'s matching doc comment (issue #144). [reauth] is the shared-UI
 * equivalent of native's `AddEditServerRoute.reauth` — a caller landing here from a session-
 * expiry notification/banner passes `true` so the SSO handshake starts immediately instead of
 * waiting for a tap; see [AddServerState]'s doc comment for why the detection itself stays
 * native (Android-only notification/intent plumbing).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AddServerScreen(
    container: AppContainer,
    editingId: String?,
    onBack: () -> Unit,
    onSaved: () -> Unit,
    reauth: Boolean = false,
    /** issue #557 — the welcome's add step opens this form with the kind already picked. */
    initialKind: ServerKind? = null,
    /** issue #557 — Skip for now, in the welcome. */
    onSkip: (() -> Unit)? = null,
    saveLabel: String = "Save",
) {
    val scope = rememberCoroutineScope()
    val localNetwork = rememberLocalNetworkGate()
    // issue #867 — Apple's sign-in sheet on iPhone (passkeys, saved passwords); null on Android.
    val signInSheet = remember { systemSignInSheet() }
    val state = remember(editingId) {
        AddServerState(
            container.serverProber,
            container.serverRepository,
            container.oidcAuthenticator,
            container.opdsClient,
            scope,
            editingId = editingId,
            reauth = reauth,
            webDav = container.webDavSource,
            hasSystemSheet = signInSheet != null,
        ).also { state -> initialKind?.let(state::onKindChange) }
    }
    // issue #616 — a WebDAV server's Libraries and Reading progress sheets.
    var showLibraries by remember { mutableStateOf(false) }
    var showWebDavProgress by remember { mutableStateOf(false) }
    val isWebDav = state.kind == ServerKind.WEBDAV
    // issue #542 — Reading sync's picker, and Add sync server over the form (so its edits stay).
    var showSyncPicker by remember { mutableStateOf(false) }
    var showAddSync by remember { mutableStateOf(false) }
    val syncs by container.syncServerRepository.syncServers.collectAsState(initial = emptyList())
    var showPassword by remember { mutableStateOf(false) }

    // While the browser step is in progress, the SSO WebView replaces the form entirely —
    // once completeSso() moves ssoState past Ready (into Exchanging, on the way to Idle+saved
    // or Error), this falls through to the form below, which is fine: the exchange itself
    // needs no WebView, just a network round-trip.
    val sso = state.ssoState
    if (sso is SsoState.Ready) {
        SsoWebViewScreen(
            handshake = sso.handshake,
            pkce = sso.pkce,
            onCode = { code -> state.completeSso(sso.handshake, code, onSaved) },
            onError = state::onSsoError,
            onCancel = state::onSsoCancelled,
            note = sso.note,
        )
        return
    }
    // issue #867 — the system sheet shows over the form; the form waits underneath.
    if (sso is SsoState.Sheet && signInSheet != null) {
        LaunchedEffect(sso) {
            val scheme = sso.handshake.redirectUri.substringBefore("://")
            signInSheet.open(buildAuthorizeUrl(sso.handshake, sso.pkce), scheme) { redirect ->
                state.onSheetResult(sso.handshake, redirect, onSaved)
            }
        }
    }

    Scaffold { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            Row(
                Modifier.padding(horizontal = 20.dp, vertical = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                BackPill(onBack)
                Spacer(Modifier.width(12.dp))
                Text(
                    if (state.isEditing) "Edit server" else "Add server",
                    style = MaterialTheme.typography.headlineSmall,
                    modifier = Modifier.weight(1f),
                )
                if (onSkip != null) TextButton(onClick = onSkip) { Text("Skip for now", fontWeight = FontWeight.Bold) }
            }
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                // issue #291 — what kind of server: BookOrbit/Grimmory, a custom OPDS catalog,
                // or a built-in catalog (Project Gutenberg, Open Library) that connects directly.
                ServerKindDropdown(
                    selected = state.kind,
                    onSelect = state::onKindChange,
                    enabled = !state.isEditing,
                )

                // Display name above Server URL, and SSO moved below Test Connection (was
                // between Server URL and the Username/Password divider) — user-requested
                // reordering, purely cosmetic.
                OutlinedTextField(
                    value = state.displayName,
                    onValueChange = state::onDisplayNameChange,
                    label = { Text("Display name") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                val typesAddress = !state.kind.isOpds || state.kind == ServerKind.OPDS
                state.kind.blurb?.let { blurb ->
                    Text(blurb, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (typesAddress) OutlinedTextField(
                    value = state.baseUrl,
                    onValueChange = state::onBaseUrlChange,
                    label = {
                        Text(
                            when (state.kind) {
                                ServerKind.OPDS -> "Catalog URL"
                                ServerKind.WEBDAV -> "WebDAV address"
                                else -> "Server URL"
                            },
                        )
                    },
                    placeholder = {
                        Text(
                            when (state.kind) {
                                ServerKind.OPDS -> "example.com/opds"
                                ServerKind.WEBDAV -> "cloud.example.org/remote.php/dav/files/reader"
                                else -> "books.example.com"
                            },
                        )
                    },
                    // issue #267 — say what a scheme-less address does, so http:// vs
                    // https:// isn't a guess.
                    supportingText = {
                        Text(
                            if (isWebDav) "Enter the WebDAV address shown in your file server's settings."
                            else "Without http:// or https://, HTTPS is tried first, then HTTP.",
                        )
                    },
                    singleLine = true,
                    // issue #273 — iOS autocorrect turned "localhost" into "local host"; a URL
                    // keyboard with no autocorrect/capitalisation, same as the fields below.
                    keyboardOptions = KeyboardOptions(
                        capitalization = KeyboardCapitalization.None,
                        autoCorrectEnabled = false,
                        keyboardType = KeyboardType.Uri,
                    ),
                    modifier = Modifier.fillMaxWidth(),
                )

                if (typesAddress) HorizontalDivider()

                val credentialsOptional = if (state.kind == ServerKind.OPDS) " (optional)" else ""
                if (typesAddress) OutlinedTextField(
                    value = state.username,
                    onValueChange = state::onUsernameChange,
                    label = { Text("Username$credentialsOptional") },
                    singleLine = true,
                    // issue #177: without this, Compose Multiplatform's iOS text field fell back
                    // to the platform's default autocorrect/smart-punctuation behavior — a
                    // straight `'` silently became a curly `'` as you typed, so a username or
                    // password containing one no longer matched what the server had on file,
                    // even though the field visually looked identical to what was typed. Never
                    // an issue on Android, whose default IME doesn't silently substitute
                    // characters the same way.
                    keyboardOptions = KeyboardOptions(
                        capitalization = KeyboardCapitalization.None,
                        autoCorrectEnabled = false,
                    ),
                    modifier = Modifier.fillMaxWidth(),
                )
                if (typesAddress) OutlinedTextField(
                    value = state.password,
                    onValueChange = state::onPasswordChange,
                    label = { Text(if (state.isEditing) "Password (leave blank to keep current)" else "Password$credentialsOptional") },
                    singleLine = true,
                    visualTransformation = if (showPassword) VisualTransformation.None else PasswordVisualTransformation(),
                    // issue #616 — Nextcloud and ownCloud take an app password when two-step sign-in is on.
                    supportingText = if (isWebDav) {
                        { Text("If two-step verification is turned on for this account, use an app password.") }
                    } else {
                        null
                    },
                    keyboardOptions = KeyboardOptions(
                        capitalization = KeyboardCapitalization.None,
                        autoCorrectEnabled = false,
                        keyboardType = KeyboardType.Password,
                    ),
                    trailingIcon = {
                        IconButton(onClick = { showPassword = !showPassword }) {
                            Icon(
                                if (showPassword) Icons.Filled.VisibilityOff else Icons.Filled.Visibility,
                                contentDescription = if (showPassword) "Hide password" else "Show password",
                            )
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                )

                // issue #616 — the folders that become this server's libraries.
                if (isWebDav) LibrariesField(state.libraryPaths, enabled = state.canChooseLibraries) {
                    state.libraryPicker?.open(state.libraryPaths)
                    showLibraries = true
                }

                val testState = state.testState
                when (testState) {
                    TestState.Idle -> Unit
                    TestState.Testing -> CircularProgressIndicator(Modifier.padding(8.dp))
                    is TestState.Success -> Text(
                        testState.detail,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    is TestState.Failure -> Text(
                        testState.message,
                        color = MaterialTheme.colorScheme.error,
                    )
                }

                // issue #544 — off saves the server turned off, without a test.
                EnabledRow(
                    enabled = state.enabled,
                    note = enabledNote(state.enabled, state.needsTest),
                    onChange = state::onEnabledChange,
                )
                // issue #783 — a BookOrbit server's own "Rate with CAWPILE" setting.
                if (editingId != null && !reauth) CawpileServerSwitch(container, editingId)

                Button(
                    onClick = { localNetwork.run(state.baseUrl, state::localNetworkRefused, state::test) },
                    enabled = state.canTest,
                ) { Text("Test connection") }

                // issue #542 — where this library's reading progress is shared.
                if (isWebDav) {
                    // issue #616 — on the server, on this device, or KOReader sync.
                    WebDavProgressRow(
                        summary = webDavProgressSummary(state.progressFile, syncs.firstOrNull { it.id == state.syncServerId }),
                        onClick = { showWebDavProgress = true },
                    )
                } else {
                    ReadingSyncRow(
                        summary = readingSyncSummary(state.hasOwnSync, syncs.firstOrNull { it.id == state.syncServerId }),
                        onClick = { showSyncPicker = true },
                    )
                }

                // Phase 4 Stage G (issue #144) — always shown, matching native's form exactly:
                // SSO is one more optional action on the same form, not a different screen for
                // OIDC servers (see AddServerState's doc comment for what this replaced).
                if (state.kind.offersSso) when (sso) {
                    is SsoState.Discovering -> OutlinedButton(
                        onClick = {},
                        enabled = false,
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text("Looking for SSO…") }
                    // issue #867 — while Apple's sign-in sheet is up, or the sign-in is finishing.
                    is SsoState.Sheet, is SsoState.Exchanging -> OutlinedButton(
                        onClick = {},
                        enabled = false,
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text("Signing in…") }
                    else -> TextButton(
                        onClick = {
                            localNetwork.run(state.baseUrl, state::ssoLocalNetworkRefused, state::discoverSso)
                        },
                        enabled = state.baseUrl.isNotBlank(),
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text("Sign in with SSO") }
                }
                if (sso is SsoState.Error) {
                    Text(sso.message, color = MaterialTheme.colorScheme.error)
                }

                if (state.kind.offersSso) Row(verticalAlignment = Alignment.CenterVertically) {
                    HorizontalDivider(modifier = Modifier.weight(1f))
                    Text(
                        "  or  ",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    HorizontalDivider(modifier = Modifier.weight(1f))
                }

                Button(
                    onClick = { state.save(onSaved) },
                    enabled = state.canSave,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(if (state.saving) "Saving…" else saveLabel)
                }
                Spacer(Modifier.height(12.dp))
            }
        }
    }

    if (showSyncPicker) {
        ModalBottomSheet(scrimColor = einkSheetScrim(), dragHandle = EinkAwareSheetHandle, onDismissRequest = { showSyncPicker = false }) {
            ReadingSyncSheet(
                serverName = state.displayName.trim(),
                ownSync = state.hasOwnSync,
                syncs = syncs,
                selectedId = state.syncServerId,
                onSelect = state::onSyncServerChange,
                onAddSyncServer = { showSyncPicker = false; showAddSync = true },
                onDone = { showSyncPicker = false },
            )
        }
    }
    val picker = state.libraryPicker
    if (showLibraries && picker != null) {
        ModalBottomSheet(scrimColor = einkSheetScrim(), dragHandle = EinkAwareSheetHandle, onDismissRequest = { showLibraries = false }) {
            LibrariesSheet(
                picker = picker,
                hostLabel = state.baseUrl.substringAfter("://").substringBefore('/'),
                onDone = { paths ->
                    state.onLibrariesChosen(paths)
                    showLibraries = false
                },
            )
        }
    }
    if (showWebDavProgress) {
        ModalBottomSheet(scrimColor = einkSheetScrim(), dragHandle = EinkAwareSheetHandle, onDismissRequest = { showWebDavProgress = false }) {
            WebDavProgressSheet(
                file = state.progressFile,
                syncServerId = state.syncServerId,
                annotations = state.progressAnnotations,
                syncs = syncs,
                onChoice = state::onProgressChoice,
                onAnnotationsChange = state::onProgressAnnotationsChange,
                onAddSyncServer = { showWebDavProgress = false; showAddSync = true },
                onDone = { showWebDavProgress = false },
            )
        }
    }
    if (showAddSync) {
        Dialog(onDismissRequest = { showAddSync = false }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
            AddSyncServerScreen(
                container = container,
                editingId = null,
                onBack = { showAddSync = false },
                onSaved = { saved ->
                    if (isWebDav) state.onProgressChoice(false, saved.id) else state.onSyncServerChange(saved.id)
                    showAddSync = false
                },
            )
        }
    }
}

/** issue #291 — Add server's "Server type" menu. Locked while editing: a saved server keeps its
 *  kind (its id, progress and downloads belong to that server). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ServerKindDropdown(selected: ServerKind, onSelect: (ServerKind) -> Unit, enabled: Boolean) {
    var expanded by remember { mutableStateOf(false) }
    ExposedDropdownMenuBox(expanded = expanded && enabled, onExpandedChange = { if (enabled) expanded = it }) {
        OutlinedTextField(
            value = selected.label,
            onValueChange = {},
            readOnly = true,
            enabled = enabled,
            label = { Text("Server type") },
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = expanded) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth().menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable, enabled),
        )
        ExposedDropdownMenu(expanded = expanded && enabled, onDismissRequest = { expanded = false }) {
            ServerKind.entries.forEach { kind ->
                DropdownMenuItem(
                    text = {
                        // issue #616 — a second line where the label alone isn't enough.
                        val subtitle = kind.subtitle
                        if (subtitle == null) {
                            Text(kind.label)
                        } else {
                            Column {
                                Text(kind.label)
                                Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    },
                    // issue #616 — the newest type is marked NEW, as in the mockup.
                    trailingIcon = if (kind == ServerKind.WEBDAV) {
                        {
                            androidx.compose.material3.Surface(color = MaterialTheme.colorScheme.primaryContainer, shape = MaterialTheme.shapes.small) {
                                Text(
                                    "NEW",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                )
                            }
                        }
                    } else {
                        null
                    },
                    onClick = {
                        onSelect(kind)
                        expanded = false
                    },
                    contentPadding = ExposedDropdownMenuDefaults.ItemContentPadding,
                )
            }
        }
    }
}

/** Same summary rule as native's `AddEditServerScreen.koReaderSummary` (issue #144). */
/** issue #544 — Add/Edit server's Enabled switch, with what it means right now. */
@Composable
private fun EnabledRow(enabled: Boolean, note: String, onChange: (Boolean) -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .toggleable(value = enabled, role = Role.Switch, onValueChange = onChange)
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text("Enabled", style = MaterialTheme.typography.titleMedium)
            Text(note, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Spacer(Modifier.width(16.dp))
        Switch(checked = enabled, onCheckedChange = null)
    }
}

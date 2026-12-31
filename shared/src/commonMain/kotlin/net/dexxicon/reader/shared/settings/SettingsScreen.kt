package net.dexxicon.reader.shared.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.Icon
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.abs
import kotlin.math.round
import net.dexxicon.reader.core.datastore.AppTheme
import net.dexxicon.reader.core.datastore.TourPrefs
import net.dexxicon.reader.core.datastore.DEFAULT_SHARE_HASHTAGS
import net.dexxicon.reader.shared.share.normalizeHashtags
import net.dexxicon.reader.core.common.currentTimeMillis
import net.dexxicon.reader.core.data.backup.BackupLocation
import net.dexxicon.reader.shared.backup.BackupWording
import kotlinx.coroutines.launch
import net.dexxicon.reader.core.datastore.CoverTapAction
import net.dexxicon.reader.core.designsystem.component.ChoiceRow
import net.dexxicon.reader.core.designsystem.component.FormatLegend
import net.dexxicon.reader.core.designsystem.nav.FloatingNavClearance
import net.dexxicon.reader.core.model.BookSort
import net.dexxicon.reader.core.model.BookViewMode
import net.dexxicon.reader.shared.di.AppContainer
import net.dexxicon.reader.shared.reader.xray.XRayModelFiles
import net.dexxicon.reader.shared.reader.readalong.ai.AiReadAlongText
import net.dexxicon.reader.shared.reader.xray.XRayModelState
import net.dexxicon.reader.shared.reader.xray.XRayText
import net.dexxicon.reader.shared.home.relativeTime
import net.dexxicon.reader.shared.readwise.NewMark
import net.dexxicon.reader.shared.readwise.readwiseSettingsLine

private const val GB = 1024L * 1024 * 1024

/** Storage-limit presets. `null` = no limit. */
private val DOWNLOAD_LIMIT_OPTIONS: List<Pair<String, Long?>> = listOf(
    "1 GB" to 1 * GB,
    "5 GB" to 5 * GB,
    "10 GB" to 10 * GB,
    "20 GB" to 20 * GB,
    "50 GB" to 50 * GB,
    "None" to null,
)

private val CoverTapAction.label: String
    get() = when (this) {
        CoverTapAction.OPEN_DETAILS -> "Open book details"
        CoverTapAction.OPEN_BOOK -> "Open book"
    }

/** Kotlin/Native has no `String.format` — same portability trap
 * [net.dexxicon.reader.shared.catalog.BookDetailContent]'s `formatFileSize` hit (issue #126). */
private fun wholeNumber(value: Double): String = round(value).toLong().toString()

private fun oneDecimal(value: Double): String {
    val rounded = round(value * 10) / 10
    val whole = rounded.toLong()
    val frac = abs((rounded * 10).toLong() % 10)
    return "$whole.$frac"
}

private fun formatGigabytes(bytes: Long): String {
    val gb = bytes / GB.toDouble()
    return when {
        bytes < GB / 10 -> "${wholeNumber(bytes / (1024.0 * 1024))} MB"
        gb < 10 -> "${oneDecimal(gb)} GB"
        else -> "${wholeNumber(gb)} GB"
    }
}

/**
 * Phase 4 (issue #115) — `:shared`'s Settings screen. Stage E1 (issue #136) built out
 * everything whose data layer was already commonMain: real theme/book-layout/cover-tap
 * controls, Downloads, the format-badge legend, and About. Stage H (issue #145) filled in
 * the rest once its data layer went commonMain too: Book Defaults ([onOpenAudiobookDefaults]/
 * [onOpenBookDefaults] navigate to [AudiobookDefaultsScreen]/[BookDefaultsScreen]) and
 * Reading sync (pull-to-refresh here reconciles progress and re-verifies every KOReader
 * account, same as native's version) — see [SettingsState]'s doc comment for exactly what
 * backs each.
 *
 * [onReportProblem] opens an email to the developer with the device's details and a zip of the
 * app's log: an optional platform callback, passed through [App]'s own `onReportProblem` param.
 * Android's (`DexxiconApp.kt`, issue #262) zips this process's logcat (`DiagnosticsArchive`)
 * and opens the mail app with an Intent; iPhone and iPad's (`IosProblemReport.kt` with
 * `ProblemReportSheet.swift`, issue #874) zips this run's unified log (`OSLogStore`) and opens
 * Apple's mail sheet, or the share sheet where Mail isn't set up. Both write the same email
 * (`ProblemReport`), and [App] shows "Preparing the report…" until the sheet is up
 * (`ProblemReportRunner`). A platform that passes null simply has no row.
 *
 * **Servers**: Stage D (issue #133) relocated [net.dexxicon.reader.shared.servers]'s server
 * list here — [onManageServers] just navigates to it.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    container: AppContainer,
    onManageServers: () -> Unit,
    /** issue #937 — Settings › Profiles. */
    onOpenProfiles: () -> Unit,
    onOpenAudiobookDefaults: () -> Unit,
    onOpenBookDefaults: () -> Unit,
    /** PR #374 — BookOrbit font families for EPUB books. */
    onOpenFonts: () -> Unit,
    /** issue #619 — the EPUB reader's dictionary and translation. */
    onOpenDictionary: () -> Unit,
    onOpenHomeLayout: () -> Unit,
    /** issue #800 — Arrange Stats: the cards on Stats › Me and My Server. */
    onOpenStatsLayout: () -> Unit = {},
    /** issue #567 — Settings › Sharing: the hashtags added to every post. */
    onOpenSharing: () -> Unit = {},
    /** issue #568 — Settings › Hardcover. */
    onOpenHardcover: () -> Unit = {},
    /** issue #557 — Settings › Help › Show the welcome again. */
    onShowWelcome: () -> Unit = {},
    /** issue #628 — Settings › Backup. */
    onOpenBackup: () -> Unit = {},
    /** issue #796 — Settings › Export highlights › Readwise. */
    onOpenReadwise: () -> Unit = {},
    onReportProblem: (() -> Unit)? = null,
    /** issue #408 — opens this app's page in the device's store; null hides the row. */
    onRateApp: (() -> Unit)? = null,
    /** issue #259 — opens the platform's folder picker for "Save copies to"; null (iOS) hides
     *  the setting, same shape as [onReportProblem]. */
    onPickSaveFolder: (() -> Unit)? = null,
) {
    val scope = rememberCoroutineScope()
    val state = remember { SettingsState(container, scope) }
    val prefs by state.preferences.collectAsState()
    val usedBytes by state.downloadUsedBytes.collectAsState()
    val syncRows by state.syncRows.collectAsState()
    val syncServerRows by state.syncServerRows.collectAsState()
    val syncRefreshing by state.syncRefreshing.collectAsState()
    val tour by container.appPreferences.tour.collectAsState(initial = TourPrefs())
    val hashtags by container.appPreferences.shareHashtags.collectAsState(initial = DEFAULT_SHARE_HASHTAGS)
    val hardcoverProfile by container.hardcoverAccount.profile.collectAsState()
    val backupSettings by (container.backupManager?.settings ?: kotlinx.coroutines.flow.flowOf(null))
        .collectAsState(initial = null)

    Scaffold { padding ->
        PullToRefreshBox(
            isRefreshing = syncRefreshing,
            onRefresh = state::refreshAllSync,
            modifier = Modifier.fillMaxSize().padding(padding),
        ) {
        // issue #474 — no cards: the sections stand on the ground under big headings, the way
        // Home's shelves do, with a rule between them; two columns once there's room.
        val servers: @Composable (Boolean) -> Unit = { first ->
            SettingsSection("Servers", first) {
                NavRow(
                    title = "Manage servers",
                    subtitle = "Add, edit, remove, or reorder your servers.",
                    onClick = onManageServers,
                )
            }
        }
        // issue #937 — who shares this device.
        val profiles: @Composable (Boolean) -> Unit = { first ->
            container.profiles?.let { controller ->
                val list by controller.list.collectAsState()
                SettingsSection("Profiles", first, isNew = true) {
                    NavRow(
                        title = "Profiles",
                        subtitle = if (list.several) {
                            "Using ${controller.active.name}. ${list.profiles.size} on this device."
                        } else {
                            "Share this device: each profile has its own servers, downloads and settings."
                        },
                        onClick = onOpenProfiles,
                    )
                }
            }
        }
        val homeScreen: @Composable (Boolean) -> Unit = { first ->
            SettingsSection("Home Screen", first) {
                NavRow(
                    title = "Arrange Home",
                    subtitle = "Reorder or hide Continue reading, On Deck, Downloaded and the rest.",
                    onClick = onOpenHomeLayout,
                )
                NavRow(
                    title = "Arrange Stats",
                    subtitle = "Reorder or hide the cards on Stats › Me and My Server.",
                    onClick = onOpenStatsLayout,
                )
            }
        }
        val appearance: @Composable (Boolean) -> Unit = { first ->
            SettingsSection("Appearance", first) {
                SettingGroup(
                    "Theme",
                    // issue #613
                    if (prefs.theme == AppTheme.EINK) {
                        "E-ink shows black text on a white background throughout the app, without shadows, " +
                            "tints or animations. Books also open in the E-ink reading theme. E-ink is " +
                            "selected automatically on e-ink devices."
                    } else {
                        null
                    },
                ) {
                    ChoiceRow(
                        options = AppTheme.entries,
                        selected = prefs.theme,
                        label = { it.label },
                        onSelect = state::setTheme,
                    )
                }
                SettingGroup(
                    "Book layout",
                    "The default for the Library and a server's catalog. Each screen keeps " +
                        "its own grid/list toggle; changing this here resets them all.",
                ) {
                    ChoiceRow(
                        options = BookViewMode.entries,
                        selected = prefs.bookViewDefault,
                        label = { it.name.lowercase().replaceFirstChar { c -> c.uppercase() } },
                        onSelect = state::setBookViewDefault,
                    )
                }
                SettingGroup(
                    "Default sort",
                    "The order new lists start in for the Library and a server's catalog. Each " +
                        "screen keeps its own sort; changing this here resets them all.",
                ) {
                    ChoiceRow(
                        options = BookSort.entries,
                        selected = prefs.bookSortDefault,
                        label = { it.name.lowercase().replaceFirstChar { c -> c.uppercase() } },
                        onSelect = state::setBookSortDefault,
                    )
                }
                SettingGroup(
                    "Tapping a cover",
                    "In the catalog and Library — Home's Continue/On Deck shelves always jump " +
                        "straight into the reader either way.",
                ) {
                    ChoiceRow(
                        options = CoverTapAction.entries,
                        selected = prefs.coverTapAction,
                        label = { it.label },
                        onSelect = state::setCoverTapAction,
                    )
                }
            }
        }
        val bookDefaults: @Composable (Boolean) -> Unit = { first ->
            SettingsSection("Book Defaults", first) {
                SettingDescription("The look, page-turn feel and playback options each format opens with.")
                NavRow(
                    title = "Audiobooks",
                    subtitle = if (platformSupportsSkipSilence) "Default speed, skip silence" else "Default speed, skip lengths",
                    onClick = onOpenAudiobookDefaults,
                )
                NavRow(
                    title = "Books",
                    subtitle = "EPUB, comics and PDF — text size, background, page-turn swipe",
                    onClick = onOpenBookDefaults,
                )
                NavRow(
                    title = "Fonts",
                    subtitle = "Download BookOrbit font families for EPUB books",
                    onClick = onOpenFonts,
                )
                NavRow(
                    title = "Dictionary and translation",
                    subtitle = "Look up words while reading, and translate them",
                    onClick = onOpenDictionary,
                )
                // issue #811, part 3 — X-Ray's downloaded AI model, with its size and a Remove button.
                XRayModelRow(container.xrayModel)
                // issue #870 — Read Along (AI)'s listening model, the same way.
                XRayModelRow(container.readAlongAi.model, readAlong = true)
            }
        }
        val downloads: @Composable (Boolean) -> Unit = { first ->
            SettingsSection("Downloads", first) {
                SettingRow(
                    title = "Download over Wi-Fi only",
                    subtitle = "Queued downloads wait for an unmetered connection",
                ) {
                    Switch(checked = prefs.downloadsWifiOnly, onCheckedChange = state::setDownloadsWifiOnly)
                }
                // issue #616 — WebDAV books' details are read from inside the files: Wi-Fi only unless this is on.
                SettingRow(
                    title = "Read book details on mobile data",
                    subtitle = "For WebDAV servers. When this is off, titles, authors and covers are read only on Wi-Fi, " +
                        "and books show their file names until then.",
                ) {
                    Switch(checked = prefs.bookDetailsOnMobileData, onCheckedChange = state::setBookDetailsOnMobileData)
                }

                SettingGroup(
                    "Storage limit",
                    buildString {
                        append(formatGigabytes(usedBytes)).append(" used")
                        prefs.downloadLimitBytes?.let { append(" of ").append(formatGigabytes(it)) }
                        append(". A download that would go over is skipped.")
                    },
                ) {
                    ChoiceRow(
                        options = DOWNLOAD_LIMIT_OPTIONS,
                        selected = DOWNLOAD_LIMIT_OPTIONS.firstOrNull { it.second == prefs.downloadLimitBytes },
                        label = { it.first },
                        onSelect = { state.setDownloadLimit(it.second) },
                    )
                }

                if (onPickSaveFolder != null && state.canSaveCopies) {
                    SettingGroup(
                        "Save copies to",
                        "The download button beside “Make available offline” saves a copy of the " +
                            "book file here, to use outside the app. Offline books you read in the " +
                            "app stay in the app's own storage either way.",
                    ) {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                prefs.saveCopiesFolderName ?: "Downloads",
                                style = MaterialTheme.typography.bodyMedium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            if (prefs.saveCopiesFolderUri != null) {
                                TextButton(onClick = state::useDownloadsForCopies) { Text("Use Downloads") }
                            }
                            TextButton(onClick = onPickSaveFolder) { Text("Choose folder") }
                        }
                        SettingDescription(
                            "Android doesn't let apps pick the top level of internal storage, or the " +
                                "Download folder itself — choose or create a folder inside them instead " +
                                "(for Downloads itself, use “Use Downloads”).",
                        )
                    }
                }
            }
        }
        val readingSync: @Composable (Boolean) -> Unit = { first ->
            SettingsSection("Reading Sync", first) {
                SettingDescription(
                    "Reading & listening position syncs with BookOrbit, Grimmory, Komga, Kavita, Audiobookshelf, Calibre, Stump, Codex and " +
                        "Storyteller through their own library API (same as the web reader), and with WebDAV folders through a small file beside each book. Any library can also share it " +
                        "with KOReader through a sync server.",
                )
                // issue #534 — reading sessions, reported to BookOrbit and Grimmory.
                SettingRow(
                    title = "Send reading time",
                    subtitle = "Tell BookOrbit and Grimmory when and how long you read, so reading time, streaks and " +
                        "sessions show in Stats, on each book and on the server.",
                ) {
                    Switch(checked = prefs.sendReadingTime, onCheckedChange = state::setSendReadingTime)
                }
                if (syncRows.isEmpty()) {
                    Text(
                        "Add a server first.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                // issue #542 — set up under Servers now; this shows where each library syncs.
                syncRows.forEach { row -> NativeSyncRow(row) }
                syncServerRows.forEach { row -> SyncServerStatusRow(row) }
                if (syncRows.isNotEmpty()) {
                    SettingDescription("Add sync servers under Servers, and pick one on each library's Edit screen.")
                }
                if (prefs.sendReadingTime) {
                    SettingDescription(
                        "Sittings under 30 seconds aren't sent. Sessions read offline go out when the server is back.",
                    )
                }
            }
        }
        // issue #568 — the Hardcover integration has its own screen; issues #585–#587 put it
        // under Reading sites with MyAnimeList, Metron and Comic Vine; #603 adds AniList.
        val hardcover: @Composable (Boolean) -> Unit = { first ->
            SettingsSection("Reading sites", first) {
                NavRow(
                    title = "Reading sites",
                    subtitle = hardcoverProfile?.let { "Hardcover as @${it.username} · MyAnimeList, AniList, Metron, Comic Vine" }
                        ?: "Hardcover for books, MyAnimeList and AniList for manga, Metron and Comic Vine for comics.",
                    onClick = onOpenHardcover,
                )
            }
        }
        val coverBadges: @Composable (Boolean) -> Unit = { first ->
            SettingsSection("Cover Badges", first) {
                SettingRow(
                    title = "Show series number",
                    subtitle = "A book's place in its series (#3) on the cover's top-left corner, " +
                        "and next to the author in list view.",
                ) {
                    Switch(checked = prefs.showSeriesNumbers, onCheckedChange = state::setShowSeriesNumbers)
                }
                SettingRow(
                    title = "Show format badges",
                    subtitle = "The coloured tag on a cover's bottom-right corner shows its file type.",
                ) {
                    Switch(checked = prefs.showFormatBadges, onCheckedChange = state::setShowFormatBadges)
                }
                if (prefs.showFormatBadges) FormatLegend()
            }
        }
        // issue #567 — what every post gets added.
        val sharing: @Composable (Boolean) -> Unit = { first ->
            SettingsSection("Sharing", first) {
                val tags = normalizeHashtags(hashtags)
                NavRow(
                    title = "Hashtags",
                    subtitle = if (tags.isEmpty()) "None: posts go without hashtags." else "Added to every post: $tags",
                    onClick = onOpenSharing,
                )
            }
        }
        // issue #796 — highlights sent out of the app: Readwise, for now.
        val exportHighlights: @Composable (Boolean) -> Unit = { first ->
            SettingsSection("Export highlights", first, isNew = true) {
                NavRow(title = "Readwise", subtitle = readwiseSettingsLine(container), onClick = onOpenReadwise)
            }
        }
        // issue #628 — backups of the app's own data.
        val backup: @Composable (Boolean) -> Unit = { first ->
            val manager = container.backupManager
            val settings = backupSettings
            if (manager != null && settings != null) {
                SettingsSection("Backup", first) {
                    NavRow(
                        title = "Backup",
                        subtitle = BackupWording.settingsRow(
                            settings,
                            ios = BackupLocation.ICLOUD in manager.locations,
                            now = currentTimeMillis(),
                            deviceName = container.backupPlatform.deviceName,
                        ),
                        onClick = onOpenBackup,
                    )
                }
            }
        }
        // issue #557 — the tour's switch, and the welcome once more.
        val help: @Composable (Boolean) -> Unit = { first ->
            SettingsSection("Help", first) {
                SettingRow(
                    title = "Show the tour",
                    subtitle = "A short tip the first time you open Home, Library and Stats.",
                ) {
                    Switch(
                        checked = tour.tourOn,
                        onCheckedChange = { on -> scope.launch { container.appPreferences.setTourOn(on) } },
                    )
                }
                NavRow(
                    title = "Show the welcome again",
                    subtitle = "The first-open welcome, once more. Your servers stay as they are.",
                    onClick = onShowWelcome,
                )
            }
        }
        val feedback: @Composable (Boolean) -> Unit = { first ->
            if (onReportProblem != null || onRateApp != null) {
                SettingsSection("Feedback", first) {
                    if (onRateApp != null) {
                        NavRow(
                            title = "Rate Dexxicon Reader",
                            subtitle = "Opens its store page, where you can leave a rating or a review.",
                            onClick = onRateApp,
                        )
                    }
                    if (onReportProblem != null) {
                        NavRow(
                            title = "Report a problem",
                            subtitle = "Opens an email with your device details and a zip of the app's logs " +
                                "attached. Nothing is sent until you send it.",
                            onClick = onReportProblem,
                        )
                    }
                }
            }
        }
        val about: @Composable (Boolean) -> Unit = { first ->
            SettingsSection("About", first) {
                SettingRow(title = "Dexxicon Reader", subtitle = "Version ${state.versionName}") {}
                SettingRow(title = "Source code", subtitle = "github.com/dexxfm/dexxicon-reader") {}
                // issue #619 — the credit its licence asks for.
                SettingRow(
                    title = "English dictionary",
                    subtitle = "Open English WordNet, 2026 edition, by the Open English WordNet team (en-word.net), " +
                        "under the CC BY 4.0 licence. Based on Princeton WordNet.",
                ) {}
            }
        }

        BoxWithConstraints(Modifier.fillMaxSize()) {
            val wide = maxWidth >= TWO_COLUMNS
            Column(
                Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    // issue #132 — bottom clears the floating nav, which now overlays content
                    // instead of reserving space for it. issue #476 — 4dp at the top: the first
                    // heading's own line height then starts it about 8dp under the status bar, in
                    // line with Library's search and Stats' tabs.
                    .padding(
                        start = if (wide) 24.dp else 16.dp,
                        end = if (wide) 24.dp else 16.dp,
                        top = 4.dp,
                        bottom = FloatingNavClearance,
                    ),
            ) {
                // issue #450 — no "Settings" title: the menu pill already names the screen.
                if (wide) {
                    Row(horizontalArrangement = Arrangement.spacedBy(40.dp)) {
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(SECTION_GAP)) {
                            servers(true)
                            profiles(false)
                            homeScreen(false)
                            appearance(false)
                            readingSync(false)
                            hardcover(false)
                        }
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(SECTION_GAP)) {
                            bookDefaults(true)
                            downloads(false)
                            coverBadges(false)
                            sharing(false)
                            exportHighlights(false)
                            backup(false)
                            help(false)
                            feedback(false)
                            about(false)
                        }
                    }
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(SECTION_GAP)) {
                        servers(true)
                        profiles(false)
                        homeScreen(false)
                        appearance(false)
                        bookDefaults(false)
                        downloads(false)
                        readingSync(false)
                        hardcover(false)
                        coverBadges(false)
                        sharing(false)
                        exportHighlights(false)
                        backup(false)
                        help(false)
                        feedback(false)
                        about(false)
                    }
                }
            }
        }
        }
    }
}

@Composable
private fun NativeSyncRow(row: SyncServerRow) {
    // issue #285 — a plain row like the rest of the section, not a card nested in its card.
    Column(Modifier.fillMaxWidth()) {
        SettingTitle(row.name)
        SettingDescription(row.syncsWith)
        row.lastSyncedAt?.let { at -> SettingDescription("Last synced ${relativeTime(at)}") }
    }
}

/** issue #542 — a sync server's sign-in, checked on pull-to-refresh. */
@Composable
private fun SyncServerStatusRow(row: SyncAccountRow) {
    Column(Modifier.fillMaxWidth()) {
        SettingTitle(row.name)
        SettingDescription(
            when (row.verified) {
                null -> if (row.verifying) "Checking…" else "Sync server · ${row.host}"
                true -> "Sync server · ${row.host} · connected"
                false -> "Sync server · ${row.host} · sign-in failed"
            },
        )
        row.lastSyncedAt?.let { at -> SettingDescription("Last synced ${relativeTime(at)}") }
    }
}


/*
 * issue #285 — Settings' building blocks. Every row title, description and control group goes
 * through these, so they share one type scale and one spacing rule: the section spaces its
 * settings [SETTING_GAP] apart, and each setting keeps its own title, description and controls
 * tight together. (Before, a 10dp section gap stacked with a 16dp spacer per setting and the
 * pieces' own padding — uneven gaps — titles mixed bodyMedium/bodyLarge, and a row's text column
 * took the full width, pushing its switch or chevron past the card's edge.)
 */
private val SETTING_GAP = 16.dp

/** issue #474 — between one section and the rule above the next. */
private val SECTION_GAP = 24.dp

/** issue #474 — from this width the sections sit in two columns. */
private val TWO_COLUMNS = 720.dp

/**
 * issue #474 — a section's heading in Home's heavy type, big enough to read as the level above
 * its settings' titles, with a rule above it unless it's the [first] in its column.
 */
@Composable
private fun SettingsSection(title: String, first: Boolean, isNew: Boolean = false, content: @Composable () -> Unit) {
    Column(Modifier.fillMaxWidth()) {
        if (!first) {
            HorizontalDivider(Modifier.padding(bottom = 22.dp), color = MaterialTheme.colorScheme.outlineVariant)
        }
        Row(Modifier.padding(bottom = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(title, style = MaterialTheme.typography.titleLarge.copy(letterSpacing = (-0.4).sp))
            if (isNew) {
                Spacer(Modifier.width(10.dp))
                NewMark()
            }
        }
        Column(verticalArrangement = Arrangement.spacedBy(SETTING_GAP)) { content() }
    }
}

@Composable
internal fun SettingTitle(text: String) {
    Text(text, style = MaterialTheme.typography.titleMedium)
}

@Composable
internal fun SettingDescription(text: String, modifier: Modifier = Modifier) {
    Text(
        text,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = modifier,
    )
}

/** One labelled setting — title, optional description, then its controls. */
@Composable
private fun SettingGroup(title: String, description: String? = null, content: @Composable () -> Unit) {
    Column(Modifier.fillMaxWidth()) {
        SettingTitle(title)
        description?.let { SettingDescription(it, Modifier.padding(top = 2.dp)) }
        Column(Modifier.padding(top = 6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) { content() }
    }
}

/** A Settings row that navigates elsewhere — the Servers and Book Defaults entries. */
@Composable
private fun NavRow(title: String, subtitle: String, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            SettingTitle(title)
            SettingDescription(subtitle)
        }
        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null)
    }
}

@Composable
internal fun SettingRow(title: String, subtitle: String?, trailing: @Composable () -> Unit) {
    Row(
        Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // issue #285 — weight, so a long subtitle wraps instead of pushing the switch off-card.
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            SettingTitle(title)
            subtitle?.let { SettingDescription(it) }
        }
        trailing()
    }
}

/**
 * issue #811, part 3 — X-Ray's downloaded AI model: its size and Remove, once it's on the phone
 * (or partly downloaded). Hidden on a phone that never downloaded it. issue #870 — with
 * [readAlong], Read Along (AI)'s listening model, the same way.
 */
@Composable
private fun XRayModelRow(files: XRayModelFiles, readAlong: Boolean = false) {
    val scope = rememberCoroutineScope()
    LaunchedEffect(files) { files.refresh() }
    val state by files.state.collectAsState()
    val subtitle = when (val s = state) {
        // Waiting is the built-in AI's (#848), never the downloaded model's.
        XRayModelState.Absent, is XRayModelState.Waiting -> return
        is XRayModelState.Ready -> if (readAlong) AiReadAlongText.settingsLine(s.bytes) else XRayText.modelSettings(s.bytes)
        is XRayModelState.Downloading -> XRayText.modelDownloadingSettings((s.fraction * 100).toInt())
        is XRayModelState.Checking -> if (readAlong) AiReadAlongText.CHECKING else XRayText.CHECKING
        is XRayModelState.Failed -> XRayText.downloadStopped(s.problem, s.done, s.total)
    }
    SettingRow(title = if (readAlong) AiReadAlongText.SETTINGS_TITLE else XRayText.MODEL_NAME, subtitle = subtitle) {
        TextButton(onClick = { scope.launch { files.remove() } }) { Text(XRayText.REMOVE) }
    }
}

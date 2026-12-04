package net.dexxicon.reader.shared.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.Icon
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.abs
import kotlin.math.round
import net.dexxicon.reader.core.datastore.AppTheme
import net.dexxicon.reader.core.datastore.CoverTapAction
import net.dexxicon.reader.core.data.font.FontScope
import net.dexxicon.reader.core.designsystem.component.ChoiceRow
import net.dexxicon.reader.core.designsystem.component.FormatLegend
import net.dexxicon.reader.core.designsystem.nav.FloatingNavClearance
import net.dexxicon.reader.core.model.BookSort
import net.dexxicon.reader.core.model.BookViewMode
import net.dexxicon.reader.shared.di.AppContainer
import net.dexxicon.reader.shared.home.relativeTime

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
 * [onReportProblem] emails a zip of Android-only log files (`CrashReporter`/
 * `DiagnosticsArchive`); no iOS equivalent has ever been designed. It's an optional platform
 * callback — Android's thin wrapper (`DexxiconApp.kt`, wired through [App]'s own
 * `onReportProblem` param, issue #262) passes a real implementation reusing that existing
 * Intent+zip logic (the same shape [net.dexxicon.reader.shared.OnOpenReader] already uses for
 * a platform capability `:shared` doesn't implement itself); leaving it null (iOS, for now)
 * simply omits the section rather than showing a broken one.
 *
 * **Servers**: Stage D (issue #133) relocated [net.dexxicon.reader.shared.servers]'s server
 * list here — [onManageServers] just navigates to it.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    container: AppContainer,
    onManageServers: () -> Unit,
    onOpenAudiobookDefaults: () -> Unit,
    onOpenBookDefaults: () -> Unit,
    onOpenHomeLayout: () -> Unit,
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
    val syncRefreshing by state.syncRefreshing.collectAsState()
    val fontServers by state.fontServers.collectAsState()
    val downloadedFonts by state.downloadedFonts.collectAsState()
    val missingFonts by state.missingFonts.collectAsState()
    val fontsDamaged by state.fontsDamaged.collectAsState()
    val availableFonts by state.availableFonts.collectAsState()
    val fontSearchCompleted by state.fontSearchCompleted.collectAsState()
    val fontServerId by state.fontServerId.collectAsState()
    val fontBusy by state.fontBusy.collectAsState()
    val fontError by state.fontError.collectAsState()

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
        val fonts: @Composable (Boolean) -> Unit = { first ->
            SettingsSection("Fonts", first) {
                Text(
                    "Download font families from BookOrbit for use in EPUB books.",
                    style = MaterialTheme.typography.bodyMedium,
                )
                if (fontsDamaged) {
                    Text(
                        "Your downloaded fonts couldn't be read, so books open with their own fonts " +
                            "for now. Reset them, then download the ones you want again.",
                        color = MaterialTheme.colorScheme.error,
                    )
                    TextButton(enabled = !fontBusy, onClick = state::resetFonts) { Text("Reset downloaded fonts") }
                }
                if (fontServers.isEmpty()) {
                    Text("Add a BookOrbit server to download fonts.")
                } else {
                    val selectedId = fontServerId?.takeIf { id -> fontServers.any { it.id == id } }
                        ?: fontServers.first().id
                    if (fontServers.size > 1) {
                        ChoiceRow(
                            options = fontServers.map { it.id },
                            selected = selectedId,
                            label = { id -> fontServers.first { it.id == id }.displayName },
                            onSelect = state::selectFontServer,
                            enabled = { !fontBusy },
                        )
                    }
                    TextButton(enabled = !fontBusy && !fontsDamaged, onClick = { state.discoverFonts(selectedId) }) {
                        Text("Find server fonts")
                    }
                    if (fontSearchCompleted && availableFonts.isEmpty() && fontError == null) {
                        Text("No font families found on this server.")
                    }
                    availableFonts.forEach { family ->
                        val downloaded = downloadedFonts.any {
                            it.serverId == family.serverId && it.scope == family.scope && it.name == family.name
                        }
                        SettingRow(
                            title = family.name,
                            subtitle = if (family.scope == FontScope.SERVER) "Server collection" else "Personal collection",
                        ) {
                            TextButton(enabled = !fontBusy && !fontsDamaged && !downloaded, onClick = { state.downloadFont(family) }) {
                                Text(if (downloaded) "Downloaded" else "Download")
                            }
                        }
                    }
                }
                if (downloadedFonts.isNotEmpty()) {
                    Text("Downloaded fonts", style = MaterialTheme.typography.titleSmall)
                    downloadedFonts.sortedBy { it.name.lowercase() }.forEach { family ->
                        SettingRow(
                            title = family.name,
                            subtitle = if (family.id in missingFonts) {
                                "Files missing — remove and download again"
                            } else {
                                "${family.serverName} · ${if (family.scope == FontScope.SERVER) "Server" else "Personal"}"
                            },
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Switch(
                                    checked = family.enabled && family.id !in missingFonts,
                                    enabled = !fontBusy && family.id !in missingFonts,
                                    onCheckedChange = { state.enableFont(family.id, it) },
                                    modifier = Modifier.semantics { contentDescription = "Enable ${family.name}" },
                                )
                                TextButton(enabled = !fontBusy, onClick = { state.removeFont(family.id) }) {
                                    Text("Remove")
                                }
                            }
                        }
                    }
                }
                if (fontBusy) CircularProgressIndicator(Modifier.size(24.dp))
                fontError?.let { error ->
                    Text(error, color = MaterialTheme.colorScheme.error)
                    TextButton(
                        enabled = !fontBusy,
                        onClick = { if (fontSearchCompleted) state.discoverFonts(fontServerId ?: return@TextButton) else state.reloadFontLibrary() },
                    ) { Text("Try again") }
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
            }
        }
        val appearance: @Composable (Boolean) -> Unit = { first ->
            SettingsSection("Appearance", first) {
                SettingGroup("Theme") {
                    ChoiceRow(
                        options = AppTheme.entries,
                        selected = prefs.theme,
                        label = { it.name.lowercase().replaceFirstChar { c -> c.uppercase() } },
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
                    "Reading & listening position syncs with BookOrbit, Grimmory, Komga, Kavita, Audiobookshelf and Calibre " +
                        "through their own library API (same as the web reader). A custom OPDS catalog can sync with " +
                        "KOReader through a KOReader sync account.",
                )
                if (syncRows.isEmpty()) {
                    Text(
                        "Add a server first.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                syncRows.forEach { row ->
                    if (row.usesNative) {
                        NativeSyncRow(row)
                    } else if (!row.offersKoSync) {
                        // issue #318 — Gutenberg / Open Library: no KOReader server to sync with.
                        KoSyncStatusRow(row)
                    } else {
                        KoSyncServerCard(
                            row = row,
                            onSave = { url, user, pass -> state.saveSync(row.serverId, url, user, pass) },
                            onVerify = { state.verifySync(row.serverId) },
                        )
                    }
                }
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
                            homeScreen(false)
                            appearance(false)
                            readingSync(false)
                        }
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(SECTION_GAP)) {
                            bookDefaults(true)
                            fonts(false)
                            downloads(false)
                            coverBadges(false)
                            feedback(false)
                            about(false)
                        }
                    }
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(SECTION_GAP)) {
                        servers(true)
                        homeScreen(false)
                        appearance(false)
                        bookDefaults(false)
                        fonts(false)
                        downloads(false)
                        readingSync(false)
                        coverBadges(false)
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
        SettingDescription("Syncs with the library")
        row.lastSyncedAt?.let { at -> SettingDescription("Last synced ${relativeTime(at)}") }
    }
}

/** issue #318 — a built-in catalog's sync status: it has no KOReader server to set up. */
@Composable
private fun KoSyncStatusRow(row: SyncServerRow) {
    Column(Modifier.fillMaxWidth()) {
        SettingTitle(row.name)
        SettingDescription(if (row.configured) "Syncs with KOReader" else "Reading position stays on this device")
    }
}

@Composable
private fun KoSyncServerCard(
    row: SyncServerRow,
    onSave: (customUrl: String, user: String, pass: String) -> Unit,
    onVerify: () -> Unit,
) {
    var user by remember(row.serverId) { mutableStateOf(row.koSyncUsername) }
    var pass by remember(row.serverId) { mutableStateOf("") }
    var customUrl by remember(row.serverId) { mutableStateOf(row.customUrl) }
    var useCustom by remember(row.serverId) { mutableStateOf(row.customUrl.isNotBlank()) }
    var expanded by remember(row.serverId) { mutableStateOf(false) }

    // issue #474 — outlined, not filled: the sections around it stand on the ground.
    OutlinedCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(row.name, style = MaterialTheme.typography.bodyLarge)
                    val status = when {
                        row.verifying -> "Checking…"
                        row.verified == true -> "(koreader) · connected"
                        row.verified == false -> "(koreader) · sign-in failed"
                        row.configured -> "(koreader) · configured"
                        else -> "Not set up"
                    }
                    Text(
                        status,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (row.verified == false) {
                            MaterialTheme.colorScheme.error
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                    )
                    row.lastSyncedAt?.let { at ->
                        Text(
                            "Last synced ${relativeTime(at)}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                if (row.verifying) {
                    CircularProgressIndicator(Modifier.size(18.dp))
                }
                TextButton(onClick = { expanded = !expanded }) {
                    Text(if (expanded) "Close" else "Edit")
                }
            }
            if (expanded) {
                Text(
                    "Sync endpoint",
                    style = MaterialTheme.typography.labelMedium,
                    modifier = Modifier.padding(top = 12.dp),
                )
                ChoiceRow(
                    options = listOf(false, true),
                    selected = useCustom,
                    label = { if (it) "Custom" else "Assumed" },
                    onSelect = { useCustom = it },
                    modifier = Modifier.padding(top = 4.dp),
                )
                if (!useCustom) {
                    Text(
                        row.assumedUrl,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 6.dp),
                    )
                } else {
                    OutlinedTextField(
                        value = customUrl,
                        onValueChange = { customUrl = it },
                        label = { Text("Custom sync URL") },
                        placeholder = { Text(row.assumedUrl) },
                        singleLine = true,
                        // issue #273 — no iOS autocorrect/auto-capitalisation on a URL or credentials.
                        keyboardOptions = KeyboardOptions(
                            capitalization = KeyboardCapitalization.None,
                            autoCorrectEnabled = false,
                            keyboardType = KeyboardType.Uri,
                        ),
                        modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                    )
                }
                OutlinedTextField(
                    value = user,
                    onValueChange = { user = it },
                    label = { Text("Sync username") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(
                        capitalization = KeyboardCapitalization.None,
                        autoCorrectEnabled = false,
                    ),
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                )
                OutlinedTextField(
                    value = pass,
                    onValueChange = { pass = it },
                    label = { Text(if (row.configured) "Sync password (leave blank to keep)" else "Sync password") },
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(
                        capitalization = KeyboardCapitalization.None,
                        autoCorrectEnabled = false,
                        keyboardType = KeyboardType.Password,
                    ),
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                )
                Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.End) {
                    TextButton(onClick = onVerify, enabled = row.configured) { Text("Verify") }
                    TextButton(onClick = {
                        onSave(if (useCustom) customUrl else "", user, pass)
                        expanded = false
                    }) { Text("Save") }
                }
            }
        }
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
private fun SettingsSection(title: String, first: Boolean, content: @Composable () -> Unit) {
    Column(Modifier.fillMaxWidth()) {
        if (!first) {
            HorizontalDivider(Modifier.padding(bottom = 22.dp), color = MaterialTheme.colorScheme.outlineVariant)
        }
        Text(
            title,
            style = MaterialTheme.typography.titleLarge.copy(letterSpacing = (-0.4).sp),
            modifier = Modifier.padding(bottom = 12.dp),
        )
        Column(verticalArrangement = Arrangement.spacedBy(SETTING_GAP)) { content() }
    }
}

@Composable
private fun SettingTitle(text: String) {
    Text(text, style = MaterialTheme.typography.titleMedium)
}

@Composable
private fun SettingDescription(text: String, modifier: Modifier = Modifier) {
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

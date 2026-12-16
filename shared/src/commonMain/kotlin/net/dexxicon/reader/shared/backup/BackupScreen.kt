package net.dexxicon.reader.shared.backup

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import net.dexxicon.reader.core.designsystem.nav.LocalFloatingBarsHeight
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import net.dexxicon.reader.core.common.currentTimeMillis
import net.dexxicon.reader.core.data.backup.BackupErrors
import net.dexxicon.reader.core.data.backup.BackupFrequency
import net.dexxicon.reader.core.data.backup.BackupLocation
import net.dexxicon.reader.core.data.backup.BackupManager
import net.dexxicon.reader.core.data.backup.BackupPart
import net.dexxicon.reader.core.data.backup.BackupProblem
import net.dexxicon.reader.core.data.backup.BackupRetention
import net.dexxicon.reader.core.data.backup.BackupText
import net.dexxicon.reader.core.data.backup.RemoteBackup
import net.dexxicon.reader.core.data.backup.RestoreMode
import net.dexxicon.reader.core.data.backup.RestoreSummary
import net.dexxicon.reader.core.datastore.BackupSettings
import net.dexxicon.reader.core.serverapi.backup.CloudAccessDeniedException
import net.dexxicon.reader.core.serverapi.backup.CloudRedirect
import net.dexxicon.reader.core.serverapi.backup.OneDriveOAuth
import net.dexxicon.reader.core.serverapi.backup.readCloudRedirect
import net.dexxicon.reader.shared.di.AppContainer
import net.dexxicon.reader.shared.settings.DefaultsScaffold
import net.dexxicon.reader.shared.sso.Pkce
import net.dexxicon.reader.shared.sso.SsoWebView

/** A sign-in in the app's own web view (OneDrive), from its start to the token swap. */
private data class WebSignIn(val url: String, val state: String, val verifier: String)

/**
 * issue #628 — Settings › Backup, drawn from the owner's mockups (theme canvas, page backup628):
 *  - no place yet (or changing it): "Backup location", the places this platform offers;
 *  - then: where it goes, what's included, Automatic backup and Backups to keep (one sheet),
 *    the last backup, Back up now and Restore (a sheet: which backup, Merge or Replace).
 *
 * [restoreFirst] is the new-install path from "Add your first server": once a place is picked the
 * restore sheet opens by itself, and [onRestored] moves on when it's done.
 */
@Composable
fun BackupScreen(
    container: AppContainer,
    onBack: () -> Unit,
    restoreFirst: Boolean = false,
    onRestored: (RestoreSummary) -> Unit = {},
    /** issue #616 — the WebDAV folder form, when WebDAV backups are offered. */
    webDavForm: (@Composable (onDone: () -> Unit, onCancel: () -> Unit) -> Unit)? = null,
) {
    val manager = container.backupManager
    if (manager == null) {
        DefaultsScaffold("Backup", onBack) { Text("Backups aren't available here.") }
        return
    }
    val settings by manager.settings.collectAsState(initial = null)
    val s = settings ?: return
    var choosing by remember { mutableStateOf(false) }
    var webSignIn by remember { mutableStateOf<WebSignIn?>(null) }
    var webDavOpen by remember { mutableStateOf(false) }
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    fun say(text: String) = scope.launch { snackbar.showSnackbar(text) }
    // issue #756 — Google came back without the Drive box ticked: said on the place list.
    var refused by remember { mutableStateOf<BackupLocation?>(null) }

    // issue #756 — a new place (or the same one signed in to again) is backed up to at once;
    // the backups in the earlier place stay where they are.
    LaunchedEffect(manager) {
        manager.placeChange.collect { change ->
            if (change == null) return@collect
            val done = manager.backUpAfterChange() ?: return@collect
            val text = done.result.fold(
                onSuccess = { BackupWording.placeChanged(done.change) },
                onFailure = { BackupErrors.describe(it) },
            )
            snackbar.showSnackbar(text, actionLabel = "OK", withDismissAction = true, duration = SnackbarDuration.Long)
        }
    }

    val sign = webSignIn
    if (sign != null) {
        OneDriveSignInScreen(container, manager, sign, onDone = { error ->
            webSignIn = null
            if (error == null) choosing = false else say(error)
        })
        return
    }
    if (webDavOpen && webDavForm != null) {
        webDavForm({ webDavOpen = false; choosing = false }, { webDavOpen = false })
        return
    }

    val google = rememberGoogleDriveSignIn(container, manager)
    val ios = BackupLocation.ICLOUD in manager.locations

    fun connect(location: BackupLocation) {
        refused = null
        when (location) {
            BackupLocation.GOOGLE_DRIVE -> google.start { result ->
                result.onSuccess { choosing = false }.onFailure {
                    if (it is CloudAccessDeniedException) {
                        // The place stays as it was; the card on the place list says why.
                        refused = BackupLocation.GOOGLE_DRIVE
                        choosing = true
                    } else {
                        say(it.message ?: "Google sign-in didn't work.")
                    }
                }
            }
            BackupLocation.ONEDRIVE -> {
                val pkce = Pkce.generate()
                val state = Pkce.generate().nonce
                runCatching { OneDriveOAuth.authorizeUrl(state, pkce.challenge) }
                    .onSuccess { webSignIn = WebSignIn(it, state, pkce.verifier) }
                    .onFailure { say("OneDrive: ${BackupWording.NOT_SET_UP}") }
            }
            BackupLocation.ICLOUD -> scope.launch {
                runCatching { manager.useICloud() }
                    .onSuccess { choosing = false }
                    .onFailure { say(BackupErrors.describe(it)) }
            }
            BackupLocation.WEBDAV -> if (webDavForm != null) webDavOpen = true else say("WebDAV: ${BackupWording.NOT_SET_UP}")
        }
    }

    Box(Modifier.fillMaxSize()) {
        DefaultsScaffold("Backup", onBack = { if (choosing) choosing = false else onBack() }) {
            if (s.location == null || choosing) {
                WhereView(manager, s, ios, container.backupPlatform.deviceName, refused, onContinue = ::connect, onStop = {
                    scope.launch { manager.disconnect(); choosing = false }
                })
            } else {
                MainView(
                    container = container,
                    manager = manager,
                    settings = s,
                    restoreFirst = restoreFirst,
                    onChange = { choosing = true },
                    onSignInAgain = ::connect,
                    say = { say(it) },
                    onRestored = onRestored,
                )
            }
        }
        // issue #641 — clear of the mini player.
        SnackbarHost(
            snackbar,
            Modifier.align(Alignment.BottomCenter).padding(bottom = LocalFloatingBarsHeight.current).padding(16.dp),
        )
    }
}

private fun tileColors(location: BackupLocation, primaryContainer: Color, onPrimaryContainer: Color): Pair<Color, Color> =
    when (location) {
        BackupLocation.GOOGLE_DRIVE -> Color(0xFF1E5AA8) to Color(0xFFE3EEFF)
        BackupLocation.ONEDRIVE -> Color(0xFF0F6CBD) to Color(0xFFE5F2FF)
        BackupLocation.ICLOUD -> Color(0xFF3478C6) to Color(0xFFEAF3FF)
        BackupLocation.WEBDAV -> primaryContainer to onPrimaryContainer
    }

private fun icon(location: BackupLocation): ImageVector = if (location == BackupLocation.WEBDAV) Icons.Filled.Folder else Icons.Filled.Cloud

@Composable
private fun PlaceTile(location: BackupLocation) {
    val (bg, ink) = tileColors(location, MaterialTheme.colorScheme.primaryContainer, MaterialTheme.colorScheme.onPrimaryContainer)
    Box(Modifier.size(40.dp).background(bg, RoundedCornerShape(12.dp)), contentAlignment = Alignment.Center) {
        Icon(icon(location), contentDescription = null, tint = ink, modifier = Modifier.size(22.dp))
    }
}

@Composable
private fun SectionLabel(text: String) {
    Text(
        text.uppercase(),
        style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold, letterSpacing = 1.sp),
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(top = 10.dp, bottom = 2.dp),
    )
}

@Composable
private fun Muted(text: String, modifier: Modifier = Modifier) {
    Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = modifier)
}

/** "Backup location": the places this platform has, one picked, and Continue. */
@Composable
private fun ColumnScope.WhereView(
    manager: BackupManager,
    settings: BackupSettings,
    ios: Boolean,
    deviceName: String,
    refused: BackupLocation?,
    onContinue: (BackupLocation) -> Unit,
    onStop: () -> Unit,
) {
    var picked by remember {
        mutableStateOf(BackupLocation.of(settings.location) ?: manager.locations.firstOrNull { manager.isSetUp(it) } ?: manager.locations.first())
    }
    refused?.let { place -> ProblemCard(BackupWording.noAccessCard(place)) { onContinue(place) } }
    Muted(BackupWording.intro(ios, deviceName), Modifier.padding(bottom = 8.dp))
    SectionLabel("Backup location")
    Column(Modifier.selectableGroup()) {
        manager.locations.forEach { place ->
            val ready = manager.isSetUp(place)
            Row(
                Modifier
                    .fillMaxWidth()
                    .heightIn(min = 68.dp)
                    .selectable(selected = picked == place, enabled = ready, role = Role.RadioButton) { picked = place },
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                PlaceTile(place)
                Column(Modifier.weight(1f)) {
                    Text(place.title, style = MaterialTheme.typography.titleMedium)
                    Muted(if (ready) BackupWording.placeSubtitle(place, ios) else BackupWording.NOT_SET_UP)
                }
                RadioButton(selected = picked == place, onClick = null, enabled = ready)
            }
        }
    }
    HorizontalDivider(Modifier.padding(vertical = 6.dp), color = MaterialTheme.colorScheme.outlineVariant)
    Row(Modifier.padding(vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Icon(Icons.Outlined.Info, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp))
        Text(BackupWording.systemNote(ios), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    Button(
        onClick = { onContinue(picked) },
        enabled = manager.isSetUp(picked),
        modifier = Modifier.fillMaxWidth().padding(top = 10.dp).height(44.dp),
    ) { Text(BackupWording.continueLabel(picked)) }
    if (settings.location != null) {
        TextButton(onClick = onStop, modifier = Modifier.fillMaxWidth()) { Text("Stop backing up") }
    }
    Spacer(Modifier.height(24.dp))
}

/** The set-up screen: where, what's included, how often, how many, and the two buttons. */
@Composable
private fun ColumnScope.MainView(
    container: AppContainer,
    manager: BackupManager,
    settings: BackupSettings,
    restoreFirst: Boolean,
    onChange: () -> Unit,
    onSignInAgain: (BackupLocation) -> Unit,
    say: (String) -> Unit,
    onRestored: (RestoreSummary) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val busy by manager.busy.collectAsState()
    var autoSheet by remember { mutableStateOf(false) }
    var restoreSheet by remember { mutableStateOf(restoreFirst) }
    val place = BackupLocation.of(settings.location) ?: return
    val now = currentTimeMillis()
    fun backUp() {
        scope.launch {
            manager.backUpNow()
                .onSuccess { say("Backup saved.") }
                // A problem's card says it; anything else in a snackbar.
                .onFailure { if (BackupProblem.of(it) == null) say(BackupErrors.describe(it)) }
        }
    }

    // issue #756 — what's stopping backups, with the one thing that fixes it.
    val card = BackupWording.card(settings, now, container.backupPlatform.deviceName)
    if (card != null) {
        ProblemCard(card, enabled = !busy) { if (card.signsIn) onSignInAgain(place) else backUp() }
    }

    Row(
        Modifier.fillMaxWidth().heightIn(min = 68.dp).clickable(onClick = onChange),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        PlaceTile(place)
        Column(Modifier.weight(1f)) {
            Text("Backup location: ${place.title}", style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold))
            Muted(BackupWording.whereSaved(settings))
        }
        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
    SectionLabel("Included in the backup")
    BackupPart.entries.forEach { part ->
        Row(Modifier.fillMaxWidth().heightIn(min = 58.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f).padding(end = 12.dp)) {
                Text(part.title, style = MaterialTheme.typography.bodyLarge)
                Muted(part.subtitle)
            }
            Switch(
                checked = part.name !in settings.excludedParts,
                onCheckedChange = { on -> scope.launch { manager.setIncluded(part, on) } },
            )
        }
    }
    Text(BackupWording.NOT_INCLUDED, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    HorizontalDivider(Modifier.padding(top = 8.dp), color = MaterialTheme.colorScheme.outlineVariant)
    NavValueRow("Automatic backup", BackupWording.frequencyLabel(BackupFrequency.of(settings.frequency))) { autoSheet = true }
    NavValueRow("Backups to keep", BackupWording.keepLabel(settings.keep)) { autoSheet = true }
    Muted(BackupWording.lastBackup(settings, now))
    if (busy) LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 8.dp))
    Row(Modifier.padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Button(
            onClick = ::backUp,
            enabled = !busy,
            modifier = Modifier.weight(1f).height(44.dp),
        ) { Text("Back up now") }
        OutlinedButton(
            onClick = { restoreSheet = true },
            enabled = !busy,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
            modifier = Modifier.weight(1f).height(44.dp),
        ) { Text("Restore") }
    }
    Spacer(Modifier.height(24.dp))

    if (autoSheet) AutoSheet(manager, settings) { autoSheet = false }
    if (restoreSheet) {
        RestoreSheet(
            manager = manager,
            onClose = { restoreSheet = false },
            onRestored = { summary ->
                restoreSheet = false
                say(BackupText.restored(summary))
                onRestored(summary)
            },
            say = say,
        )
    }
}

/**
 * issue #756 — a problem card from the mockup: the amber "Backups have stopped" banner, or a
 * plain card ("The storage is full", "iCloud Drive is off on this iPhone") with its one action.
 */
@Composable
private fun ProblemCard(card: BackupCard, enabled: Boolean = true, onAction: () -> Unit) {
    val dark = MaterialTheme.colorScheme.surface.luminance() < 0.5f
    val bg = when {
        !card.warning -> MaterialTheme.colorScheme.surfaceContainer
        dark -> Color(0xFF4E2E10)
        else -> Color(0xFFFDE3C8)
    }
    val titleColor = when {
        !card.warning -> MaterialTheme.colorScheme.primary
        dark -> Color(0xFFFFC58A)
        else -> Color(0xFF6E3A00)
    }
    val bodyColor = when {
        !card.warning -> MaterialTheme.colorScheme.onSurface
        dark -> Color(0xFFF5DEC8)
        else -> Color(0xFF4A2A10)
    }
    Column(
        Modifier.fillMaxWidth().padding(bottom = 12.dp).clip(RoundedCornerShape(16.dp)).background(bg).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(
            card.title,
            style = if (card.warning) {
                MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold)
            } else {
                MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold)
            },
            color = titleColor,
        )
        Text(card.body, style = if (card.warning) MaterialTheme.typography.bodyMedium else MaterialTheme.typography.bodyLarge, color = bodyColor)
        if (card.warning) {
            Button(onClick = onAction, enabled = enabled, modifier = Modifier.padding(top = 6.dp)) { Text(card.action) }
        } else {
            Button(
                onClick = onAction,
                enabled = enabled,
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                    contentColor = MaterialTheme.colorScheme.onSurface,
                ),
                modifier = Modifier.padding(top = 6.dp),
            ) { Text(card.action) }
        }
    }
}

@Composable
private fun NavValueRow(title: String, value: String, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp).clickable(onClick = onClick),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(title, style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold), modifier = Modifier.weight(1f))
        Text(value, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** "Automatic backup": how often, Wi-Fi only, and how many to keep. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AutoSheet(manager: BackupManager, settings: BackupSettings, onDone: () -> Unit) {
    val scope = rememberCoroutineScope()
    val frequency = BackupFrequency.of(settings.frequency)
    ModalBottomSheet(onDismissRequest = onDone, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.padding(start = 20.dp, end = 20.dp, bottom = 28.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("Automatic backup", style = MaterialTheme.typography.titleLarge)
            Column(Modifier.selectableGroup().padding(top = 4.dp)) {
                BackupFrequency.entries.forEach { f ->
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = 48.dp)
                            .selectable(selected = f == frequency, role = Role.RadioButton) { scope.launch { manager.setFrequency(f) } },
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        RadioButton(selected = f == frequency, onClick = null)
                        Text(BackupWording.frequencyLabel(f), style = MaterialTheme.typography.bodyLarge)
                    }
                }
            }
            Row(
                Modifier.fillMaxWidth().heightIn(min = 52.dp)
                    .clickable(role = Role.Checkbox) { scope.launch { manager.setWifiOnly(!settings.wifiOnly) } },
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Checkbox(checked = settings.wifiOnly, onCheckedChange = null)
                Column {
                    Text("Use Wi-Fi only", style = MaterialTheme.typography.bodyLarge)
                    // issue #669 — the last backup's real size, not a fixed figure; nothing before the first.
                    BackupWording.sizeNote(settings)?.let { Muted(it) }
                }
            }
            HorizontalDivider(Modifier.padding(top = 4.dp, bottom = 8.dp), color = MaterialTheme.colorScheme.outlineVariant)
            Text("Backups to keep", style = MaterialTheme.typography.bodyLarge)
            Row(Modifier.selectableGroup(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                BackupRetention.CHOICES.forEach { n ->
                    val on = settings.keep == n
                    Box(
                        Modifier
                            .weight(1f)
                            .height(40.dp)
                            .clip(RoundedCornerShape(20.dp))
                            .background(if (on) MaterialTheme.colorScheme.primaryContainer else Color.Transparent)
                            .border(1.dp, if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline, RoundedCornerShape(20.dp))
                            .selectable(selected = on, role = Role.RadioButton) { scope.launch { manager.setKeep(n) } },
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            BackupWording.keepLabel(n),
                            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                            color = if (on) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface,
                        )
                    }
                }
            }
            Muted("When this number is reached, the oldest backup is deleted.", Modifier.padding(top = 4.dp))
            Button(onClick = onDone, modifier = Modifier.fillMaxWidth().padding(top = 10.dp).height(44.dp)) { Text("Done") }
        }
    }
}

/** "Restore from backup": which one, and what happens to what's already here. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun RestoreSheet(
    manager: BackupManager,
    onClose: () -> Unit,
    onRestored: (RestoreSummary) -> Unit,
    say: (String) -> Unit,
) {
    val scope = rememberCoroutineScope()
    var backups by remember { mutableStateOf<List<RemoteBackup>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var picked by remember { mutableStateOf<RemoteBackup?>(null) }
    var mode by remember { mutableStateOf(RestoreMode.MERGE) }
    var confirmReplace by remember { mutableStateOf(false) }
    var running by remember { mutableStateOf(false) }
    val now = currentTimeMillis()
    LaunchedEffect(Unit) {
        manager.list()
            .onSuccess { list -> backups = list; picked = list.firstOrNull() }
            .onFailure { error = BackupErrors.describe(it) }
    }
    fun restore() {
        val b = picked ?: return
        running = true
        scope.launch {
            manager.restore(b, mode)
                .onSuccess(onRestored)
                .onFailure { say(BackupErrors.describe(it)) }
            running = false
        }
    }
    ModalBottomSheet(onDismissRequest = onClose, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(
            Modifier.padding(start = 20.dp, end = 20.dp, bottom = 28.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text("Restore from backup", style = MaterialTheme.typography.titleLarge)
            val list = backups
            when {
                error != null -> Muted(error.orEmpty())
                list == null -> Box(Modifier.fillMaxWidth().padding(16.dp), Alignment.Center) { CircularProgressIndicator() }
                list.isEmpty() -> Muted("There are no backups here yet.")
                else -> Column(Modifier.selectableGroup()) {
                    list.forEach { b ->
                        Row(
                            Modifier.fillMaxWidth().heightIn(min = 56.dp)
                                .selectable(selected = picked == b, role = Role.RadioButton) { picked = b },
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(14.dp),
                        ) {
                            RadioButton(selected = picked == b, onClick = null)
                            Column {
                                Text(BackupText.listTitle(b.createdAt, now), style = MaterialTheme.typography.bodyLarge)
                                Muted(listOfNotNull(b.device, b.sizeBytes?.let(BackupText::size)).joinToString(" · "))
                            }
                        }
                    }
                }
            }
            HorizontalDivider(Modifier.padding(top = 4.dp, bottom = 6.dp), color = MaterialTheme.colorScheme.outlineVariant)
            Text("Data already on this device", style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold))
            Column(Modifier.selectableGroup()) {
                listOf(
                    Triple(RestoreMode.MERGE, BackupWording.MERGE_TITLE, BackupWording.MERGE_SUB),
                    Triple(RestoreMode.REPLACE, BackupWording.REPLACE_TITLE, BackupWording.REPLACE_SUB),
                ).forEach { (m, title, sub) ->
                    Row(
                        Modifier.fillMaxWidth().padding(vertical = 8.dp)
                            .selectable(selected = mode == m, role = Role.RadioButton) { mode = m },
                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        RadioButton(selected = mode == m, onClick = null, modifier = Modifier.padding(top = 2.dp))
                        Column {
                            Text(title, style = MaterialTheme.typography.bodyLarge)
                            Muted(sub)
                        }
                    }
                }
            }
            if (running) LinearProgressIndicator(Modifier.fillMaxWidth())
            Button(
                onClick = { if (mode == RestoreMode.REPLACE) confirmReplace = true else restore() },
                enabled = picked != null && !running,
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp).height(44.dp),
            ) { Text("Restore") }
        }
    }
    if (confirmReplace) {
        AlertDialog(
            onDismissRequest = { confirmReplace = false },
            title = { Text("Replace all data on this device?") },
            text = { Text("Servers, reading progress, highlights and settings that exist only on this device will be deleted. This can't be undone.") },
            confirmButton = { TextButton(onClick = { confirmReplace = false; restore() }) { Text("Replace") } },
            dismissButton = { TextButton(onClick = { confirmReplace = false }) { Text("Cancel") } },
        )
    }
}

/** OneDrive's sign-in in the app's own web view (Microsoft allows that), then the token swap. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun OneDriveSignInScreen(container: AppContainer, manager: BackupManager, sign: WebSignIn, onDone: (error: String?) -> Unit) {
    val scope = rememberCoroutineScope()
    var progress by remember { mutableStateOf(0) }
    var finishing by remember { mutableStateOf(false) }
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Sign in with Microsoft") },
                navigationIcon = { TextButton(onClick = { onDone(null) }) { Text("‹ Cancel") } },
            )
        },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            if (finishing) {
                Box(Modifier.fillMaxSize(), Alignment.Center) { CircularProgressIndicator() }
                return@Column
            }
            if (progress in 1..99) LinearProgressIndicator(progress = { progress / 100f }, modifier = Modifier.fillMaxWidth())
            SsoWebView(
                url = sign.url,
                redirectPrefix = OneDriveOAuth.REDIRECT_URI,
                modifier = Modifier.fillMaxSize(),
                onProgress = { progress = it },
                onRedirect = { url ->
                    when (val r = readCloudRedirect(url, sign.state)) {
                        CloudRedirect.Cancelled -> onDone(null)
                        is CloudRedirect.Failed -> onDone(r.message)
                        is CloudRedirect.Code -> {
                            finishing = true
                            scope.launch {
                                runCatching {
                                    val tokens = container.cloudOAuth.exchange(
                                        OneDriveOAuth.TOKEN_URL, OneDriveOAuth.CLIENT_ID, r.code, sign.verifier,
                                        OneDriveOAuth.REDIRECT_URI, OneDriveOAuth.SCOPES,
                                    )
                                    manager.connectOneDrive(tokens)
                                }.onSuccess { onDone(null) }.onFailure { onDone(BackupErrors.describe(it)) }
                            }
                        }
                    }
                },
            )
        }
    }
}

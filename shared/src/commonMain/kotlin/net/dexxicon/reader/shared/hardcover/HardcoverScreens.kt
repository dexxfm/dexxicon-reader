package net.dexxicon.reader.shared.hardcover

import net.dexxicon.reader.core.common.alphabetically
import net.dexxicon.reader.core.designsystem.theme.einkSheetScrim
import net.dexxicon.reader.core.designsystem.theme.EinkAwareSheetHandle
import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import kotlinx.datetime.toLocalDateTime
import net.dexxicon.reader.core.data.hardcover.HardcoverListRules
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import kotlinx.coroutines.launch
import net.dexxicon.reader.core.data.hardcover.HardcoverGoalView
import net.dexxicon.reader.core.data.hardcover.HardcoverLoad
import net.dexxicon.reader.core.data.hardcover.HardcoverUnmatched
import net.dexxicon.reader.core.datastore.HardcoverSwitch
import net.dexxicon.reader.core.serverapi.hardcover.HardcoverOAuth
import net.dexxicon.reader.core.serverapi.hardcover.HardcoverSearchHit
import net.dexxicon.reader.core.data.hardcover.HardcoverSyncRun
import net.dexxicon.reader.core.data.hardcover.SyncRunText
import net.dexxicon.reader.shared.di.AppContainer
import net.dexxicon.reader.shared.home.relativeTime
import net.dexxicon.reader.shared.settings.DefaultsScaffold
import net.dexxicon.reader.shared.sso.SsoWebView

/** issue #568 — Settings › Hardcover: connect, the sync switches, and the account. */
@Composable
fun HardcoverSettingsScreen(
    container: AppContainer,
    onBack: () -> Unit,
    onOpenNotFound: () -> Unit,
    /** issue #573 — opened from "Allow lists": straight to Hardcover's page, then back. */
    signInAtOnce: Boolean = false,
) {
    val scope = rememberCoroutineScope()
    val state = remember { HardcoverSettingsState(container, scope) }
    val profile by state.profile.collectAsState()
    val signIn = state.signIn
    var started by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        if (signInAtOnce) {
            state.startSignIn()
            started = true
        }
    }
    LaunchedEffect(signIn, started) {
        if (started && signIn is HardcoverSignIn.Idle && container.hardcoverAccount.listsAllowed()) onBack()
    }

    if (signIn is HardcoverSignIn.Browsing || signIn is HardcoverSignIn.Finishing) {
        HardcoverSignInScreen(state)
        return
    }
    DefaultsScaffold("Hardcover", onBack) {
        if (profile == null) Connect(state) else Connected(state, onOpenNotFound)
    }
    if (state.confirmDisconnect) {
        AlertDialog(
            onDismissRequest = { state.confirmDisconnect = false },
            title = { Text("Disconnect Hardcover?") },
            text = {
                Text(
                    "Dexxicon Reader stops syncing and signs out of Hardcover. What's already on your " +
                        "Hardcover shelves stays there.",
                )
            },
            confirmButton = { TextButton(onClick = state::disconnect) { Text("Disconnect") } },
            dismissButton = { TextButton(onClick = { state.confirmDisconnect = false }) { Text("Cancel") } },
        )
    }
}

private val POINTS = listOf(
    "Reading status" to "Want to read, reading, read, paused or did not finish, from any server.",
    "Progress" to "How far you are in what you're reading or listening to.",
    "Ratings and reviews" to "Rate and review once; Hardcover gets it too.",
    "Friends and reviews" to "Friends' reading in Social, and Hardcover reviews on book details.",
)

@Composable
private fun ColumnScope.Connect(state: HardcoverSettingsState) {
    Text("Connect Hardcover", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
    Spacer(Modifier.height(6.dp))
    Muted("Keep your Hardcover shelves up to date from every server you read on, and see what your friends are reading.")
    Spacer(Modifier.height(18.dp))
    POINTS.forEach { (title, text) ->
        Row(Modifier.fillMaxWidth().padding(vertical = 7.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Box(Modifier.padding(top = 6.dp).size(8.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primary))
            Column {
                Text(title, style = MaterialTheme.typography.titleSmall)
                Muted(text)
            }
        }
    }
    Spacer(Modifier.height(20.dp))
    Button(onClick = state::startSignIn, modifier = Modifier.fillMaxWidth()) { Text("Sign in with Hardcover") }
    Spacer(Modifier.height(10.dp))
    Muted(
        "Opens hardcover.app to sign in. You choose what Dexxicon Reader may see and change, and can " +
            "disconnect any time.",
    )
    (state.signIn as? HardcoverSignIn.Failed)?.let {
        Spacer(Modifier.height(12.dp))
        Text(it.message, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun ColumnScope.Connected(state: HardcoverSettingsState, onOpenNotFound: () -> Unit) {
    val profile by state.profile.collectAsState()
    val expired by state.expired.collectAsState()
    val run by state.run.collectAsState()
    val lastSync by state.lastSyncAt.collectAsState(initial = null)
    val unmatched by state.unmatched.collectAsState(initial = emptyList())
    val bookOrbit by state.bookOrbit.collectAsState(initial = emptyList())
    var showBookOrbit by remember { mutableStateOf(false) }
    val user = profile ?: return

    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Avatar(user.avatarUrl, user.name ?: user.username, 44)
        Column(Modifier.weight(1f)) {
            Text("@${user.username}", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Muted(
                when {
                    expired -> "Signed out by Hardcover"
                    lastSync != null -> "Connected · synced ${relativeTime(lastSync!!)}"
                    else -> "Connected"
                },
            )
        }
        val running = run is HardcoverSyncRun.Running
        OutlinedButton(onClick = state::syncNow, enabled = !running && !expired) { Text("Sync now") }
    }
    when (val r = run) {
        is HardcoverSyncRun.Running -> {
            Spacer(Modifier.height(10.dp))
            LinearProgressIndicator(
                progress = { if (r.total == 0) 0f else r.done.toFloat() / r.total },
                modifier = Modifier.fillMaxWidth(),
            )
            Muted("Syncing ${r.done} of ${r.total} books…", Modifier.padding(top = 4.dp))
        }
        is HardcoverSyncRun.Finished -> {
            Spacer(Modifier.height(8.dp))
            Muted(SyncRunText.summary(r, books = true))
            SyncRunText.serverLines(r).forEach { Muted(it, Modifier.padding(top = 4.dp)) }
            r.problem?.let {
                Text(
                    it,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(top = 4.dp),
                )
            }
        }
        HardcoverSyncRun.Idle -> {}
    }
    if (expired) {
        Spacer(Modifier.height(12.dp))
        Surface(shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.errorContainer) {
            Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "Hardcover signed Dexxicon Reader out. Sign in again to keep syncing.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onErrorContainer,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = state::startSignIn) { Text("Sign in") }
            }
        }
    }

    GroupTitle("Sync to Hardcover")
    SwitchRow(state, HardcoverSwitch.STATUS, "Reading status", "Rated books and books with a status, on every server. Your server wins if they differ")
    SwitchRow(state, HardcoverSwitch.PROGRESS, "Progress", "Pages and listening time")
    SwitchRow(state, HardcoverSwitch.RATINGS, "Ratings and reviews", "Your stars and your text")
    if (bookOrbit.isNotEmpty()) {
        val who = when {
            bookOrbit.all { it.appSyncs } -> "Dexxicon Reader"
            bookOrbit.none { it.appSyncs } -> "BookOrbit"
            else -> "Mixed"
        }
        NavRow("Books on BookOrbit", "Who sends them to Hardcover", who) { showBookOrbit = true }
    }

    GroupTitle("Show from Hardcover")
    SwitchRow(state, HardcoverSwitch.FRIENDS_IN_SOCIAL, "Friends in Social", "Their reading and reviews")
    SwitchRow(state, HardcoverSwitch.REVIEWS_ON_DETAILS, "Reviews on book details", "Up to 5 per book")

    Lists(state)

    GroupTitle("Matching")
    NavRow("Not found on Hardcover", "Books that don't sync yet, lists included", unmatched.size.toString(), onOpenNotFound)

    Spacer(Modifier.height(24.dp))
    TextButton(onClick = { state.confirmDisconnect = true }) {
        Text("Disconnect Hardcover", color = MaterialTheme.colorScheme.error)
    }
    Spacer(Modifier.height(24.dp))

    if (showBookOrbit) {
        BookOrbitSheet(
            choices = bookOrbit,
            onDone = { state.setBookOrbit(it); showBookOrbit = false },
        )
    }
}

/**
 * issue #573, board "settings" — Lists: Hardcover's OK when the sign-in is from before lists
 * were asked for, the Collections switch, and every collection copied to Hardcover with Stop.
 */
@Composable
private fun Lists(state: HardcoverSettingsState) {
    val copies by state.copies.collectAsState(initial = emptyMap())
    var needsAllow by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { needsAllow = state.needsAllowForLists() }
    GroupTitle("Lists")
    if (needsAllow) {
        Surface(shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.secondaryContainer) {
            Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "Hardcover asks once before an app can read or make lists.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = state::startSignIn) { Text("Allow lists") }
            }
        }
        Spacer(Modifier.height(6.dp))
    }
    SwitchRow(
        state, HardcoverSwitch.LISTS_IN_COLLECTIONS, "Hardcover lists in Collections",
        "Your lists under Library › Collections. Books on your servers open there",
    )
    copies.values.sortedWith(alphabetically { it.groupName }).forEach { copy ->
        Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f).padding(end = 12.dp)) {
                Text(copy.groupName, style = MaterialTheme.typography.bodyLarge)
                Muted(HardcoverListRules.settingsLine(copy, dayMonth(copy.copiedAt)))
            }
            TextButton(onClick = { state.stopCopy(copy) }) { Text("Stop") }
        }
    }
}

/** "6 Dec", for "copied once on 6 Dec". */
private fun dayMonth(millis: Long): String? {
    if (millis <= 0) return null
    val date = kotlin.time.Instant.fromEpochMilliseconds(millis)
        .toLocalDateTime(kotlinx.datetime.TimeZone.currentSystemDefault()).date
    val month = listOf("Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec")[date.month.ordinal]
    return "${date.day} $month"
}

@Composable
private fun SwitchRow(state: HardcoverSettingsState, which: HardcoverSwitch, title: String, subtitle: String) {
    val on by state.switch(which).collectAsState(initial = true)
    Row(
        Modifier.fillMaxWidth().padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Muted(subtitle)
        }
        Switch(checked = on, onCheckedChange = { state.setSwitch(which, it) })
    }
}

@Composable
internal fun NavRow(title: String, subtitle: String, trailing: String?, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable(onClick = onClick).padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Muted(subtitle)
        }
        if (trailing != null) {
            Text(trailing, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Text("  ›", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
internal fun GroupTitle(text: String) {
    Spacer(Modifier.height(22.dp))
    Text(
        text.uppercase(),
        style = MaterialTheme.typography.labelMedium,
        fontWeight = FontWeight.Bold,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Spacer(Modifier.height(4.dp))
}

@Composable
internal fun Muted(text: String, modifier: Modifier = Modifier) {
    Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = modifier)
}

/** A round avatar: the picture when there is one, else the first letter. */
@Composable
internal fun Avatar(url: String?, name: String, sizeDp: Int) {
    Box(
        Modifier.size(sizeDp.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primaryContainer),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            name.trim().trimStart('@').take(1).uppercase(),
            style = if (sizeDp >= 40) MaterialTheme.typography.titleMedium else MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onPrimaryContainer,
        )
        if (url != null) AsyncImage(model = url, contentDescription = null, modifier = Modifier.fillMaxSize())
    }
}

/** The hardcover.app sign-in page, in the app; its redirect back is caught, never loaded. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun HardcoverSignInScreen(state: HardcoverSettingsState) {
    var progress by remember { mutableStateOf(0) }
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Sign in with Hardcover") },
                navigationIcon = { TextButton(onClick = state::cancelSignIn) { Text("‹ Cancel") } },
            )
        },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            when (val signIn = state.signIn) {
                is HardcoverSignIn.Browsing -> {
                    if (progress in 1..99) {
                        LinearProgressIndicator(progress = { progress / 100f }, modifier = Modifier.fillMaxWidth())
                    }
                    SsoWebView(
                        url = signIn.url,
                        redirectPrefix = HardcoverOAuth.REDIRECT_URI,
                        modifier = Modifier.fillMaxSize(),
                        onProgress = { progress = it },
                        onRedirect = state::onRedirect,
                    )
                }
                else -> Box(Modifier.fillMaxSize(), Alignment.Center) { CircularProgressIndicator() }
            }
        }
    }
}

/**
 * issue #568 — BookOrbit can sync to Hardcover itself, and the app can't tell whether that's
 * on, so it asks (owner, 2026-12-06). Shown when Hardcover is connected with a BookOrbit
 * server added, or a BookOrbit server is added later, and from Settings › Hardcover.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BookOrbitSheet(choices: List<BookOrbitChoice>, onDone: (Map<String, Boolean>) -> Unit) {
    val picked = remember(choices) { mutableStateMapOf<String, Boolean>().apply { choices.forEach { put(it.server.id, it.appSyncs) } } }
    val done = { onDone(picked.toMap()) }
    ModalBottomSheet(scrimColor = einkSheetScrim(), dragHandle = EinkAwareSheetHandle, onDismissRequest = done, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp).navigationBarsPadding()) {
            Text("BookOrbit may already sync to Hardcover", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(8.dp))
            Muted(
                "BookOrbit can send your reading status, progress and stars to Hardcover itself (in BookOrbit: " +
                    "Settings › Integrations › Hardcover). If that's on, syncing here as well sends them twice.",
            )
            choices.forEach { choice ->
                GroupTitle(if (choices.size == 1) "Books on BookOrbit" else "Books on ${choice.server.displayName}")
                val appSyncs = picked[choice.server.id] == true
                ChoiceOption(
                    title = "Let BookOrbit sync them",
                    subtitle = "Dexxicon Reader leaves BookOrbit books alone. Pick this if BookOrbit's own Hardcover sync is on",
                    selected = !appSyncs,
                    onClick = { picked[choice.server.id] = false },
                )
                ChoiceOption(
                    title = "Sync them from Dexxicon Reader",
                    subtitle = "Pick this if BookOrbit's Hardcover sync is off",
                    selected = appSyncs,
                    onClick = { picked[choice.server.id] = true },
                )
            }
            Spacer(Modifier.height(16.dp))
            Button(onClick = done, modifier = Modifier.fillMaxWidth()) { Text("Done") }
            Spacer(Modifier.height(8.dp))
            Muted("You can change this later in Settings › Hardcover.", Modifier.align(Alignment.CenterHorizontally))
            Spacer(Modifier.height(16.dp))
        }
    }
}

@Composable
private fun ChoiceOption(title: String, subtitle: String, selected: Boolean, onClick: () -> Unit) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = if (selected) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainer,
        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)
            .selectable(selected = selected, onClick = onClick, role = Role.RadioButton),
    ) {
        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            RadioButton(selected = selected, onClick = null)
            Spacer(Modifier.width(8.dp))
            Column {
                Text(title, style = MaterialTheme.typography.titleSmall)
                Muted(subtitle)
            }
        }
    }
}

/** issue #568 — Settings › Hardcover › Not found on Hardcover, with Find for each book. */
@Composable
fun HardcoverNotFoundScreen(container: AppContainer, onBack: () -> Unit) {
    val scope = rememberCoroutineScope()
    val state = remember { HardcoverSettingsState(container, scope) }
    val unmatched by state.unmatched.collectAsState(initial = emptyList())
    var finding by remember { mutableStateOf<HardcoverUnmatched?>(null) }
    DefaultsScaffold("Not found on Hardcover", onBack) {
        Muted(
            "These didn't match by ISBN or by title and author, so they don't sync. Find each one on " +
                "Hardcover, or leave it out.",
        )
        Spacer(Modifier.height(12.dp))
        if (unmatched.isEmpty()) {
            Text("Every book matched so far.", style = MaterialTheme.typography.bodyMedium)
        }
        unmatched.forEach { row ->
            Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(row.match.title, style = MaterialTheme.typography.bodyLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Muted(
                        listOfNotNull(
                            row.match.author,
                            row.match.serverName,
                            "no ISBN".takeIf { !row.match.hasIsbn },
                        ).joinToString(" · "),
                    )
                }
                OutlinedButton(onClick = { finding = row; state.find(row.match.title) }) { Text("Find") }
            }
            HorizontalDivider()
        }
    }
    finding?.let { row ->
        FindSheet(
            state = state,
            row = row,
            onPick = { hit -> state.pick(row.serverId, row.bookId, hit); finding = null },
            onClose = { state.clearFind(); finding = null },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun FindSheet(
    state: HardcoverSettingsState,
    row: HardcoverUnmatched,
    onPick: (HardcoverSearchHit) -> Unit,
    onClose: () -> Unit,
) {
    var text by remember(row) { mutableStateOf(row.match.title) }
    ModalBottomSheet(scrimColor = einkSheetScrim(), dragHandle = EinkAwareSheetHandle, onDismissRequest = onClose, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp).navigationBarsPadding()) {
            Text(
                "Find: ${row.match.title}".uppercase(),
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(
                value = text,
                onValueChange = { text = it },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { state.find(text) }),
                trailingIcon = { TextButton(onClick = { state.find(text) }) { Text("Search") } },
            )
            Spacer(Modifier.height(8.dp))
            when {
                state.finding -> Box(Modifier.fillMaxWidth().padding(24.dp), Alignment.Center) { CircularProgressIndicator() }
                state.findError != null -> Text(state.findError!!, color = MaterialTheme.colorScheme.error)
                state.findResults?.isEmpty() == true -> Muted("Nothing on Hardcover by that name.")
            }
            state.findResults?.take(8)?.forEach { hit ->
                Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(width = 40.dp, height = 60.dp).clip(RoundedCornerShape(4.dp)).background(MaterialTheme.colorScheme.surfaceContainerHighest)) {
                        hit.imageUrl?.let { AsyncImage(model = it, contentDescription = null, modifier = Modifier.fillMaxSize()) }
                    }
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(hit.title, style = MaterialTheme.typography.bodyLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Muted(
                            listOfNotNull(
                                hit.authors.firstOrNull(),
                                hit.releaseYear?.toString(),
                                "${hit.usersCount} readers",
                            ).joinToString(" · "),
                        )
                    }
                    TextButton(onClick = { onPick(hit) }) { Text("This one") }
                }
            }
            Spacer(Modifier.height(20.dp))
        }
    }
}

/** issue #568 — Stats › Me's READING GOALS, loaded each time Me opens while Hardcover is connected. */
@Composable
fun HardcoverGoals(container: AppContainer) {
    val profile by container.hardcoverAccount.profile.collectAsState()
    // Loads on its own once Stats is up, so a slow Hardcover never holds Stats back.
    var goals by remember { mutableStateOf<HardcoverLoad<List<HardcoverGoalView>>>(HardcoverLoad.Ready(emptyList())) }
    var attempt by remember { mutableStateOf(0) }
    androidx.compose.runtime.LaunchedEffect(profile, attempt) {
        if (profile == null) {
            goals = HardcoverLoad.Ready(emptyList())
            return@LaunchedEffect
        }
        if (goals !is HardcoverLoad.Ready || (goals as HardcoverLoad.Ready).value.isEmpty()) goals = HardcoverLoad.Loading
        goals = container.hardcoverInfo.goals()
    }
    HardcoverGoalsSection(goals, container.hardcoverInfo.goalsUrl()) {
        container.hardcoverInfo.retryNow()
        attempt++
    }
}

/** issue #568 — asks once per BookOrbit server, while Hardcover is connected; see [BookOrbitSheet]. */
@Composable
fun BookOrbitQuestion(container: AppContainer) {
    val scope = rememberCoroutineScope()
    val unasked by remember { unaskedBookOrbit(container) }.collectAsState(initial = emptyList())
    if (unasked.isNotEmpty()) {
        BookOrbitSheet(unasked) { picked ->
            scope.launch { picked.forEach { (id, appSyncs) -> container.hardcoverStore.setBookOrbitChoice(id, appSyncs) } }
        }
    }
}

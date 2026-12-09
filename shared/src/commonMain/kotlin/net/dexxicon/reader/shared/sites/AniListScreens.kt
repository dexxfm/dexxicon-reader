package net.dexxicon.reader.shared.sites

import net.dexxicon.reader.core.designsystem.theme.einkSheetScrim
import net.dexxicon.reader.core.designsystem.theme.EinkAwareSheetHandle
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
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
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import net.dexxicon.reader.core.data.hardcover.HardcoverLoad
import net.dexxicon.reader.core.data.hardcover.HardcoverSyncRun
import net.dexxicon.reader.core.data.sites.AniListCopy
import net.dexxicon.reader.core.data.sites.AniListCopyPreview
import net.dexxicon.reader.core.data.sites.AniListInfo
import net.dexxicon.reader.core.data.sites.AniListMangaFriends
import net.dexxicon.reader.core.data.sites.SiteErrors
import net.dexxicon.reader.core.data.sites.SiteSwitch
import net.dexxicon.reader.core.model.BookSummary
import net.dexxicon.reader.core.serverapi.anilist.AniListOAuth
import net.dexxicon.reader.core.serverapi.anilist.AniListRedirect
import net.dexxicon.reader.shared.di.AppContainer
import net.dexxicon.reader.shared.hardcover.Avatar
import net.dexxicon.reader.shared.hardcover.GroupTitle
import net.dexxicon.reader.shared.hardcover.HardcoverProblem
import net.dexxicon.reader.shared.hardcover.Muted
import net.dexxicon.reader.shared.hardcover.NavRow
import net.dexxicon.reader.shared.home.relativeTime
import net.dexxicon.reader.shared.settings.DefaultsScaffold
import net.dexxicon.reader.shared.sso.SsoWebView

private sealed interface AniListSignIn {
    data object Idle : AniListSignIn
    data object Browsing : AniListSignIn
    data object Finishing : AniListSignIn
    data class Failed(val message: String) : AniListSignIn
}

private val ANILIST_POINTS = listOf(
    "Sync your reading" to "Status, chapters, volumes and scores, from every server, as you read.",
    "Your lists in Collections" to "Reading, Planning and your own AniList lists, and collections copied to AniList.",
    "Friends in Social" to "What people you follow read, in My feed with Hardcover and Kavita.",
)

/** issue #603 — Settings › AniList: sign in (board "connect"), then the switches and lists (board "settings"). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AniListSettingsScreen(container: AppContainer, onBack: () -> Unit, onOpenNotFound: () -> Unit) {
    val scope = rememberCoroutineScope()
    val uri = LocalUriHandler.current
    val account = container.aniListAccount
    val profile by account.profile.collectAsState()
    var signIn by remember { mutableStateOf<AniListSignIn>(AniListSignIn.Idle) }
    val start = { signIn = AniListSignIn.Browsing }
    val s = signIn
    if (s is AniListSignIn.Browsing || s is AniListSignIn.Finishing) {
        var progress by remember { mutableStateOf(0) }
        Scaffold(
            topBar = {
                TopAppBar(
                    title = { Text("Sign in with AniList") },
                    navigationIcon = { TextButton(onClick = { signIn = AniListSignIn.Idle }) { Text("‹ Cancel") } },
                )
            },
        ) { padding ->
            Column(Modifier.fillMaxSize().padding(padding)) {
                if (s is AniListSignIn.Browsing) {
                    if (progress in 1..99) LinearProgressIndicator(progress = { progress / 100f }, modifier = Modifier.fillMaxWidth())
                    SsoWebView(
                        url = AniListOAuth.authorizeUrl(),
                        redirectPrefix = AniListOAuth.REDIRECT_URI,
                        modifier = Modifier.fillMaxSize(),
                        onProgress = { progress = it },
                        onRedirect = { url ->
                            when (val r = AniListOAuth.readRedirect(url)) {
                                AniListRedirect.Cancelled -> signIn = AniListSignIn.Idle
                                is AniListRedirect.Failed -> signIn = AniListSignIn.Failed(r.message)
                                is AniListRedirect.Token -> {
                                    signIn = AniListSignIn.Finishing
                                    scope.launch {
                                        account.connect(r.token, r.expiresInSeconds)
                                            .onSuccess { signIn = AniListSignIn.Idle }
                                            .onFailure { signIn = AniListSignIn.Failed(SiteErrors.describe(it)) }
                                    }
                                }
                            }
                        },
                    )
                } else {
                    Box(Modifier.fillMaxSize(), Alignment.Center) { CircularProgressIndicator() }
                }
            }
        }
        return
    }
    DefaultsScaffold("AniList", onBack) {
        val user = profile
        if (user == null) {
            AniListConnect(start, (s as? AniListSignIn.Failed)?.message)
            return@DefaultsScaffold
        }
        val expired by account.expired.collectAsState()
        val run by container.aniListSync.run.collectAsState()
        val lastSync by container.aniListStore.lastSyncAt.collectAsState(initial = null)
        val unmatched by container.aniListNotFound.collectAsState(initial = emptyList())
        val copies by produceState(emptyList<AniListCopy>()) {
            container.aniListStore.records(AniListInfo.COPY).collect { value = container.aniListInfo.copies().values.sortedBy { it.groupName } }
        }
        val following by produceState<String?>(null, user) {
            value = container.aniListInfo.runCatching { friends() }.getOrNull()?.let { f ->
                if (f.more) "${f.people.size}+" else f.people.size.toString()
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Avatar(user.pictureUrl, user.name, 44)
            Column(Modifier.weight(1f)) {
                Text(user.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Muted(
                    when {
                        expired -> "Signed out by AniList"
                        lastSync != null -> "Connected · synced ${relativeTime(lastSync!!)}"
                        else -> "Connected"
                    },
                )
            }
            OutlinedButton(
                onClick = { scope.launch { container.aniListSyncNow() } },
                enabled = run !is HardcoverSyncRun.Running && !expired,
            ) { Text("Sync now") }
        }
        SyncLine(run, "volumes")
        if (expired) {
            Spacer(Modifier.height(12.dp))
            Surface(shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.errorContainer) {
                Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "AniList signed Dexxicon Reader out. Sign in again to keep syncing.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onErrorContainer,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = start) { Text("Sign in") }
                }
            }
        }
        val store = container.aniListStore
        GroupTitle("Sync to AniList")
        SiteSwitchRow(store, SiteSwitch.STATUS, "Reading status", "Reading, Completed, Paused, Dropped, Planning: manga and light novels on every server")
        SiteSwitchRow(store, SiteSwitch.PROGRESS, "Chapters and volumes read", "From your progress, as each volume or chapter is finished")
        SiteSwitchRow(store, SiteSwitch.RATINGS, "Scores", "Your stars in your AniList score format: 4½ stars is 90 of 100, or 9 of 10")
        GroupTitle("Lists")
        SiteSwitchRow(store, SiteSwitch.IN_COLLECTIONS, "AniList in Collections", "Your status lists and your own lists under Library › Collections")
        copies.forEach { copy ->
            Row(
                Modifier.fillMaxWidth().padding(vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                SiteBadge(SiteBrand.ANILIST, 28)
                Column(Modifier.weight(1f)) {
                    Text(copy.listName, style = MaterialTheme.typography.bodyLarge)
                    Muted(copyLine(copy))
                }
                TextButton(onClick = { scope.launch { container.aniListInfo.stopCopy(copy.serverId, copy.groupId) } }) {
                    Text("Stop", color = MaterialTheme.colorScheme.error)
                }
            }
        }
        GroupTitle("Friends")
        SiteSwitchRow(store, SiteSwitch.FRIENDS_IN_SOCIAL, "Friends in Social", "What people you follow read, in My feed with Hardcover and Kavita")
        SiteSwitchRow(store, SiteSwitch.FRIENDS_ON_MANGA, "Friends on manga", "Who has a series, on its page and on Trending")
        GroupTitle("Following")
        NavRow("People you follow", "Follow and unfollow on anilist.co", following ?: "") {
            runCatching { uri.openUri(AniListOAuth.followingUrl(user.name)) }
        }
        GroupTitle("Matching")
        NavRow("Not found on AniList", "Series that don't sync yet", unmatched.size.toString(), onOpenNotFound)
        Spacer(Modifier.height(14.dp))
        Muted("Only manga is shown. Anime on AniList is left out, since the app has none.")
        Disconnect(
            "Disconnect AniList", "Disconnect", "Disconnect AniList?",
            "Dexxicon Reader stops syncing and forgets your AniList sign-in. Your lists on AniList stay as they are.",
        ) { scope.launch { account.disconnect() } }
    }
}

/** "From Komga · AniList list · kept in step". */
internal fun copyLine(copy: AniListCopy): String =
    listOfNotNull(copy.serverName?.let { "From $it" }, "AniList list", "kept in step".takeIf { copy.keepInStep }).joinToString(" · ")

@Composable
private fun ColumnScope.AniListConnect(start: () -> Unit, failure: String?) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        SiteBadge(SiteBrand.ANILIST, 40)
        Text("Connect AniList", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
    }
    Spacer(Modifier.height(6.dp))
    Muted("Keep your AniList manga list up to date from every server you read on, and see what the people you follow are reading.")
    Spacer(Modifier.height(18.dp))
    Points(ANILIST_POINTS)
    Spacer(Modifier.height(20.dp))
    Button(onClick = start, modifier = Modifier.fillMaxWidth()) { Text("Sign in with AniList") }
    Spacer(Modifier.height(10.dp))
    Muted("Opens anilist.co to sign in, then comes back here. You can disconnect any time.")
    failure?.let {
        Spacer(Modifier.height(12.dp))
        Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
    }
}

/**
 * issue #603, board "copy" — copy a group (a collection, smart shelf, library or series) to
 * AniList as one of your own lists, next to Reading and Planning. With Keep it in step, series
 * joining or leaving the group join or leave the list on Sync now.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AniListCopySheet(
    container: AppContainer,
    serverId: String,
    groupId: String,
    groupName: String,
    groupKind: String,
    books: List<BookSummary>,
    onClose: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var preview by remember { mutableStateOf<HardcoverLoad<AniListCopyPreview>>(HardcoverLoad.Loading) }
    var name by remember { mutableStateOf(groupName) }
    var keep by remember { mutableStateOf(true) }
    var addMissing by remember { mutableStateOf(true) }
    var copying by remember { mutableStateOf(false) }
    var done by remember { mutableStateOf<String?>(null) }
    // The screen may only have the first page of a big library: read the whole group, as Sync now will.
    val load: suspend () -> HardcoverLoad<AniListCopyPreview> = {
        val all = container.copiedGroupBooks(serverId, groupKind, groupId, groupName) ?: books
        container.aniListInfo.previewCopy(serverId, all)
    }
    LaunchedEffect(groupId) { preview = load() }
    ModalBottomSheet(scrimColor = einkSheetScrim(), dragHandle = EinkAwareSheetHandle, onDismissRequest = onClose, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp).navigationBarsPadding(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                SiteBadge(SiteBrand.ANILIST, 36)
                Text("Copy to AniList", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            }
            Muted("The collection becomes one of your own lists on AniList, next to Reading and Planning.")
            OutlinedTextField(
                value = name,
                onValueChange = { name = it; done = null },
                label = { Text("List name") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                modifier = Modifier.fillMaxWidth(),
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Keep it in step", style = MaterialTheme.typography.bodyLarge)
                    Muted("Series joining or leaving $groupName join or leave the AniList list. Their status and score stay.")
                }
                Switch(checked = keep, onCheckedChange = { keep = it })
            }
            when (val p = preview) {
                HardcoverLoad.Loading -> Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.width(20.dp).height(20.dp), strokeWidth = 2.dp)
                    Muted("Finding $groupName's series on AniList…", Modifier.padding(start = 10.dp))
                }
                is HardcoverLoad.Failed -> HardcoverProblem("Couldn't look the series up", p.message) {
                    container.aniListInfo.retryNow()
                    preview = HardcoverLoad.Loading
                    scope.launch { preview = load() }
                }
                is HardcoverLoad.Ready -> {
                    val v = p.value
                    if (v.missing > 0) {
                        Text(
                            "SERIES NOT ON YOUR ANILIST YET",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FilterChip(selected = addMissing, onClick = { addMissing = true }, label = { Text("Add as Planning") })
                            FilterChip(selected = !addMissing, onClick = { addMissing = false }, label = { Text("Leave them out") })
                        }
                    }
                    Muted(AniListCopyText.found(v))
                    done?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary) }
                    val count = AniListCopyText.toCopy(v, addMissing)
                    Button(
                        enabled = count > 0 && name.isNotBlank() && !copying && done == null,
                        modifier = Modifier.fillMaxWidth(),
                        onClick = {
                            copying = true
                            scope.launch {
                                container.aniListInfo.copy(serverId, groupId, groupName, groupKind, name, v, keep, addMissing)
                                    .onSuccess { n -> done = if (n == 1) "1 series copied to ${name.trim()}." else "$n series copied to ${name.trim()}." }
                                    .onFailure { done = SiteErrors.describe(it) }
                                copying = false
                            }
                        },
                    ) { Text(if (copying) "Copying…" else AniListCopyText.button(count)) }
                }
            }
            Spacer(Modifier.height(12.dp))
        }
    }
}

/** The words on Copy to AniList, kept out of the sheet so they can be tested. */
object AniListCopyText {
    /** "9 of 10 series found on AniList. The other one is listed after copying, to find by hand." */
    fun found(v: AniListCopyPreview): String {
        val found = v.found.map { it.second }.distinct().size
        val total = found + v.notFound.size
        return when (v.notFound.size) {
            0 -> if (total == 1) "The series was found on AniList." else "All $total series found on AniList."
            1 -> "$found of $total series found on AniList. The other one is listed after copying, to find by hand."
            else -> "$found of $total series found on AniList. The other ${v.notFound.size} are listed after copying, to find by hand."
        }
    }

    /** How many series the list gets: the found ones, less the missing ones when they're left out. */
    fun toCopy(v: AniListCopyPreview, addMissing: Boolean): Int {
        val found = v.found.map { it.second }.distinct().size
        return if (addMissing) found else found - v.missing
    }

    fun button(count: Int): String = if (count == 1) "Copy 1 series" else "Copy $count series"
}

/** issue #603 — the round AniList button beside a group's share button. */
@Composable
fun AniListCopyButton(onClick: () -> Unit, modifier: Modifier = Modifier) {
    androidx.compose.material3.FilledTonalIconButton(
        onClick = onClick,
        modifier = modifier.size(44.dp).semantics { contentDescription = "Copy to AniList" },
    ) {
        SiteBadge(SiteBrand.ANILIST, 24)
    }
}

/**
 * issue #603, board "book" — FRIENDS: the people you follow on AniList who have this manga,
 * "2 reading · 1 finished" and a line each. Their profiles open on anilist.co.
 */
@Composable
internal fun AniListFriendsPanel(friends: AniListMangaFriends) {
    val uri = LocalUriHandler.current
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                "FRIENDS",
                style = MaterialTheme.typography.labelLarge,
                letterSpacing = 1.2.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f),
            )
            Muted(friends.summary)
        }
        Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(vertical = 4.dp)) {
                friends.people.forEach { (person, what) ->
                    Row(
                        Modifier.fillMaxWidth()
                            .clickable { runCatching { uri.openUri(AniListOAuth.profileUrl(person.name)) } }
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Avatar(person.avatarUrl, person.name, 32)
                        Column(Modifier.weight(1f)) {
                            Text(person.name, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold)
                            Muted(what)
                        }
                        Muted("AniList")
                    }
                }
            }
        }
    }
}

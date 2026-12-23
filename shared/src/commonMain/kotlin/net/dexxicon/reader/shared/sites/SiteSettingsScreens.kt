package net.dexxicon.reader.shared.sites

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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch
import net.dexxicon.reader.core.common.alphabetically
import net.dexxicon.reader.core.data.hardcover.HardcoverSyncRun
import net.dexxicon.reader.core.data.hardcover.SyncRunText
import net.dexxicon.reader.core.data.sites.MalInfo
import net.dexxicon.reader.core.data.sites.MalTagCopy
import net.dexxicon.reader.core.data.sites.ReadingSite
import net.dexxicon.reader.core.data.sites.SiteErrors
import net.dexxicon.reader.core.data.sites.SiteSwitch
import net.dexxicon.reader.core.data.sites.SiteUnmatched
import net.dexxicon.reader.core.datastore.SiteStore
import net.dexxicon.reader.core.serverapi.comicvine.ComicVine
import net.dexxicon.reader.core.serverapi.mal.MalOAuth
import net.dexxicon.reader.core.serverapi.mal.MalRedirect
import net.dexxicon.reader.core.serverapi.metron.Metron
import net.dexxicon.reader.shared.di.AppContainer
import net.dexxicon.reader.shared.hardcover.Avatar
import net.dexxicon.reader.shared.hardcover.GroupTitle
import net.dexxicon.reader.shared.hardcover.Muted
import net.dexxicon.reader.shared.hardcover.NavRow
import net.dexxicon.reader.shared.home.relativeTime
import net.dexxicon.reader.shared.settings.DefaultsScaffold
import net.dexxicon.reader.shared.sso.Pkce
import net.dexxicon.reader.shared.sso.SsoWebView

/** Each site's own colour and short mark, as on the mockups, toned for dark and light. */
enum class SiteBrand(val mark: String, val dark: Color, val light: Color, val onDark: Color, val onLight: Color) {
    HARDCOVER("H", Color(0xFF6366F1), Color(0xFF4F46E5), Color.White, Color.White),
    MYANIMELIST("M", Color(0xFF4C6FCB), Color(0xFF2E51A2), Color.White, Color.White),
    COMIC_VINE("CV", Color(0xFFD9363E), Color(0xFFC62828), Color.White, Color.White),
    METRON("Mt", Color(0xFFF0A04B), Color(0xFFA8520C), Color(0xFF2A1600), Color.White),

    /** issue #595 — a Kavita server, on Social feed cards. */
    KAVITA("K", Color(0xFF4AC694), Color(0xFF1E7A52), Color(0xFF00281A), Color.White),

    /** issue #603. */
    ANILIST("A", Color(0xFF3DB4F2), Color(0xFF0A5A8C), Color(0xFF0B1622), Color.White),

    /** issue #796 — Settings › Export highlights. */
    READWISE("Rw", Color(0xFF5B7BE0), Color(0xFF2F4FB8), Color.White, Color.White),
}

/** A site's mark in its colour, for rows and covers. */
@Composable
fun SiteBadge(brand: SiteBrand, sizeDp: Int = 28) {
    val dark = MaterialTheme.colorScheme.surface.luminance() < 0.5f
    Box(
        Modifier.size(sizeDp.dp).clip(RoundedCornerShape((sizeDp / 4).dp)).background(if (dark) brand.dark else brand.light),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            brand.mark,
            color = if (dark) brand.onDark else brand.onLight,
            fontWeight = FontWeight.Bold,
            fontSize = (sizeDp * if (brand.mark.length > 1) 0.4f else 0.5f).sp,
        )
    }
}

fun ReadingSite.brand(): SiteBrand = when (this) {
    ReadingSite.MYANIMELIST -> SiteBrand.MYANIMELIST
    ReadingSite.COMIC_VINE -> SiteBrand.COMIC_VINE
    ReadingSite.METRON -> SiteBrand.METRON
    ReadingSite.ANILIST -> SiteBrand.ANILIST
}

/** Where Settings › Reading sites goes. */
enum class SiteScreen { HARDCOVER, MYANIMELIST, ANILIST, COMIC_VINE, METRON }

/** issues #585–#587, board 1 — Settings › Reading sites: Hardcover, MyAnimeList, Metron and Comic Vine. */
@Composable
fun ReadingSitesScreen(container: AppContainer, onBack: () -> Unit, onOpen: (SiteScreen) -> Unit) {
    val hc by container.hardcoverAccount.profile.collectAsState()
    val mal by container.malAccount.profile.collectAsState()
    val al by container.aniListAccount.profile.collectAsState()
    val mt by container.metronAccount.profile.collectAsState()
    val cv by container.comicVineAccount.profile.collectAsState()
    DefaultsScaffold("Reading sites", onBack) {
        GroupTitle("Books")
        SiteRow(
            SiteBrand.HARDCOVER, "Hardcover",
            hc?.let { "@${it.username} · books, lists, reviews, friends" } ?: "Books, lists, reviews, friends",
            if (hc != null) null else "Connect",
        ) { onOpen(SiteScreen.HARDCOVER) }
        GroupTitle("Manga")
        SiteRow(
            SiteBrand.MYANIMELIST, "MyAnimeList",
            mal?.let { "@${it.name} · manga list, scores, rankings" } ?: "Manga list, scores, rankings",
            if (mal != null) null else "Connect",
        ) { onOpen(SiteScreen.MYANIMELIST) }
        SiteRow(
            SiteBrand.ANILIST, "AniList",
            al?.let { "${it.name} · manga list, scores, your lists, people you follow" } ?: "Manga list, scores, your lists, people you follow",
            if (al != null) null else "Connect",
        ) { onOpen(SiteScreen.ANILIST) }
        GroupTitle("Comics")
        SiteRow(
            SiteBrand.METRON, "Metron", "Read issues, ratings, reading lists, pull list, wish list",
            if (mt != null) null else "Add token",
        ) { onOpen(SiteScreen.METRON) }
        SiteRow(
            SiteBrand.COMIC_VINE, "Comic Vine", "Issue details and story arcs. No account features",
            if (cv != null) null else "Add key",
        ) { onOpen(SiteScreen.COMIC_VINE) }
        Spacer(Modifier.height(18.dp))
        Muted(
            "A book can sync to more than one site: a manga volume can sync to both MyAnimeList and AniList, and " +
                "to Hardcover too. Manga reviews on book details already come from AniList without signing in.",
        )
        Spacer(Modifier.height(24.dp))
    }
}

/** A site row: its badge, name, what it does, and "On" or what connecting takes ([action]). */
@Composable
private fun SiteRow(brand: SiteBrand, title: String, subtitle: String, action: String?, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable(onClick = onClick).padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        SiteBadge(brand, 32)
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Muted(subtitle)
        }
        Text(
            action ?: "On",
            style = MaterialTheme.typography.labelLarge,
            color = if (action == null) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.primary,
        )
        Text("›", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
internal fun SiteSwitchRow(store: SiteStore, key: String, title: String, subtitle: String) {
    val scope = rememberCoroutineScope()
    val on by store.switch(key).collectAsState(initial = true)
    Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Muted(subtitle)
        }
        Switch(checked = on, onCheckedChange = { scope.launch { store.setSwitch(key, it) } })
    }
}

@Composable
internal fun SyncLine(run: HardcoverSyncRun, noun: String) {
    when (run) {
        is HardcoverSyncRun.Running -> {
            Spacer(Modifier.height(10.dp))
            LinearProgressIndicator(progress = { if (run.total == 0) 0f else run.done.toFloat() / run.total }, modifier = Modifier.fillMaxWidth())
            Muted("Syncing ${run.done} of ${run.total} $noun…", Modifier.padding(top = 4.dp))
        }
        is HardcoverSyncRun.Finished -> {
            Spacer(Modifier.height(8.dp))
            Muted(SyncRunText.summary(run, books = false))
            SyncRunText.serverLines(run).forEach { Muted(it, Modifier.padding(top = 4.dp)) }
            run.problem?.let {
                Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(top = 4.dp))
            }
        }
        HardcoverSyncRun.Idle -> {}
    }
}

@Composable
internal fun Disconnect(label: String, confirm: String, question: String, explain: String, onConfirm: () -> Unit) {
    var asking by remember { mutableStateOf(false) }
    Spacer(Modifier.height(24.dp))
    TextButton(onClick = { asking = true }) { Text(label, color = MaterialTheme.colorScheme.error) }
    Spacer(Modifier.height(24.dp))
    if (asking) {
        AlertDialog(
            onDismissRequest = { asking = false },
            title = { Text(question) },
            text = { Text(explain) },
            confirmButton = { TextButton(onClick = { asking = false; onConfirm() }) { Text(confirm) } },
            dismissButton = { TextButton(onClick = { asking = false }) { Text("Cancel") } },
        )
    }
}

@Composable
internal fun Points(points: List<Pair<String, String>>) {
    points.forEach { (title, text) ->
        Row(Modifier.fillMaxWidth().padding(vertical = 7.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Box(Modifier.padding(top = 6.dp).size(8.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primary))
            Column {
                Text(title, style = MaterialTheme.typography.titleSmall)
                Muted(text)
            }
        }
    }
}

// ---- MyAnimeList (boards 2 and 3) --------------------------------------------------------

private sealed interface MalSignIn {
    data object Idle : MalSignIn
    data class Browsing(val url: String, val state: String, val verifier: String) : MalSignIn
    data object Finishing : MalSignIn
    data class Failed(val message: String) : MalSignIn
}

private val MAL_POINTS = listOf(
    "Your manga list, kept in step" to "Status, volumes and chapters from Kavita, Komga and every other server.",
    "Scores" to "Rate in the app; MyAnimeList gets it out of 10.",
    "Reviews from other readers" to "The most helpful reviews on each series.",
    "Top manga and friends in Social" to "What's popular now and what your friends are reading.",
    "Your lists in Collections" to "Reading, Plan to read and the rest, next to your server collections.",
)

/** issue #585 — Settings › MyAnimeList: sign in (board 2), then the switches and lists (board 3). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MalSettingsScreen(container: AppContainer, onBack: () -> Unit, onOpenNotFound: () -> Unit) {
    val scope = rememberCoroutineScope()
    val profile by container.malAccount.profile.collectAsState()
    var signIn by remember { mutableStateOf<MalSignIn>(MalSignIn.Idle) }
    val start = {
        // MAL only takes the "plain" PKCE method: the challenge is the verifier itself.
        val verifier = Pkce.generate().verifier.take(128)
        val state = Pkce.generate().nonce
        signIn = runCatching { MalSignIn.Browsing(MalOAuth.authorizeUrl(state, verifier), state, verifier) }
            .getOrElse { MalSignIn.Failed("MyAnimeList sign-in isn't set up in this build yet.") }
    }
    val s = signIn
    if (s is MalSignIn.Browsing || s is MalSignIn.Finishing) {
        var progress by remember { mutableStateOf(0) }
        Scaffold(
            topBar = {
                TopAppBar(
                    title = { Text("Sign in with MyAnimeList") },
                    navigationIcon = { TextButton(onClick = { signIn = MalSignIn.Idle }) { Text("‹ Cancel") } },
                )
            },
        ) { padding ->
            Column(Modifier.fillMaxSize().padding(padding)) {
                if (s is MalSignIn.Browsing) {
                    if (progress in 1..99) LinearProgressIndicator(progress = { progress / 100f }, modifier = Modifier.fillMaxWidth())
                    SsoWebView(
                        url = s.url,
                        redirectPrefix = MalOAuth.REDIRECT_URI,
                        modifier = Modifier.fillMaxSize(),
                        onProgress = { progress = it },
                        onRedirect = { url ->
                            when (val r = MalOAuth.readRedirect(url, s.state)) {
                                MalRedirect.Cancelled -> signIn = MalSignIn.Idle
                                is MalRedirect.Failed -> signIn = MalSignIn.Failed(r.message)
                                is MalRedirect.Code -> {
                                    signIn = MalSignIn.Finishing
                                    scope.launch {
                                        container.malAccount.connect(r.code, s.verifier)
                                            .onSuccess { signIn = MalSignIn.Idle }
                                            .onFailure { signIn = MalSignIn.Failed(SiteErrors.describe(it)) }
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
    DefaultsScaffold("MyAnimeList", onBack) {
        val user = profile
        if (user == null) {
            MalConnect(start, (s as? MalSignIn.Failed)?.message)
            return@DefaultsScaffold
        }
        val expired by container.malAccount.expired.collectAsState()
        val run by container.malSync.run.collectAsState()
        val lastSync by container.malStore.lastSyncAt.collectAsState(initial = null)
        val unmatched by container.malNotFound.collectAsState(initial = emptyList())
        val copies by produceState(emptyList<MalTagCopy>()) {
            container.malStore.records(MalInfo.COPY).collect { value = container.malInfo.copies().values.sortedWith(alphabetically { it.groupName }) }
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Avatar(user.pictureUrl, user.name, 44)
            Column(Modifier.weight(1f)) {
                Text("@${user.name}", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Muted(
                    when {
                        expired -> "Signed out by MyAnimeList"
                        lastSync != null -> "Connected · synced ${relativeTime(lastSync!!)}"
                        else -> "Connected"
                    },
                )
            }
            OutlinedButton(
                onClick = { scope.launch { container.malSyncNow() } },
                enabled = run !is HardcoverSyncRun.Running && !expired,
            ) { Text("Sync now") }
        }
        SyncLine(run, "volumes")
        if (expired) {
            Spacer(Modifier.height(12.dp))
            Surface(shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.errorContainer) {
                Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "MyAnimeList signed Dexxicon Reader out. Sign in again to keep syncing.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onErrorContainer,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = start) { Text("Sign in") }
                }
            }
        }
        val store = container.malStore
        GroupTitle("Sync to MyAnimeList")
        SiteSwitchRow(store, SiteSwitch.STATUS, "Reading status", "Reading, Completed, On hold, Dropped, Plan to read: manga and light novels on every server")
        SiteSwitchRow(store, SiteSwitch.PROGRESS, "Chapters and volumes read", "From your progress, as each volume or chapter is finished")
        SiteSwitchRow(store, SiteSwitch.RATINGS, "Scores", "Your stars as 1 to 10: 4½ stars is 9")
        GroupTitle("Lists")
        SiteSwitchRow(store, SiteSwitch.IN_COLLECTIONS, "MyAnimeList in Collections", "Your five status lists under Library › Collections")
        copies.forEach { copy ->
            Row(
                Modifier.fillMaxWidth().padding(vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                SiteBadge(SiteBrand.MYANIMELIST, 28)
                Column(Modifier.weight(1f)) {
                    Text(copy.groupName, style = MaterialTheme.typography.bodyLarge)
                    Muted(listOfNotNull("tag ${copy.tag}", "kept in step".takeIf { copy.keepInStep }).joinToString(" · "))
                }
                TextButton(onClick = { scope.launch { container.malInfo.stopCopy(copy.serverId, copy.groupId) } }) { Text("Stop") }
            }
        }
        GroupTitle("Reviews")
        SiteSwitchRow(store, SiteSwitch.REVIEWS, "Reviews on manga details", "The most helpful reviews, from AniList")
        GroupTitle("Matching")
        NavRow("Not found on MyAnimeList", "Series that don't sync yet", unmatched.size.toString(), onOpenNotFound)
        Disconnect(
            "Disconnect MyAnimeList", "Disconnect", "Disconnect MyAnimeList?",
            "Dexxicon Reader stops syncing and forgets your MyAnimeList sign-in. Your list on MyAnimeList stays as it is.",
        ) { scope.launch { container.malAccount.disconnect() } }
    }
}

@Composable
private fun ColumnScope.MalConnect(start: () -> Unit, failure: String?) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        SiteBadge(SiteBrand.MYANIMELIST, 40)
        Text("Connect MyAnimeList", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
    }
    Spacer(Modifier.height(6.dp))
    Muted("Keep your MyAnimeList manga list up to date from every server you read on.")
    Spacer(Modifier.height(18.dp))
    Points(MAL_POINTS)
    Spacer(Modifier.height(20.dp))
    if (MalOAuth.isConfigured) {
        Button(onClick = start, modifier = Modifier.fillMaxWidth()) { Text("Sign in with MyAnimeList") }
        Spacer(Modifier.height(10.dp))
        Muted("Opens myanimelist.net to sign in. You can disconnect any time.")
    } else {
        Surface(shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.surfaceContainer) {
            Muted("MyAnimeList sign-in isn't set up in this build yet.", Modifier.padding(14.dp))
        }
    }
    failure?.let {
        Spacer(Modifier.height(12.dp))
        Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
    }
}

// ---- Comic Vine and Metron (boards 10 and 13) ---------------------------------------------

/** The paste-a-key card both comic sites use, and Readwise (issue #796). */
@Composable
internal fun KeyCard(
    brand: SiteBrand,
    title: String,
    text: String,
    label: String,
    hint: String?,
    getLabel: String,
    getUrl: String,
    checkLabel: String,
    withName: Boolean,
    /** The line once the key works; with [savedMark], a tick goes before it. */
    savedLine: String = "Saved. It stays on this device.",
    savedMark: Boolean = false,
    onSave: suspend (key: String, name: String) -> Result<Unit>,
) {
    val scope = rememberCoroutineScope()
    val uri = LocalUriHandler.current
    var key by remember { mutableStateOf("") }
    var name by remember { mutableStateOf("") }
    var checking by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }
    var saved by remember { mutableStateOf(false) }
    Surface(shape = RoundedCornerShape(18.dp), color = MaterialTheme.colorScheme.surfaceContainer) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                SiteBadge(brand, 36)
                Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            }
            Muted(text)
            OutlinedTextField(
                value = key,
                onValueChange = { key = it; problem = null; saved = false },
                label = { Text(label) },
                placeholder = hint?.let { { Text("•••••••••••••••• $it") } },
                singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                modifier = Modifier.fillMaxWidth(),
            )
            if (withName) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Your Metron username") },
                    supportingText = { Text("For your reading lists: Metron doesn't say whose a token is") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedButton(onClick = { runCatching { uri.openUri(getUrl) } }) { Text(getLabel) }
                Button(
                    enabled = key.isNotBlank() && !checking,
                    onClick = {
                        checking = true
                        scope.launch {
                            onSave(key, name.trim())
                                .onSuccess { saved = true; key = "" }
                                .onFailure { problem = SiteErrors.describe(it) }
                            checking = false
                        }
                    },
                ) { Text(if (checking) "Checking…" else checkLabel) }
            }
            problem?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
            if (saved && savedMark) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(Icons.Filled.Check, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
                    Text(savedLine, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                }
            } else if (saved) {
                Muted(savedLine)
            }
        }
    }
}

@Composable
private fun NotAvailable(title: String, text: String) {
    Spacer(Modifier.height(18.dp))
    Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.tertiaryContainer) {
        Column(Modifier.fillMaxWidth().padding(14.dp)) {
            Text(
                "NOT AVAILABLE",
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onTertiaryContainer,
            )
            Spacer(Modifier.height(4.dp))
            Text(title, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onTertiaryContainer)
            Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onTertiaryContainer)
        }
    }
}

/** issue #586 — Settings › Comic Vine (board 10): a key, the switches, and what it can't do. */
@Composable
fun ComicVineSettingsScreen(container: AppContainer, onBack: () -> Unit, onOpenNotFound: () -> Unit) {
    val scope = rememberCoroutineScope()
    val profile by container.comicVineAccount.profile.collectAsState()
    val rejected by container.comicVineAccount.rejected.collectAsState()
    val unmatched by container.comicVineNotFound.collectAsState(initial = emptyList())
    var hint by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(profile) { hint = container.comicVineAccount.keyHint() }
    DefaultsScaffold("Comic Vine", onBack) {
        KeyCard(
            SiteBrand.COMIC_VINE,
            if (profile == null) "Add your Comic Vine key" else "Your Comic Vine key",
            "Comic Vine has no sign-in for apps. Each reader makes a free key on its site and pastes it here; it stays on this device.",
            "API key", hint, "Get a key", ComicVine.KEY_URL, "Check key", withName = false,
        ) { key, _ -> container.comicVineAccount.save(key, { container.comicVineApi.checkKey(it) }, "Comic Vine key") }
        if (rejected) {
            Text("Comic Vine turned the saved key down. Paste a new one.", color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(top = 8.dp))
        }
        val store = container.comicVineStore
        GroupTitle("What it adds")
        SiteSwitchRow(store, SiteSwitch.ISSUE_DETAILS, "Issue details", "Story arc, creators, characters and first appearances on comic issues")
        SiteSwitchRow(store, SiteSwitch.IN_COLLECTIONS, "Story arcs in Collections", "Arcs your comics belong to, in reading order, with the issues you're missing")
        NotAvailable("Lists, ratings, reviews, friends", "Comic Vine's API has nothing for your account, so there's nothing to sync or post")
        GroupTitle("Matching")
        NavRow("Not found on Comic Vine", "Issues without details yet", unmatched.size.toString(), onOpenNotFound)
        Spacer(Modifier.height(14.dp))
        Muted("Comic data from Comic Vine. Its terms allow non-commercial use, which a free app is, and ask for a link back wherever its data shows.")
        if (profile != null) {
            Disconnect("Remove key", "Remove", "Remove your Comic Vine key?", "Issue details and story arcs stop showing until you add a key again.") {
                scope.launch { container.comicVineAccount.remove() }
            }
        } else {
            Spacer(Modifier.height(24.dp))
        }
    }
}

/** issue #587 — Settings › Metron (board 13): your token, the switches and lists. */
@Composable
fun MetronSettingsScreen(container: AppContainer, onBack: () -> Unit, onOpenNotFound: () -> Unit) {
    val scope = rememberCoroutineScope()
    val profile by container.metronAccount.profile.collectAsState()
    val rejected by container.metronAccount.rejected.collectAsState()
    val unmatched by container.metronNotFound.collectAsState(initial = emptyList())
    var hint by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(profile) { hint = container.metronAccount.keyHint() }
    DefaultsScaffold("Metron", onBack) {
        profile?.let { user ->
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Avatar(null, user.name, 44)
                Column(Modifier.weight(1f)) {
                    Text(user.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    Muted("Token added")
                }
            }
            Spacer(Modifier.height(16.dp))
        }
        KeyCard(
            SiteBrand.METRON, "Your Metron token",
            "Metron signs apps in with a token. Make one under your account on metron.cloud and paste it here; it stays on " +
                "this device and you can revoke it there.",
            "API token", hint, "Make a token", Metron.TOKEN_HELP_URL, "Check token", withName = true,
        ) { key, name -> container.metronAccount.save(key, { container.metronApi.checkToken(it) }, name.ifBlank { "Metron account" }) }
        if (rejected) {
            Text("Metron turned the saved token down. Paste a new one.", color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(top = 8.dp))
        }
        val store = container.metronStore
        GroupTitle("Sync to Metron")
        SiteSwitchRow(store, SiteSwitch.STATUS, "Read issues", "Finished issues are marked read with the date, and added to your Metron collection")
        SiteSwitchRow(store, SiteSwitch.RATINGS, "Ratings", "Your stars on each issue. Metron keeps whole stars: 3½ becomes 4")
        GroupTitle("Lists")
        SiteSwitchRow(store, SiteSwitch.IN_COLLECTIONS, "Metron in Collections", "Pull list, wish list, your collection and reading lists")
        SiteSwitchRow(store, SiteSwitch.NEW_THIS_WEEK, "New this week on Home", "Issues out this week from series on your pull list")
        GroupTitle("Matching")
        NavRow("Not found on Metron", "Matched by Comic Vine ID, then series and number", unmatched.size.toString(), onOpenNotFound)
        Spacer(Modifier.height(14.dp))
        Muted(Metron.CREDIT + ".")
        if (profile != null) {
            Disconnect("Remove token", "Remove", "Remove your Metron token?", "Nothing more is sent to Metron. What's already there stays.") {
                scope.launch { container.metronAccount.remove() }
            }
        } else {
            Spacer(Modifier.height(24.dp))
        }
    }
}

// ---- Not found (all three) -----------------------------------------------------------------

/** One site's Not found list, with Find for each row. */
@Composable
fun SiteNotFoundScreen(container: AppContainer, site: ReadingSite, onBack: () -> Unit) {
    val rows: Flow<List<SiteUnmatched>> = when (site) {
        ReadingSite.MYANIMELIST -> container.malNotFound
        ReadingSite.COMIC_VINE -> container.comicVineNotFound
        ReadingSite.METRON -> container.metronNotFound
        ReadingSite.ANILIST -> container.aniListNotFound
    }
    val unmatched by rows.collectAsState(initial = emptyList())
    var finding by remember { mutableStateOf<SiteUnmatched?>(null) }
    DefaultsScaffold("Not found on ${site.label}", onBack) {
        Muted(
            when (site) {
                ReadingSite.MYANIMELIST ->
                    "These series didn't match by title and author, so they don't sync. Find each one on MyAnimeList, or leave it out."
                ReadingSite.COMIC_VINE ->
                    "These issues didn't match by series, year and number, so they have no Comic Vine details. Find each one, or leave it out."
                ReadingSite.METRON ->
                    "These issues didn't match by Comic Vine ID or by series and number, so they don't sync. Find each one on Metron, or leave it out."
                ReadingSite.ANILIST ->
                    "These series weren't found from their MyAnimeList match or by title, so they don't sync. Find each one on AniList, or leave it out."
            },
        )
        Spacer(Modifier.height(12.dp))
        if (unmatched.isEmpty()) Text("Everything matched so far.", style = MaterialTheme.typography.bodyMedium)
        unmatched.forEach { row ->
            Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(row.match.title, style = MaterialTheme.typography.bodyLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Muted(listOfNotNull(row.match.author, row.match.serverName).joinToString(" · "))
                }
                OutlinedButton(onClick = { finding = row }) { Text("Find") }
            }
            HorizontalDivider()
        }
    }
    finding?.let { row -> SiteFindSheet(container, site, row) { finding = null } }
}

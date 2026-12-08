package net.dexxicon.reader.shared.social

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.clickable
import androidx.compose.runtime.collectAsState
import kotlinx.coroutines.launch
import net.dexxicon.reader.core.data.social.HardcoverFriends
import net.dexxicon.reader.core.data.social.KavitaFriends
import net.dexxicon.reader.core.data.social.SocialKind
import net.dexxicon.reader.core.data.social.SocialLoad
import net.dexxicon.reader.core.data.sites.AniListFriends
import net.dexxicon.reader.core.serverapi.anilist.AniListOAuth
import net.dexxicon.reader.core.data.social.SocialReader
import net.dexxicon.reader.core.data.social.SocialRepository
import net.dexxicon.reader.core.data.social.SocialSource
import net.dexxicon.reader.core.data.sites.MalAccount
import net.dexxicon.reader.core.serverapi.hardcover.HardcoverOAuth
import net.dexxicon.reader.core.serverapi.mal.MalOAuth
import net.dexxicon.reader.shared.hardcover.Avatar
import net.dexxicon.reader.shared.hardcover.HardcoverLoadingLine
import net.dexxicon.reader.shared.hardcover.HardcoverProblem
import net.dexxicon.reader.shared.hardcover.Muted
import net.dexxicon.reader.shared.settings.DefaultsScaffold

private val CARD = RoundedCornerShape(16.dp)

/**
 * issue #569 — Friends: whose reviews and reading show in Social, server by server. Hardcover's
 * follows are made on hardcover.app; Kavita readers are followed here. Your reviews: Kavita's
 * own Share reviews switch per server (changed only when you flip it), and a link to your
 * Hardcover privacy default. Every part loads on its own.
 */
@Composable
fun FriendsScreen(repository: SocialRepository, malAccount: MalAccount, onBack: () -> Unit) {
    val mal by malAccount.profile.collectAsState()
    val sources by repository.sources.collectAsState(initial = null)
    val hardcover = remember { mutableStateOf<SocialLoad<HardcoverFriends?>>(SocialLoad.Loading) }
    val aniList = remember { mutableStateOf<SocialLoad<AniListFriends?>>(SocialLoad.Ready(null)) }
    val kavita = remember { mutableStateMapOf<String, SocialLoad<KavitaFriends>>() }
    var attempt by remember { mutableIntStateOf(0) }
    val scope = rememberCoroutineScope()
    val kavitaSources = sources.orEmpty().filter { it.kind == SocialKind.KAVITA }

    LaunchedEffect(attempt) {
        launch { hardcover.value = repository.hardcoverFriends() }
        // Shows once loaded: most people won't have AniList, so no loading line for it.
        launch { aniList.value = repository.aniListFriends() }
    }
    LaunchedEffect(kavitaSources, attempt) {
        kavitaSources.forEach { source ->
            if (kavita[source.id] !is SocialLoad.Ready) kavita[source.id] = SocialLoad.Loading
            launch { kavita[source.id] = repository.kavitaFriends(source) }
        }
    }
    val retry: () -> Unit = {
        repository.retryNow()
        attempt++
    }

    DefaultsScaffold("Friends", onBack) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.padding(bottom = 32.dp)) {
            Muted("Whose reviews and reading show in Social, server by server.")

            when (val load = hardcover.value) {
                SocialLoad.Loading -> HardcoverLoadingLine("Loading who you follow on Hardcover…")
                is SocialLoad.Failed -> HardcoverProblem("Couldn't load your Hardcover follows", load.message) { retry() }
                is SocialLoad.Ready -> load.value?.let { HardcoverPart(it) }
            }

            when (val load = aniList.value) {
                SocialLoad.Loading -> HardcoverLoadingLine("Loading who you follow on AniList…")
                is SocialLoad.Failed -> HardcoverProblem("Couldn't load your AniList follows", load.message) { retry() }
                is SocialLoad.Ready -> load.value?.let { AniListPart(it) }
            }

            mal?.name?.let { MalPart(it) }

            kavitaSources.forEach { source ->
                when (val load = kavita[source.id]) {
                    null, SocialLoad.Loading -> HardcoverLoadingLine("Loading readers on ${source.serverName}…")
                    is SocialLoad.Failed -> HardcoverProblem("Couldn't load readers on ${source.serverName}", load.message) { retry() }
                    is SocialLoad.Ready -> KavitaPart(
                        friends = load.value,
                        onFollow = { reader, on ->
                            scope.launch {
                                repository.follow(reader, on)
                                kavita[source.id] = SocialLoad.Ready(
                                    load.value.copy(readers = load.value.readers.map { if (it.id == reader.id) it.copy(following = on) else it }),
                                )
                            }
                        },
                    )
                }
            }

            YourReviews(
                repository = repository,
                hardcoverUser = (hardcover.value as? SocialLoad.Ready)?.value?.username,
                kavita = kavitaSources.mapNotNull { (kavita[it.id] as? SocialLoad.Ready)?.value },
                onShareChanged = { friends, on -> kavita[friends.source.id] = SocialLoad.Ready(friends.copy(shareReviews = on)) },
            )

            Muted(
                "Grimmory and BookOrbit join once they let readers share reviews. Calibre, Komga, Codex, Stump " +
                    "and OPDS catalogs don’t share reviews between readers.",
                Modifier.padding(top = 8.dp),
            )
        }
    }
}

@Composable
private fun SectionTitle(title: String, line: String? = null) {
    Column(Modifier.padding(top = 10.dp)) {
        Text(
            title.uppercase(),
            style = MaterialTheme.typography.labelLarge,
            letterSpacing = 1.2.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        line?.let { Muted(it) }
    }
}

/**
 * issue #602 — MyAnimeList doesn't give apps your friends (Jikan, which read them from your
 * profile, is gone), so this only opens them on myanimelist.net.
 */
@Composable
private fun MalPart(username: String) {
    val uriHandler = LocalUriHandler.current
    SectionTitle("MyAnimeList · $username", "MyAnimeList doesn’t share friends with apps")
    Surface(shape = CARD, color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth()
                .clickable(role = Role.Button, onClickLabel = "Open on myanimelist.net") {
                    runCatching { uriHandler.openUri(MalOAuth.friendsUrl(username)) }
                }
                .padding(horizontal = 14.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("Your friends on MyAnimeList", style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
            Icon(
                Icons.AutoMirrored.Filled.OpenInNew,
                contentDescription = null,
                modifier = Modifier.padding(start = 8.dp).size(18.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** issue #603 — the people you follow on AniList; following and unfollowing happen on anilist.co. */
@Composable
private fun AniListPart(friends: AniListFriends) {
    val uriHandler = LocalUriHandler.current
    SectionTitle("AniList · ${friends.username}", "Follow and unfollow on anilist.co")
    Surface(shape = CARD, color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
        Column {
            Row(
                Modifier.fillMaxWidth()
                    .clickable(role = Role.Button, onClickLabel = "Open on anilist.co") {
                        runCatching { uriHandler.openUri(AniListOAuth.followingUrl(friends.username)) }
                    }
                    .padding(horizontal = 14.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("People you follow", style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                Text(if (friends.more) "${friends.people.size}+" else friends.people.size.toString(), style = MaterialTheme.typography.titleSmall)
                Icon(
                    Icons.AutoMirrored.Filled.OpenInNew,
                    contentDescription = null,
                    modifier = Modifier.padding(start = 8.dp).size(18.dp),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            friends.people.take(MAX_LISTED).forEach { person ->
                Row(
                    Modifier.fillMaxWidth()
                        .clickable(role = Role.Button, onClickLabel = "Open ${person.name}’s profile on AniList") {
                            runCatching { uriHandler.openUri(AniListOAuth.profileUrl(person.name)) }
                        }
                        .padding(horizontal = 14.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Avatar(person.avatarUrl, person.name, 32)
                    Text(
                        person.name,
                        style = MaterialTheme.typography.bodyLarge,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(start = 10.dp).weight(1f),
                    )
                }
            }
            if (friends.people.size > MAX_LISTED) {
                Muted("and ${friends.people.size - MAX_LISTED}${if (friends.more) "+" else ""} more", Modifier.padding(start = 14.dp, bottom = 12.dp))
            }
            if (friends.people.isEmpty()) {
                Muted("You don’t follow anyone on AniList yet.", Modifier.padding(start = 14.dp, bottom = 12.dp))
            }
        }
    }
}

@Composable
private fun HardcoverPart(friends: HardcoverFriends) {
    val uriHandler = LocalUriHandler.current
    SectionTitle("Hardcover · @${friends.username}", "Follow and unfollow on hardcover.app")
    Surface(shape = CARD, color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
        Column {
            Row(
                Modifier.fillMaxWidth()
                    .clickable(role = Role.Button, onClickLabel = "Open on hardcover.app") {
                        runCatching { uriHandler.openUri(HardcoverOAuth.profileUrl(friends.username)) }
                    }
                    .padding(horizontal = 14.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("People you follow", style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                Text(friends.count.toString(), style = MaterialTheme.typography.titleSmall)
                Icon(
                    Icons.AutoMirrored.Filled.OpenInNew,
                    contentDescription = null,
                    modifier = Modifier.padding(start = 8.dp).size(18.dp),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            friends.people.take(MAX_LISTED).forEach { person ->
                val profile = person.handle?.let(HardcoverOAuth::profileUrl)
                Row(
                    Modifier.fillMaxWidth()
                        .clickable(enabled = profile != null, role = Role.Button, onClickLabel = "Open ${person.name}’s profile on Hardcover") {
                            profile?.let { runCatching { uriHandler.openUri(it) } }
                        }
                        .padding(horizontal = 14.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Avatar(person.avatarUrl, person.name, 32)
                    Column(Modifier.padding(start = 10.dp).weight(1f)) {
                        Text(person.name, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        person.handle?.let { Muted("@$it") }
                    }
                }
            }
            if (friends.count > MAX_LISTED) Muted("and ${friends.count - MAX_LISTED} more", Modifier.padding(start = 14.dp, bottom = 12.dp))
        }
    }
}

@Composable
private fun KavitaPart(friends: KavitaFriends, onFollow: (SocialReader, Boolean) -> Unit) {
    SectionTitle("Kavita · ${friends.source.serverName}", "Readers on this server")
    Surface(shape = CARD, color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(vertical = 4.dp)) {
            friends.readers.forEach { reader -> ReaderRow(reader, onFollow) }
            if (!friends.admin) {
                Muted(
                    if (friends.readers.isEmpty()) {
                        "Readers show here once you come across their reviews: open a series they reviewed. " +
                            "Kavita lets only its admins list every reader."
                    } else {
                        "Only readers whose reviews you’ve come across show here. Open a series they reviewed to add them."
                    },
                    Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                )
            } else if (friends.readers.isEmpty()) {
                Muted("No other readers on this server yet.", Modifier.padding(horizontal = 14.dp, vertical = 10.dp))
            }
        }
    }
}

@Composable
private fun ReaderRow(reader: SocialReader, onFollow: (SocialReader, Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Avatar(null, reader.name, 36)
        Column(Modifier.padding(start = 10.dp).weight(1f)) {
            Text(reader.name, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            reader.sharedReviews?.let { Muted(reviewCount(it)) }
        }
        if (reader.following) {
            OutlinedButton(onClick = { onFollow(reader, false) }) { Text("Following") }
        } else {
            Button(onClick = { onFollow(reader, true) }) { Text("Follow") }
        }
    }
}

/** "4 series reviews", or that they share none (Kavita's Share reviews is off by default). */
internal fun reviewCount(n: Int): String = when (n) {
    0 -> "No shared reviews"
    1 -> "1 series review"
    else -> "$n series reviews"
}

@Composable
private fun YourReviews(
    repository: SocialRepository,
    hardcoverUser: String?,
    kavita: List<KavitaFriends>,
    onShareChanged: (KavitaFriends, Boolean) -> Unit,
) {
    if (hardcoverUser == null && kavita.isEmpty()) return
    val uriHandler = LocalUriHandler.current
    val scope = rememberCoroutineScope()
    val problems = remember { mutableStateMapOf<String, String>() }
    val saving = remember { mutableStateMapOf<String, Boolean>() }
    SectionTitle("Your reviews", "Who sees them, where a server lets you choose")
    Surface(shape = CARD, color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(vertical = 4.dp)) {
            kavita.forEach { friends ->
                val id = friends.source.id
                Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Share reviews on ${friends.source.serverName}", style = MaterialTheme.typography.titleSmall)
                        Muted(
                            when (friends.shareReviews) {
                                null -> "This account is Read Only, so it can't change this."
                                true -> "Everyone on this server sees your series reviews."
                                false -> "Only you see your series reviews. Kavita starts with this off."
                            },
                        )
                        problems[id]?.let {
                            Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error, fontWeight = FontWeight.Medium)
                        }
                    }
                    Switch(
                        checked = friends.shareReviews == true,
                        enabled = friends.shareReviews != null && saving[id] != true,
                        onCheckedChange = { on ->
                            saving[id] = true
                            problems.remove(id)
                            scope.launch {
                                repository.setShareReviews(friends.source, on)
                                    .onSuccess { onShareChanged(friends, on) }
                                    .onFailure { problems[id] = it.message ?: "Couldn't change it." }
                                saving[id] = false
                            }
                        },
                        modifier = Modifier.padding(start = 12.dp),
                    )
                }
            }
            if (hardcoverUser != null) {
                Row(
                    Modifier.fillMaxWidth()
                        .clickable(role = Role.Button, onClickLabel = "Open on hardcover.app") {
                            runCatching { uriHandler.openUri("${HardcoverOAuth.WEB_URL}/account") }
                        }
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("Hardcover", style = MaterialTheme.typography.titleSmall)
                        Muted("Your Hardcover privacy setting decides. Change it in your account on hardcover.app.")
                    }
                    Icon(
                        Icons.AutoMirrored.Filled.OpenInNew,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

private const val MAX_LISTED = 20

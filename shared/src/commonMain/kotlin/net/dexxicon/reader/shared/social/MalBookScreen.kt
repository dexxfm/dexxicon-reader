package net.dexxicon.reader.shared.social

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import net.dexxicon.reader.core.data.hardcover.HardcoverLoad
import net.dexxicon.reader.core.data.sites.AniListMangaFriends
import net.dexxicon.reader.core.data.sites.MalBookDetails
import net.dexxicon.reader.core.data.sites.MalTrendingBook
import net.dexxicon.reader.core.data.sites.MalTrendingRepository
import net.dexxicon.reader.core.data.sites.MalTrendingRules
import net.dexxicon.reader.core.data.social.SocialLibraryLink
import net.dexxicon.reader.core.data.social.SocialLoad
import net.dexxicon.reader.core.designsystem.component.CoverImage
import net.dexxicon.reader.core.serverapi.mal.MalOAuth
import net.dexxicon.reader.core.serverapi.mal.MalRankingType
import net.dexxicon.reader.shared.hardcover.HardcoverLoadingLine
import net.dexxicon.reader.shared.hardcover.HardcoverProblem
import net.dexxicon.reader.shared.hardcover.Muted
import net.dexxicon.reader.shared.settings.DefaultsScaffold
import net.dexxicon.reader.shared.sites.AniListFriendsPanel
import net.dexxicon.reader.shared.sites.AniListReviewCard

private val PANEL = RoundedCornerShape(16.dp)

/**
 * issue #596 — a MyAnimeList manga you don't have open in your library, like Hardcover's
 * Trending book page: MyAnimeList's details, whether a server has it (searched by title),
 * Plan to read and Open on MyAnimeList, the synopsis, then the most helpful reviews from
 * AniList (#602), and the people you follow on AniList who have it (#603).
 */
@Composable
fun MalBookScreen(
    repository: MalTrendingRepository,
    /** issue #603 — the people you follow on AniList with this manga; null inside when off. */
    friends: suspend (malId: Int) -> HardcoverLoad<AniListMangaFriends?>,
    mangaId: Int,
    ranking: MalRankingType?,
    onBack: () -> Unit,
    onOpenBook: (SocialLibraryLink) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val uriHandler = LocalUriHandler.current
    var attempt by remember { mutableIntStateOf(0) }
    var shown by remember { mutableStateOf<MalTrendingBook?>(null) }
    var details by remember { mutableStateOf<SocialLoad<MalBookDetails>>(SocialLoad.Loading) }
    var library by remember { mutableStateOf<SocialLoad<SocialLibraryLink?>>(SocialLoad.Loading) }
    var status by remember { mutableStateOf<String?>(null) }
    var adding by remember { mutableStateOf(false) }
    var addProblem by remember { mutableStateOf<String?>(null) }
    var friendsHere by remember { mutableStateOf<AniListMangaFriends?>(null) }
    LaunchedEffect(mangaId) { shown = repository.shown(mangaId) }
    LaunchedEffect(mangaId, attempt) { friendsHere = (friends(mangaId) as? HardcoverLoad.Ready)?.value }
    LaunchedEffect(mangaId, attempt) {
        details = SocialLoad.Loading
        val loaded = repository.details(mangaId)
        details = loaded
        if (loaded is SocialLoad.Ready) {
            shown = loaded.value.book.copy(rank = shown?.rank ?: loaded.value.book.rank)
            status = loaded.value.yourStatus
        }
    }
    LaunchedEffect(mangaId, attempt, shown != null) {
        val book = shown ?: return@LaunchedEffect
        library = SocialLoad.Loading
        library = repository.findInLibrary(book)
    }
    val book = shown
    DefaultsScaffold(MalTrendingRules.heading(ranking, book?.rank ?: 0), onBack) {
        Column(verticalArrangement = Arrangement.spacedBy(14.dp), modifier = Modifier.padding(bottom = 32.dp)) {
            if (book == null) {
                when (val load = details) {
                    is SocialLoad.Failed -> HardcoverProblem("Couldn't load this manga", load.message) {
                        repository.retryNow()
                        attempt++
                    }
                    else -> HardcoverLoadingLine("Loading…")
                }
                return@Column
            }
            Row(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.Bottom) {
                Box(Modifier.width(96.dp)) {
                    CoverImage(coverUrl = book.coverUrl, contentDescription = null, aspectRatio = 2f / 3f)
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(book.title, style = MaterialTheme.typography.titleLarge, maxLines = 4, overflow = TextOverflow.Ellipsis)
                    MalTrendingRules.byLine(book)?.let { Muted(it) }
                    MalTrendingRules.statsLine(book)?.let { RatingLine(it, book.mean != null) }
                }
            }
            Surface(shape = PANEL, color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    when (val here = library) {
                        SocialLoad.Loading -> Row(verticalAlignment = Alignment.CenterVertically) {
                            CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                            Text("Looking for it on your servers…", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(start = 10.dp))
                        }
                        is SocialLoad.Ready -> {
                            val link = here.value
                            if (link != null) {
                                Text(
                                    MalTrendingRules.libraryLine(link, null),
                                    style = MaterialTheme.typography.titleSmall,
                                    color = MaterialTheme.colorScheme.primary,
                                )
                                Button(onClick = { onOpenBook(link) }, modifier = Modifier.fillMaxWidth()) { Text("Open book") }
                            } else {
                                Text("Not in your libraries. Your servers were searched by title.", style = MaterialTheme.typography.bodyMedium)
                            }
                        }
                        is SocialLoad.Failed -> Text(here.message, style = MaterialTheme.typography.bodyMedium)
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        if (status == null) {
                            val primary = (library as? SocialLoad.Ready)?.value == null
                            val add: () -> Unit = {
                                adding = true
                                addProblem = null
                                scope.launch {
                                    when (val result = repository.planToRead(book.id)) {
                                        is SocialLoad.Ready -> status = result.value
                                        is SocialLoad.Failed -> addProblem = result.message
                                        SocialLoad.Loading -> Unit
                                    }
                                    adding = false
                                }
                            }
                            val label = if (adding) "Adding…" else "Plan to read"
                            if (primary) {
                                Button(onClick = add, enabled = !adding, modifier = Modifier.weight(1f)) { Text(label) }
                            } else {
                                OutlinedButton(onClick = add, enabled = !adding, modifier = Modifier.weight(1f)) { Text(label) }
                            }
                        }
                        OutlinedButton(onClick = { runCatching { uriHandler.openUri(book.webUrl) } }, modifier = Modifier.weight(1f)) {
                            Text("Open on MyAnimeList")
                        }
                    }
                    val onList = status
                    when {
                        addProblem != null -> Text(addProblem.orEmpty(), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                        onList != null -> Muted("On your MyAnimeList list: $onList.")
                        else -> Muted("Plan to read puts it on your MyAnimeList list as Plan to read.")
                    }
                }
            }
            friendsHere?.let { AniListFriendsPanel(it) }
            book.synopsis?.takeIf { it.isNotBlank() }?.let { Description(it.trim()) }
            when (val load = details) {
                SocialLoad.Loading -> HardcoverLoadingLine("Loading reviews…")
                is SocialLoad.Failed -> HardcoverProblem("Couldn't load reviews", load.message) {
                    repository.retryNow()
                    attempt++
                }
                is SocialLoad.Ready -> {
                    val value = load.value
                    if (value.reviews.isNotEmpty()) {
                        Text(
                            "MOST HELPFUL ON ANILIST",
                            style = MaterialTheme.typography.labelLarge,
                            letterSpacing = 1.2.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(top = 4.dp),
                        )
                        val spoilers = remember(load) { mutableStateMapOf<Int, Boolean>() }
                        value.reviews.forEach { review ->
                            AniListReviewCard(review, spoilerShown = spoilers[review.id] == true, onShowSpoiler = { spoilers[review.id] = true })
                        }
                        value.aniListUrl?.let { url ->
                            TextButton(onClick = { runCatching { uriHandler.openUri(url) } }) { Text("More reviews on AniList") }
                        }
                    } else {
                        value.reviewsProblem?.let { Muted(it) }
                    }
                    TextButton(onClick = { runCatching { uriHandler.openUri(MalOAuth.reviewsUrl(book.id)) } }) { Text("Reviews on MyAnimeList") }
                }
            }
        }
    }
}

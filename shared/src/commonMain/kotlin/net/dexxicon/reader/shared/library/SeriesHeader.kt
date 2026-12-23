package net.dexxicon.reader.shared.library

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import net.dexxicon.reader.core.data.SeriesReview
import net.dexxicon.reader.core.data.social.SocialEntry
import net.dexxicon.reader.core.data.social.SocialLoad
import net.dexxicon.reader.core.designsystem.theme.passage
import net.dexxicon.reader.core.model.BookGroup
import net.dexxicon.reader.core.model.BookGroupKind
import net.dexxicon.reader.shared.catalog.ReviewTarget
import net.dexxicon.reader.shared.catalog.SectionHeader
import net.dexxicon.reader.shared.catalog.YourReviewSection
import net.dexxicon.reader.shared.di.AppContainer
import net.dexxicon.reader.shared.hardcover.HardcoverLoadingLine
import net.dexxicon.reader.shared.hardcover.HardcoverProblem
import net.dexxicon.reader.shared.social.FriendsSection

/**
 * issue #553 — the top of a Kavita series' screen: what the series is about, then your review
 * of it (Kavita reviews series, not single issues). Hidden for a Read Only account, which
 * Kavita doesn't let review.
 */
class SeriesHeaderState(
    private val container: AppContainer,
    val group: BookGroup,
    private val scope: CoroutineScope,
) {
    var about by mutableStateOf<String?>(null)
        private set
    /** Null until loaded, and when this account can't review here. */
    var review by mutableStateOf<SeriesReview?>(null)
        private set
    var serverName by mutableStateOf(group.serverName ?: "your server")
        private set
    /** issue #569 — reviews of this series by readers you follow on its server. */
    var friends by mutableStateOf<SocialLoad<List<SocialEntry>>>(SocialLoad.Loading)
        private set
    /** Whether you follow anyone on this series' server: only then is loading or a failure shown. */
    var followsHere by mutableStateOf(false)
        private set

    val target = ReviewTarget.Series(group.serverId, group.id, group.name, group.coverUrl)

    init {
        scope.launch {
            container.serverRepository.get(group.serverId)?.displayName?.let { serverName = it }
        }
        scope.launch { about = container.catalogRepository.groupAbout(group) }
        scope.launch {
            container.seriesReviews.load(group.serverId, group.id).onSuccess { review = it }
        }
        // issue #569 — on its own, so a slow server never holds up the series.
        scope.launch {
            container.social.following.collect { all -> followsHere = all.keys.any { it.startsWith("${group.serverId}::") } }
        }
        loadFriends()
        scope.launch {
            container.seriesReviews.edit(group.serverId, group.id).collect { edit ->
                if (edit != null) review = edit
            }
        }
    }

    fun loadFriends() {
        friends = SocialLoad.Loading
        scope.launch { friends = container.social.seriesFriends(group.serverId, group.id, group.name, group.coverUrl) }
    }

    companion object {
        /** The series in [scope] whose server reviews series, if any. */
        suspend fun reviewableSeries(container: AppContainer, scope: LibraryScope): BookGroup? {
            val groups = (scope as? LibraryScope.Groups)?.groups ?: return null
            return groups.firstOrNull { g ->
                g.kind == BookGroupKind.SERIES && container.serverRepository.get(g.serverId)?.type?.hasSeriesReviews == true
            }
        }
    }
}

/** The summary, a few lines of it until More: the series' books are what this screen is for. */
@Composable
private fun SeriesAbout(text: String) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    var overflows by remember { mutableStateOf(false) }
    Column {
        SectionHeader("About")
        Text(
            text,
            style = MaterialTheme.typography.bodyMedium.passage(),
            maxLines = if (expanded) Int.MAX_VALUE else ABOUT_LINES,
            overflow = TextOverflow.Ellipsis,
            onTextLayout = { if (!expanded) overflows = it.hasVisualOverflow },
            modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
        )
        if (overflows || expanded) {
            Text(
                if (expanded) "Less" else "More",
                color = MaterialTheme.colorScheme.primary,
                fontWeight = FontWeight.Bold,
                modifier = Modifier
                    .clickable(role = Role.Button) { expanded = !expanded }
                    .padding(vertical = 10.dp),
            )
        }
    }
}

private const val ABOUT_LINES = 4

@Composable
fun SeriesHeader(state: SeriesHeaderState, onShowReview: () -> Unit, onWriteReview: () -> Unit) {
    val about = state.about
    val review = state.review
    val friends = state.friends
    val showFriends = (friends as? SocialLoad.Ready)?.value?.isNotEmpty() == true || (friends !is SocialLoad.Ready && state.followsHere)
    if (about == null && review == null && !showFriends) return
    Column(Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(20.dp)) {
        about?.let { SeriesAbout(it) }
        review?.let {
            YourReviewSection(
                review = it.review,
                serverName = state.serverName,
                onShow = onShowReview,
                onWrite = onWriteReview,
                series = true,
                shared = true,
            )
        }
        if (showFriends) {
            when (friends) {
                is SocialLoad.Ready -> FriendsSection(friends.value)
                is SocialLoad.Failed -> HardcoverProblem("Couldn't load friends’ reviews", friends.message, state::loadFriends)
                SocialLoad.Loading -> HardcoverLoadingLine("Loading friends’ reviews…")
            }
        }
    }
}

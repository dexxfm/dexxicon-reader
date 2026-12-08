package net.dexxicon.reader.shared.social

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import net.dexxicon.reader.core.data.social.SocialEntry
import net.dexxicon.reader.core.data.social.SocialRules
import net.dexxicon.reader.core.data.social.SocialVerb
import net.dexxicon.reader.shared.hardcover.Avatar
import net.dexxicon.reader.shared.hardcover.Muted
import net.dexxicon.reader.shared.hardcover.Stars

/**
 * issue #569 — opens a friend's entry (their review screen). Provided once by the app, so book
 * details and series screens can show friends without passing a callback through every layer.
 */
val LocalOpenSocialEntry = staticCompositionLocalOf<(SocialEntry) -> Unit> { {} }

/**
 * issue #569 — FRIENDS on book details and a Kavita series: the people you follow with this
 * book — their reviews first, then who's reading or finished it. Nothing when there are none.
 */
@Composable
fun FriendsSection(entries: List<SocialEntry>, modifier: Modifier = Modifier) {
    if (entries.isEmpty()) return
    val open = LocalOpenSocialEntry.current
    Column(modifier, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Bottom) {
            Text(
                "FRIENDS",
                style = MaterialTheme.typography.labelLarge,
                letterSpacing = 1.2.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f),
            )
            Muted(SocialRules.summary(entries))
        }
        entries.forEach { entry ->
            if (entry.hasReview) FriendReviewCard(entry, onClick = { open(entry) }) else FriendActivityLine(entry, onClick = { open(entry) })
        }
    }
}

@Composable
private fun FriendReviewCard(entry: SocialEntry, onClick: () -> Unit) {
    var spoilerShown by remember(entry.key) { mutableStateOf(false) }
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        onClick = onClick,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(horizontal = 14.dp, vertical = 11.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                    Avatar(entry.person.avatarUrl, entry.person.name, 28)
                    Text(
                        entry.person.name,
                        style = MaterialTheme.typography.titleSmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(start = 8.dp).weight(1f, fill = false),
                    )
                    entry.rating?.let { Stars(it, Modifier.padding(start = 8.dp)) }
                }
                Muted(listOfNotNull(entry.source.kind.label, whenLabel(entry.at)).joinToString(" · "), Modifier.padding(start = 8.dp))
            }
            ReviewText(entry, spoilerShown, onShow = { spoilerShown = true }, maxLines = 6)
        }
    }
}

/** "Theo is reading it · 41% · Hardcover". */
@Composable
private fun FriendActivityLine(entry: SocialEntry, onClick: () -> Unit) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        onClick = onClick,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(Modifier.padding(horizontal = 14.dp, vertical = 11.dp), verticalAlignment = Alignment.CenterVertically) {
            Avatar(entry.person.avatarUrl, entry.person.name, 28)
            Text(
                buildAnnotatedString {
                    withStyle(SpanStyle(fontWeight = FontWeight.SemiBold)) { append(entry.person.name) }
                    append(" ")
                    append(activityText(entry))
                },
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.padding(start = 10.dp).weight(1f),
            )
            Muted(entry.source.kind.label, Modifier.padding(start = 8.dp))
            entry.rating?.let { Stars(it, Modifier.padding(start = 8.dp)) }
        }
    }
}

/** "is reading it · 41%", "finished it in 2025", "wants to read it". */
internal fun activityText(entry: SocialEntry): String = when (entry.verb) {
    SocialVerb.READING -> "is reading it" + (entry.progress?.let { " · $it%" } ?: "")
    SocialVerb.FINISHED -> "finished it" + (entry.finishedYear?.let { " in $it" } ?: "")
    SocialVerb.WANTS -> "wants to read it"
    SocialVerb.ON_HOLD -> "put it on hold"
    SocialVerb.DROPPED -> "dropped it"
    SocialVerb.REVIEWED, SocialVerb.REVIEWED_SERIES -> "reviewed it"
}

package net.dexxicon.reader.shared.social

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.datetime.TimeZone
import net.dexxicon.reader.core.data.social.SocialEntry
import net.dexxicon.reader.core.data.social.SocialRules
import net.dexxicon.reader.core.designsystem.component.CoverImage
import net.dexxicon.reader.shared.hardcover.Avatar
import net.dexxicon.reader.shared.hardcover.Muted
import net.dexxicon.reader.shared.hardcover.Stars
import net.dexxicon.reader.shared.settings.DefaultsScaffold

/**
 * issue #569 — a friend's review (or what they did with a book), in full: the book and where it
 * is in your library, their words, Open book and Write your review, then the other people you
 * follow with this book.
 */
@Composable
fun FriendReviewScreen(
    entry: SocialEntry?,
    others: List<SocialEntry>,
    onBack: () -> Unit,
    /** Opens the book or series in your library; null when it isn't there. */
    onOpenBook: (() -> Unit)?,
    /** Writes your own review of it; null where your server doesn't take reviews. */
    onWriteReview: (() -> Unit)?,
    onOpenOther: (SocialEntry) -> Unit,
) {
    val title = when {
        entry == null -> "Review"
        entry.hasReview -> "${entry.person.name}’s review"
        else -> entry.person.name
    }
    DefaultsScaffold(title, onBack) {
        if (entry == null) {
            Message("This is no longer here", "Go back to Social and pull down to load it again.")
            return@DefaultsScaffold
        }
        var spoilerShown by remember(entry.key) { mutableStateOf(false) }
        val uriHandler = LocalUriHandler.current
        Column(verticalArrangement = Arrangement.spacedBy(16.dp), modifier = Modifier.padding(bottom = 32.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                Box(Modifier.width(76.dp)) {
                    CoverImage(coverUrl = entry.coverUrl, contentDescription = null, aspectRatio = 2f / 3f)
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(entry.title, style = MaterialTheme.typography.titleLarge, maxLines = 3, overflow = TextOverflow.Ellipsis)
                    entry.author?.let { Muted(it) }
                    entry.library?.let { here ->
                        Text(
                            listOfNotNull("In your library", here.serverName).joinToString(" · "),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Avatar(entry.person.avatarUrl, entry.person.name, 40)
                Column(Modifier.padding(start = 12.dp).weight(1f)) {
                    Text(entry.person.name, style = MaterialTheme.typography.titleMedium)
                    Muted(
                        listOfNotNull(
                            "On ${entry.source.label}",
                            SocialRules.dateLabel(entry.at, TimeZone.currentSystemDefault()),
                        ).joinToString(" · "),
                    )
                }
                entry.rating?.let { Stars(it) }
            }
            if (entry.hasReview) {
                ReviewText(entry, spoilerShown, onShow = { spoilerShown = true }, maxLines = Int.MAX_VALUE)
            } else {
                Text(SocialRules.shortLine(entry), style = MaterialTheme.typography.bodyLarge)
            }
            if (onOpenBook != null || onWriteReview != null) Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                onOpenBook?.let { Button(onClick = it) { Text(if (entry.library?.seriesId != null) "Open series" else "Open book") } }
                onWriteReview?.let { OutlinedButton(onClick = it) { Text("Write your review") } }
            }
            entry.webUrl?.let { url ->
                TextButton(onClick = { runCatching { uriHandler.openUri(url) } }) { Text("Open on ${entry.source.kind.label}") }
            }
            if (others.isNotEmpty()) {
                Text(
                    "OTHER FRIENDS AND THIS BOOK",
                    style = MaterialTheme.typography.labelLarge,
                    letterSpacing = 1.2.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 8.dp),
                )
                others.forEach { other -> FriendLine(other, onClick = { onOpenOther(other) }) }
            }
        }
    }
}

/** One friend with a book, in a line: "Theo · Reading, 41% · Hardcover", stars at the end. */
@Composable
internal fun FriendLine(entry: SocialEntry, onClick: () -> Unit) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        onClick = onClick,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(Modifier.padding(horizontal = 14.dp, vertical = 11.dp), verticalAlignment = Alignment.CenterVertically) {
            Avatar(entry.person.avatarUrl, entry.person.name, 28)
            Column(Modifier.padding(start = 10.dp).weight(1f)) {
                Text(entry.person.name, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Muted(listOf(SocialRules.shortLine(entry), entry.source.kind.label).joinToString(" · "))
            }
            entry.rating?.let { Stars(it) }
        }
    }
}

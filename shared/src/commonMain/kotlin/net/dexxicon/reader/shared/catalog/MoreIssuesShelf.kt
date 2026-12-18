package net.dexxicon.reader.shared.catalog

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import net.dexxicon.reader.core.designsystem.component.CoverImage

/**
 * issue #784 — an issue's "More issues": the next one first (marked), then the ones before it,
 * and "All N", which opens the magazine. In the place of a book's "More in <series>".
 */
@Composable
internal fun MoreIssuesShelf(
    shelf: MoreIssues,
    onSeeAll: () -> Unit,
    onOpenBook: (serverId: String, bookId: String) -> Unit,
) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.weight(1f)) { SectionHeader("More issues") }
        TextButton(onClick = onSeeAll) { Text("All ${shelf.total}") }
    }
    Spacer(Modifier.height(8.dp))
    LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        items(shelf.issues, key = { it.bookId }) { issue ->
            val next = issue.bookId == shelf.next?.bookId
            Column(
                Modifier
                    .width(88.dp)
                    .clickable { onOpenBook(issue.serverId, issue.bookId) }
                    .semantics(mergeDescendants = true) {
                        contentDescription = listOfNotNull(issue.name, "next issue".takeIf { next }, "finished".takeIf { issue.read })
                            .joinToString(", ")
                    },
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                CoverImage(
                    coverUrl = issue.coverUrl,
                    contentDescription = null,
                    progress = if (issue.read) 1f else issue.progress,
                    aspectRatio = issue.coverAspect ?: (3f / 4f),
                )
                Text(
                    issue.name,
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 4.dp),
                )
                if (next) {
                    Text(
                        "Next issue",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
            }
        }
    }
}

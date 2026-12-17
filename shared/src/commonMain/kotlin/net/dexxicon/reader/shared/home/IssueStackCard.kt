package net.dexxicon.reader.shared.home

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import net.dexxicon.reader.core.designsystem.component.CoverImage
import net.dexxicon.reader.core.model.IssueText
import net.dexxicon.reader.core.model.ShelfSlot

/** issue #784 — what stacks an item with others on a pinned shelf: its server and magazine. */
internal fun OnDeckItem.stackKey(): String? = issue?.magazineId?.let { "$serverId::$it" }

/** A shelf place's list key: the book's, or the stacked magazine's. */
internal fun ShelfSlot<OnDeckItem>.key(): String = when (this) {
    is ShelfSlot.One -> "${item.serverId}:${item.bookId}"
    is ShelfSlot.Stack -> "stack:${items.first().serverId}:${items.first().bookId}"
}

/** "January to March 2025" for a stack ([items] newest first), else "3 issues". */
internal fun stackLine(items: List<OnDeckItem>): String {
    val newest = items.first().issue
    val oldest = items.last().issue
    return (if (newest != null && oldest != null) IssueText.range(oldest, newest) else null) ?: IssueText.count(items.size)
}

/**
 * issue #784 — several new issues of one magazine as one card: their covers stacked (newest on
 * top), "3 new", the magazine's name and the months they cover. Tapping it opens the magazine.
 */
@Composable
internal fun IssueStackCard(items: List<OnDeckItem>, onClick: () -> Unit) {
    val name = items.first().issue?.magazineName ?: items.first().title
    val line = stackLine(items)
    val fresh = "${items.size} new"
    Column(
        Modifier
            .width(120.dp)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics(mergeDescendants = true) { contentDescription = "$name, $fresh, $line" },
    ) {
        Box(Modifier.width(120.dp).height(164.dp)) {
            // Up to three covers, the oldest at the back.
            val shown = items.take(3).asReversed()
            shown.forEachIndexed { i, item ->
                val depth = shown.lastIndex - i
                Box(
                    Modifier
                        .offset(x = (depth * 10).dp, y = (4 + depth * 10).dp)
                        .width(92.dp)
                        .shadow(4.dp, RoundedCornerShape(5.dp)),
                ) {
                    CoverImage(item.coverUrl, contentDescription = null, aspectRatio = item.coverAspect ?: (3f / 4f))
                }
            }
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.primary,
                contentColor = MaterialTheme.colorScheme.onPrimary,
                modifier = Modifier.align(Alignment.TopEnd),
            ) {
                Text(
                    fresh,
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(horizontal = 9.dp, vertical = 3.dp),
                )
            }
        }
        Text(
            name,
            style = MaterialTheme.typography.bodyMedium,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = 6.dp),
        )
        Text(
            line,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

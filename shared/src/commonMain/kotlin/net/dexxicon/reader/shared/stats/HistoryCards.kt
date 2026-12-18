package net.dexxicon.reader.shared.stats

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.StarHalf
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.StarBorder
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import net.dexxicon.reader.core.data.stats.HistoryOverview
import net.dexxicon.reader.core.designsystem.component.ChoiceRow
import net.dexxicon.reader.core.model.Cawpile
import net.dexxicon.reader.core.model.CawpileKind
import net.dexxicon.reader.core.model.stats.CawpileKindSummary
import net.dexxicon.reader.core.model.stats.HistoryGoal
import net.dexxicon.reader.core.model.stats.HistoryRead
import net.dexxicon.reader.shared.cawpile.CawpileTexts

// issues #798, #799 — Stats › Me's Reading history and CAWPILE cards (canvas page history798,
// screens 1, 5 and 6).

/** A heading inside a card: `LATEST READS`. */
@Composable
internal fun SectionLabel(text: String, modifier: Modifier = Modifier) {
    Text(
        text,
        style = MaterialTheme.typography.labelLarge,
        fontWeight = FontWeight.Bold,
        letterSpacing = 1.sp,
        color = MaterialTheme.colorScheme.primary,
        modifier = modifier,
    )
}

/** Five stars, halves shown, in the stars' own gold; nothing for an unrated read. */
@Composable
internal fun HalfStars(rating: Double?, size: Dp = 14.dp, modifier: Modifier = Modifier) {
    if (rating == null || rating <= 0) return
    val tint = Hues.star()
    Row(modifier.clearAndSetSemantics { contentDescription = starsWords(rating) }) {
        for (i in 1..5) {
            val icon = when {
                rating >= i -> Icons.Filled.Star
                rating >= i - 0.5 -> Icons.AutoMirrored.Filled.StarHalf
                else -> Icons.Filled.StarBorder
            }
            Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(size))
        }
    }
}

/** A CAWPILE score in a tinted pill: `8.1`. */
@Composable
internal fun ScoreChip(score: Double, modifier: Modifier = Modifier, large: Boolean = false) {
    val colors = MaterialTheme.colorScheme
    Box(
        modifier
            .heightIn(min = if (large) 30.dp else 24.dp)
            .clip(RoundedCornerShape(50))
            .background(colors.primaryContainer)
            .padding(horizontal = if (large) 10.dp else 8.dp)
            .semantics { contentDescription = "CAWPILE ${Cawpile.format(score)}" },
        contentAlignment = Alignment.Center,
    ) {
        Text(
            Cawpile.format(score),
            fontSize = if (large) 15.sp else 13.sp,
            fontWeight = FontWeight.ExtraBold,
            color = colors.onPrimaryContainer,
        )
    }
}

/** A goal's bar: `Reading goal    23 of 30 books`. */
@Composable
internal fun GoalBar(goal: HistoryGoal) {
    val colors = MaterialTheme.colorScheme
    Column(Modifier.semantics(mergeDescendants = true) {}, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(Modifier.fillMaxWidth()) {
            Text("Reading goal", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
            Text("${formatCount(goal.reached)} of ${plural(goal.target, "book")}", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold)
        }
        Box(Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(4.dp)).background(colors.surfaceContainerHighest)) {
            val done = (goal.reached.toFloat() / goal.target).coerceIn(0f, 1f)
            if (done > 0f) Box(Modifier.fillMaxWidth(done).fillMaxHeight().clip(RoundedCornerShape(4.dp)).background(colors.primary))
        }
    }
}

/** A read in a short list: its cover, title, a line under it, and what's on the right. */
@Composable
internal fun ReadRow(
    read: HistoryRead,
    line: String,
    onClick: () -> Unit,
    coverWidth: Dp = 36.dp,
    trailing: @Composable () -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(onClickLabel = "Open this read of ${read.title}", onClick = onClick)
            .padding(vertical = 4.dp)
            .semantics(mergeDescendants = true) {},
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        SmallCover(read.coverUrl, Modifier.size(width = coverWidth, height = coverWidth * 1.45f).clip(RoundedCornerShape(5.dp)))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(read.title, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(line, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        trailing()
    }
}

/** issue #798 — Reading history on Stats › Me: this year so far, the goal and the latest reads. */
@Composable
internal fun ReadingHistoryCard(
    overview: HistoryOverview,
    label: String?,
    onOpenHistory: () -> Unit,
    onOpenRead: (HistoryRead) -> Unit,
) {
    StatCard {
        CardTitle("Reading history", trailing = label)
        Muted("${overview.year} so far")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            InsetFigure(formatCount(overview.books), "Books read", Modifier.weight(1f), accent = true)
            InsetFigure(formatCount(overview.rereads), "Re-reads", Modifier.weight(1f))
            InsetFigure(hoursShort(overview.seconds), "Reading", Modifier.weight(1f))
        }
        overview.goal?.let { GoalBar(it) }
        if (overview.latest.isNotEmpty()) {
            SectionLabel("LATEST READS", Modifier.padding(top = 4.dp))
            overview.latest.forEach { read ->
                ReadRow(read, latestLine(read, overview.year), onClick = { onOpenRead(read) }) { HalfStars(read.rating) }
            }
        }
        if (overview.offline) Muted("Offline: showing what was last loaded.")
        TextButton(onClick = onOpenHistory, modifier = Modifier.offset(x = (-12).dp)) {
            Text("See reading history", fontWeight = FontWeight.Bold)
        }
    }
}

/**
 * issue #799 — the CAWPILE card: the average for each letter, the highest and lowest, and the
 * top three books, fiction and non-fiction apart (a switch shows when both have scores).
 */
@Composable
internal fun CawpileCard(
    kinds: Map<CawpileKind, CawpileKindSummary>,
    label: String?,
    thisYear: Int,
    onOpenRead: (HistoryRead) -> Unit,
    onSeeScored: () -> Unit,
) {
    if (kinds.isEmpty()) return
    val colors = MaterialTheme.colorScheme
    val options = CawpileKind.entries.filter { it in kinds }
    var chosen by remember { mutableStateOf(options.first()) }
    val kind = if (chosen in kinds) chosen else options.first()
    val summary = kinds.getValue(kind)
    val slots = CawpileTexts.slots(kind)
    StatCard {
        CardTitle("CAWPILE", trailing = label)
        if (options.size > 1) {
            ChoiceRow(
                options = options,
                selected = kind,
                label = { "${CawpileTexts.kindName(it)} · ${kinds.getValue(it).books.size}" },
                onSelect = { chosen = it },
            )
        }
        Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(Cawpile.format(summary.average), fontSize = 40.sp, lineHeight = 44.sp, fontWeight = FontWeight.ExtraBold, color = colors.primary)
            Muted(cawpileAverageWords(summary, named = options.size == 1), Modifier.padding(bottom = 6.dp))
        }
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            slots.forEachIndexed { i, slot ->
                val value = summary.slots[i]
                Row(
                    Modifier.fillMaxWidth().semantics(mergeDescendants = true) {},
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Box(
                        Modifier.size(22.dp).clip(RoundedCornerShape(6.dp)).background(colors.primaryContainer),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(slot.letter.toString(), fontSize = 12.sp, fontWeight = FontWeight.ExtraBold, color = colors.onPrimaryContainer)
                    }
                    Text(slot.name, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.width(112.dp))
                    Box(Modifier.weight(1f).height(10.dp).clip(RoundedCornerShape(5.dp)).background(colors.surfaceContainerHighest)) {
                        Box(
                            Modifier
                                .fillMaxWidth((value / Cawpile.MAX).toFloat().coerceIn(0.02f, 1f))
                                .fillMaxHeight()
                                .clip(RoundedCornerShape(5.dp))
                                .background(if (i == summary.highest) colors.primary else colors.primary.copy(alpha = 0.45f)),
                        )
                    }
                    Text(
                        Cawpile.format(value),
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Bold,
                        textAlign = TextAlign.End,
                        modifier = Modifier.widthIn(min = 30.dp),
                    )
                }
            }
        }
        Muted(cawpileNote(summary))
        SectionLabel("YOUR HIGHEST SCORES", Modifier.padding(top = 2.dp))
        summary.books.take(TOP_SCORES).forEach { read ->
            ReadRow(read, scoredLine(read, kind, thisYear), onClick = { onOpenRead(read) }, coverWidth = 32.dp) {
                read.cawpile?.let { ScoreChip(it.score) }
            }
        }
        TextButton(onClick = onSeeScored, modifier = Modifier.offset(x = (-12).dp)) {
            Text("See scored reads", fontWeight = FontWeight.Bold)
        }
    }
}

private const val TOP_SCORES = 3

package net.dexxicon.reader.shared.stats

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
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
import androidx.compose.material.icons.automirrored.filled.MenuBook
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import net.dexxicon.reader.core.designsystem.component.CoverImage
import net.dexxicon.reader.core.model.Server
import net.dexxicon.reader.core.model.stats.FinishLatency
import net.dexxicon.reader.core.model.stats.FunnelComparison
import net.dexxicon.reader.core.model.stats.GenreTime
import net.dexxicon.reader.core.model.stats.PageTurner
import net.dexxicon.reader.core.model.stats.RatingSpread
import net.dexxicon.reader.core.model.stats.ReadingGoal
import net.dexxicon.reader.core.model.stats.ReadingRhythm
import net.dexxicon.reader.core.model.stats.ReadingSession
import net.dexxicon.reader.core.model.stats.ReadingTime

// issue #535 — Stats › Me's extra cards, in the order of the approved mockup ("1.8.0 More
// stats" › Stats · Me, more stats). Each takes numbers already added up across servers and an
// optional server-family label ("BookOrbit", "Grimmory") for cards only one family has.

private val INSET_SHAPE = RoundedCornerShape(14.dp)

/** Hues that stay apart from the theme's primary in a bar, lighter on a dark background. */
private object Hues {
    @Composable fun dark() = MaterialTheme.colorScheme.surface.luminance() < 0.5f
    @Composable fun orange() = if (dark()) Color(0xFFF0A24B) else Color(0xFFC46A12)
    @Composable fun blue() = if (dark()) Color(0xFF8FB4FF) else Color(0xFF3F63C4)
    @Composable fun star() = if (dark()) Color(0xFFF3C34F) else Color(0xFFB7860B)
}

@Composable
private fun Muted(text: String, modifier: Modifier = Modifier) {
    Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = modifier)
}

/** A big figure and its words beside it: `14  of 20 books in 2026`. */
@Composable
private fun Headline(value: String, words: String) {
    Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(value, fontSize = 30.sp, lineHeight = 34.sp, fontWeight = FontWeight.ExtraBold)
        Text(words, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(bottom = 4.dp))
    }
}

/** A small figure in a tinted box: a streak, a peak hour. */
@Composable
private fun InsetFigure(value: String, label: String, modifier: Modifier = Modifier, accent: Boolean = false) {
    Column(
        modifier
            .clip(INSET_SHAPE)
            .background(MaterialTheme.colorScheme.surfaceContainerHighest)
            .padding(horizontal = 12.dp, vertical = 10.dp)
            .semantics(mergeDescendants = true) {},
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Text(
            value,
            fontSize = 19.sp,
            lineHeight = 24.sp,
            fontWeight = FontWeight.Bold,
            color = if (accent) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
    }
}

/** A labelled bar: `Past 50%  ▇▇▇▇▇▇░░░  33`. */
@Composable
private fun BarRow(
    label: @Composable () -> Unit,
    labelWidth: Dp,
    fraction: Float,
    count: String,
    color: Color,
    barHeight: Dp,
    corner: Dp,
) {
    Row(
        Modifier.fillMaxWidth().semantics(mergeDescendants = true) {},
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(Modifier.width(labelWidth)) { label() }
        Box(
            Modifier
                .weight(1f)
                .height(barHeight)
                .clip(RoundedCornerShape(corner))
                .background(MaterialTheme.colorScheme.surfaceContainerHighest),
        ) {
            if (fraction > 0f) {
                Box(Modifier.fillMaxWidth(fraction.coerceIn(0.02f, 1f)).fillMaxHeight().clip(RoundedCornerShape(corner)).background(color))
            }
        }
        Text(count, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold, modifier = Modifier.widthIn(min = 24.dp))
    }
}

@Composable
private fun BarLabel(text: String) {
    Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
}

// ---- Reading goal -----------------------------------------------------------------------------

@Composable
internal fun GoalCard(goal: ReadingGoal, label: String?) {
    val colors = MaterialTheme.colorScheme
    StatCard {
        CardTitle("Reading goal", trailing = label)
        Headline(formatCount(goal.finished), "of ${plural(goal.goalBooks, "book")} in ${goal.year}")
        BoxWithConstraints(
            Modifier
                .fillMaxWidth()
                .height(20.dp)
                .clearAndSetSemantics {
                    contentDescription = "${goal.finished} of ${goal.goalBooks} books; on pace would be ${goal.expectedByNow.toInt()} by now"
                },
            contentAlignment = Alignment.CenterStart,
        ) {
            Box(Modifier.fillMaxWidth().height(12.dp).clip(RoundedCornerShape(6.dp)).background(colors.surfaceContainerHighest)) {
                if (goal.done > 0f) Box(Modifier.fillMaxWidth(goal.done).fillMaxHeight().clip(RoundedCornerShape(6.dp)).background(colors.primary))
            }
            Box(Modifier.offset(x = (maxWidth - 2.dp) * goal.pace).width(2.dp).fillMaxHeight().background(colors.onSurface))
        }
        Muted(goalLine(goal))
    }
}

// ---- Reading time -----------------------------------------------------------------------------

@Composable
internal fun ReadingTimeCard(time: ReadingTime, label: String?, note: String) {
    StatCard {
        CardTitle("Reading time", trailing = listOfNotNull(time.year.toString(), label).joinToString(" · "))
        Headline(formatReadingTime(time.seconds), "this year")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            InsetFigure(formatDays(time.currentStreak), "Current streak", Modifier.weight(1f), accent = true)
            InsetFigure(formatDays(time.longestStreak), "Longest streak", Modifier.weight(1f))
            InsetFigure(formatCount(time.daysRead), "Days read", Modifier.weight(1f))
        }
        DayGrid(time)
        Text(note, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** About the width of a short month name under the day grid. */
private val MONTH_LABEL_ROOM = 28.dp

@Composable
private fun DayGrid(time: ReadingTime) {
    val colors = MaterialTheme.colorScheme
    val shades = listOf(colors.surfaceContainerHighest, colors.primary.copy(alpha = 0.35f), colors.primary.copy(alpha = 0.65f), colors.primary)
    val active = time.weeks.sumOf { w -> w.count { it.level > 0 } }
    Column(
        Modifier.clearAndSetSemantics { contentDescription = "Days read in the last ${time.weeks.size} weeks: $active" },
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
            time.weeks.forEach { week ->
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    week.forEach { day ->
                        Box(
                            Modifier
                                .fillMaxWidth()
                                .height(9.dp)
                                .clip(RoundedCornerShape(2.dp))
                                .background(if (day.level < 0) Color.Transparent else shades[day.level.coerceIn(0, 3)]),
                        )
                    }
                }
            }
        }
        BoxWithConstraints(Modifier.fillMaxWidth().height(16.dp)) {
            val column = maxWidth / time.weeks.size.coerceAtLeast(1)
            var lastShown = -10
            time.months.forEach { (index, month) ->
                // Skip a label that would run into the one before it.
                if (index - lastShown < 3) return@forEach
                lastShown = index
                // A label near the right edge would run past the grid, so it ends with it instead.
                val nearEnd = column * (time.weeks.size - index) < MONTH_LABEL_ROOM
                Text(
                    monthName(month),
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.onSurfaceVariant,
                    softWrap = false,
                    maxLines = 1,
                    modifier = if (nearEnd) Modifier.align(Alignment.TopEnd) else Modifier.offset(x = column * index),
                )
            }
        }
    }
}

// ---- Recent sessions --------------------------------------------------------------------------

@Composable
internal fun RecentSessionsCard(
    sessions: List<ReadingSession>,
    label: String?,
    today: LocalDate,
    zone: TimeZone,
    onOpenBook: (serverId: String, bookId: String) -> Unit,
    onSeeAll: () -> Unit,
) {
    StatCard {
        CardTitle("Recent sessions", trailing = label)
        Column {
            sessions.forEachIndexed { i, session ->
                if (i > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                SessionBookRow(session, today, zone, onClick = { onOpenBook(session.serverId, session.bookId) })
            }
        }
        TextButton(onClick = onSeeAll, modifier = Modifier.offset(x = (-12).dp)) {
            Text("See all sessions", fontWeight = FontWeight.Bold)
        }
    }
}

/** A session with its book: cover, title, when and how long, and the progress it gained. */
@Composable
internal fun SessionBookRow(session: ReadingSession, today: LocalDate, zone: TimeZone, onClick: () -> Unit, detail: Boolean = false) {
    val colors = MaterialTheme.colorScheme
    val title = session.title ?: "Untitled"
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 60.dp)
            .clickable(onClickLabel = "Open $title", onClick = onClick)
            .padding(vertical = 6.dp)
            .semantics(mergeDescendants = true) {},
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        SmallCover(session.coverUrl, Modifier.size(width = 34.dp, height = 48.dp).clip(RoundedCornerShape(4.dp)))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            val line = formatWhen(session.startedAt, today, zone) + " · " + formatSessionLength(session.durationSeconds)
            Text(line, style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (detail) {
                sessionDetail(session).takeIf { it.isNotEmpty() }?.let {
                    Text(it, style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
        formatGain(session.gained)?.let {
            Text(it, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Bold, color = colors.primary)
        }
    }
}

/**
 * A row's small cover. Without a cover it's a plain book icon: [CoverImage]'s own "No Cover"
 * placeholder is made for shelf-sized covers and gets cut off at this size.
 */
@Composable
private fun SmallCover(coverUrl: String?, modifier: Modifier) {
    if (coverUrl != null) {
        CoverImage(coverUrl = coverUrl, contentDescription = null, modifier = modifier)
    } else {
        Box(modifier.background(MaterialTheme.colorScheme.surfaceVariant), contentAlignment = Alignment.Center) {
            Icon(
                Icons.AutoMirrored.Filled.MenuBook,
                contentDescription = null,
                modifier = Modifier.size(20.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

// ---- When you read ----------------------------------------------------------------------------

@Composable
internal fun RhythmCard(rhythm: ReadingRhythm, label: String?) {
    val colors = MaterialTheme.colorScheme
    val peak = rhythm.peakStart
    val max = rhythm.hourSeconds.max().coerceAtLeast(1)
    val blue = Hues.blue()
    StatCard {
        CardTitle("When you read", trailing = label)
        Row(
            Modifier
                .fillMaxWidth()
                .height(76.dp)
                .clearAndSetSemantics {
                    contentDescription = "Reading time by hour of day" + (peak?.let { ", most between ${formatHourRange(it)}" } ?: "")
                },
            horizontalArrangement = Arrangement.spacedBy(3.dp),
            verticalAlignment = Alignment.Bottom,
        ) {
            rhythm.hourSeconds.forEachIndexed { hour, seconds ->
                val inPeak = peak != null && (hour == peak || hour == (peak + 1) % 24)
                Box(
                    Modifier
                        .weight(1f)
                        .height((76.dp * (seconds.toFloat() / max)).coerceAtLeast(3.dp))
                        .clip(RoundedCornerShape(topStart = 3.dp, topEnd = 3.dp, bottomStart = 1.dp, bottomEnd = 1.dp))
                        .background(
                            when {
                                inPeak && seconds > 0 -> colors.primary
                                seconds > 0 -> blue
                                else -> colors.surfaceContainerHighest
                            },
                        ),
                )
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            listOf("12 am", "6 am", "12 pm", "6 pm", "11 pm").forEach {
                Text(it, style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant)
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            InsetFigure(peak?.let { formatHourRange(it) } ?: "–", "Peak hours", Modifier.weight(1f))
            InsetFigure(rhythm.favouriteWeekday?.let(::weekdayName) ?: "–", "Favourite day", Modifier.weight(1f))
        }
    }
}

// ---- How far you get --------------------------------------------------------------------------

@Composable
internal fun FunnelCard(funnel: FunnelComparison, label: String?) {
    val c = funnel.current
    val steps = listOf("Started" to c.started, "Past 25%" to c.past25, "Past 50%" to c.past50, "Past 75%" to c.past75, "Finished" to c.finished)
    val top = c.started.coerceAtLeast(1)
    val blue = Hues.blue()
    StatCard {
        CardTitle("How far you get", trailing = label)
        steps.forEachIndexed { i, (name, count) ->
            BarRow(
                label = { BarLabel(name) },
                labelWidth = 72.dp,
                fraction = count.toFloat() / top,
                count = formatCount(count),
                color = if (i == steps.lastIndex) MaterialTheme.colorScheme.primary else blue,
                barHeight = 22.dp,
                corner = 6.dp,
            )
        }
        finishRateLine(funnel)?.let { Muted(it) }
    }
}

// ---- Time to finish ---------------------------------------------------------------------------

@Composable
internal fun LatencyCard(latency: FinishLatency, label: String?) {
    val shown = shownLatencyBuckets(latency.buckets)
    val top = shown.maxOfOrNull { it.count }?.coerceAtLeast(1) ?: 1
    val orange = Hues.orange()
    StatCard {
        CardTitle("Time to finish", trailing = label)
        latency.typicalDays?.let { Headline(formatAboutDays(it), "usually") }
        shown.forEach { bucket ->
            BarRow(
                label = { BarLabel(latencyLabel(bucket)) },
                labelWidth = 96.dp,
                fraction = bucket.count.toFloat() / top,
                count = formatCount(bucket.count),
                color = orange,
                barHeight = 14.dp,
                corner = 5.dp,
            )
        }
        Muted("Days from starting a book to finishing it, for your ${plural(latency.finished, "finished book")}")
    }
}

// ---- Time by genre ----------------------------------------------------------------------------

@Composable
internal fun GenresTimeCard(genres: List<GenreTime>, label: String?) {
    val top = genres.firstOrNull()?.seconds?.coerceAtLeast(1) ?: 1
    val blue = Hues.blue()
    val colors = MaterialTheme.colorScheme
    StatCard {
        CardTitle("Time by genre", trailing = label)
        genres.forEach { genre ->
            Column(Modifier.semantics(mergeDescendants = true) {}, verticalArrangement = Arrangement.spacedBy(5.dp)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(genre.genre, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                    Text(formatReadingTime(genre.seconds), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold)
                }
                Box(Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(4.dp)).background(colors.surfaceContainerHighest)) {
                    Box(Modifier.fillMaxWidth((genre.seconds.toFloat() / top).coerceIn(0.02f, 1f)).fillMaxHeight().clip(RoundedCornerShape(4.dp)).background(blue))
                }
            }
        }
    }
}

// ---- Your ratings -----------------------------------------------------------------------------

@Composable
internal fun RatingsCard(ratings: RatingSpread, label: String?) {
    val average = ratings.average ?: return
    val top = ratings.counts.max().coerceAtLeast(1)
    val star = Hues.star()
    StatCard {
        CardTitle("Your ratings", trailing = label)
        Headline(formatRating(average), "average across ${plural(ratings.rated.toInt(), "rated book")}")
        for (stars in 5 downTo 1) {
            val count = ratings.counts.getOrElse(stars - 1) { 0L }
            BarRow(
                label = {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                        BarLabel(stars.toString())
                        Icon(Icons.Filled.Star, contentDescription = if (stars == 1) "star" else "stars", tint = star, modifier = Modifier.size(14.dp))
                    }
                },
                labelWidth = 40.dp,
                fraction = count.toFloat() / top,
                count = formatCount(count.toInt()),
                color = star,
                barHeight = 14.dp,
                corner = 5.dp,
            )
        }
    }
}

// ---- Page-turners -----------------------------------------------------------------------------

@Composable
internal fun PageTurnersCard(turners: List<PageTurner>, label: String?, onOpenBook: (serverId: String, bookId: String) -> Unit) {
    StatCard {
        CardTitle("Page-turners", trailing = label)
        Muted("Books you came back to sooner and read longer as you went")
        turners.forEach { turner ->
            Row(
                Modifier
                    .fillMaxWidth()
                    .clickable(onClickLabel = "Open ${turner.title}") { onOpenBook(turner.serverId, turner.bookId) }
                    .semantics(mergeDescendants = true) {},
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                SmallCover(turner.coverUrl, Modifier.size(width = 40.dp, height = 56.dp).clip(RoundedCornerShape(5.dp)))
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(turner.title, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text(pageTurnerDetail(turner), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Text(
                    turner.score.toString(),
                    fontSize = 20.sp,
                    fontWeight = FontWeight.ExtraBold,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.semantics { contentDescription = "Grip score ${turner.score}" },
                )
            }
        }
    }
}

// ---- Left out ---------------------------------------------------------------------------------

/** Servers whose reading stats this account may not see (Grimmory's stats permission). */
@Composable
internal fun MeLeftOutNote(servers: List<Server>) {
    if (servers.isEmpty()) return
    val colors = MaterialTheme.colorScheme
    val one = servers.size == 1
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(colors.surfaceContainer)
            .border(1.dp, colors.outlineVariant, RoundedCornerShape(16.dp))
            .padding(horizontal = 14.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Icon(Icons.Outlined.Info, contentDescription = null, tint = colors.onSurfaceVariant, modifier = Modifier.size(18.dp))
        Text(
            "${joinAnd(servers.map { it.displayName })} ${if (one) "isn’t" else "aren’t"} in the cards below: this account can’t see " +
                "reading stats there. An admin can turn on the stats permission.",
            style = MaterialTheme.typography.bodyMedium,
            color = colors.onSurfaceVariant,
        )
    }
}

/** A list of sessions in a card, with rules between them, as the Sessions screens show them. */
@Composable
internal fun SessionListCard(content: @Composable () -> Unit) {
    Surface(shape = RoundedCornerShape(20.dp), color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) { content() }
    }
}

@Composable
internal fun Gap(height: Dp) = Spacer(Modifier.height(height))

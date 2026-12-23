package net.dexxicon.reader.shared.hardcover

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.StarHalf
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.StarBorder
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import net.dexxicon.reader.core.data.hardcover.HardcoverBookPanel
import net.dexxicon.reader.core.data.hardcover.HardcoverGoalView
import net.dexxicon.reader.core.data.hardcover.HardcoverLoad
import net.dexxicon.reader.core.designsystem.theme.passage
import net.dexxicon.reader.core.serverapi.hardcover.HardcoverOAuth
import net.dexxicon.reader.core.serverapi.hardcover.HardcoverReview
import net.dexxicon.reader.shared.social.FriendsSection

/**
 * issue #568 — book details' Hardcover part as it loads: a quiet line while Hardcover is
 * asked (the rest of the page is already there), then the panel, or what went wrong with Retry.
 */
@Composable
fun HardcoverBookArea(load: HardcoverLoad<HardcoverBookPanel?>, onRetry: () -> Unit) {
    when (load) {
        HardcoverLoad.Loading -> HardcoverLoadingLine("Checking this book on Hardcover…")
        is HardcoverLoad.Failed -> HardcoverProblem("Couldn't load this book from Hardcover", load.message, onRetry)
        is HardcoverLoad.Ready -> load.value?.let { HardcoverBookSection(it) }
    }
}

/** A Hardcover part still loading: a small spinner and what it's waiting for. */
@Composable
internal fun HardcoverLoadingLine(text: String) {
    Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surfaceContainer) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp)
                .semantics(mergeDescendants = true) {},
            verticalAlignment = Alignment.CenterVertically,
        ) {
            CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
            Text(
                text,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 12.dp),
            )
        }
    }
}

/** A Hardcover part that failed: what failed, why, and Retry. */
@Composable
internal fun HardcoverProblem(title: String, reason: String, onRetry: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Surface(shape = RoundedCornerShape(16.dp), color = colors.errorContainer) {
        Column(Modifier.fillMaxWidth().padding(start = 14.dp, end = 6.dp, top = 12.dp, bottom = 4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Filled.CloudOff, contentDescription = null, tint = colors.onErrorContainer, modifier = Modifier.size(20.dp))
                Text(
                    title,
                    style = MaterialTheme.typography.titleSmall,
                    color = colors.onErrorContainer,
                    modifier = Modifier.padding(start = 10.dp),
                )
            }
            Text(
                reason,
                style = MaterialTheme.typography.bodyMedium,
                color = colors.onErrorContainer,
                modifier = Modifier.padding(start = 30.dp, top = 4.dp, end = 8.dp),
            )
            TextButton(onClick = onRetry, modifier = Modifier.align(Alignment.End)) { Text("Retry") }
        }
    }
}

/**
 * issue #568 — book details' Hardcover part: where the book stands on your Hardcover shelves,
 * then the 5 most-liked Hardcover reviews (spoilers hidden until Show).
 */
@Composable
fun HardcoverBookSection(panel: HardcoverBookPanel) {
    val uriHandler = LocalUriHandler.current
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        // issue #569 — people you follow on Hardcover with this book, before everyone else.
        FriendsSection(panel.friends, Modifier.padding(bottom = 10.dp))
        Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surfaceContainer) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Filled.Sync, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp))
                Text(
                    onHardcoverLine(panel),
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(start = 10.dp),
                )
            }
        }
        if (panel.reviews.isNotEmpty()) {
            Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.Bottom) {
                Text(
                    "MOST LIKED ON HARDCOVER",
                    style = MaterialTheme.typography.labelLarge,
                    letterSpacing = 1.2.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                )
                averageLine(panel)?.let { Muted(it) }
            }
            val shown = remember(panel) { mutableStateMapOf<Int, Boolean>() }
            panel.reviews.forEach { review ->
                ReviewCard(review, spoilerShown = shown[review.id] == true, onShowSpoiler = { shown[review.id] = true })
            }
            TextButton(onClick = { runCatching { uriHandler.openUri(panel.url) } }) {
                Text("More reviews on Hardcover")
            }
        }
    }
}

private fun onHardcoverLine(panel: HardcoverBookPanel) = buildAnnotatedString {
    append("On Hardcover: ")
    val status = panel.yourStatus
    if (status == null) {
        append("not on your shelves yet.")
        return@buildAnnotatedString
    }
    withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append(status) }
    append(".")
    val stars = panel.yourRating?.let { "${starsText(it)} ${if (it == 1.0) "star" else "stars"}" }
    when {
        stars != null && panel.yourReview -> append(" Your $stars and review are there too.")
        stars != null -> append(" Your $stars are there too.")
        panel.yourReview -> append(" Your review is there too.")
    }
}

private fun averageLine(panel: HardcoverBookPanel): String? {
    val average = panel.average ?: return null
    val rounded = (average * 10).toInt() / 10.0
    val count = panel.ratingsCount?.let { " · ${groupThousands(it)} ratings" }.orEmpty()
    return "$rounded average$count"
}

internal fun starsText(rating: Double): String =
    if (rating % 1.0 == 0.0) rating.toInt().toString() else rating.toString()

internal fun groupThousands(n: Int): String =
    n.toString().reversed().chunked(3).joinToString(",").reversed()

@Composable
internal fun ReviewCard(review: HardcoverReview, spoilerShown: Boolean, onShowSpoiler: () -> Unit) {
    var expanded by remember(review.id) { mutableStateOf(false) }
    val name = review.user?.name?.takeIf { it.isNotBlank() } ?: review.user?.username ?: "Hardcover reader"
    // issue #569 — the reviewer opens their hardcover.app profile, where you can follow them.
    val profile = review.user?.username?.takeIf { it.isNotBlank() }?.let(HardcoverOAuth::profileUrl)
    val uriHandler = LocalUriHandler.current
    Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surfaceContainer) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 11.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                // Name and stars take what's left after the date, so the date always sits at the end.
                Row(
                    Modifier.weight(1f).clip(RoundedCornerShape(14.dp)).clickable(
                        enabled = profile != null,
                        role = Role.Button,
                        onClickLabel = "Open $name’s profile on Hardcover",
                    ) { profile?.let { runCatching { uriHandler.openUri(it) } } },
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Avatar(review.user?.image?.url, name, 28)
                    Text(
                        name,
                        style = MaterialTheme.typography.titleSmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(start = 8.dp).weight(1f, fill = false),
                    )
                    review.rating?.takeIf { it > 0 }?.let { Stars(it, Modifier.padding(start = 8.dp)) }
                }
                reviewWhen(review.reviewedAt)?.let { Muted(it, Modifier.padding(start = 8.dp)) }
            }
            val text = review.text?.trim().orEmpty()
            if (review.hasSpoilers && !spoilerShown) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "This review gives away the plot.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = onShowSpoiler) { Text("Show") }
                }
            } else if (text.isNotEmpty()) {
                Text(
                    text,
                    style = MaterialTheme.typography.bodyMedium.passage(),
                    maxLines = if (expanded) Int.MAX_VALUE else 6,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.clickable(role = Role.Button, onClickLabel = if (expanded) "Show less" else "Show all") {
                        expanded = !expanded
                    },
                )
            }
        }
    }
}

/** Hardcover's half stars, as five star icons. */
@Composable
internal fun Stars(rating: Double, modifier: Modifier = Modifier) {
    val tint = MaterialTheme.colorScheme.primary
    Row(modifier.clearAndSetSemantics { contentDescription = "${starsText(rating)} out of 5 stars" }) {
        for (i in 1..5) {
            val icon = when {
                rating >= i -> Icons.Filled.Star
                rating >= i - 0.5 -> Icons.AutoMirrored.Filled.StarHalf
                else -> Icons.Filled.StarBorder
            }
            Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(14.dp))
        }
    }
}

private val MONTHS = listOf("Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec")

/** "Oct 2021" from Hardcover's "2021-10-08T00:00:00". */
internal fun reviewWhen(raw: String?): String? {
    if (raw == null || raw.length < 7) return null
    val year = raw.take(4).toIntOrNull() ?: return null
    val month = raw.substring(5, 7).toIntOrNull()?.takeIf { it in 1..12 } ?: return null
    return "${MONTHS[month - 1]} $year"
}

/**
 * issue #568 — READING GOALS at the top of Stats › Me: your active Hardcover goals, each with
 * its bar, pace and days left. Tapping opens your goals on hardcover.app.
 */
@Composable
fun HardcoverGoalsSection(load: HardcoverLoad<List<HardcoverGoalView>>, goalsUrl: String, onRetry: () -> Unit) {
    if (load is HardcoverLoad.Ready && load.value.isEmpty()) return
    val uriHandler = LocalUriHandler.current
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Bottom) {
            Text(
                "READING GOALS",
                style = MaterialTheme.typography.labelLarge,
                letterSpacing = 1.2.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f),
            )
            Muted("From Hardcover")
        }
        when (load) {
            HardcoverLoad.Loading -> {
                HardcoverLoadingLine("Loading your reading goals…")
                return@Column
            }
            is HardcoverLoad.Failed -> {
                HardcoverProblem("Couldn't load your reading goals", load.message, onRetry)
                return@Column
            }
            is HardcoverLoad.Ready -> load.value.forEach { goal -> GoalCard(goal) { runCatching { uriHandler.openUri(goalsUrl) } } }
        }
        Muted(
            "Hardcover counts the books it knows you finished, so these match your servers while " +
                "Settings › Hardcover syncs reading status.",
        )
    }
}

@Composable
private fun GoalCard(goal: HardcoverGoalView, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val behind = goal.ahead < 0 && !goal.reached
    val bar = if (behind) colors.tertiary else colors.primary
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = colors.surfaceContainer,
        modifier = Modifier.fillMaxWidth()
            .semantics(mergeDescendants = true) {
                contentDescription = "${goal.name}: ${goal.done} of ${goal.goal} ${goal.unit}, ${goal.pace}. Opens on hardcover.app"
            }
            .clickable(role = Role.Button, onClick = onClick),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(goal.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Muted(goal.condition)
            Row(verticalAlignment = Alignment.Bottom) {
                Text(goal.done.toString(), style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
                Text(
                    " of ${goal.goal} ${goal.unit}",
                    style = MaterialTheme.typography.bodyLarge,
                    color = colors.onSurfaceVariant,
                    modifier = Modifier.padding(bottom = 4.dp).weight(1f),
                )
                Text("${(goal.fraction * 100).toInt()}%", style = MaterialTheme.typography.titleMedium)
            }
            Box(Modifier.fillMaxWidth().height(10.dp).clip(RoundedCornerShape(5.dp)).background(colors.surfaceContainerHighest)) {
                if (goal.fraction > 0f) {
                    Box(Modifier.fillMaxWidth(goal.fraction).fillMaxHeight().clip(RoundedCornerShape(5.dp)).background(bar))
                }
            }
            Row {
                Text(
                    goal.pace,
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (behind) colors.tertiary else colors.primary,
                    modifier = Modifier.weight(1f),
                )
                Muted(goal.left)
            }
        }
    }
}

package net.dexxicon.reader.shared.catalog

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.todayIn
import net.dexxicon.reader.core.model.stats.BookReading
import net.dexxicon.reader.shared.stats.formatCount
import net.dexxicon.reader.shared.stats.formatReadingTime
import net.dexxicon.reader.shared.stats.formatShortDate
import kotlin.time.Clock
import kotlin.time.ExperimentalTime

/** The three boxes' figures: time read, sittings and the day the book was started. */
data class YourReadingFigures(val timeRead: String, val sittings: String, val started: String)

/** issue #535 — [reading]'s figures as "Your reading" shows them; null when there's nothing to show. */
fun yourReadingFigures(reading: BookReading?, today: LocalDate, zone: TimeZone): YourReadingFigures? {
    if (reading == null || reading.sittings <= 0) return null
    return YourReadingFigures(
        // A third of the row is too narrow for "1,234 h 05 m"; past 100 hours the minutes don't matter.
        timeRead = if (reading.totalSeconds >= 100 * 3600L) formatCount((reading.totalSeconds / 3600).toInt()) + " h" else formatReadingTime(reading.totalSeconds),
        sittings = formatCount(reading.sittings),
        started = reading.startedAt?.let { formatShortDate(it, today, zone) } ?: "–",
    )
}

/**
 * issue #535 — Book details' "Your reading": three boxes (time read, sittings, started) and a
 * "Show sessions" button that opens the book's full session list. Only BookOrbit and Grimmory
 * books with at least one session have it.
 */
@OptIn(ExperimentalTime::class)
@Composable
fun YourReadingSection(
    reading: BookReading?,
    onShowSessions: () -> Unit,
    today: LocalDate = Clock.System.todayIn(TimeZone.currentSystemDefault()),
    zone: TimeZone = TimeZone.currentSystemDefault(),
) {
    val figures = yourReadingFigures(reading, today, zone) ?: return
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        SectionHeader("Your reading")
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ReadingBox(figures.timeRead, "Time read", Modifier.weight(1f))
            ReadingBox(figures.sittings, "Sittings", Modifier.weight(1f))
            ReadingBox(figures.started, "Started", Modifier.weight(1f))
        }
        OutlinedButton(onClick = onShowSessions, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
            Icon(Icons.AutoMirrored.Filled.List, contentDescription = null, modifier = Modifier.size(18.dp))
            Text("Show sessions", fontWeight = FontWeight.Bold, modifier = Modifier.padding(start = 8.dp))
        }
    }
}

@Composable
private fun ReadingBox(value: String, label: String, modifier: Modifier = Modifier) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        modifier = modifier.semantics(mergeDescendants = true) {},
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(value, fontSize = 19.sp, lineHeight = 24.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
        }
    }
}

package net.dexxicon.reader.shared.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import net.dexxicon.reader.core.designsystem.component.ChoiceRow
import net.dexxicon.reader.core.datastore.BetweenIssues
import net.dexxicon.reader.core.datastore.StreamAsk
import net.dexxicon.reader.core.datastore.StreamScope
import net.dexxicon.reader.shared.di.AppContainer

/**
 * issue #612 — Settings › Book Defaults › Books › Comic and manga series (board 3): reading
 * straight on into the next issue, and the answers the questions on the way keep.
 */
@Composable
internal fun SeriesStreamSettingsSection(container: AppContainer) {
    val scope = rememberCoroutineScope()
    val settings by container.seriesStream.settings.collectAsState()
    val store = container.seriesStreamStore
    HorizontalDivider(Modifier.padding(vertical = 20.dp))
    Row(verticalAlignment = Alignment.CenterVertically) {
        SettingsSubsectionTitle("Comic and manga series")
        Surface(
            shape = RoundedCornerShape(10.dp),
            color = MaterialTheme.colorScheme.primaryContainer,
            contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
            modifier = Modifier.padding(start = 8.dp, bottom = 8.dp),
        ) {
            Text("NEW", style = MaterialTheme.typography.labelSmall, letterSpacing = 0.6.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp))
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Choice(
            "Continue to the next issue",
            "When you reach the last page, the next issue in the series opens.",
            StreamScope.entries,
            settings.scope,
            { scopeLabel(it) },
        ) { value -> scope.launch { store.setScope(value) } }
        Choice(
            "Between issues",
            "A summary page lets you mark the issue as finished and rate it before the next issue opens.",
            BetweenIssues.entries,
            settings.between,
            { betweenLabel(it) },
        ) { value -> scope.launch { store.setBetween(value) } }
        Choice(
            "Review page",
            "The full review page, shown when you stop reading a series.",
            StreamAsk.entries,
            settings.reviewPage,
            { askLabel(it) },
        ) { value -> scope.launch { store.setReviewPage(value) } }
        Choice(
            "Download the next issue",
            "Downloads the next issue while you read, so that it opens offline.",
            StreamAsk.entries,
            settings.download,
            { askLabel(it) },
        ) { value -> scope.launch { store.setDownload(value) } }
        Choice(
            "Issues on other servers",
            "When the next issue is only available on another of your servers.",
            StreamAsk.entries,
            settings.otherServers,
            { askLabel(it) },
        ) { value -> scope.launch { store.setOtherServers(value) } }
    }
}

@Composable
private fun <T> Choice(title: String, description: String, options: List<T>, selected: T, label: (T) -> String, onSelect: (T) -> Unit) {
    Column {
        SettingTitle(title)
        SettingDescription(description, Modifier.padding(top = 2.dp, bottom = 8.dp))
        ChoiceRow(options = options, selected = selected, label = label, onSelect = onSelect)
    }
}

internal fun scopeLabel(value: StreamScope): String = when (value) {
    StreamScope.OFF -> "Off"
    StreamScope.THIS_SERIES -> "This series"
    StreamScope.ALL_SERIES -> "All series"
}

internal fun betweenLabel(value: BetweenIssues): String = when (value) {
    BetweenIssues.SUMMARY -> "Summary page"
    BetweenIssues.DIRECT -> "Continue directly"
}

internal fun askLabel(value: StreamAsk): String = when (value) {
    StreamAsk.ASK -> "Ask"
    StreamAsk.ALWAYS -> "Always"
    StreamAsk.NEVER -> "Never"
}

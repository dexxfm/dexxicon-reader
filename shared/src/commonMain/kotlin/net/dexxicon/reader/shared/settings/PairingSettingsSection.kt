package net.dexxicon.reader.shared.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Headphones
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import net.dexxicon.reader.core.designsystem.component.ChoiceRow
import net.dexxicon.reader.core.datastore.PairDownload
import net.dexxicon.reader.core.datastore.PairMatchBy
import net.dexxicon.reader.core.datastore.PairSwitch
import net.dexxicon.reader.shared.di.AppContainer
import net.dexxicon.reader.shared.reader.readalong.ai.AiReadAlongText
import net.dexxicon.reader.shared.reader.readalong.ai.ReadAlongAi

/** issue #617 — Settings › Audiobooks › Books and their audiobooks. */
@Composable
internal fun PairingSettingsSection(container: AppContainer, onOpenPairs: () -> Unit) {
    val scope = rememberCoroutineScope()
    val settings by container.pairingSettings.collectAsState()
    val store = container.pairingStore
    val changed: (suspend () -> Unit) -> Unit = { change ->
        scope.launch {
            change()
            // What's paired may change with the settings: look again.
            container.audiobookPairs.forget()
        }
    }
    HorizontalDivider(Modifier.padding(vertical = 20.dp))
    SettingsSubsectionTitle("Books and their audiobooks")
    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        SettingRow(
            title = "Pair them automatically",
            subtitle = "Find each book's audiobook on any of your servers, so you can switch between reading and listening",
        ) {
            Switch(checked = settings.autoPair, onCheckedChange = { on -> changed { store.setAutoPair(on) } })
        }
        // issue #870 — Read Along (AI) in the Listen menu inside a paired book.
        if (ReadAlongAi.installed) {
            SettingRow(title = AiReadAlongText.SWITCH_TITLE, subtitle = AiReadAlongText.SWITCH_TEXT) {
                Switch(checked = settings.readAlongAi, onCheckedChange = { on -> scope.launch { store.setReadAlongAi(on) } })
            }
        }
        Column {
            SettingTitle("When you switch")
            SettingDescription(
                "Between the book and its audiobook, when the other one is further on",
                Modifier.padding(top = 2.dp, bottom = 8.dp),
            )
            ChoiceRow(
                options = PairSwitch.entries,
                selected = settings.onSwitch,
                label = {
                    when (it) {
                        PairSwitch.ASK -> "Ask"
                        PairSwitch.CURRENT -> "Chapter you're on"
                        PairSwitch.FURTHER -> "Further on"
                    }
                },
                onSelect = { value -> scope.launch { store.setOnSwitch(value) } },
            )
        }
        Column {
            SettingTitle("Match by")
            SettingDescription(
                "ISBN is exact; title and author also finds copies without one. Never the title alone.",
                Modifier.padding(top = 2.dp, bottom = 8.dp),
            )
            ChoiceRow(
                options = PairMatchBy.entries,
                selected = settings.matchBy,
                label = {
                    when (it) {
                        PairMatchBy.ISBN_ONLY -> "ISBN only"
                        PairMatchBy.ISBN_THEN_TITLE -> "ISBN, then title"
                    }
                },
                onSelect = { value -> changed { store.setMatchBy(value) } },
            )
        }
        Column {
            SettingTitle("Download both together")
            SettingDescription(
                "Whether making a paired book or audiobook available offline also saves the other",
                Modifier.padding(top = 2.dp, bottom = 8.dp),
            )
            ChoiceRow(
                options = PairDownload.entries,
                selected = settings.download,
                label = {
                    when (it) {
                        PairDownload.ASK -> "Ask"
                        PairDownload.BOTH -> "Both"
                        PairDownload.ONE_ONLY -> "Only that one"
                    }
                },
                onSelect = { value -> scope.launch { store.setDownload(value) } },
            )
        }
        SettingRow(
            title = "Audiobooks on their own in Library",
            subtitle = "Off shows a paired audiobook only with its book, marked with headphones",
        ) {
            Switch(checked = settings.audiobooksOnTheirOwn, onCheckedChange = { on -> scope.launch { store.setAudiobooksOnTheirOwn(on) } })
        }
        Row(
            Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .clickable(role = Role.Button, onClick = onOpenPairs),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f).padding(end = 12.dp)) {
                SettingTitle("Paired books")
                SettingDescription(pairsCountLine(settings.pairs.size, settings.pairedByHand))
            }
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** "14 pairs · 2 you paired by hand", for the Paired books row. */
internal fun pairsCountLine(pairs: Int, byHand: Int): String {
    val count = when (pairs) {
        0 -> "None yet"
        1 -> "1 pair"
        else -> "$pairs pairs"
    }
    return if (byHand > 0) "$count · $byHand you paired by hand" else count
}

/**
 * issue #617 — Settings › Audiobooks › Paired books: each book and its audiobook, found when
 * you opened one of them or paired by hand, with Unpair.
 */
@Composable
fun PairedBooksScreen(container: AppContainer, onBack: () -> Unit) {
    val scope = rememberCoroutineScope()
    val settings by container.pairingSettings.collectAsState()
    val servers by container.serverRepository.allServers.collectAsState(emptyList())
    val serverName: (String) -> String = { key ->
        val id = key.substringBefore("::")
        servers.firstOrNull { it.id == id }?.displayName.orEmpty()
    }
    DefaultsScaffold("Paired books", onBack) {
        SettingDescription(
            "Each book and its audiobook, found when you open one of them, and the ones you paired by hand. " +
                "Unpair keeps them apart; pair them again from the book's page.",
            Modifier.padding(bottom = 12.dp),
        )
        val pairs = settings.pairs
        if (pairs.isEmpty()) {
            Text(
                "No pairs yet. Open a book that's also an audiobook on one of your servers.",
                style = MaterialTheme.typography.bodyMedium,
            )
        }
        pairs.forEachIndexed { i, pair ->
            if (i > 0) HorizontalDivider()
            Row(
                Modifier.fillMaxWidth().padding(vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f).padding(end = 12.dp)) {
                    Text(pair.bookTitle.ifBlank { "A book" }, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                    SettingDescription(listOf("Book", serverName(pair.bookKey)).filter { it.isNotBlank() }.joinToString(" · "))
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 4.dp)) {
                        Icon(
                            Icons.Filled.Headphones,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Text(
                            listOf(pair.audioTitle.ifBlank { "Its audiobook" }, serverName(pair.audioKey))
                                .filter { it.isNotBlank() }.joinToString(" · "),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(start = 6.dp),
                        )
                    }
                    if (settings.byHand[pair.bookKey] == pair.audioKey) {
                        SettingDescription("Paired by hand", Modifier.padding(top = 2.dp))
                    }
                }
                OutlinedButton(onClick = { scope.launch { container.audiobookPairs.unpair(pair) } }) {
                    Text("Unpair")
                }
            }
        }
    }
}

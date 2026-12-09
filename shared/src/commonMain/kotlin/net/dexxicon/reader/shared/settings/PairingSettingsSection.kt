package net.dexxicon.reader.shared.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Switch
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import net.dexxicon.reader.core.designsystem.component.ChoiceRow
import net.dexxicon.reader.core.datastore.PairDownload
import net.dexxicon.reader.core.datastore.PairMatchBy
import net.dexxicon.reader.core.datastore.PairSwitch
import net.dexxicon.reader.shared.di.AppContainer

/** issue #617 — Settings › Audiobooks › Books and their audiobooks. */
@Composable
internal fun PairingSettingsSection(container: AppContainer) {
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
                "Whether making a paired book available offline also saves its audiobook",
                Modifier.padding(top = 2.dp, bottom = 8.dp),
            )
            ChoiceRow(
                options = PairDownload.entries,
                selected = settings.download,
                label = {
                    when (it) {
                        PairDownload.ASK -> "Ask"
                        PairDownload.BOTH -> "Both"
                        PairDownload.BOOK_ONLY -> "Book only"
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
        val byHand = settings.byHand.size
        if (byHand > 0) {
            SettingDescription(if (byHand == 1) "1 book paired or unpaired by hand" else "$byHand books paired or unpaired by hand")
        }
    }
}

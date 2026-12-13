package net.dexxicon.reader.shared.reader.readaloud

import net.dexxicon.reader.core.designsystem.theme.einkSheetScrim
import net.dexxicon.reader.core.designsystem.theme.EinkAwareSheetHandle
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Download
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import net.dexxicon.reader.shared.reader.readalong.NarrationLabels
import net.dexxicon.reader.shared.reader.readalong.NarrationOverlay
import net.dexxicon.reader.shared.reader.readalong.NarrationPlace
import net.dexxicon.reader.shared.reader.readalong.ReadAlongUiState
import net.dexxicon.reader.shared.reader.readalong.readAlongDuration

/** "about 18 m left in this chapter" — a device voice's time left is an estimate. */
internal fun readAloudLeft(state: ReadAlongUiState): String =
    "about ${readAlongDuration(state.chapterLeftSeconds)} left in this chapter"

/** The voice being used, for the bar: "English (UK) · Voice 1", else the phone's default. */
internal fun readAloudVoiceLabel(controller: ReadAloudController, voices: List<ReadAloudVoice>, picks: Map<String, String>): String? {
    val language = controller.readingLanguage
    val chosen = ReadAloudVoices.chosen(voices, picks, language)
    val groups = ReadAloudVoices.groups(voices, language)
    val row = (groups.onThisPhone + groups.needsInternet).firstOrNull { it.voice.id == chosen?.id }
    return row?.title ?: ReadAloudVoices.languages(voices)
        .firstOrNull { it.first == ReadAloudVoices.baseLanguage(language) }
        ?.second
}

/**
 * issue #611 — read aloud's bar, pill and options: read-along's (#495), titled "Read aloud", with
 * the voice in the bar and a Voice row at the top of the options.
 */
@Composable
fun ReadAloudOverlay(
    controller: ReadAloudController,
    chromeVisible: Boolean,
    coverUrl: String?,
    bookTitle: String,
    place: NarrationPlace,
    modifier: Modifier = Modifier,
) {
    val voices by controller.voices.collectAsState()
    val picks by controller.picks.collectAsState()
    controller.chosenLanguage.collectAsState().value
    val voiceLabel = readAloudVoiceLabel(controller, voices, picks)
    var showVoices by remember { mutableStateOf(false) }
    NarrationOverlay(
        controller = controller,
        labels = NarrationLabels(
            title = "Read aloud",
            detail = { state -> state.error ?: listOfNotNull(voiceLabel, readAloudLeft(state)).joinToString(" · ") },
            pill = { state ->
                if (state.playing) {
                    "About ${readAlongDuration(state.chapterLeftSeconds)} left"
                } else {
                    listOfNotNull("Paused", state.chapter).joinToString(" · ")
                }
            },
            pillDescription = { state ->
                if (state.playing) {
                    "Pause reading aloud, about ${readAlongDuration(state.chapterLeftSeconds)} left in this chapter"
                } else {
                    "Read aloud from where it stopped"
                }
            },
            optionsButton = "Read aloud options",
            optionsTitle = "Read aloud",
            optionsSubtitle = listOf(bookTitle.takeIf { it.isNotBlank() }, "your device's voice")
                .filterNotNull().joinToString(" · "),
            keepScreenOnDetail = "While the book is read aloud",
        ),
        chromeVisible = chromeVisible,
        coverUrl = coverUrl,
        place = place,
        modifier = modifier,
        extraOptions = {
            Row(
                Modifier
                    .fillMaxWidth()
                    .heightIn(min = 44.dp)
                    .clickable(onClickLabel = "Choose a voice") { showVoices = true },
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text("Voice", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                Text(
                    voiceLabel ?: "Phone's default",
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1.6f, fill = false),
                )
                Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null)
            }
        },
    )
    if (showVoices) {
        ReadAloudVoiceSheet(controller, onDismiss = { showVoices = false })
    }
}

/**
 * issue #611 — the voice picker: the language (the book's, unless another is chosen), then every
 * voice the phone has for it — the ones on the phone, then the ones that need internet — and a
 * way to get more.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ReadAloudVoiceSheet(controller: ReadAloudController, onDismiss: () -> Unit) {
    val voices by controller.voices.collectAsState()
    val picks by controller.picks.collectAsState()
    val chosenLanguage by controller.chosenLanguage.collectAsState()
    val language = chosenLanguage ?: controller.readingLanguage
    val groups = ReadAloudVoices.groups(voices, language)
    val chosen = ReadAloudVoices.chosen(voices, picks, language)
    val languages = ReadAloudVoices.languages(voices)
    val languageName = languages.firstOrNull { it.first == ReadAloudVoices.baseLanguage(language) }?.second
        ?: language ?: "Your phone's language"
    ModalBottomSheet(scrimColor = einkSheetScrim(), dragHandle = EinkAwareSheetHandle, onDismissRequest = onDismiss) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(start = 24.dp, end = 24.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text("Voice", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.ExtraBold)
            var languageOpen by remember { mutableStateOf(false) }
            Box {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .heightIn(min = 44.dp)
                        .clickable(enabled = languages.size > 1, onClickLabel = "Choose a language") { languageOpen = true },
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text("Language", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                    Text(
                        languageName + if (chosenLanguage == null) ", from the book" else "",
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (languages.size > 1) Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null)
                }
                DropdownMenu(expanded = languageOpen, onDismissRequest = { languageOpen = false }) {
                    languages.forEach { (code, name) ->
                        DropdownMenuItem(
                            text = { Text(name) },
                            onClick = {
                                controller.chooseLanguage(code)
                                languageOpen = false
                            },
                        )
                    }
                }
            }
            HorizontalDivider()
            VoiceRow(
                title = "Phone's default",
                subtitle = "The voice your phone's settings pick for this language",
                selected = chosen == null,
                onClick = { controller.clearVoice(language) },
            )
            if (groups.onThisPhone.isNotEmpty()) {
                GroupLabel("On this phone")
                groups.onThisPhone.forEach { row ->
                    VoiceRow(row.title, row.subtitle, selected = row.voice.id == chosen?.id) { controller.chooseVoice(row.voice) }
                }
            }
            if (groups.needsInternet.isNotEmpty()) {
                GroupLabel("Needs internet")
                groups.needsInternet.forEach { row ->
                    VoiceRow(row.title, row.subtitle, selected = row.voice.id == chosen?.id) { controller.chooseVoice(row.voice) }
                }
            }
            if (voices.isEmpty()) {
                Text(
                    "Your phone's voices are loading.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            HorizontalDivider()
            if (controller.canGetMoreVoices) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .heightIn(min = 44.dp)
                        .clickable { controller.getMoreVoices() },
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Icon(Icons.Filled.Download, contentDescription = null)
                    Text("Get more voices", style = MaterialTheme.typography.titleMedium)
                }
            } else {
                Text(
                    "Get more voices in Settings › Accessibility › Spoken Content › Voices.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun GroupLabel(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(top = 4.dp),
    )
}

@Composable
private fun VoiceRow(title: String, subtitle: String, selected: Boolean, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 52.dp)
            .selectable(selected = selected, role = Role.RadioButton, onClick = onClick),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        RadioButton(selected = selected, onClick = null)
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

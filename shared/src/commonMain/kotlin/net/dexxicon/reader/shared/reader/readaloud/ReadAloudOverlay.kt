package net.dexxicon.reader.shared.reader.readaloud

import net.dexxicon.reader.core.designsystem.theme.einkSheetScrim
import net.dexxicon.reader.core.designsystem.theme.EinkAwareSheetHandle
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.ExposedDropdownMenuAnchorType
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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

/** The voice being used, for the bar: "English (UK) · Voice 1", else the language. */
internal fun readAloudVoiceLabel(
    voices: List<ReadAloudVoice>,
    picks: Map<String, String>,
    language: String?,
    phoneLanguage: String?,
    online: Boolean,
): String? {
    val speaking = ReadAloudVoices.speaking(voices, picks, language, phoneLanguage, online)
    val row = ReadAloudVoices.groups(voices, language).all.firstOrNull { it.voice.id == speaking?.id }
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
    val online by controller.online.collectAsState()
    val asking by controller.asking.collectAsState()
    controller.chosenLanguage.collectAsState().value
    val voiceLabel = readAloudVoiceLabel(voices, picks, controller.readingLanguage, controller.phoneLanguage, online == true)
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
    if (asking) {
        OnlineVoicesDialog(onAnswer = controller::answerOnline, onDismiss = controller::dismissOnline)
    }
}

/**
 * issue #758 — asked once, the first time a book is read aloud on a phone with online voices: they
 * sound the best, but the book's text leaves the phone.
 */
@Composable
internal fun OnlineVoicesDialog(onAnswer: (online: Boolean) -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Choose how it sounds") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                Text(
                    "Online voices sound the most natural. To make the sound, each sentence of the book is sent to your " +
                        "phone's speech service, and it uses data.",
                )
                Text("Voices on this phone work offline, and nothing leaves your phone.")
                Text("You can change this later under Voice.")
            }
        },
        confirmButton = { TextButton(onClick = { onAnswer(true) }) { Text("Use online voices") } },
        dismissButton = { TextButton(onClick = { onAnswer(false) }) { Text("Use this phone's voices") } },
    )
}

/**
 * issue #611 — the voice picker. issue #757 — one menu picks a language and country ("English
 * (United States)"); below it the best voices of that entry, then all of its voices: the ones on
 * the phone, the ones that need internet, the ones still to download. issue #764 — the menu is
 * the language read aloud in, for every book (the phone's until one is chosen), and so is the
 * language of a voice chosen; the book's own language isn't asked.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ReadAloudVoiceSheet(controller: ReadAloudController, onDismiss: () -> Unit) {
    val voices by controller.voices.collectAsState()
    val picks by controller.picks.collectAsState()
    controller.chosenLanguage.collectAsState().value
    val language = controller.readingLanguage
    val engineLabel by controller.engineLabel.collectAsState()
    val engineNote by controller.engineNote.collectAsState()
    val online by controller.online.collectAsState()
    val downloading by controller.downloading.collectAsState()
    val note by controller.voiceNote.collectAsState()
    LaunchedEffect(controller) { controller.refreshVoices() }
    val chosen = ReadAloudVoices.chosen(voices, picks, language)
    val phoneBase = ReadAloudVoices.baseLanguage(controller.phoneLanguage)
    val locales = ReadAloudVoices.locales(voices, controller.phoneLanguage)
    fun listed(code: String?) = code?.takeIf { locales.any { it.code == code } }
    // The voice picked, else the language chosen, else the voice heard.
    val locale = listed(ReadAloudVoices.localeOf(chosen?.language))
        ?: listed(ReadAloudVoices.localeOf(language))
        ?: listed(ReadAloudVoices.localeOf(controller.speakingVoice()?.language))
        ?: locales.firstOrNull { ReadAloudVoices.baseLanguage(it.code) == ReadAloudVoices.baseLanguage(language) }?.code
        ?: locales.firstOrNull()?.code
    val rows = ReadAloudVoices.groups(voices, locale)
        .let { g ->
            fun List<ReadAloudVoiceRow>.here() = filter { ReadAloudVoices.localeOf(it.voice.language) == locale }
            ReadAloudVoiceGroups(g.onThisPhone.here(), g.needsInternet.here(), g.toDownload.here())
        }
    fun titleOf(voice: ReadAloudVoice?) = rows.all.firstOrNull { it.voice.id == voice?.id }?.let(ReadAloudVoices::shortTitle)
    ModalBottomSheet(scrimColor = einkSheetScrim(), dragHandle = EinkAwareSheetHandle, onDismissRequest = onDismiss) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(start = 24.dp, end = 24.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text("Voice", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.ExtraBold)
            // issue #764 — Android phones can have more than one speech engine; the phone's settings choose it.
            engineLabel?.let {
                Text("Voices from $it", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            // issue #773 — Samsung keeps its own engine for Samsung's apps, even when it's the phone's choice.
            engineNote?.let {
                Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (locales.isNotEmpty()) {
                var menuOpen by remember { mutableStateOf(false) }
                ExposedDropdownMenuBox(expanded = menuOpen, onExpandedChange = { menuOpen = it }) {
                    OutlinedTextField(
                        value = locales.firstOrNull { it.code == locale }?.name.orEmpty(),
                        onValueChange = {},
                        readOnly = true,
                        label = { Text("Language and country") },
                        trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = menuOpen) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth().menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable),
                    )
                    ExposedDropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                        val (phone, others) = locales.partition { ReadAloudVoices.baseLanguage(it.code) == phoneBase }
                        listOf("Your phone's language" to phone, "Other languages" to others).forEach { (heading, entries) ->
                            if (entries.isEmpty()) return@forEach
                            if (phone.isNotEmpty()) MenuHeading(heading)
                            entries.forEach { entry ->
                                DropdownMenuItem(
                                    text = { Text(entry.name) },
                                    trailingIcon = if (entry.code == locale) {
                                        { Icon(Icons.Filled.Check, contentDescription = "Showing") }
                                    } else {
                                        null
                                    },
                                    onClick = {
                                        menuOpen = false
                                        controller.chooseLanguage(entry.code)
                                    },
                                )
                            }
                        }
                    }
                }
            }
            note?.let {
                Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
            }
            if (locale != null) {
                GroupLabel("Best")
                BestRow(controller, voices, locale, online = true, chosen, titleOf(ReadAloudVoices.bestIn(voices, locale, online = true)))
                BestRow(controller, voices, locale, online = false, chosen, titleOf(ReadAloudVoices.bestIn(voices, locale, online = false)))
                // issue #758 — iOS only lets its own Settings download voices, and comes with poor ones.
                if (!controller.canGetMoreVoices &&
                    ReadAloudVoices.bestIn(voices, locale, online = false).let { it != null && it.rank < GOOD_RANK }
                ) {
                    Text(
                        "Your device only has basic voices for this language. Better ones are free. In $VOICE_SETTINGS, " +
                            "download one marked Enhanced or Premium, and it's used here automatically.",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
                HorizontalDivider()
            }
            if (rows.onThisPhone.isNotEmpty()) {
                GroupLabel("On this phone")
                rows.onThisPhone.forEach { row ->
                    VoiceRow(ReadAloudVoices.shortTitle(row), row.subtitle, selected = row.voice.id == chosen?.id) {
                        controller.chooseVoice(row.voice)
                    }
                }
            }
            if (rows.needsInternet.isNotEmpty()) {
                GroupLabel("Needs internet")
                rows.needsInternet.forEach { row ->
                    VoiceRow(ReadAloudVoices.shortTitle(row), row.subtitle, selected = row.voice.id == chosen?.id) {
                        controller.chooseVoice(row.voice)
                    }
                }
            }
            if (rows.toDownload.isNotEmpty()) {
                GroupLabel("Not on this phone yet")
                Text(
                    "Choosing one downloads it. Another voice reads until it's ready.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                rows.toDownload.forEach { row ->
                    VoiceRow(
                        ReadAloudVoices.shortTitle(row),
                        if (row.voice.id == downloading) "Downloading…" else row.subtitle,
                        selected = row.voice.id == chosen?.id,
                    ) { controller.chooseVoice(row.voice) }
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
                    "Get more voices in $VOICE_SETTINGS.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

/**
 * "Best online voice" or "Best voice on this phone" of menu entry [locale]. When that's the voice
 * the app would pick by itself, choosing it keeps the choice automatic (a better voice later is
 * used too); otherwise it picks that voice.
 */
@Composable
private fun BestRow(
    controller: ReadAloudController,
    voices: List<ReadAloudVoice>,
    locale: String,
    online: Boolean,
    chosen: ReadAloudVoice?,
    title: String?,
) {
    val voice = ReadAloudVoices.bestIn(voices, locale, online)
    if (online && (voice == null || !voice.needsInternet)) return
    val automatic = ReadAloudVoices.best(voices, locale, controller.phoneLanguage, online)
    val heard = controller.online.collectAsState().value == true
    VoiceRow(
        title = if (online) "Best online voice" else "Best voice on this phone",
        subtitle = when {
            voice == null -> "None here yet"
            online -> listOfNotNull(title, "uses data").joinToString(" · ")
            else -> title.orEmpty()
        },
        selected = voice != null && chosen == null && heard == online &&
            ReadAloudVoices.speaking(voices, emptyMap(), controller.readingLanguage, controller.phoneLanguage, heard)?.id == voice.id,
    ) {
        when {
            voice == null -> Unit
            automatic?.id == voice.id -> controller.chooseBest(online, locale)
            else -> controller.chooseVoice(voice)
        }
    }
}

@Composable
private fun MenuHeading(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(start = 12.dp, end = 12.dp, top = 8.dp, bottom = 4.dp),
    )
}

// iOS 26 renamed Spoken Content to Read & Speak.
private const val VOICE_SETTINGS = "Settings › Accessibility › Read & Speak (Spoken Content before iOS 26) › Voices"

/** [ReadAloudVoice.rank] of the voices worth listening to a book in: iOS's Enhanced and Premium. */
private const val GOOD_RANK = 3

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

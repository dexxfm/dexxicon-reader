package net.dexxicon.reader.shared.reader.readalong

import net.dexxicon.reader.core.designsystem.theme.einkSheetScrim
import net.dexxicon.reader.core.designsystem.theme.EinkAwareSheetHandle
import net.dexxicon.reader.core.designsystem.theme.einkBorder
import net.dexxicon.reader.core.designsystem.theme.einkShadow
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Bedtime
import androidx.compose.material.icons.filled.FastForward
import androidx.compose.material.icons.filled.FastRewind
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.unit.sp
import androidx.compose.runtime.collectAsState
import net.dexxicon.reader.core.datastore.READ_ALONG_SPEEDS
import net.dexxicon.reader.core.datastore.ReadAlongSentence
import net.dexxicon.reader.core.designsystem.component.ChoiceRow
import net.dexxicon.reader.core.designsystem.theme.rememberCoverTint

/** The bar's field when the cover gives no colour: the mockup's dark green. */
private val DefaultField = Color(0xFF173A2D)

/** Sleep timer choices, in minutes. */
private val SLEEP_MINUTES = listOf(15, 30, 45, 60)

/** Where the narration's bar and pill start, in px from the window's top: the page stays clear of them. */
@Stable
class NarrationPlace {
    internal var bar by mutableStateOf<Float?>(null)
    internal var pill by mutableStateOf<Float?>(null)
}

/**
 * issue #495 — the narration bar at the foot of the reader, on the book's cover field like the
 * mini player (#472): what's being read and the time left, the options button, then speed,
 * previous sentence, play/pause, next sentence and the sleep timer, with progress along the
 * bottom edge. With the reader's controls hidden it shrinks to a pill: the time left and pause.
 */
@Composable
fun ReadAlongOverlay(
    controller: ReadAlongController,
    chromeVisible: Boolean,
    coverUrl: String?,
    bookTitle: String,
    place: NarrationPlace,
    modifier: Modifier = Modifier,
) {
    NarrationOverlay(
        controller = controller,
        labels = readAlongLabels(controller, bookTitle),
        chromeVisible = chromeVisible,
        coverUrl = coverUrl,
        place = place,
        modifier = modifier,
    )
}

/** The words that differ between read-along's bar and read aloud's (issue #611). */
class NarrationLabels(
    /** "Read-along", "Read aloud" — the bar's title, before the chapter. */
    val title: String,
    /** The bar's second line. */
    val detail: (ReadAlongUiState) -> String,
    /** The pill's words, when the controls are hidden. */
    val pill: (ReadAlongUiState) -> String,
    /** What a screen reader says the pill does. */
    val pillDescription: (ReadAlongUiState) -> String,
    /** The options button's label. */
    val optionsButton: String,
    /** The options sheet's heading and the line under it. */
    val optionsTitle: String,
    val optionsSubtitle: String,
    /** "Keep the screen on" — what it's on for. */
    val keepScreenOnDetail: String,
    /** issue #870 — a small turning ring before the second line, while something's being worked out. */
    val busy: (ReadAlongUiState) -> Boolean = { false },
)

private fun readAlongLabels(controller: ReadAlongController, bookTitle: String) = NarrationLabels(
    title = "Read-along",
    detail = { state ->
        state.error ?: ("${readAlongDuration(state.chapterLeftSeconds)} left in this chapter · " +
            "${readAlongDuration(state.bookLeftSeconds)} in the book")
    },
    pill = { state -> "${readAlongDuration(state.chapterLeftSeconds)} left" },
    pillDescription = { state ->
        (if (state.playing) "Pause narration, " else "Play narration, ") +
            "${readAlongDuration(state.chapterLeftSeconds)} left in this chapter"
    },
    optionsButton = "Narration options",
    optionsTitle = "Narration",
    optionsSubtitle = listOf(
        bookTitle.takeIf { it.isNotBlank() },
        "narrated, ${readAlongDuration(controller.playlist.durationSeconds)}",
    ).filterNotNull().joinToString(" · "),
    keepScreenOnDetail = "While narration plays in the book",
)

/**
 * The narration bar, its pill and its options sheet, for whatever is reading: read-along's
 * recorded narration or read aloud's device voice (issue #611). [extraOptions] adds rows at the
 * top of the options sheet (read aloud's Voice).
 */
@Composable
fun NarrationOverlay(
    controller: NarrationControls,
    labels: NarrationLabels,
    chromeVisible: Boolean,
    coverUrl: String?,
    place: NarrationPlace,
    modifier: Modifier = Modifier,
    extraOptions: (@Composable () -> Unit)? = null,
) {
    val state by controller.state.collectAsState()
    val prefs by controller.preferences.collectAsState()
    var showOptions by remember { mutableStateOf(false) }
    val field = rememberCoverTint(coverUrl)?.field ?: DefaultField
    KeepScreenOn(state.active && state.playing && prefs.keepScreenOn)

    Box(modifier.fillMaxWidth().navigationBarsPadding()) {
        AnimatedVisibility(
            visible = state.active && chromeVisible,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.align(Alignment.BottomCenter),
        ) {
            NarrationBar(
                controller, labels, state, field,
                onOptions = { showOptions = true },
                modifier = Modifier.onGloballyPositioned { place.bar = it.positionInWindow().y },
            )
        }
        AnimatedVisibility(
            visible = state.active && !chromeVisible,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.align(Alignment.BottomCenter),
        ) {
            NarrationPill(
                controller, labels, state, field,
                modifier = Modifier.onGloballyPositioned { place.pill = it.positionInWindow().y },
            )
        }
    }

    if (showOptions) {
        NarrationOptionsSheet(controller, labels, extraOptions, onDismiss = { showOptions = false })
    }
}

@Composable
private fun NarrationBar(
    controller: NarrationControls,
    labels: NarrationLabels,
    state: ReadAlongUiState,
    field: Color,
    onOptions: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        color = field,
        contentColor = Color.White,
        shape = RoundedCornerShape(24.dp),
        shadowElevation = einkShadow(10.dp),
        border = einkBorder(),
        modifier = modifier
            .padding(start = 12.dp, end = 12.dp, bottom = 16.dp)
            .widthIn(max = 600.dp)
            .fillMaxWidth()
            .semantics { contentDescription = "Narration" },
    ) {
        Box {
            Column(
                Modifier.padding(start = 18.dp, end = 8.dp, top = 10.dp, bottom = 14.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            labels.title + (state.chapter?.let { " · $it" } ?: ""),
                            fontSize = 15.sp,
                            fontWeight = FontWeight.ExtraBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            if (labels.busy(state)) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(11.dp),
                                    color = Color.White.copy(alpha = 0.82f),
                                    strokeWidth = 1.5.dp,
                                )
                            }
                            Text(
                                labels.detail(state),
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Medium,
                                color = Color.White.copy(alpha = 0.82f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    IconButton(onClick = onOptions) {
                        Icon(Icons.Filled.Tune, contentDescription = labels.optionsButton)
                    }
                }
                Row(
                    Modifier.fillMaxWidth().padding(end = 10.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        Modifier
                            .heightIn(min = 44.dp)
                            .widthIn(min = 64.dp)
                            .clip(RoundedCornerShape(22.dp))
                            .background(Color.Black.copy(alpha = 0.3f))
                            .clickable(onClickLabel = "Change speed") { controller.cycleSpeed(READ_ALONG_SPEEDS) }
                            .semantics { contentDescription = "Playback speed, ${speedLabel(state.speed)} times" }
                            .padding(horizontal = 12.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text("${speedLabel(state.speed)}×", fontSize = 15.sp, fontWeight = FontWeight.ExtraBold)
                    }
                    IconButton(onClick = { controller.previous() }, modifier = Modifier.size(48.dp)) {
                        Icon(Icons.Filled.FastRewind, contentDescription = "Previous sentence", modifier = Modifier.size(30.dp))
                    }
                    PlayButton(state, field, size = 60, onClick = { controller.togglePlay() })
                    IconButton(onClick = { controller.next() }, modifier = Modifier.size(48.dp)) {
                        Icon(Icons.Filled.FastForward, contentDescription = "Next sentence", modifier = Modifier.size(30.dp))
                    }
                    SleepButton(controller, state)
                }
            }
            // Progress along the bottom edge.
            Box(
                Modifier
                    .align(Alignment.BottomCenter)
                    .padding(horizontal = 24.dp)
                    .fillMaxWidth()
                    .height(3.dp)
                    .clip(RoundedCornerShape(2.dp))
                    .background(Color.Black.copy(alpha = 0.35f)),
            ) {
                Box(
                    Modifier
                        .fillMaxWidth(state.progress.coerceIn(0f, 1f))
                        .height(3.dp)
                        .background(Color.White),
                )
            }
        }
    }
}

@Composable
private fun NarrationPill(
    controller: NarrationControls,
    labels: NarrationLabels,
    state: ReadAlongUiState,
    field: Color,
    modifier: Modifier = Modifier,
) {
    Surface(
        color = field,
        contentColor = Color.White,
        shape = RoundedCornerShape(24.dp),
        shadowElevation = einkShadow(8.dp),
        border = einkBorder(),
        modifier = modifier
            .padding(bottom = 20.dp)
            .height(48.dp)
            .clip(RoundedCornerShape(24.dp))
            .clickable { controller.togglePlay() }
            .semantics {
                role = Role.Button
                contentDescription = labels.pillDescription(state)
            },
    ) {
        Row(
            Modifier.padding(start = 18.dp, end = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(labels.pill(state), fontSize = 14.sp, fontWeight = FontWeight.Bold)
            Box(
                Modifier.size(36.dp).clip(CircleShape).background(Color.White),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    if (state.playing) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                    contentDescription = null,
                    tint = field,
                    modifier = Modifier.size(20.dp),
                )
            }
        }
    }
}

@Composable
private fun PlayButton(state: ReadAlongUiState, field: Color, size: Int, onClick: () -> Unit) {
    Box(
        Modifier
            .size(size.dp)
            .clip(CircleShape)
            .background(Color.White)
            .clickable(onClick = onClick)
            .semantics {
                role = Role.Button
                contentDescription = if (state.playing) "Pause" else "Play"
            },
        contentAlignment = Alignment.Center,
    ) {
        if (state.loading && state.playing) {
            CircularProgressIndicator(color = field, strokeWidth = 3.dp, modifier = Modifier.size((size / 2).dp))
        } else {
            Icon(
                if (state.playing) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                contentDescription = null,
                tint = field,
                modifier = Modifier.size((size / 2 - 2).dp),
            )
        }
    }
}

@Composable
private fun SleepButton(controller: NarrationControls, state: ReadAlongUiState) {
    var open by remember { mutableStateOf(false) }
    Box {
        Box(
            Modifier
                .heightIn(min = 44.dp)
                .widthIn(min = 64.dp)
                .clip(RoundedCornerShape(22.dp))
                .background(if (state.sleep != null) Color.White.copy(alpha = 0.25f) else Color.Black.copy(alpha = 0.3f))
                .clickable { open = true }
                .semantics {
                    role = Role.Button
                    contentDescription = "Sleep timer"
                    stateDescription = sleepLabel(state.sleep)
                },
            contentAlignment = Alignment.Center,
        ) {
            Icon(Icons.Filled.Bedtime, contentDescription = null, modifier = Modifier.size(22.dp))
        }
        SleepMenu(controller, expanded = open, onDismiss = { open = false })
    }
}

@Composable
private fun SleepMenu(controller: NarrationControls, expanded: Boolean, onDismiss: () -> Unit) {
    DropdownMenu(expanded = expanded, onDismissRequest = onDismiss) {
        DropdownMenuItem(text = { Text("Off") }, onClick = { controller.setSleep(null); onDismiss() })
        SLEEP_MINUTES.forEach { minutes ->
            DropdownMenuItem(text = { Text("$minutes minutes") }, onClick = { controller.setSleep(minutes); onDismiss() })
        }
        DropdownMenuItem(text = { Text("End of this chapter") }, onClick = { controller.setSleepAtChapterEnd(); onDismiss() })
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun NarrationOptionsSheet(
    controller: NarrationControls,
    labels: NarrationLabels,
    extraOptions: (@Composable () -> Unit)?,
    onDismiss: () -> Unit,
) {
    val state by controller.state.collectAsState()
    val prefs by controller.preferences.collectAsState()
    ModalBottomSheet(scrimColor = einkSheetScrim(), dragHandle = EinkAwareSheetHandle, onDismissRequest = onDismiss) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(start = 24.dp, end = 24.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(labels.optionsTitle, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.ExtraBold)
                Text(
                    labels.optionsSubtitle,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            extraOptions?.invoke()
            OptionGroup("Speed") {
                ChoiceRow(
                    options = READ_ALONG_SPEEDS,
                    selected = prefs.speed,
                    label = { "${speedLabel(it)}×" },
                    onSelect = { controller.setSpeed(it) },
                )
            }
            OptionGroup("Show the sentence") {
                ChoiceRow(
                    options = ReadAlongSentence.entries,
                    selected = prefs.sentence,
                    label = {
                        when (it) {
                            ReadAlongSentence.SHADED -> "Shaded"
                            ReadAlongSentence.UNDERLINED -> "Underlined"
                            ReadAlongSentence.HIDDEN -> "Not shown"
                        }
                    },
                    onSelect = { controller.setSentence(it) },
                )
            }
            OptionGroup("Pages") {
                ChoiceRow(
                    options = listOf(true, false),
                    selected = prefs.followVoice,
                    label = { if (it) "Follow the voice" else "Stay where I am" },
                    onSelect = { controller.setFollowVoice(it) },
                )
            }
            HorizontalDivider()
            var sleepOpen by remember { mutableStateOf(false) }
            Box {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .heightIn(min = 44.dp)
                        .clickable { sleepOpen = true },
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text("Sleep timer", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                    Text(
                        sleepLabel(state.sleep),
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null)
                }
                SleepMenu(controller, expanded = sleepOpen, onDismiss = { sleepOpen = false })
            }
            Row(
                Modifier
                    .fillMaxWidth()
                    .heightIn(min = 44.dp)
                    .clickable(role = Role.Switch) { controller.setKeepScreenOn(!prefs.keepScreenOn) },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text("Keep the screen on", style = MaterialTheme.typography.titleMedium)
                    Text(
                        labels.keepScreenOnDetail,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Switch(checked = prefs.keepScreenOn, onCheckedChange = { controller.setKeepScreenOn(it) })
            }
            Spacer(Modifier.height(8.dp))
        }
    }
}

@Composable
internal fun OptionGroup(label: String, content: @Composable () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(label, style = MaterialTheme.typography.titleMedium)
        content()
    }
}

internal fun sleepLabel(sleep: ReadAlongSleep?): String = when (sleep) {
    null -> "Off"
    is ReadAlongSleep.Minutes -> "${sleep.minutes} minutes"
    ReadAlongSleep.EndOfChapter -> "End of this chapter"
}

/** "1", "1.25", "0.75" — no trailing zeros. */
internal fun speedLabel(speed: Float): String {
    val hundredths = kotlin.math.round(speed * 100).toInt()
    val whole = hundredths / 100
    val frac = hundredths % 100
    return when {
        frac == 0 -> "$whole"
        frac % 10 == 0 -> "$whole.${frac / 10}"
        else -> "$whole.${frac.toString().padStart(2, '0')}"
    }
}

/** Keeps the screen awake while [enabled] (Android: the view's flag; iOS: the idle timer). */
@Composable
expect fun KeepScreenOn(enabled: Boolean)

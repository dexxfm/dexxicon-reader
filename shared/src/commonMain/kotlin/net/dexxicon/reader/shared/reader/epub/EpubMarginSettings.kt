package net.dexxicon.reader.shared.reader.epub

import net.dexxicon.reader.core.designsystem.theme.einkSheetScrim
import net.dexxicon.reader.core.designsystem.theme.EinkAwareSheetHandle
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Slider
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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import net.dexxicon.reader.core.datastore.EpubMarginPreset
import net.dexxicon.reader.core.datastore.EpubMargins
import net.dexxicon.reader.core.datastore.ReaderDisplayPreferences
import net.dexxicon.reader.shared.reader.OneLineSlider
import net.dexxicon.reader.shared.reader.ReaderChoice
import kotlin.math.roundToInt

/**
 * PR #364 — EPUB page margins: a "Page fit" bar of presets, and under it a "Custom margins"
 * row (greyed out unless Custom is chosen) that opens the four margin sliders in a sheet, or
 * (issue #840, the reader's settings panel) calls [onOpenCustomMargins] to show them in its place.
 */
@Composable
internal fun EpubMarginSettings(
    preferences: ReaderDisplayPreferences,
    onChange: ((ReaderDisplayPreferences) -> ReaderDisplayPreferences) -> Unit,
    onOpenCustomMargins: (() -> Unit)? = null,
) {
    var editing by remember { mutableStateOf(false) }
    val custom = preferences.epubMarginPreset == EpubMarginPreset.CUSTOM

    ReaderChoice(
        title = "Page fit",
        entries = EpubMarginPreset.entries,
        selected = preferences.epubMarginPreset,
        label = ::epubMarginPresetLabel,
        onSelect = { preset -> onChange { it.withEpubMarginPreset(preset) } },
    )
    val alpha = if (custom) 1f else 0.38f
    Row(
        Modifier
            .fillMaxWidth()
            .padding(top = 4.dp)
            .clip(RoundedCornerShape(12.dp))
            .clickable(enabled = custom, role = Role.Button, onClickLabel = "Edit custom margins") {
                if (onOpenCustomMargins != null) onOpenCustomMargins() else editing = true
            }
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            "Custom margins",
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurface.copy(alpha = alpha),
            modifier = Modifier.weight(1f),
        )
        Icon(
            Icons.AutoMirrored.Filled.KeyboardArrowRight,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurface.copy(alpha = alpha),
        )
    }
    if (editing && custom) {
        CustomMarginsSheet(preferences, onChange, onDismiss = { editing = false })
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CustomMarginsSheet(
    preferences: ReaderDisplayPreferences,
    onChange: ((ReaderDisplayPreferences) -> ReaderDisplayPreferences) -> Unit,
    onDismiss: () -> Unit,
) {
    ModalBottomSheet(scrimColor = einkSheetScrim(), dragHandle = EinkAwareSheetHandle, onDismissRequest = onDismiss) {
        Column(
            Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp)
                .padding(bottom = 16.dp)
                .navigationBarsPadding(),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "Custom margins",
                    modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.titleLarge.copy(letterSpacing = (-0.4).sp),
                    textAlign = TextAlign.Start,
                )
                ResetMarginsButton(onChange)
            }
            Text(
                "Percent of the screen. Two-page spreads use the average of left and right.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(bottom = 8.dp),
            )
            CustomMarginsControls(preferences, onChange)
        }
    }
}

/** Custom margins' "Reset to Default": the Default preset's margins, still under Custom. */
@Composable
internal fun ResetMarginsButton(onChange: ((ReaderDisplayPreferences) -> ReaderDisplayPreferences) -> Unit) {
    TextButton(onClick = { onChange { it.withCustomEpubMargins(it.defaultEpubMargins) } }) {
        Text("Reset to Default")
    }
}

/**
 * The four custom margins. [oneLine] (issue #840, the reader's settings panel) puts each one's
 * name, slider and value on one line, so all four fit in the third of the screen.
 */
@Composable
internal fun CustomMarginsControls(
    preferences: ReaderDisplayPreferences,
    onChange: ((ReaderDisplayPreferences) -> ReaderDisplayPreferences) -> Unit,
    oneLine: Boolean = false,
) {
    val margins = preferences.epubMargins
    fun set(next: EpubMargins) = onChange { it.withCustomEpubMargins(next) }
    MarginSlider("Top", margins.top, oneLine) { set(margins.copy(top = it)) }
    MarginSlider("Bottom", margins.bottom, oneLine) { set(margins.copy(bottom = it)) }
    MarginSlider("Left", margins.left, oneLine) { set(margins.copy(left = it)) }
    MarginSlider("Right", margins.right, oneLine) { set(margins.copy(right = it)) }
}

/** One margin, laid out like the Text section's [ReaderProportionalScaleControl] (Font size). */
@Composable
private fun MarginSlider(label: String, value: Int, oneLine: Boolean, onChange: (Int) -> Unit) {
    val max = ReaderDisplayPreferences.MAX_EPUB_MARGIN
    if (oneLine) {
        OneLineSlider(
            title = label,
            valueLabel = "$value%",
            titleWidth = 64.dp,
            decrease = {
                IconButton(enabled = value > 0, onClick = { onChange((value - 1).coerceIn(0, max)) }) {
                    Icon(Icons.Filled.Remove, contentDescription = "Decrease ${label.lowercase()} margin")
                }
            },
            increase = {
                IconButton(enabled = value < max, onClick = { onChange((value + 1).coerceIn(0, max)) }) {
                    Icon(Icons.Filled.Add, contentDescription = "Increase ${label.lowercase()} margin")
                }
            },
        ) {
            Slider(
                value = value.toFloat(),
                onValueChange = { onChange(it.roundToInt().coerceIn(0, max)) },
                valueRange = 0f..max.toFloat(),
                steps = max - 1,
                modifier = Modifier.semantics {
                    contentDescription = "$label margin"
                    stateDescription = "$value percent"
                },
            )
        }
        return
    }
    Column(Modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(label, style = MaterialTheme.typography.titleSmall)
            Text("$value%", style = MaterialTheme.typography.bodyMedium)
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            IconButton(enabled = value > 0, onClick = { onChange((value - 1).coerceIn(0, max)) }) {
                Icon(Icons.Filled.Remove, contentDescription = "Decrease ${label.lowercase()} margin")
            }
            Slider(
                value = value.toFloat(),
                onValueChange = { onChange(it.roundToInt().coerceIn(0, max)) },
                valueRange = 0f..max.toFloat(),
                steps = max - 1,
                modifier = Modifier.weight(1f).semantics {
                    contentDescription = "$label margin"
                    stateDescription = "$value percent"
                },
            )
            IconButton(enabled = value < max, onClick = { onChange((value + 1).coerceIn(0, max)) }) {
                Icon(Icons.Filled.Add, contentDescription = "Increase ${label.lowercase()} margin")
            }
        }
    }
}

internal fun epubMarginPresetLabel(preset: EpubMarginPreset): String = when (preset) {
    EpubMarginPreset.DEFAULT -> "Default"
    EpubMarginPreset.WIDTH -> "Width"
    EpubMarginPreset.HEIGHT -> "Height"
    EpubMarginPreset.FIT -> "Fit"
    EpubMarginPreset.CUSTOM -> "Custom"
}

package net.dexxicon.reader.shared.reader.comic

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import net.dexxicon.reader.core.datastore.ComicPicture
import net.dexxicon.reader.core.datastore.ComicPictureChoice
import net.dexxicon.reader.core.datastore.ComicPictureLevel
import net.dexxicon.reader.core.datastore.ComicPictureScope
import net.dexxicon.reader.core.designsystem.theme.LocalDarkTheme
import net.dexxicon.reader.core.designsystem.theme.LocalEink
import net.dexxicon.reader.core.designsystem.theme.Pill
import net.dexxicon.reader.shared.reader.ReaderChoice

/**
 * issue #622 — the Picture row: its title and what it does, and on the right what the pages
 * look like now ([comicPictureSummary]). Opens the Picture settings.
 */
@Composable
fun ComicPictureRow(picture: ComicPicture, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Row(
        modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clip(MaterialTheme.shapes.medium)
            .clickable(role = Role.Button, onClickLabel = "Open the picture settings", onClick = onClick)
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            Text("Picture", style = MaterialTheme.typography.titleMedium)
            Text(
                "Trim borders and clean up poor scans",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Text(comicPictureSummary(picture), style = MaterialTheme.typography.bodyLarge)
        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null)
    }
}

/** issue #622 — the Picture row's right side: "Original" while every filter is off. */
fun comicPictureSummary(picture: ComicPicture): String = if (picture.isOriginal) "Original" else "Cleaned up"

/**
 * issue #622 — the comic reader's Picture settings, shown in a panel that leaves the page in
 * view: the filters, Reset, Hold to compare (the original page shows while it's held), and
 * which comics they're for. A change is saved for the chosen "Use for".
 */
@Composable
fun ComicPicturePanel(
    choice: ComicPictureChoice,
    onChange: (ComicPicture, ComicPictureScope) -> Unit,
    comparing: Boolean,
    onCompare: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier.fillMaxWidth().padding(horizontal = 24.dp).padding(bottom = 16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Picture", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
            TextButton(
                onClick = { onChange(ComicPicture.ORIGINAL, choice.scope) },
                enabled = !choice.picture.isOriginal,
            ) { Text("Reset") }
            HoldToCompare(enabled = !choice.picture.isOriginal, comparing = comparing, onCompare = onCompare)
        }
        ComicPictureControls(choice.picture) { onChange(it, choice.scope) }
        ReaderChoice(
            title = "Use for",
            entries = ComicPictureScope.entries,
            selected = choice.scope,
            label = ::comicPictureScopeLabel,
            onSelect = { scope -> onChange(choice.picture, scope) },
            optionEnabled = { it != ComicPictureScope.SERIES || choice.hasSeries },
        )
    }
}

/** issue #622 — the filters themselves: two switches, then Sharpen and Reduce noise. */
@Composable
fun ComicPictureControls(picture: ComicPicture, onChange: (ComicPicture) -> Unit) {
    PictureSwitch(
        title = "Trim borders",
        description = "Cuts away the empty edges, so the page is larger.",
        checked = picture.trimBorders,
        onCheckedChange = { onChange(picture.copy(trimBorders = it)) },
    )
    PictureSwitch(
        title = "Restore faded pages",
        description = "Makes yellowed paper white and faded ink dark.",
        checked = picture.restoreFaded,
        onCheckedChange = { onChange(picture.copy(restoreFaded = it)) },
    )
    ReaderChoice(
        title = "Sharpen",
        entries = ComicPictureLevel.entries,
        selected = picture.sharpen,
        label = ::comicPictureLevelLabel,
        onSelect = { onChange(picture.copy(sharpen = it)) },
    )
    ReaderChoice(
        title = "Reduce noise",
        entries = ComicPictureLevel.entries,
        selected = picture.reduceNoise,
        label = ::comicPictureLevelLabel,
        onSelect = { onChange(picture.copy(reduceNoise = it)) },
    )
}

@Composable
private fun PictureSwitch(title: String, description: String, checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(top = 16.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            Text(
                description,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

/**
 * The Hold to compare pill: filled with the app's teal while held, like a chosen option. A
 * screen reader's double-tap switches between the original and the cleaned-up page instead.
 */
@Composable
private fun HoldToCompare(enabled: Boolean, comparing: Boolean, onCompare: (Boolean) -> Unit) {
    val compare by rememberUpdatedState(onCompare)
    val dark = LocalDarkTheme.current
    val eink = LocalEink.current
    val held = comparing && enabled
    // The chosen option's colours in a ChoiceRow: mint on dark, deep teal on light.
    val colours = MaterialTheme.colorScheme
    val fill = when {
        !held -> colours.surfaceVariant
        eink -> Color.Black
        dark -> colours.primary
        else -> colours.tertiary
    }
    val text = when {
        !enabled -> colours.onSurface.copy(alpha = 0.38f)
        !held -> colours.onSurface
        eink -> Color.White
        dark -> colours.onPrimary
        else -> colours.onTertiary
    }
    Box(
        Modifier
            .clip(Pill)
            .background(fill)
            .semantics {
                role = Role.Button
                stateDescription = if (held) "Showing the original page" else "Showing the cleaned-up page"
                if (enabled) {
                    onClick(label = "Compare with the original") {
                        compare(!comparing)
                        true
                    }
                }
            }
            .pointerInput(enabled) {
                if (!enabled) return@pointerInput
                detectTapGestures(onPress = {
                    compare(true)
                    tryAwaitRelease()
                    compare(false)
                })
            }
            .padding(horizontal = 16.dp, vertical = 10.dp),
    ) {
        Text("Hold to compare", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Medium, color = text)
    }
}

internal fun comicPictureLevelLabel(level: ComicPictureLevel): String = when (level) {
    ComicPictureLevel.OFF -> "Off"
    ComicPictureLevel.LOW -> "Low"
    ComicPictureLevel.HIGH -> "High"
}

internal fun comicPictureScopeLabel(scope: ComicPictureScope): String = when (scope) {
    ComicPictureScope.COMIC -> "This comic"
    ComicPictureScope.SERIES -> "This series"
    ComicPictureScope.ALL -> "All comics"
}

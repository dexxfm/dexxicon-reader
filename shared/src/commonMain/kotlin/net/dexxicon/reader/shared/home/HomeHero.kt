package net.dexxicon.reader.shared.home

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import net.dexxicon.reader.core.designsystem.component.COVER_ASPECT
import net.dexxicon.reader.core.designsystem.component.CoverImage
import net.dexxicon.reader.core.designsystem.theme.CoverShapeMedium
import net.dexxicon.reader.core.designsystem.theme.CoverTint
import net.dexxicon.reader.core.designsystem.theme.Pill
import net.dexxicon.reader.core.designsystem.theme.rememberCoverTint
import net.dexxicon.reader.core.model.ContentFormat

/** From this width the panel is the tall one; below it, a card. */
private val WIDE_HERO = 600.dp

private val CARD_PADDING = 12.dp
private val CARD_GAP = 14.dp

/** A card narrower than this takes the smaller cover, to leave room for Resume. */
private val NARROW_CARD = 320.dp

/** Widths for the card's buttons, at the default font size: Resume with an icon for Details,
 *  and Resume with "Details" spelled out. */
private const val ICON_ACTIONS_MIN_WIDTH = 150f
private const val LABEL_ACTIONS_MIN_WIDTH = 200f

/** Whether a row this wide has room to spell out "Details" beside Resume. */
internal fun heroSpellsOutDetails(widthDp: Float, fontScale: Float): Boolean =
    widthDp >= LABEL_ACTIONS_MIN_WIDTH * fontScale

/** Whether the buttons fit beside the cover; if not, they run under it, across the card. */
internal fun heroActionsFitBesideCover(textWidthDp: Float, fontScale: Float): Boolean =
    textWidthDp >= ICON_ACTIONS_MIN_WIDTH * fontScale

/**
 * issue #395 — Home's opening panel: the book the user is in the middle of, with a way straight
 * back into it, its whole cover beside the text on a field of the cover's own colour. A card on
 * a phone (issue #421), taller on a wide screen.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun HomeHero(
    entry: ContinueItem,
    onResume: () -> Unit,
    onDetails: () -> Unit,
    onLongClick: () -> Unit,
) {
    val percent = (entry.percent * 100).toInt()
    val verb = if (entry.format == ContentFormat.AUDIOBOOK) "listened" else "read"
    val tint = rememberCoverTint(entry.coverUrl)
    val field = tint?.field ?: CoverTint(0f, 0f).field
    val description = "${entry.title}, $percent% $verb"
    // The field is dark in both themes, so what stands on it is white.
    val mainButton = ButtonDefaults.buttonColors(containerColor = Color.White, contentColor = field)
    val quietButton = ButtonDefaults.buttonColors(
        containerColor = Color.Black.copy(alpha = 0.35f),
        contentColor = Color.White,
    )
    val track = Color.Black.copy(alpha = 0.4f)
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val wide = maxWidth >= WIDE_HERO
        val open = Modifier
            .combinedClickable(onClick = onResume, onLongClick = onLongClick)
            .semantics { contentDescription = description }
        if (wide) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .height(300.dp)
                    .clip(RoundedCornerShape(28.dp))
                    .background(field)
                    .then(open),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(
                    Modifier.weight(1f).fillMaxHeight().padding(28.dp),
                    verticalArrangement = Arrangement.Bottom,
                ) {
                    HeroText(entry, "$percent% $verb", MaterialTheme.typography.headlineLarge)
                    Spacer(Modifier.height(10.dp))
                    HeroActions(entry, onResume, onDetails, mainButton, quietButton, track)
                }
                AsyncImage(
                    model = entry.coverUrl,
                    contentDescription = null,
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.fillMaxHeight().width(260.dp).padding(vertical = 24.dp)
                        .padding(end = 28.dp).clip(CoverShapeMedium),
                )
            }
        } else {
            val coverWidth = if (maxWidth < NARROW_CARD) 96.dp else 112.dp
            val fullWidth = maxWidth - CARD_PADDING * 2
            val textWidth = fullWidth - coverWidth - CARD_GAP
            val fontScale = LocalDensity.current.fontScale
            val beside = heroActionsFitBesideCover(textWidth.value, fontScale)
            val actions: @Composable () -> Unit = {
                HeroActions(
                    entry,
                    onResume,
                    onDetails,
                    mainButton,
                    quietButton,
                    track,
                    buttonHeight = 48.dp,
                    buttonPadding = PaddingValues(horizontal = 12.dp),
                    spellOutDetails = heroSpellsOutDetails((if (beside) textWidth else fullWidth).value, fontScale),
                )
            }
            Column(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(24.dp))
                    .background(field)
                    .then(open)
                    .padding(CARD_PADDING),
                verticalArrangement = Arrangement.spacedBy(CARD_PADDING),
            ) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(CARD_GAP),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    CoverImage(coverUrl = entry.coverUrl, contentDescription = null, modifier = Modifier.width(coverWidth))
                    // With the buttons beside it, as tall as a portrait cover, or taller if large
                    // text needs it.
                    Column(
                        Modifier.weight(1f).heightIn(min = if (beside) coverWidth / COVER_ASPECT else 0.dp),
                        verticalArrangement = Arrangement.SpaceBetween,
                    ) {
                        HeroText(entry, "$percent% $verb", MaterialTheme.typography.titleLarge)
                        if (beside) actions()
                    }
                }
                if (!beside) actions()
            }
        }
    }
}

@Composable
private fun HeroText(entry: ContinueItem, state: String, titleStyle: TextStyle) {
    // The panel announces the book once, as a whole.
    Column(Modifier.clearAndSetSemantics {}) {
        Text(
            entry.title,
            style = titleStyle,
            color = Color.White,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            listOfNotNull(entry.author?.takeIf { it.isNotBlank() }, state).joinToString(" · "),
            style = MaterialTheme.typography.bodyMedium,
            color = Color.White.copy(alpha = 0.85f),
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** The progress bar with Resume and Details under it. */
@Composable
private fun HeroActions(
    entry: ContinueItem,
    onResume: () -> Unit,
    onDetails: () -> Unit,
    main: androidx.compose.material3.ButtonColors,
    quiet: androidx.compose.material3.ButtonColors,
    track: Color,
    buttonHeight: Dp = 52.dp,
    buttonPadding: PaddingValues = ButtonDefaults.ContentPadding,
    spellOutDetails: Boolean = true,
) {
    Column(Modifier.widthIn(max = 460.dp)) {
        LinearProgressIndicator(
            progress = { entry.percent.coerceIn(0f, 1f) },
            color = Color.White,
            trackColor = track,
            drawStopIndicator = {},
            modifier = Modifier.fillMaxWidth().height(4.dp).clearAndSetSemantics {},
        )
        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
                onResume,
                shape = Pill,
                colors = main,
                contentPadding = buttonPadding,
                modifier = Modifier.weight(1f).heightIn(min = buttonHeight),
            ) {
                Icon(Icons.Filled.PlayArrow, contentDescription = null)
                Spacer(Modifier.width(6.dp))
                Text("Resume", style = MaterialTheme.typography.titleMedium, maxLines = 1)
            }
            if (spellOutDetails) {
                Button(
                    onDetails,
                    shape = Pill,
                    colors = quiet,
                    contentPadding = buttonPadding,
                    modifier = Modifier.heightIn(min = buttonHeight),
                ) {
                    Text("Details", style = MaterialTheme.typography.titleMedium, maxLines = 1)
                }
            } else {
                Button(
                    onDetails,
                    shape = Pill,
                    colors = quiet,
                    contentPadding = PaddingValues(0.dp),
                    modifier = Modifier.size(buttonHeight),
                ) {
                    Icon(Icons.Filled.Info, contentDescription = "Details")
                }
            }
        }
    }
}

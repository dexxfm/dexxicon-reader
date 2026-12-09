package net.dexxicon.reader.shared.tour

import net.dexxicon.reader.core.designsystem.theme.einkBorder
import net.dexxicon.reader.core.designsystem.theme.einkShadow
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlin.math.roundToInt

/** issue #557 — one line of a tour dialog: a small mark, a name and what it is. */
data class TipItem(val mark: String, val name: String, val text: String)

/** issue #557 — Home's dialog: the shelves. */
val homeTip = listOf(
    TipItem("R", "Continue reading", "Books, comics and PDFs you’ve started."),
    TipItem("L", "Continue listening", "Audiobooks in progress."),
    TipItem("D", "On Deck", "What your server lines up next for you."),
    TipItem("↓", "Downloaded", "Saved on this device, ready offline."),
    TipItem("+", "Pinned shelves", "Any library, collection or series you pin."),
)

/** issue #557 — Stats' dialog: Me and My Server. */
val statsTip = listOf(
    TipItem("Me", "Me", "Your own reading: time spent, books started and finished, your sessions and your year in review."),
    TipItem("S", "My Server", "The server’s side: what it holds and what’s been read on it."),
)

/**
 * issue #557 — the tour's dialog for Home or Stats, with Turn off tips and Got it. Tapping outside
 * counts as Got it: the tip has been seen.
 */
@Composable
fun TourDialog(
    title: String,
    items: List<TipItem>,
    foot: String,
    onGotIt: () -> Unit,
    onTurnOff: () -> Unit,
) {
    Dialog(onDismissRequest = onGotIt, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(
            shape = RoundedCornerShape(28.dp),
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            modifier = Modifier.padding(20.dp).widthIn(max = 480.dp).fillMaxWidth(),
        ) {
            Column(
                Modifier.verticalScroll(rememberScrollState()).padding(start = 22.dp, end = 22.dp, top = 24.dp, bottom = 18.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                TourLabel("TOUR")
                Text(
                    title,
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.ExtraBold,
                    modifier = Modifier.semantics { heading() },
                )
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    items.forEach { item ->
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            Box(
                                Modifier.size(32.dp).background(
                                    MaterialTheme.colorScheme.primaryContainer,
                                    RoundedCornerShape(10.dp),
                                ),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    item.mark,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                                    fontWeight = FontWeight.ExtraBold,
                                    fontSize = 13.sp,
                                )
                            }
                            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(item.name, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                                Text(
                                    item.text,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
                Text(foot, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
                    TextButton(onClick = onTurnOff) { Text("Turn off tips") }
                    Button(onClick = onGotIt) { Text("Got it") }
                }
            }
        }
    }
}

@Composable
private fun TourLabel(text: String) {
    Text(
        text,
        color = MaterialTheme.colorScheme.primary,
        fontWeight = FontWeight.Bold,
        fontSize = 12.sp,
        letterSpacing = 1.sp,
    )
}

/**
 * issue #557 — where Library's controls are on screen, for its tips. App provides one around the
 * main Library only, so a library or series screen (the same controls) never registers.
 */
class TourTargets {
    val bounds = mutableStateMapOf<LibraryTip, Rect>()
}

val LocalTourTargets = staticCompositionLocalOf<TourTargets?> { null }

/** issue #557 — marks this control as [tip]'s target while it's on screen with a size. */
@Composable
fun Modifier.tourTarget(tip: LibraryTip): Modifier {
    val targets = LocalTourTargets.current ?: return this
    DisposableEffect(targets, tip) { onDispose { targets.bounds.remove(tip) } }
    return onGloballyPositioned { coordinates ->
        if (coordinates.size.width > 0 && coordinates.size.height > 0) {
            targets.bounds[tip] = coordinates.boundsInRoot()
        } else {
            targets.bounds.remove(tip)
        }
    }
}

/**
 * issue #557 — Library's step-by-step tips: the screen dimmed except for one control, ringed, with
 * a card under it (or over it, near the bottom). [tips] are fixed when the walk-through starts.
 * Skip tour and Done both end it; either way Library's tips have been seen.
 */
@Composable
fun LibraryCoachMarks(targets: TourTargets, tips: List<LibraryTip>, onFinish: () -> Unit) {
    var index by remember { mutableIntStateOf(0) }
    var origin by remember { mutableStateOf(Offset.Zero) }
    var overlayHeight by remember { mutableIntStateOf(0) }
    var cardHeight by remember { mutableIntStateOf(0) }
    val tip = tips.getOrNull(index) ?: return
    val density = LocalDensity.current
    val pad = with(density) { 6.dp.toPx() }
    val gap = with(density) { 16.dp.toPx() }
    val ringWidth = with(density) { 3.dp.toPx() }
    val maxRadius = with(density) { 24.dp.toPx() }
    val hole = targets.bounds[tip]?.translate(-origin)?.inflate(pad)
    val scrim = Color.Black.copy(alpha = 0.62f)
    val ring = MaterialTheme.colorScheme.primary

    Box(
        Modifier
            .fillMaxSize()
            .onGloballyPositioned {
                origin = it.positionInRoot()
                overlayHeight = it.size.height
            }
            // The screen underneath waits until the tips are done.
            .pointerInput(Unit) { detectTapGestures { } },
    ) {
        Canvas(Modifier.fillMaxSize()) {
            if (hole == null) {
                drawRect(scrim)
            } else {
                val radius = minOf(hole.height / 2f, maxRadius)
                val round = RoundRect(hole, CornerRadius(radius))
                clipPath(Path().apply { addRoundRect(round) }, ClipOp.Difference) { drawRect(scrim) }
                drawRoundRect(ring, hole.topLeft, hole.size, CornerRadius(radius), style = Stroke(ringWidth))
            }
        }
        val below = hole == null || hole.bottom + gap + cardHeight <= overlayHeight
        val y = when {
            hole == null -> (overlayHeight - cardHeight) / 2f
            below -> hole.bottom + gap
            else -> hole.top - gap - cardHeight
        }
        Surface(
            shape = RoundedCornerShape(24.dp),
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            shadowElevation = einkShadow(8.dp),
            border = einkBorder(),
            modifier = Modifier
                .padding(horizontal = 16.dp)
                .widthIn(max = 480.dp)
                .fillMaxWidth()
                .onSizeChanged { cardHeight = it.height }
                .offset { IntOffset(0, y.roundToInt()) },
        ) {
            Column(
                Modifier.padding(start = 18.dp, end = 18.dp, top = 18.dp, bottom = 12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                TourLabel(tipCount(index, tips.size))
                Text(
                    tip.title,
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.ExtraBold,
                    modifier = Modifier.semantics { heading() },
                )
                Text(tip.text, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Row(
                    Modifier.fillMaxWidth().padding(top = 4.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TextButton(onClick = onFinish) { Text("Skip tour") }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (index > 0) OutlinedButton(onClick = { index-- }) { Text("Back") }
                        val last = index == tips.lastIndex
                        Button(onClick = { if (last) onFinish() else index++ }) { Text(if (last) "Done" else "Next") }
                    }
                }
            }
        }
    }
}

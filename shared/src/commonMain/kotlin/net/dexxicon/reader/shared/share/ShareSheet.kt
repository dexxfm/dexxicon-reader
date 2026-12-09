package net.dexxicon.reader.shared.share

import net.dexxicon.reader.core.designsystem.theme.einkSheetScrim
import net.dexxicon.reader.core.designsystem.theme.EinkAwareSheetHandle
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import net.dexxicon.reader.core.datastore.DEFAULT_SHARE_HASHTAGS
import net.dexxicon.reader.shared.di.AppContainer

/** issue #567 — the round share button at the top of book details, a series, a collection or Stats › Me. */
@Composable
fun ShareButton(onClick: () -> Unit, modifier: Modifier = Modifier) {
    FilledTonalIconButton(onClick = onClick, modifier = modifier.size(44.dp)) {
        Icon(Icons.Filled.Share, contentDescription = "Share", modifier = Modifier.size(20.dp))
    }
}

/**
 * issue #567 — the share sheet: a tab per kind of share, the picture card, the post text (written
 * for you, editable, with the hashtags from Settings › Sharing), a switch for the one optional
 * part, and the five places to send it. [load] gives what to share; null means it couldn't be read.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ShareSheet(container: AppContainer, load: suspend () -> ShareSubject?, onDismiss: () -> Unit) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var subject by remember { mutableStateOf<ShareSubject?>(null) }
    var failed by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        subject = runCatching { load() }.getOrNull()
        failed = subject == null
    }
    ModalBottomSheet(scrimColor = einkSheetScrim(), dragHandle = EinkAwareSheetHandle, onDismissRequest = onDismiss, sheetState = sheetState) {
        val s = subject
        when {
            s != null -> ShareSheetContent(container, s, onClose = onDismiss)
            failed -> SheetMessage("There’s nothing to share here yet.", onDismiss)
            else -> Box(Modifier.fillMaxWidth().padding(vertical = 64.dp), Alignment.Center) { CircularProgressIndicator() }
        }
    }
}

@Composable
private fun SheetMessage(text: String, onClose: () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
        SheetTitle(onClose)
        Text(
            text,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(vertical = 32.dp),
        )
    }
}

@Composable
private fun SheetTitle(onClose: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("Share", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.ExtraBold, modifier = Modifier.weight(1f))
        IconButton(onClick = onClose) { Icon(Icons.Filled.Close, contentDescription = "Close") }
    }
}

@Composable
private fun ShareSheetContent(container: AppContainer, subject: ShareSubject, onClose: () -> Unit) {
    val hashtags by container.appPreferences.shareHashtags.collectAsState(initial = DEFAULT_SHARE_HASHTAGS)
    val tabs = subject.tabs
    var tab by remember(subject) { mutableStateOf(tabs.first()) }
    val toggles = remember(subject) { mutableStateMapOf<ShareTab, Boolean>() }
    val toggleOn = toggles[tab] ?: true
    val draft = remember(subject, tab, toggleOn) { subject.draft(tab, toggleOn) }
    // The text is rewritten when the tab, the switch or the hashtags change; edits in between stay.
    var text by remember(subject) { mutableStateOf("") }
    LaunchedEffect(draft, hashtags) { text = postText(draft.text, hashtags) }
    var message by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }

    val launcher = rememberShareLauncher()
    val scope = rememberCoroutineScope()
    val cardLayer = rememberGraphicsLayer()
    val storyLayer = rememberGraphicsLayer()
    // Covers the hidden pictures still wait for; a picture taken before they arrive has blanks.
    val pending = remember(draft) { mutableStateMapOf<String, Boolean>() }

    Column(
        Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(start = 16.dp, end = 16.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        SheetTitle(onClose)
        if (tabs.size > 1) Tabs(tabs, tab) { tab = it; message = null }
        ShareCardPicture(
            draft.card,
            story = false,
            modifier = Modifier.fillMaxWidth().aspectRatio(CARD_ASPECT).clip(RoundedCornerShape(18.dp)),
        )
        Text(
            "TEXT",
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.Bold,
            letterSpacing = 1.2.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        OutlinedTextField(
            value = text,
            onValueChange = { text = it },
            minLines = 3,
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier.fillMaxWidth(),
        )
        draft.toggle?.let { label ->
            Row(Modifier.fillMaxWidth().heightIn(min = 40.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(label, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                Switch(checked = toggleOn, onCheckedChange = { toggles[tab] = it })
            }
        }
        ShareTargetRow(enabled = !busy, onShare = { target ->
            scope.launch {
                busy = true
                // Give the hidden pictures a moment to draw their covers.
                withTimeoutOrNull(4_000) { snapshotFlow { pending.values.all { it } }.first { it } }
                withFrameNanos { }
                val picture = cardLayer.toImageBitmap()
                val story = storyLayer.toImageBitmap()
                message = launcher.share(target, text, picture, story, pictureName(draft.card.title, tab))
                busy = false
            }
        })
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Filled.Lock, contentDescription = null, modifier = Modifier.size(14.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(
                message ?: "Your server’s address is never shared. Instagram takes the picture only.",
                style = MaterialTheme.typography.bodySmall,
                color = if (message != null) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        HiddenPictures(draft.card, cardLayer, storyLayer, onCover = { key, done -> pending[key] = done })
    }
}

/**
 * The pictures that are sent, drawn at their real pixel sizes into [cardLayer] and [storyLayer]
 * but never onto the screen: recorded, not drawn.
 */
@Composable
private fun HiddenPictures(card: ShareCard, cardLayer: GraphicsLayer, storyLayer: GraphicsLayer, onCover: (String, Boolean) -> Unit) {
    val density = LocalDensity.current
    LaunchedEffect(card) {
        card.covers.filterNotNull().forEach { url ->
            onCover("card:$url", false)
            onCover("story:$url", false)
        }
    }
    Box(Modifier.size(0.dp).semantics { hideFromAccessibility() }) {
        with(density) {
            Picture(card, false, CARD_WIDTH_PX.toDp(), CARD_HEIGHT_PX.toDp(), cardLayer) { url -> url?.let { onCover("card:$it", true) } }
            Picture(card, true, STORY_WIDTH_PX.toDp(), STORY_HEIGHT_PX.toDp(), storyLayer) { url -> url?.let { onCover("story:$it", true) } }
        }
    }
}

@Composable
private fun Picture(
    card: ShareCard,
    story: Boolean,
    width: androidx.compose.ui.unit.Dp,
    height: androidx.compose.ui.unit.Dp,
    layer: GraphicsLayer,
    onCoverDone: (String?) -> Unit,
) {
    Box(
        Modifier
            .wrapContentSize(align = Alignment.TopStart, unbounded = true)
            .requiredSize(width, height)
            .drawWithContent { layer.record { this@drawWithContent.drawContent() } },
    ) {
        ShareCardPicture(card, story = story, modifier = Modifier.requiredSize(width, height), onCoverDone = onCoverDone)
    }
}

@Composable
private fun Tabs(tabs: List<ShareTab>, current: ShareTab, onSelect: (ShareTab) -> Unit) {
    val colors = MaterialTheme.colorScheme
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(24.dp))
            .background(colors.surfaceContainerHigh)
            .border(1.dp, colors.outlineVariant, RoundedCornerShape(24.dp))
            .padding(4.dp)
            .selectableGroup(),
    ) {
        tabs.forEach { t ->
            val selected = t == current
            Box(
                Modifier
                    .weight(1f)
                    .heightIn(min = 40.dp)
                    .clip(RoundedCornerShape(20.dp))
                    .background(if (selected) colors.primary else Color.Transparent)
                    .selectable(selected = selected, role = Role.Tab, onClick = { onSelect(t) }),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    t.label,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold,
                    color = if (selected) colors.onPrimary else colors.onSurface,
                    maxLines = 1,
                )
            }
        }
    }
}

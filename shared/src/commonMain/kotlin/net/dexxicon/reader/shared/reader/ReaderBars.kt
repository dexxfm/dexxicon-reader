package net.dexxicon.reader.shared.reader

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuAnchorType
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.text.InlineTextContent
import androidx.compose.foundation.text.appendInlineContent
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.Placeholder
import androidx.compose.ui.text.PlaceholderVerticalAlign
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.em
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.zIndex
import kotlinx.coroutines.delay
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import net.dexxicon.reader.core.datastore.ReaderBarItem
import net.dexxicon.reader.core.datastore.ReaderBarLocation
import net.dexxicon.reader.core.datastore.ReaderDisplayPreferences
import net.dexxicon.reader.core.designsystem.theme.LocalEink
import kotlin.time.Clock

/**
 * The "Header and footer bars" row. It opens their settings in a sheet, or (issue #840, the
 * reader's settings panel) calls [onOpen] to show them in its place.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ReaderBarSettings(
    preferences: ReaderDisplayPreferences,
    onChange: ((ReaderDisplayPreferences) -> ReaderDisplayPreferences) -> Unit,
    onOpen: (() -> Unit)? = null,
) {
    var open by remember { mutableStateOf(false) }
    Row(
        Modifier.fillMaxWidth()
            .padding(top = 4.dp)
            .clip(RoundedCornerShape(12.dp))
            .clickable(role = Role.Button, onClickLabel = "Edit header and footer bars") {
                if (onOpen != null) onOpen() else open = true
            }
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            "Header and footer bars",
            style = MaterialTheme.typography.titleMedium,
            modifier = Modifier.weight(1f),
        )
        Icon(
            Icons.AutoMirrored.Filled.KeyboardArrowRight,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurface,
        )
    }
    if (open) {
        ModalBottomSheet(onDismissRequest = { open = false }) {
            Column(
                Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(24.dp).navigationBarsPadding(),
            ) {
                Text("Header and footer bars", style = MaterialTheme.typography.titleLarge)
                ReaderBarSettingsContent(preferences, onChange)
            }
        }
    }
}

/** The header and footer bars' settings: Always show, then where each item goes. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ReaderBarSettingsContent(
    preferences: ReaderDisplayPreferences,
    onChange: ((ReaderDisplayPreferences) -> ReaderDisplayPreferences) -> Unit,
) {
    // issue #686 — as the reader settings' other switches (Guided view, Right-to-left).
    Row(
        Modifier.fillMaxWidth().padding(top = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            Text("Always show header/footer", style = MaterialTheme.typography.titleMedium)
            Text(
                "Keep the bars on screen when a tap in the middle of the page hides the controls.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Switch(
            checked = preferences.alwaysShowBars,
            onCheckedChange = { on -> onChange { it.copy(alwaysShowBars = on) } },
        )
    }
    ReaderBarItem.entries.forEach { item ->
        var expanded by remember { mutableStateOf(false) }
        val location = preferences.barItems.firstOrNull { it.item == item }?.location ?: ReaderBarLocation.OFF
        ExposedDropdownMenuBox(
            expanded = expanded,
            onExpandedChange = { expanded = it },
            modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
        ) {
            OutlinedTextField(
                value = location.label,
                onValueChange = {},
                readOnly = true,
                singleLine = true,
                label = { Text(item.label) },
                trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = expanded) },
                modifier = Modifier.fillMaxWidth().menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable),
            )
            ExposedDropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                ReaderBarLocation.entries.forEach { choice ->
                    DropdownMenuItem(
                        text = { Text(choice.label) },
                        onClick = {
                            expanded = false
                            onChange { it.withBarItem(item, choice) }
                        },
                    )
                }
            }
        }
    }
}

private val ReaderBarLocation.label: String
    get() = when (this) {
        ReaderBarLocation.OFF -> "Off"
        ReaderBarLocation.TOP_LEFT -> "Top left"
        ReaderBarLocation.TOP_CENTER -> "Top center"
        ReaderBarLocation.TOP_RIGHT -> "Top right"
        ReaderBarLocation.BOTTOM_LEFT -> "Bottom left"
        ReaderBarLocation.BOTTOM_CENTER -> "Bottom center"
        ReaderBarLocation.BOTTOM_RIGHT -> "Bottom right"
    }

private val ReaderBarItem.label: String
    get() = when (this) {
        ReaderBarItem.BOOK_TITLE -> "Book title"
        ReaderBarItem.BOOK_SERIES -> "Book series"
        ReaderBarItem.CHAPTER_TITLE -> "Chapter title"
        ReaderBarItem.CHAPTER_NUMBER -> "Chapter number"
        ReaderBarItem.AUTHOR_NAMES -> "Author names"
        ReaderBarItem.CHAPTER_PAGE -> "Chapter page (x/y)"
        ReaderBarItem.BOOK_PAGE -> "Book page (x/y)"
        ReaderBarItem.CHAPTER_PROGRESS -> "Chapter progress (%)"
        ReaderBarItem.BOOK_PROGRESS -> "Book progress (%)"
        ReaderBarItem.TIME_12_HOUR -> "Current time (12hr)"
        ReaderBarItem.TIME_24_HOUR -> "Current time (24hr)"
    }

@Composable
internal fun ReaderBars(
    preferences: ReaderDisplayPreferences,
    values: ReaderBarValues,
    background: Color,
    foreground: Color,
    /** issue #686 — [ReaderChrome.barsVisible]: off while a middle tap has hidden everything. */
    visible: Boolean,
    fontFamily: FontFamily? = null,
    fontSize: TextUnit = 12.sp,
    /** What the bars keep clear of at the top and bottom. */
    safeArea: WindowInsets = WindowInsets.safeDrawing,
    /**
     * issue #940 — system bars that come and go over the bars and aren't in [safeArea]. While they
     * show, the header and footer move clear of them, over the page. The page keeps its size, and
     * its insets still hold them, so what stands on it (the toolbar, the slider) ends where the
     * moved bars begin.
     */
    systemBars: WindowInsets = safeArea,
    /**
     * issue #699 — the bars lie over a page drawn underneath instead of taking space from it:
     * only the bars themselves are painted, and taps between them reach the page.
     */
    overPage: Boolean = false,
    /** issue #822 — the book is on Peek: the footer always shows, starting with an eye and "Peeking". */
    peeking: Boolean = false,
    /** issue #822 — off where another layer of bars has the footer. */
    footer: Boolean = true,
    /** The page between the bars; bottom-aligned overlays here sit above the footer. */
    content: @Composable BoxScope.() -> Unit,
) {
    val selections = preferences.barItems
    val shown = ReaderChrome.shownBars(selections, visible, peekFooter = peeking, footer = footer)
    val top = shown.header
    val bottom = shown.footer
    var now by remember { mutableStateOf(Clock.System.now().toLocalDateTime(TimeZone.currentSystemDefault())) }
    val showTime = (top || bottom) &&
        selections.any { it.item == ReaderBarItem.TIME_12_HOUR || it.item == ReaderBarItem.TIME_24_HOUR }
    LaunchedEffect(showTime) {
        while (showTime) {
            now = Clock.System.now().toLocalDateTime(TimeZone.currentSystemDefault())
            delay(10_000)
        }
    }
    val color = readerBarColor(foreground, LocalEink.current)
    // issue #686 — shown bars always sit clear of the status bar, notch and home indicator, and
    // use that space up, so the toolbar under the header doesn't leave a status bar's height of
    // gap when the status bar is hidden.
    val padded = ReaderChrome.barsPadSafeArea(shown)
    val insets = if (padded) safeArea.only(WindowInsetsSides.Vertical) else WindowInsets(0, 0, 0, 0)
    val corners = rememberScreenCorners()
    val density = LocalDensity.current
    // How far each line's text sits from the screen's own edge, for the corners' curve.
    // issue #686 — shown bars sit inside the safe area, so their text is that far from the edge.
    val topEdge = if (padded) with(density) { safeArea.getTop(density).toDp() } else 0.dp
    val bottomEdge = if (padded) with(density) { safeArea.getBottom(density).toDp() } else 0.dp
    // Over the page, a bar that isn't there leaves its side of the safe area to the toolbar or slider.
    val topInsets = if (top) safeArea.only(WindowInsetsSides.Top) else WindowInsets(0, 0, 0, 0)
    val bottomInsets = if (bottom) safeArea.only(WindowInsetsSides.Bottom) else WindowInsets(0, 0, 0, 0)
    Column(
        if (overPage) {
            Modifier.fillMaxSize()
        } else {
            Modifier.fillMaxSize().background(background).windowInsetsPadding(insets)
        },
    ) {
        if (top) {
            Column(
                if (overPage) {
                    Modifier.coversPage(background).windowInsetsPadding(topInsets)
                } else {
                    // Above the page, which is drawn after it.
                    Modifier.zIndex(1f)
                        .offset { IntOffset(0, clearOf(systemBars.getTop(this), safeArea.getTop(this))) }
                        .background(background)
                },
            ) {
                ReaderBarLine(
                    TOP_LOCATIONS.map { readerBarText(selections, it, values, now) },
                    color, fontFamily, fontSize,
                    startInset = cornerInset(corners.topLeft, topEdge + BAR_LINE_PADDING),
                    endInset = cornerInset(corners.topRight, topEdge + BAR_LINE_PADDING),
                )
                HorizontalDivider(thickness = androidx.compose.ui.unit.Dp.Hairline, color = color)
            }
        }
        Box(
            Modifier.weight(1f).fillMaxWidth()
                .then(if (overPage) Modifier.consumeWindowInsets(topInsets).consumeWindowInsets(bottomInsets) else Modifier),
        ) { content() }
        if (bottom) {
            Column(
                if (overPage) {
                    Modifier.coversPage(background).windowInsetsPadding(bottomInsets)
                } else {
                    Modifier.zIndex(1f)
                        .offset { IntOffset(0, -clearOf(systemBars.getBottom(this), safeArea.getBottom(this))) }
                        .background(background)
                },
            ) {
                HorizontalDivider(thickness = androidx.compose.ui.unit.Dp.Hairline, color = color)
                ReaderBarLine(
                    BOTTOM_LOCATIONS.map { readerBarText(selections, it, values, now) },
                    color, fontFamily, fontSize,
                    startInset = cornerInset(corners.bottomLeft, bottomEdge + BAR_LINE_PADDING),
                    endInset = cornerInset(corners.bottomRight, bottomEdge + BAR_LINE_PADDING),
                    peeking = peeking,
                )
            }
        }
    }
}

/** issue #940 — how far a bar that sits [safe] px from the screen's edge moves to be clear of a [system] px bar. */
internal fun clearOf(system: Int, safe: Int): Int = (system - safe).coerceAtLeast(0)

/** The header and footer's text: a little lighter than the book's, but (issue #940) not on e-ink, where that is grey. */
internal fun readerBarColor(foreground: Color, eink: Boolean): Color =
    if (eink) foreground else foreground.copy(alpha = foreground.alpha * 0.7f)

/** issue #699 — a control lying over the page: painted, and taps on it don't reach the page. */
internal fun Modifier.coversPage(color: Color): Modifier = background(color).pointerInput(Unit) {}

private val BAR_LINE_PADDING = 4.dp

/** issue #695 — the least space between two of a bar's texts. */
private val BAR_TEXT_GAP = 12.dp

private val TOP_LOCATIONS = ReaderChrome.HEADER_LOCATIONS
private val BOTTOM_LOCATIONS = ReaderChrome.FOOTER_LOCATIONS

@Composable
private fun ReaderBarLine(
    texts: List<String>,
    color: Color,
    fontFamily: FontFamily?,
    fontSize: TextUnit,
    startInset: Dp,
    endInset: Dp,
    peeking: Boolean = false,
) {
    Layout(
        modifier = Modifier.fillMaxWidth().padding(
            start = maxOf(8.dp, startInset + 4.dp),
            end = maxOf(8.dp, endInset + 4.dp),
            top = BAR_LINE_PADDING,
            bottom = BAR_LINE_PADDING,
        ),
        content = {
            texts.forEachIndexed { index, text ->
                Text(
                    // issue #822 — an eye and "Peeking · " before the middle text while the book is on Peek.
                    text = if (peeking && index == 1) peekingBarText(text) else AnnotatedString(text),
                    inlineContent = if (peeking && index == 1) peekingBarIcon(color) else emptyMap(),
                    color = color,
                    fontSize = fontSize,
                    fontFamily = fontFamily,
                    textAlign = listOf(TextAlign.Left, TextAlign.Center, TextAlign.Right)[index],
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        },
    ) { measurables, constraints ->
        val gap = BAR_TEXT_GAP.roundToPx()
        val widths = allocateBarWidths(
            measurables.map { it.maxIntrinsicWidth(constraints.maxHeight) }, constraints.maxWidth, gap,
        )
        val children = measurables.mapIndexed { i, measurable ->
            measurable.measure(Constraints(maxWidth = widths[i], maxHeight = constraints.maxHeight))
        }
        val height = children.maxOf { it.height }.coerceAtLeast(constraints.minHeight)
        val center = barCenterStart(children.map { it.width }, constraints.maxWidth, gap)
        layout(constraints.maxWidth, height) {
            children[0].place(0, 0)
            children[1].place(center, 0)
            children[2].place(constraints.maxWidth - children[2].width, 0)
        }
    }
}

/** issue #822 — the footer's middle text while peeking: the eye, "Peeking", then what it said. */
internal fun peekingBarText(middle: String): AnnotatedString = buildAnnotatedString {
    appendInlineContent(PEEK_ICON_ID, "[eye]")
    append(" ")
    append(peekingBarLabel(middle))
}

/** issue #822 — "Peeking", then " · " and the middle text when there is one. */
internal fun peekingBarLabel(middle: String): String = if (middle.isBlank()) "Peeking" else "Peeking · $middle"

private const val PEEK_ICON_ID = "peek"

private fun peekingBarIcon(color: Color): Map<String, InlineTextContent> = mapOf(
    PEEK_ICON_ID to InlineTextContent(Placeholder(1.15.em, 1.em, PlaceholderVerticalAlign.TextCenter)) {
        Icon(Icons.Filled.Visibility, contentDescription = null, tint = color, modifier = Modifier.fillMaxSize())
    },
)

/**
 * How wide each of a bar's three texts is, sharing [available] fairly: a short one leaves its
 * spare width to the others. issue #695 — [gap] stays free between neighbouring texts, or a long
 * title cut short ends right against the page number.
 */
internal fun allocateBarWidths(desired: List<Int>, available: Int, gap: Int = 0): List<Int> {
    require(desired.size == 3 && available >= 0 && desired.all { it >= 0 })
    val result = MutableList(3) { 0 }
    val gaps = (desired.count { it > 0 } - 1).coerceAtLeast(0)
    var remaining = (available - gap * gaps).coerceAtLeast(0)
    val pending = desired.indices.toMutableList()
    while (pending.isNotEmpty()) {
        val share = remaining / pending.size
        val smallest = pending.minBy { desired[it] }
        val width = minOf(desired[smallest], share)
        result[smallest] = width
        remaining -= width
        pending.remove(smallest)
    }
    return result
}

/** Where the middle text starts: in the middle of the bar, moved over to stay [gap] clear of its neighbours. */
internal fun barCenterStart(widths: List<Int>, available: Int, gap: Int): Int {
    val (left, center, right) = widths
    val first = if (left > 0) left + gap else 0
    val last = available - center - (if (right > 0) right + gap else 0)
    return ((available - center) / 2).coerceIn(first, last.coerceAtLeast(first))
}

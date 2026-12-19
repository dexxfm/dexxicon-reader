package net.dexxicon.reader.shared.reader

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.backhandler.BackHandler
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import net.dexxicon.reader.core.datastore.ReaderDisplayPreferences
import net.dexxicon.reader.core.designsystem.component.ChoiceRow
import net.dexxicon.reader.core.designsystem.theme.EinkOutlineWidth
import net.dexxicon.reader.core.designsystem.theme.LocalEink
import net.dexxicon.reader.core.designsystem.theme.einkShadow

/** issue #840 — the tabs of a reader's settings panel. */
enum class ReaderSettingsTab { THEME, PAGE, TEXT }

/** issue #840 — settings that open inside the panel, in place of its tabs, with a back arrow. */
enum class ReaderSettingsSubPage { CUSTOM_MARGINS, BARS, PICTURE }

/**
 * issue #840, #857 — the rules of the reader's settings panel: it covers the bottom 40% of the screen
 * and leaves the page above it in view, at its full size, so each change shows straight away.
 */
object ReaderSettings {
    /** EPUB: Theme, Page and Text. */
    val EPUB_TABS = ReaderSettingsTab.entries.toList()

    /** PDF and comics: no text to set, so Theme and Page only. */
    val PAGE_TABS = listOf(ReaderSettingsTab.THEME, ReaderSettingsTab.PAGE)

    /** How much of the window's height the panel takes (#857: a third, in 2.6.0, was too little). */
    const val HEIGHT_FRACTION = 0.4f

    /** The least the panel is ever given, in landscape where 40% is too short. */
    const val MIN_HEIGHT_DP = 240f

    /** The widest the panel gets (a tablet), as Material's own bottom sheet. */
    const val MAX_WIDTH_DP = 640f

    fun label(tab: ReaderSettingsTab): String = when (tab) {
        ReaderSettingsTab.THEME -> "Theme"
        ReaderSettingsTab.PAGE -> "Page"
        ReaderSettingsTab.TEXT -> "Text"
    }

    fun title(page: ReaderSettingsSubPage): String = when (page) {
        ReaderSettingsSubPage.CUSTOM_MARGINS -> "Custom margins"
        ReaderSettingsSubPage.BARS -> "Header and footer bars"
        ReaderSettingsSubPage.PICTURE -> "Picture"
    }

    /**
     * The panel's height in a window [windowHeightDp] tall: [HEIGHT_FRACTION] of it, never under
     * [MIN_HEIGHT_DP], and never more than the window itself.
     */
    fun heightDp(windowHeightDp: Float): Float =
        maxOf(windowHeightDp * HEIGHT_FRACTION, MIN_HEIGHT_DP).coerceAtMost(windowHeightDp)

    /**
     * The tab the panel opens on: the one [last] used while the app runs, where this reader has it;
     * otherwise Text where there is one (what the panel is most used for), else Page.
     */
    fun opening(tabs: List<ReaderSettingsTab>, last: ReaderSettingsTab?): ReaderSettingsTab = when {
        last != null && last in tabs -> last
        ReaderSettingsTab.TEXT in tabs -> ReaderSettingsTab.TEXT
        ReaderSettingsTab.PAGE in tabs -> ReaderSettingsTab.PAGE
        else -> tabs.first()
    }

    /** The first theme row shown when the Theme tab opens: two above the current one, so it shows near the middle. */
    fun themeScrollIndex(current: Int): Int = (current - 2).coerceAtLeast(0)
}

/** issue #840 — the tab last chosen, for as long as the app runs; [app] is the one the readers share. */
class ReaderSettingsMemory {
    var last: ReaderSettingsTab? = null
        private set

    fun used(tab: ReaderSettingsTab) {
        last = tab
    }

    companion object {
        val app = ReaderSettingsMemory()
    }
}

/**
 * issue #840 — where the panel is: which tab, and which setting (if any) is open inside it in place
 * of the tabs. A new one is made each time the panel opens, so it never reopens on a sub-page.
 */
class ReaderSettingsNav(
    val tabs: List<ReaderSettingsTab>,
    private val memory: ReaderSettingsMemory = ReaderSettingsMemory(),
) {
    var tab by mutableStateOf(ReaderSettings.opening(tabs, memory.last))
        private set
    var subPage by mutableStateOf<ReaderSettingsSubPage?>(null)
        private set

    fun select(tab: ReaderSettingsTab) {
        if (tab !in tabs) return
        this.tab = tab
        subPage = null
        memory.used(tab)
    }

    fun open(page: ReaderSettingsSubPage) {
        subPage = page
    }

    /** Back from a sub-page to its tab. False when there was none: then back closes the panel. */
    fun back(): Boolean {
        if (subPage == null) return false
        subPage = null
        return true
    }
}

private val PanelCorner = 24.dp
private val PanelShape = RoundedCornerShape(topStart = PanelCorner, topEnd = PanelCorner)

/** The space between the panel's edges and its settings. */
internal val PanelSidePadding = 20.dp

/**
 * issue #840 — a reader's settings, in the bottom 40% of the screen (#857). Draw it last in a box that
 * covers the whole reader. Nothing dims the page above; a tap there closes the panel, as Close and
 * Back do. The tabs (Theme, Page and, for EPUB, Text) stay put while each tab's settings scroll;
 * the Theme tab is the theme list itself. A setting with its own page ([ReaderSettingsSubPage])
 * opens inside the same panel, with a back arrow, instead of another sheet on top.
 *
 * [content] draws the Page and Text tabs' settings and each sub-page's: it is called inside a
 * column that scrolls and keeps clear of the panel's edges. [subPageActions] go at the right of a
 * sub-page's title (Reset to Default). [themeNote] goes under the theme list. [onSubPage] hears
 * which sub-page is open (the comic's Picture shows the page differently while it's open).
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
internal fun ReaderSettingsPanel(
    open: Boolean,
    tabs: List<ReaderSettingsTab>,
    preferences: ReaderDisplayPreferences,
    onChange: ((ReaderDisplayPreferences) -> ReaderDisplayPreferences) -> Unit,
    onClose: () -> Unit,
    themeNote: String? = null,
    onSubPage: (ReaderSettingsSubPage?) -> Unit = {},
    subPageActions: @Composable RowScope.(ReaderSettingsSubPage) -> Unit = {},
    content: @Composable ColumnScope.(nav: ReaderSettingsNav) -> Unit,
) {
    val close by rememberUpdatedState(onClose)
    val eink = LocalEink.current
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val height = ReaderSettings.heightDp(maxHeight.value).dp
        if (open) {
            // The page above: no scrim, and a tap on it closes the settings (no page turn).
            Box(
                Modifier.fillMaxSize()
                    .pointerInput(Unit) { detectTapGestures { close() } }
                    .clearAndSetSemantics {},
            )
        }
        AnimatedVisibility(
            visible = open,
            modifier = Modifier.align(Alignment.BottomCenter),
            // issue #613 — no motion under E-ink.
            enter = if (eink) EnterTransition.None else slideInVertically { it },
            exit = if (eink) ExitTransition.None else slideOutVertically { it },
        ) {
            val nav = remember { ReaderSettingsNav(tabs, ReaderSettingsMemory.app) }
            BackHandler(enabled = open) { if (!nav.back()) close() }
            val sub = nav.subPage
            DisposableEffect(sub) {
                onSubPage(sub)
                onDispose { onSubPage(null) }
            }
            Surface(
                modifier = Modifier
                    .widthIn(max = ReaderSettings.MAX_WIDTH_DP.dp)
                    .fillMaxWidth()
                    .height(height)
                    .panelOutline(eink),
                shape = PanelShape,
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                shadowElevation = einkShadow(8.dp),
            ) {
                Column(Modifier.fillMaxSize().padding(top = 12.dp)) {
                    if (sub == null) {
                        TabsHeader(nav, close)
                    } else {
                        SubPageHeader(nav, sub, subPageActions)
                    }
                    Box(Modifier.weight(1f).fillMaxWidth()) {
                        if (sub == null && nav.tab == ReaderSettingsTab.THEME) {
                            ReaderThemeTab(preferences, onChange, themeNote, Modifier.fillMaxSize())
                        } else {
                            // A fresh scroll position for each tab and sub-page.
                            key(nav.tab, sub) {
                                Column(
                                    Modifier.fillMaxSize()
                                        .verticalScroll(rememberScrollState())
                                        .padding(horizontal = PanelSidePadding)
                                        .padding(bottom = 12.dp)
                                        .navigationBarsPadding(),
                                ) {
                                    content(nav)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

/** The tabs, on the fixed track of the reader's Chapters sheet (issue #828), and Close. */
@Composable
private fun TabsHeader(nav: ReaderSettingsNav, onClose: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(start = PanelSidePadding, end = 8.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ChoiceRow(
            options = nav.tabs,
            selected = nav.tab,
            label = ReaderSettings::label,
            onSelect = nav::select,
            modifier = Modifier.weight(1f),
            scrolls = false,
        )
        IconButton(onClick = onClose) {
            Icon(Icons.Filled.Close, contentDescription = "Close settings")
        }
    }
}

/** A sub-page's back arrow (to its tab), its title and its [actions]. */
@Composable
private fun SubPageHeader(
    nav: ReaderSettingsNav,
    page: ReaderSettingsSubPage,
    actions: @Composable RowScope.(ReaderSettingsSubPage) -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(start = 8.dp, end = 8.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(onClick = { nav.back() }) {
            Icon(
                Icons.AutoMirrored.Filled.ArrowBack,
                contentDescription = "Back to ${ReaderSettings.label(nav.tab)}",
            )
        }
        Text(
            ReaderSettings.title(page),
            style = MaterialTheme.typography.titleLarge.copy(fontSize = 18.sp, letterSpacing = (-0.2).sp),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f).offset(x = (-4).dp),
        )
        actions(page)
    }
}

/**
 * issue #840 — under E-ink, a black outline on every side of the panel that shows: the top with its
 * rounded corners, and the sides. Its bottom is the screen's edge.
 */
private fun Modifier.panelOutline(eink: Boolean, corner: Dp = PanelCorner): Modifier =
    if (!eink) {
        this
    } else {
        clipToBounds().drawWithContent {
            drawContent()
            val stroke = EinkOutlineWidth.toPx()
            val radius = corner.toPx()
            drawRoundRect(
                color = Color.Black,
                topLeft = Offset(stroke / 2, stroke / 2),
                // Past the bottom edge, so only the top and the sides are drawn.
                size = Size(size.width - stroke, size.height + radius * 2),
                cornerRadius = CornerRadius(radius - stroke / 2),
                style = Stroke(stroke),
            )
        }
    }

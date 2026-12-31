package net.dexxicon.reader.core.designsystem.nav

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import net.dexxicon.reader.core.designsystem.theme.LocalDarkTheme
import net.dexxicon.reader.core.designsystem.theme.Pill
import net.dexxicon.reader.core.designsystem.theme.einkOutline
import net.dexxicon.reader.core.designsystem.theme.einkShadow

/**
 * Bottom padding a screen's own scrollable content should reserve when the floating nav
 * pill (and, on top of it, the mini-player — see `MiniPlayer`'s own doc comment) can appear
 * over it (issue #132). Sized generously above the pill's own ~72dp visual height plus a
 * mini-player allowance, rather than exactly matching it — a little extra breathing room above
 * the pill reads better than content stopping flush against it.
 */
val FloatingNavClearance = 100.dp

/**
 * issue #641 — how tall the group floating at the bottom of the screen (the mini player, and the
 * menu pill under it on a top-level screen) stands above the system's bottom inset; zero when
 * neither shows. The shell measures it; a screen lifts its snackbars by it, so a message isn't
 * drawn behind the mini player.
 */
val LocalFloatingBarsHeight = compositionLocalOf { 0.dp }

/**
 * Extra clearance below the pill, on top of the system's own bottom inset
 * (`navigationBarsPadding()`, applied by the caller) — see [FloatingPillNavBar]'s own
 * `padding(bottom = ...)`. Platform-specific because the system inset itself isn't
 * comparable across platforms: Android's gesture-nav inset (~24dp on a stock Pixel-class
 * device) is noticeably smaller than iOS's home-indicator safe area (a fixed 34pt on every
 * Face-ID device), so the same flat extra margin on both left the pill sitting visibly
 * higher on iOS (measured: 34pt inset + 16dp extra = 50pt total vs Android's 24dp + 16dp =
 * 40dp total — confirmed via a real on-device inset readout on both platforms, not
 * estimated from screenshots). iOS's extra margin is reduced so the two totals match.
 *
 * issue #322 — #320 tried lowering the pill to just above the gesture handle. That looked
 * right on the Pixel emulator but crowded the gesture bar on a real phone. The user then set
 * it from their phone: 14dp on Android (2dp under the original 16dp), and iOS 2pt lower to
 * match. Check on a real device before changing it again.
 */
internal expect val PillExtraBottomMargin: Dp

/** Width of the column [PillNavigationRail] floats in. */
val PillRailWidth = 112.dp

/** The menu's colours (issue #395): a teal pill, the current destination standing out of it. */
private class MenuColors(val pill: Color, val item: Color, val current: Color, val onCurrent: Color)

@Composable
private fun menuColors(): MenuColors {
    val scheme = MaterialTheme.colorScheme
    return if (LocalDarkTheme.current) {
        MenuColors(scheme.primaryContainer, scheme.onPrimaryContainer, scheme.primary, scheme.onPrimary)
    } else {
        MenuColors(scheme.primaryContainer, scheme.onPrimaryContainer, scheme.onPrimaryContainer, scheme.onPrimary)
    }
}

/**
 * The floating menu (issue #395): a pill of round destinations in which the current one widens
 * to carry its name. Drawn as an overlay on live content (issue #132); screens reserve
 * [FloatingNavClearance] below their last item.
 */
@Composable
fun <T> FloatingPillNavBar(
    destinations: List<T>,
    current: T?,
    icon: (T) -> ImageVector,
    label: @Composable (T) -> String,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier,
    /**
     * Issue #343 — upright, for a screen whose system bars run down one side (the iPhone
     * Duo's cover screen, where Apple stacks the status bar and tab bars in a column on the
     * trailing edge). The caller places it in that column; there is no room for names there.
     */
    vertical: Boolean = false,
    /**
     * The pill stands in space the system sets aside (the Duo's side column, or its status
     * band held upright, issue #355), so it needs no margin of its own below.
     */
    inSystemSpace: Boolean = vertical,
    /** A platform icon to show instead of [icon] (issue #343: SF Symbols in the Duo's side column). */
    iconPainter: (@Composable (destination: T, selected: Boolean) -> Painter?)? = null,
) {
    val colors = menuColors()
    // fillMaxWidth() is what actually makes contentAlignment=Center center the pill — without
    // it this Box shrinks to wrap the pill's own width and sits flush left (issue #115).
    // Upright, the caller's width is the side column's, so this centres the pill in it.
    Box(
        modifier.fillMaxWidth().padding(bottom = if (inSystemSpace) 0.dp else PillExtraBottomMargin),
        contentAlignment = Alignment.Center,
    ) {
        val pill = Modifier
            .shadow(einkShadow(10.dp), Pill)
            .einkOutline(Pill)
            .clip(Pill)
            .background(colors.pill)
            .selectableGroup()
        val itemHeight = if (inSystemSpace) 48.dp else 56.dp
        val items: @Composable () -> Unit = {
            destinations.forEach { destination ->
                val selected = destination == current
                MenuItem(
                    selected = selected,
                    colors = colors,
                    onClick = { onSelect(destination) },
                    modifier = Modifier.height(itemHeight).defaultMinSize(minWidth = itemHeight),
                ) { tint ->
                    val name = label(destination)
                    val named = selected && !vertical
                    Row(
                        Modifier.padding(horizontal = if (named) 20.dp else 0.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        val description = name.takeUnless { named }
                        val painter = iconPainter?.invoke(destination, selected)
                        if (painter != null) {
                            Icon(painter, contentDescription = description, tint = tint, modifier = Modifier.size(24.dp))
                        } else {
                            Icon(icon(destination), contentDescription = description, tint = tint)
                        }
                        if (named) Text(name, style = MaterialTheme.typography.titleSmall, color = tint, maxLines = 1)
                    }
                }
            }
        }
        val gap = Arrangement.spacedBy(6.dp)
        val inset = if (inSystemSpace) 6.dp else 8.dp
        if (vertical) {
            Column(pill.padding(inset), verticalArrangement = gap) { items() }
        } else {
            Row(pill.padding(inset), horizontalArrangement = gap) { items() }
        }
    }
}

/** One destination: the whole shape is the tap target, filled when current and while pressed. */
@Composable
private fun MenuItem(
    selected: Boolean,
    colors: MenuColors,
    onClick: () -> Unit,
    modifier: Modifier,
    content: @Composable (tint: Color) -> Unit,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val rest = if (selected) colors.current else colors.pill
    val fill by animateColorAsState(
        if (pressed) colors.item.copy(alpha = 0.18f).compositeOver(rest) else rest,
        label = "menuItemPress",
    )
    Box(
        modifier
            .animateContentSize()
            .clip(Pill)
            .background(fill)
            .selectable(
                selected = selected,
                interactionSource = interactionSource,
                indication = null,
                onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        content(if (selected) colors.onCurrent else colors.item)
    }
}

/**
 * The wide-screen (>=600dp) menu: the same pill stood upright and floating in a column at the
 * side, the current destination taller and carrying its name.
 */
@Composable
fun <T> PillNavigationRail(
    destinations: List<T>,
    current: T?,
    icon: (T) -> ImageVector,
    label: @Composable (T) -> String,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier,
    /** issue #937 — what stands at the foot of the column, under the pill: the profile button. */
    foot: (@Composable () -> Unit)? = null,
) {
    val colors = menuColors()
    Box(modifier.width(PillRailWidth).fillMaxHeight(), contentAlignment = Alignment.Center) {
        Column(
            Modifier
                .shadow(einkShadow(10.dp), Pill)
                .einkOutline(Pill)
                .clip(Pill)
                .background(colors.pill)
                .selectableGroup()
                .padding(8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            destinations.forEach { destination ->
                val selected = destination == current
                MenuItem(
                    selected = selected,
                    colors = colors,
                    onClick = { onSelect(destination) },
                    modifier = Modifier.width(72.dp).height(if (selected) 80.dp else 60.dp),
                ) { tint ->
                    val name = label(destination)
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Icon(icon(destination), contentDescription = name.takeUnless { selected }, tint = tint)
                        if (selected) Text(name, style = MaterialTheme.typography.labelMedium, color = tint, maxLines = 1)
                    }
                }
            }
        }
        if (foot != null) {
            // Clear of the mini player, which runs along the bottom of the whole screen.
            Box(Modifier.align(Alignment.BottomCenter).padding(bottom = 16.dp + LocalFloatingBarsHeight.current)) { foot() }
        }
    }
}

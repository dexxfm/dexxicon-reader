package net.dexxicon.reader.shared.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DragHandle
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import kotlin.math.roundToInt

/**
 * Rows that reorder by a long-press drag on their handle, with "Move up" and "Move down"
 * accessibility actions on each row, since a drag alone isn't reachable from a screen reader.
 * Arrange Home (issue #255) and Arrange Stats (issue #800) both use it.
 *
 * [items] is the saved order; [onDropped] gets the new order when a drag ends and [onMoved] a
 * single step from an accessibility action. [row] draws one row, given its drag handle.
 */
@Composable
internal fun <T> ReorderableRows(
    items: List<T>,
    key: (T) -> String,
    onMoved: (from: Int, to: Int) -> Unit,
    onDropped: (List<T>) -> Unit,
    row: @Composable (item: T, handle: @Composable () -> Unit) -> Unit,
) {
    // The latest callbacks, for a drag that started before the saved arrangement last changed.
    val dropped by rememberUpdatedState(onDropped)
    // A local copy so the drag reflows instantly; re-synced from upstream when not dragging.
    var order by remember(items) { mutableStateOf(items) }
    var dragIndex by remember { mutableStateOf<Int?>(null) }
    var dragDelta by remember { mutableStateOf(0f) }
    val rowHeights = remember { mutableStateMapOf<String, Int>() }

    Column(Modifier.fillMaxWidth()) {
        order.forEachIndexed { index, item ->
            val dragging = dragIndex == index
            val itemKey = key(item)
            Box(
                Modifier
                    .fillMaxWidth()
                    .onSizeChanged { rowHeights[itemKey] = it.height }
                    .zIndex(if (dragging) 1f else 0f)
                    .offset { IntOffset(0, if (dragging) dragDelta.roundToInt() else 0) }
                    .then(if (dragging) Modifier.shadow(6.dp) else Modifier)
                    .background(
                        if (dragging) MaterialTheme.colorScheme.surfaceContainerHighest
                        else MaterialTheme.colorScheme.surface,
                    )
                    .semantics {
                        customActions = buildList {
                            if (index > 0) {
                                add(CustomAccessibilityAction("Move up") { onMoved(index, index - 1); true })
                            }
                            if (index < order.lastIndex) {
                                add(CustomAccessibilityAction("Move down") { onMoved(index, index + 1); true })
                            }
                        }
                    },
            ) {
                row(item) {
                    Icon(
                        Icons.Filled.DragHandle,
                        contentDescription = "Drag to reorder",
                        tint = if (dragging) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        // Keyed on [items]: the gesture handler outlives recompositions, so it
                        // is re-installed whenever the saved order changes, and it saves through
                        // [dropped] so a drag never writes back an arrangement from before the
                        // last change — e.g. re-hiding a shelf switched back on since.
                        modifier = Modifier.pointerInput(items) {
                            detectDragGesturesAfterLongPress(
                                onDragStart = { dragIndex = index; dragDelta = 0f },
                                onDragEnd = {
                                    if (dragIndex != null) dropped(order)
                                    dragIndex = null
                                    dragDelta = 0f
                                },
                                onDragCancel = {
                                    order = items
                                    dragIndex = null
                                    dragDelta = 0f
                                },
                                onDrag = { change, amount ->
                                    change.consume()
                                    val cur = dragIndex ?: return@detectDragGesturesAfterLongPress
                                    dragDelta += amount.y
                                    val h = rowHeights[key(order[cur])] ?: return@detectDragGesturesAfterLongPress
                                    if (dragDelta > h / 2 && cur < order.lastIndex) {
                                        order = order.toMutableList().apply { add(cur + 1, removeAt(cur)) }
                                        dragIndex = cur + 1
                                        dragDelta -= h
                                    } else if (dragDelta < -h / 2 && cur > 0) {
                                        order = order.toMutableList().apply { add(cur - 1, removeAt(cur)) }
                                        dragIndex = cur - 1
                                        dragDelta += h
                                    }
                                },
                            )
                        },
                    )
                }
            }
        }
    }
}

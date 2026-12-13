package net.dexxicon.reader.shared.reader

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import net.dexxicon.reader.core.datastore.ReaderDisplayPreferences

/** issue #702 — the screen's brightness while a book is open; the original comes back after. */
internal interface ReaderBrightness {
    fun current(): Float
    fun set(value: Float)
}

/**
 * A brightness that belongs to the whole device, as on iOS: [pause] gives the original back while
 * the app is away, and [resume] brings the reader's level back. If the device's own brightness
 * changed in the meantime, the person chose that, so the reader's level is dropped.
 */
internal class PausableBrightness(
    private val read: () -> Float,
    private val write: (Float) -> Unit,
) : ReaderBrightness {
    private var original = 0f
    private var chosen: Float? = null
    private var paused = false

    override fun current(): Float = read()

    override fun set(value: Float) {
        if (chosen == null) original = read()
        chosen = value
        write(value)
    }

    fun pause() {
        if (chosen == null || paused) return
        paused = true
        write(original)
    }

    fun resume() {
        val level = chosen ?: return
        if (!paused) return
        paused = false
        if (abs(read() - original) <= 0.05f) write(level) else chosen = null
    }

    fun restore() {
        if (chosen != null && !paused) write(original)
        chosen = null
        paused = false
    }
}

/** [enabled] is the "Drag to change brightness" switch: turning it off brings the original back. */
@Composable
internal expect fun rememberReaderBrightness(enabled: Boolean): ReaderBrightness

/**
 * issue #702 — two fingers dragged up or down on the left half of the page change the
 * brightness. One finger never does, so page turns, scrolling and selecting text are unaffected.
 */
@Composable
internal expect fun Modifier.readerBrightnessGesture(brightness: ReaderBrightness, enabled: Boolean): Modifier

internal fun brightnessAfterDrag(start: Float, verticalDistance: Float, height: Float): Float =
    (start - verticalDistance / height).coerceIn(0.01f, 1f)

/** What two fingers are doing so far; see [twoFingerDrag]. */
internal enum class TwoFingerDrag { UNDECIDED, BRIGHTNESS, SOMETHING_ELSE }

/** Whether two fingers that landed here may change the brightness: both on the page's left half. */
internal fun startsOnBrightnessSide(first: Offset, second: Offset, pageWidth: Float): Boolean =
    maxOf(first.x, second.x) <= pageWidth / 2

/**
 * Tells a two-finger drag up or down from a pinch or a sideways swipe: both fingers go the same
 * way, more up or down than sideways, and the gap between them changes less than they move.
 * Undecided until something has moved further than [slop].
 */
internal fun twoFingerDrag(
    firstFrom: Offset,
    secondFrom: Offset,
    firstTo: Offset,
    secondTo: Offset,
    slop: Float,
): TwoFingerDrag {
    val first = firstTo - firstFrom
    val second = secondTo - secondFrom
    val moved = (first + second) / 2f
    val spread = abs((firstTo - secondTo).getDistance() - (firstFrom - secondFrom).getDistance())
    val sideways = maxOf(abs(moved.x), spread)
    return when {
        maxOf(abs(moved.y), sideways) <= slop -> TwoFingerDrag.UNDECIDED
        abs(moved.y) > sideways && first.y * second.y > 0f -> TwoFingerDrag.BRIGHTNESS
        // One finger is still resting: it may yet follow the other.
        abs(moved.y) > abs(moved.x) && first.y * second.y == 0f -> TwoFingerDrag.UNDECIDED
        else -> TwoFingerDrag.SOMETHING_ELSE
    }
}

/** The switch for the drag, in every reader's settings and in Book defaults. */
@Composable
internal fun ReaderBrightnessSetting(
    preferences: ReaderDisplayPreferences,
    onChange: ((ReaderDisplayPreferences) -> ReaderDisplayPreferences) -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().padding(top = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            Text("Drag to change brightness", style = MaterialTheme.typography.titleMedium)
            Text(
                "Drag two fingers up or down on the left side of the page.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Switch(
            checked = preferences.brightnessGesture,
            onCheckedChange = { on -> onChange { it.copy(brightnessGesture = on) } },
        )
    }
}

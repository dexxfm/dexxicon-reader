package net.dexxicon.reader.feature.reader.epub

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.click
import androidx.compose.ui.test.doubleClick
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import com.google.common.truth.Truth.assertThat
import net.dexxicon.reader.core.designsystem.component.detectStillTaps
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * issue #854 — the comic page's taps: a drag that nothing takes (too steep to curl the page) used
 * to come back as a tap where the finger lifted, and in the middle of the page that showed or hid
 * the controls. Now a finger that moves past the touch slop is never a tap.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w320dp-h800dp")
class StillTapsTest {
    @get:Rule
    val compose = createComposeRule()

    private var taps = 0
    private var doubleTaps = 0

    private fun page(doubleTap: Boolean, tapsAtOnce: (Offset) -> Boolean = { false }) {
        compose.setContent {
            Box(
                Modifier.fillMaxSize().testTag("page").pointerInput(Unit) {
                    detectStillTaps(
                        onTap = { taps++ },
                        onDoubleTap = if (doubleTap) ({ doubleTaps++ }) else null,
                        tapsAtOnce = tapsAtOnce,
                    )
                },
            )
        }
    }

    @Test
    fun `a tap is a tap`() {
        page(doubleTap = false)
        compose.onNodeWithTag("page").performTouchInput { click(center) }
        compose.runOnIdle { assertThat(taps).isEqualTo(1) }
    }

    @Test
    fun `a slanting or steep drag nothing took is not a tap`() {
        page(doubleTap = false)
        for (move in listOf(Offset(-120f, -140f), Offset(90f, 160f), Offset(0f, 200f), Offset(-200f, 0f))) {
            compose.onNodeWithTag("page").performTouchInput {
                down(center)
                moveBy(move / 2f)
                moveBy(move / 2f)
                up()
            }
        }
        compose.runOnIdle { assertThat(taps).isEqualTo(0) }
    }

    @Test
    fun `a drag that comes back to where it started is still not a tap`() {
        page(doubleTap = false)
        compose.onNodeWithTag("page").performTouchInput {
            down(center)
            moveBy(Offset(-150f, -150f))
            moveBy(Offset(150f, 150f))
            up()
        }
        compose.runOnIdle { assertThat(taps).isEqualTo(0) }
    }

    @Test
    fun `a flick with all its travel in the lift is not a tap`() {
        page(doubleTap = false)
        compose.onNodeWithTag("page").performTouchInput {
            down(center)
            up()
        }
        compose.runOnIdle { assertThat(taps).isEqualTo(1) }
        compose.onNodeWithTag("page").performTouchInput {
            down(center)
            updatePointerTo(0, center + Offset(-100f, -120f))
            up()
        }
        compose.runOnIdle { assertThat(taps).isEqualTo(1) }
    }

    @Test
    fun `a tiny wobble within the slop is still a tap`() {
        page(doubleTap = false)
        compose.onNodeWithTag("page").performTouchInput {
            down(center)
            moveBy(Offset(2f, -2f))
            up()
        }
        compose.runOnIdle { assertThat(taps).isEqualTo(1) }
    }

    @Test
    fun `double taps still work, and a single tap waits for them`() {
        page(doubleTap = true)
        compose.onNodeWithTag("page").performTouchInput { doubleClick(center) }
        compose.runOnIdle {
            assertThat(doubleTaps).isEqualTo(1)
            assertThat(taps).isEqualTo(0)
        }
        compose.onNodeWithTag("page").performTouchInput { click(center) }
        compose.mainClock.advanceTimeBy(1_000)
        compose.runOnIdle {
            assertThat(taps).isEqualTo(1)
            assertThat(doubleTaps).isEqualTo(1)
        }
    }

    /** issue #924 — guided view's side taps: as fast as a swipe, and quick ones each count. */
    @Test
    fun `where taps act at once, one doesn't wait and two are two taps`() {
        page(doubleTap = true, tapsAtOnce = { it.x < 100f })
        compose.mainClock.autoAdvance = false
        compose.onNodeWithTag("page").performTouchInput { click(Offset(40f, 300f)) }
        assertThat(taps).isEqualTo(1)
        compose.onNodeWithTag("page").performTouchInput { doubleClick(Offset(40f, 300f)) }
        assertThat(taps).isEqualTo(3)
        assertThat(doubleTaps).isEqualTo(0)

        // Elsewhere a tap still waits for a second one.
        compose.onNodeWithTag("page").performTouchInput { click(center) }
        assertThat(taps).isEqualTo(3)
        compose.mainClock.advanceTimeBy(1_000)
        assertThat(taps).isEqualTo(4)
    }
}

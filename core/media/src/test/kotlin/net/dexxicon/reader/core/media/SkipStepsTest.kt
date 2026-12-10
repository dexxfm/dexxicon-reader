package net.dexxicon.reader.core.media

import androidx.media3.common.Player
import androidx.media3.session.CommandButton
import com.google.common.truth.Truth.assertThat
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** issue #637 — skip steps while casting, and buttons that show them. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SkipStepsTest {

    @Test
    fun castingSkipsFiveBackAndFifteenOn() {
        assertThat(SkipSteps.CAST_BACK_MS).isEqualTo(5_000L)
        assertThat(SkipSteps.CAST_FORWARD_MS).isEqualTo(15_000L)
        assertThat(SkipSteps.PHONE_BACK_MS).isEqualTo(15_000L)
        assertThat(SkipSteps.PHONE_FORWARD_MS).isEqualTo(30_000L)
    }

    @Test
    fun castButtonsShowFiveAndFifteen() {
        val (back, forward) = SkipSteps.buttons(SkipSteps.CAST_BACK_MS, SkipSteps.CAST_FORWARD_MS)
        assertThat(back.icon).isEqualTo(CommandButton.ICON_SKIP_BACK_5)
        assertThat(back.displayName.toString()).isEqualTo("Rewind 5 seconds")
        assertThat(back.playerCommand).isEqualTo(Player.COMMAND_SEEK_BACK)
        assertThat(forward.icon).isEqualTo(CommandButton.ICON_SKIP_FORWARD_15)
        assertThat(forward.displayName.toString()).isEqualTo("Fast-forward 15 seconds")
        assertThat(forward.playerCommand).isEqualTo(Player.COMMAND_SEEK_FORWARD)
    }

    @Test
    fun phoneButtonsShowFifteenAndThirty() {
        val (back, forward) = SkipSteps.buttons(SkipSteps.PHONE_BACK_MS, SkipSteps.PHONE_FORWARD_MS)
        assertThat(back.icon).isEqualTo(CommandButton.ICON_SKIP_BACK_15)
        assertThat(back.displayName.toString()).isEqualTo("Rewind 15 seconds")
        assertThat(forward.icon).isEqualTo(CommandButton.ICON_SKIP_FORWARD_30)
        assertThat(forward.displayName.toString()).isEqualTo("Fast-forward 30 seconds")
    }

    @Test
    fun aStepWithNoNumberedIconGetsAPlainOne() {
        assertThat(SkipSteps.backIcon(20_000L)).isEqualTo(CommandButton.ICON_SKIP_BACK)
        assertThat(SkipSteps.forwardIcon(45_000L)).isEqualTo(CommandButton.ICON_SKIP_FORWARD)
        assertThat(SkipSteps.backName(20_000L)).isEqualTo("Rewind 20 seconds")
        assertThat(SkipSteps.forwardIcon(10_000L)).isEqualTo(CommandButton.ICON_SKIP_FORWARD_10)
    }
}

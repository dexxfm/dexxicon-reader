package net.dexxicon.reader.core.media

import android.os.Looper
import androidx.media3.common.DeviceInfo
import androidx.media3.common.Player
import androidx.media3.common.SimpleBasePlayer
import androidx.media3.session.CommandButton
import com.google.common.truth.Truth.assertThat
import net.dexxicon.reader.core.datastore.PlayerPreferences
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

    @Test
    fun thePlayerScreenUsesTheCastStepsWhileCasting() {
        // issue #658 — the same 5 s / 15 s as the notification's buttons, whatever the settings say.
        assertThat(SkipSteps.screenBackSeconds(casting = true, setting = 15)).isEqualTo(5)
        assertThat(SkipSteps.screenForwardSeconds(casting = true, setting = 30)).isEqualTo(15)
        assertThat(SkipSteps.screenBackSeconds(casting = true, setting = 10)).isEqualTo(5)
    }

    @Test
    fun thePlayerScreenUsesTheSettingsOnThePhone() {
        assertThat(SkipSteps.screenBackSeconds(casting = false, setting = 10)).isEqualTo(10)
        assertThat(SkipSteps.screenForwardSeconds(casting = false, setting = 45)).isEqualTo(45)
    }

    @Test
    fun theScreenStateShowsTheStepsInUse() {
        val options = PlayerPreferences(skipBackSeconds = 10, skipForwardSeconds = 45)
        val phone = PlayerUiState(options = options)
        assertThat(phone.skipBackSeconds).isEqualTo(10)
        assertThat(phone.skipForwardSeconds).isEqualTo(45)
        val casting = phone.copy(isCasting = true)
        assertThat(casting.skipBackSeconds).isEqualTo(5)
        assertThat(casting.skipForwardSeconds).isEqualTo(15)
    }

    @Test
    fun aCastPlayerIsRecognisedByItsRemotePlayback() {
        assertThat(SkipSteps.isCasting(playerOn(DeviceInfo.PLAYBACK_TYPE_REMOTE))).isTrue()
        assertThat(SkipSteps.isCasting(playerOn(DeviceInfo.PLAYBACK_TYPE_LOCAL))).isFalse()
    }

    private fun playerOn(playbackType: Int): Player = object : SimpleBasePlayer(Looper.getMainLooper()) {
        override fun getState(): State = State.Builder()
            .setAvailableCommands(Player.Commands.Builder().addAllCommands().build())
            .setDeviceInfo(DeviceInfo.Builder(playbackType).build())
            .build()
    }
}

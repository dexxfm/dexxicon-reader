package net.dexxicon.reader.core.media

import androidx.media3.common.Player
import androidx.media3.session.CommandButton

/**
 * issue #637 — how far the media session's rewind and fast-forward go: 15 s back and 30 s on
 * the phone, 5 s back and 15 s on while casting (as before #614; owner, 2026-12-10). The
 * notification's, lock screen's and car's buttons are made from the steps of the player the
 * session has, so their icons and names always say what they do.
 */
internal object SkipSteps {
    const val PHONE_BACK_MS = 15_000L
    const val PHONE_FORWARD_MS = 30_000L
    const val CAST_BACK_MS = 5_000L
    const val CAST_FORWARD_MS = 15_000L

    /** The rewind icon showing [ms] (Media3 draws 5, 10, 15 and 30), else a plain one. */
    fun backIcon(ms: Long): Int = when (ms) {
        5_000L -> CommandButton.ICON_SKIP_BACK_5
        10_000L -> CommandButton.ICON_SKIP_BACK_10
        15_000L -> CommandButton.ICON_SKIP_BACK_15
        30_000L -> CommandButton.ICON_SKIP_BACK_30
        else -> CommandButton.ICON_SKIP_BACK
    }

    fun forwardIcon(ms: Long): Int = when (ms) {
        5_000L -> CommandButton.ICON_SKIP_FORWARD_5
        10_000L -> CommandButton.ICON_SKIP_FORWARD_10
        15_000L -> CommandButton.ICON_SKIP_FORWARD_15
        30_000L -> CommandButton.ICON_SKIP_FORWARD_30
        else -> CommandButton.ICON_SKIP_FORWARD
    }

    /** "Rewind 5 seconds". */
    fun backName(ms: Long): String = "Rewind ${seconds(ms)}"

    /** "Fast-forward 15 seconds". */
    fun forwardName(ms: Long): String = "Fast-forward ${seconds(ms)}"

    /** An audiobook is one long track: rewind and fast-forward go where a music app has previous and next. */
    fun buttons(backMs: Long, forwardMs: Long): List<CommandButton> = listOf(
        CommandButton.Builder(backIcon(backMs))
            .setPlayerCommand(Player.COMMAND_SEEK_BACK)
            .setSlots(CommandButton.SLOT_BACK)
            .setDisplayName(backName(backMs))
            .build(),
        CommandButton.Builder(forwardIcon(forwardMs))
            .setPlayerCommand(Player.COMMAND_SEEK_FORWARD)
            .setSlots(CommandButton.SLOT_FORWARD)
            .setDisplayName(forwardName(forwardMs))
            .build(),
    )

    /** The buttons for [player]'s own steps. */
    fun buttonsFor(player: Player): List<CommandButton> = buttons(player.seekBackIncrement, player.seekForwardIncrement)

    private fun seconds(ms: Long): String {
        val s = ms / 1000
        return if (s == 1L) "1 second" else "$s seconds"
    }
}

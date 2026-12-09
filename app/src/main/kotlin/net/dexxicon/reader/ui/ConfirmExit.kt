package net.dexxicon.reader.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import net.dexxicon.reader.core.datastore.AppPreferences
import net.dexxicon.reader.core.datastore.AppTheme
import net.dexxicon.reader.core.designsystem.theme.DexxiconTheme
import net.dexxicon.reader.shared.di.AppContainer

/**
 * issue #409 — asks before Back (the button or the swipe from a side edge) closes the app.
 *
 * Must come **before** the app's own UI in the composition: Back goes to the handler registered
 * last, so this one only hears it when no screen, tab or sheet has somewhere to go back to.
 */
@Composable
fun ConfirmExit(container: AppContainer, onExit: () -> Unit) {
    var asking by rememberSaveable { mutableStateOf(false) }
    BackHandler { asking = true }
    if (!asking) return

    val preferences by container.appPreferences.preferences.collectAsState(initial = AppPreferences())
    val playing by container.nowPlaying.collectAsState()
    val darkTheme = when (preferences.theme) {
        AppTheme.LIGHT -> false
        AppTheme.DARK -> true
        AppTheme.SYSTEM -> isSystemInDarkTheme()
        AppTheme.EINK -> false
    }
    DexxiconTheme(darkTheme = darkTheme, eink = preferences.theme == AppTheme.EINK) {
        // Back again, or a tap outside, stays in the app: only the button closes it.
        AlertDialog(
            onDismissRequest = { asking = false },
            title = { Text("Close Dexxicon Reader?") },
            text = if (playing?.isPlaying == true) {
                { Text("Your audiobook keeps playing.") }
            } else {
                null
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        asking = false
                        onExit()
                    },
                ) { Text("Close") }
            },
            dismissButton = { TextButton(onClick = { asking = false }) { Text("Cancel") } },
        )
    }
}

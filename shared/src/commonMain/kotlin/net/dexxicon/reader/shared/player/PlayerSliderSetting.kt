package net.dexxicon.reader.shared.player

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.launch
import net.dexxicon.reader.core.datastore.PlayerPreferencesStore
import net.dexxicon.reader.core.model.PlayerSlider

/**
 * issue #821 — Settings › Audiobooks › "Player slider" as the player screen uses it: what the
 * slider moves through, and the swap chip's tap, which changes that same setting (as a speed
 * picked in the player becomes the default). The playback service on Android and the player on
 * iOS read the setting too, for the notification, the lock screen and the car.
 */
class PlayerSliderSetting(val slider: PlayerSlider, val swap: () -> Unit)

@Composable
fun playerSliderSetting(store: PlayerPreferencesStore): PlayerSliderSetting {
    val prefs by store.preferences.collectAsState(initial = null)
    val scope = rememberCoroutineScope()
    return PlayerSliderSetting(prefs?.playerSlider ?: PlayerSlider.BOOK) {
        scope.launch { store.swapPlayerSlider() }
    }
}

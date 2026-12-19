package net.dexxicon.reader.shared.player

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import net.dexxicon.reader.core.datastore.PlayerPreferences
import net.dexxicon.reader.core.datastore.PlayerPreferencesStore
import net.dexxicon.reader.core.model.PlayerSlider

/** The audiobook settings a player applies (Settings › Book Defaults › Audiobooks). */
data class AudiobookOptions(
    /** The speed every audiobook starts at. */
    val speed: Float,
    val skipForwardSeconds: Int,
    val skipBackSeconds: Int,
    /** How far to go back when resuming a paused book; 0 = not at all. */
    val rewindOnResumeMs: Long,
    /** issue #821 — the slider is set to the chapter: the lock screen and CarPlay show the chapter's progress. */
    val chapterSlider: Boolean,
)

fun PlayerPreferences.toAudiobookOptions(): AudiobookOptions = AudiobookOptions(
    speed = defaultSpeed,
    skipForwardSeconds = skipForwardSeconds,
    skipBackSeconds = skipBackSeconds,
    rewindOnResumeMs = smartRewindSeconds * 1000L,
    chapterSlider = playerSlider == PlayerSlider.CHAPTER,
)

/**
 * issue #425 — the audiobook settings for iOS's native player, which used to run on fixed values.
 * Android's `AudiobookPlayer` reads [PlayerPreferencesStore] itself.
 *
 * Plain functions with completion closures rather than `suspend`, called back on the main thread,
 * for the same reasons as [net.dexxicon.reader.shared.reader.AudiobookProgressSync].
 */
class AudiobookOptionsBridge(
    private val store: PlayerPreferencesStore,
    private val scope: CoroutineScope,
) {
    /** The settings as they stand, for a book about to start. */
    fun load(onLoaded: (AudiobookOptions) -> Unit) {
        scope.launch {
            val options = store.preferences.first().toAudiobookOptions()
            withContext(Dispatchers.Main) { onLoaded(options) }
        }
    }

    /** The settings now and after every change, for as long as the app runs. */
    fun observe(onChange: (AudiobookOptions) -> Unit) {
        scope.launch {
            store.preferences.map { it.toAudiobookOptions() }.distinctUntilChanged().collect { options ->
                withContext(Dispatchers.Main) { onChange(options) }
            }
        }
    }

    /** A speed chosen in the player becomes the default, as on Android. */
    fun saveSpeed(speed: Float) {
        scope.launch { store.setDefaultSpeed(speed) }
    }
}

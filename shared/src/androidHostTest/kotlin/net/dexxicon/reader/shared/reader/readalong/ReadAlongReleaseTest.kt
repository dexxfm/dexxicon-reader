package net.dexxicon.reader.shared.reader.readalong

import com.google.common.truth.Truth.assertThat
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import net.dexxicon.reader.core.datastore.ReadAlongPreferences
import net.dexxicon.reader.core.model.NarrationClip
import net.dexxicon.reader.core.model.NarrationPlaylist
import org.junit.Test

/** issue #495 — closing the reader still saves where narration got to. */
class ReadAlongReleaseTest {

    @Test
    fun `the last position is saved even though the reader's scope is already cancelled`() {
        val saved = CountDownLatch(1)
        var savedFragment: String? = null
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val controller = ReadAlongController(
            playlist = NarrationPlaylist(
                listOf(
                    NarrationClip("ch1.xhtml", "s1", "a.mp3", 0.0, 2.0, 0),
                    NarrationClip("ch1.xhtml", "s2", "a.mp3", 2.0, 4.0, 0),
                ),
            ),
            audioUrls = listOf("https://x/a.mp3"),
            audio = ReadAlongAudio({ _, _, _ -> }, {}, {}, { _, _ -> }, {}, {}),
            page = ReadAlongPage({ _, _ -> }, {}),
            scope = scope,
            preferences = MutableStateFlow(ReadAlongPreferences()),
            updatePreferences = {},
            save = { _, clip ->
                savedFragment = clip.fragment
                saved.countDown()
            },
            now = { 0L },
        )
        controller.playFrom(1)
        // Android clears a ViewModel's scope before onCleared releases the controller.
        scope.cancel()
        controller.release()

        assertThat(saved.await(5, TimeUnit.SECONDS)).isTrue()
        assertThat(savedFragment).isEqualTo("s2")
    }
}
